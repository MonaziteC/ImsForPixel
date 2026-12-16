package com.svenuks.imsforpixel

import android.annotation.SuppressLint
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.TrafficStats
import android.os.Build
import android.os.SystemClock
import android.telephony.CarrierConfigManager
import android.telephony.CellSignalStrengthNr
import android.telephony.CellInfoNr
import android.telephony.CellIdentityNr
import android.Manifest
import android.content.pm.PackageManager
import android.telephony.PhysicalChannelConfig
import android.telephony.SubscriptionManager
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import androidx.annotation.RequiresApi
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors

/** Authorized, read-only 60-second capture on the active mobile-data subscription. */
internal object RadioDiagnostics {
    fun capture(context: Context, request: JSONObject, keepGoing: () -> Boolean = { true }) {
        if (Build.VERSION.SDK_INT < 31) {
            RadioDiagnosticStore.fail(context, request, "unsupported")
            return
        }
        try {
            if (request.optString("label") in listOf("N79_POLICY", "N79_RESTORE")) {
                N79PolicyTrial.run(context, request, keepGoing) { publish ->
                    capture31(context, request, keepGoing, enhanced = true, activeTrial = true, publish = publish)
                }
            } else if (request.optString("label") == "N79_ACTIVE") capture31(context, request, keepGoing, enhanced = true, activeTrial = true)
            else if (request.optString("label") == "N79_AUTO") captureAuto(context, request, keepGoing)
            else if (NrScanEvidence.isScan(request.optString("label"))) N79Scan.capture(context, request, keepGoing)
            else capture31(context, request, keepGoing)
        }
        catch (_: SecurityException) { RadioDiagnosticStore.fail(context, request, "denied") }
        catch (_: InterruptedException) { RadioDiagnosticStore.fail(context, request, "interrupted"); Thread.currentThread().interrupt() }
        catch (_: Exception) { RadioDiagnosticStore.fail(context, request, "failed") }
    }

    @RequiresApi(31)
    private fun captureAuto(ctx: Context, req: JSONObject, keepGoing: () -> Boolean) {
        if (Build.VERSION.SDK_INT < 33) { RadioDiagnosticStore.fail(ctx, req, "unsupported"); return }
        val dataSub = SubscriptionManager.getActiveDataSubscriptionId()
        fun sameSession() = keepGoing() && SubscriptionManager.getActiveDataSubscriptionId() == dataSub
        val report = JSONObject().put("schema", 2).put("app_version", BuildConfig.VERSION_NAME)
            .put("state", "capturing").put("phase", "scan")
            .put("ue_capability", "not_exposed_by_public_telephony_api")
        fun save() = RadioDiagnosticStore.publish(ctx, req, report)
        save()
        val scanRequest = JSONObject(req.toString()).put("label", "N79")
        N79Scan.capture(ctx, scanRequest, ::sameSession) { scan ->
            report.put("scan", scan); save()
        }
        if (!sameSession()) {
            report.put("state", if (SubscriptionManager.getActiveDataSubscriptionId() != dataSub) "sim_changed" else "interrupted")
            save(); return
        }
        report.put("phase", "monitor"); save()
        capture31(ctx, req, ::sameSession, enhanced = true) { monitor ->
            report.put("monitor", monitor)
            val state = monitor.optString("state")
            if (state != "capturing") report.put("state", state).put("phase", "finished")
            save()
        }
    }

    @RequiresApi(31)
    @SuppressLint("MissingPermission")
    private fun capture31(ctx: Context, req: JSONObject, keepGoing: () -> Boolean, enhanced: Boolean = false, activeTrial: Boolean = false,
        publish: (JSONObject) -> Unit = { RadioDiagnosticStore.publish(ctx, req, it) }) {
        val sub = SubscriptionManager.getActiveDataSubscriptionId()
        val sm = ctx.getSystemService(SubscriptionManager::class.java)
        val info = sm.activeSubscriptionInfoList.orEmpty().firstOrNull { it.subscriptionId == sub }
        if (info == null) { publish(JSONObject().put("state", "no_data_sim")); return }
        val tm = ctx.getSystemService(TelephonyManager::class.java).createForSubscriptionId(sub)
        val cm = ctx.getSystemService(CarrierConfigManager::class.java)
        val conn = ctx.getSystemService(ConnectivityManager::class.java)
        val report = JSONObject().put("schema", 1).put("state", "capturing")
            .put("app_version", BuildConfig.VERSION_NAME).put("model", Build.MODEL)
            .put("android", Build.VERSION.RELEASE).put("sdk", Build.VERSION.SDK_INT)
            .put("baseband", Build.getRadioVersion() ?: JSONObject.NULL)
            .put("data_slot", info.simSlotIndex + 1)
            .put("carrier_id", runCatching { tm.simCarrierId }.getOrNull() ?: JSONObject.NULL)
            .put("carrier_mccmnc", runCatching { tm.simOperator.takeIf { it.matches(Regex("[0-9]{5,6}")) } }.getOrNull() ?: JSONObject.NULL)
            .put("duration_seconds", RadioDiagnosticStore.DURATION_MS / 1000)
        fun config(): JSONObject = runCatching {
            val bundle = cm.getConfigForSubId(sub) ?: return@runCatching JSONObject()
            JSONObject().apply {
                val ints = listOf("nr_advanced_threshold_bandwidth_khz_int", "nr_advanced_capable_pco_id_int")
                val arrays = listOf("carrier_nr_availabilities_int_array", "additional_nr_advanced_bands_int_array")
                for (key in ints) if (bundle.containsKey(key)) put(key, bundle.getInt(key))
                for (key in arrays) bundle.getIntArray(key)?.let { put(key, JSONArray(it.toList())) }
                val lte = "include_lte_for_nr_advanced_threshold_bandwidth_bool"
                if (bundle.containsKey(lte)) put(lte, bundle.getBoolean(lte))
                bundle.getString("5g_icon_configuration_string")?.let { put("5g_icon_configuration_string", it) }
            }
        }.getOrDefault(JSONObject())
        fun transport(): String = runCatching {
            val c = conn.getNetworkCapabilities(conn.activeNetwork)
            when {
                c == null -> "unknown"
                c.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "vpn"
                c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
                c.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cellular"
                else -> "other"
            }
        }.getOrDefault("unknown")
        fun signal(): JSONArray = runCatching {
            JSONArray(tm.signalStrength?.getCellSignalStrengths(CellSignalStrengthNr::class.java).orEmpty().map {
                JSONObject().put("ss_rsrp_dbm", it.ssRsrp.takeIf { v -> v in -156..-31 } ?: JSONObject.NULL)
                    .put("ss_rsrq_db", it.ssRsrq.takeIf { v -> v in -43..20 } ?: JSONObject.NULL)
                    .put("ss_sinr_db", it.ssSinr.takeIf { v -> v in -23..40 } ?: JSONObject.NULL)
            })
        }.getOrDefault(JSONArray())
        fun encode(s: RadioSummary.Snapshot): JSONObject = JSONObject()
            .put("nr_serving_records", s.nrCount ?: JSONObject.NULL)
            .put("nr_downlink_total_khz", s.nrBandwidthKhz ?: JSONObject.NULL)
            .put("multiple_nr_serving_records", if (s.nrCount == null) JSONObject.NULL else s.multiNr)
            .put("mode_evidence", s.modeEvidence)
            .put("channels", JSONArray(s.channels.map {
                JSONObject().put("rat", it.rat).put("role", it.role)
                    .put("band", it.band.takeIf { v -> v > 0 } ?: JSONObject.NULL)
                    .put("down_khz", it.downKhz.takeIf { v -> v in 1..1_000_000 } ?: JSONObject.NULL)
                    .put("up_khz", it.upKhz.takeIf { v -> v in 1..1_000_000 } ?: JSONObject.NULL)
                    .put("down_arfcn", it.downArfcn.takeIf { v -> v in 1..3279165 } ?: JSONObject.NULL)
                    .put("up_arfcn", it.upArfcn.takeIf { v -> v in 1..3279165 } ?: JSONObject.NULL)
                    .put("n79_evidence", if (it.rat == 20) NrScanEvidence.n79(intArrayOf(it.band), it.downArfcn) else "not_nr")
            }))
        val begin = SystemClock.elapsedRealtime()
        val trial = if (activeTrial) ActiveCellularTrial(ctx, begin) else null
        if (activeTrial) report.put("policy_start", ActiveCellularTrial.policy(ctx))
            .put("ue_capability", "not_exposed_by_public_telephony_api")
        val observations = mutableListOf<JSONObject>()
        val lock = Any()
        var events = 0
        var best: RadioSummary.Snapshot? = null
        var latest: RadioSummary.Snapshot? = null
        var bestN79: RadioSummary.Snapshot? = null
        var n79Callbacks = 0
        var n79FrequencyCallbacks = 0
        var bestN79Frequency: RadioSummary.Snapshot? = null
        val callback = object : TelephonyCallback(), TelephonyCallback.PhysicalChannelConfigListener {
            override fun onPhysicalChannelConfigChanged(configs: MutableList<PhysicalChannelConfig>) {
                val snap = RadioSummary.Snapshot(configs.map {
                    RadioSummary.Channel(it.networkType, it.connectionStatus, it.band, it.cellBandwidthDownlinkKhz,
                        it.downlinkChannelNumber, it.uplinkChannelNumber, it.cellBandwidthUplinkKhz)
                })
                synchronized(lock) {
                    events++
                    latest = snap
                    if (RadioSummary.better(snap, best)) best = snap
                    if (snap.nr.any { it.band == 79 }) {
                        n79Callbacks++
                        if (RadioSummary.better(snap, bestN79)) bestN79 = snap
                    }
                    if (snap.nr.any { NrScanEvidence.n79(intArrayOf(it.band), it.downArfcn) == "arfcn_candidate" }) {
                        n79FrequencyCallbacks++
                        if (RadioSummary.better(snap, bestN79Frequency)) bestN79Frequency = snap
                    }
                    if (observations.size < 96) observations.add(encode(snap)
                        .put("offset_ms", SystemClock.elapsedRealtime() - begin)
                        .put("initial_callback", events == 1))
                }
            }
        }
        val executor = Executors.newSingleThreadExecutor()
        var registered = false
        var state = "complete"
        var previousRx = TrafficStats.getMobileRxBytes()
        var previousTx = TrafficStats.getMobileTxBytes()
        var peakTxMbps: Double? = null
        val cellSamples = JSONArray()
        var lastCellSample = begin - 5000L
        fun cachedCells(now: Long): JSONObject = try {
            val cells = tm.allCellInfo.orEmpty().filterIsInstance<CellInfoNr>()
            JSONObject().put("offset_ms", now - begin).put("state", "returned")
                .put("nr_records", cells.size).put("cells", JSONArray(cells.take(32).map { c ->
                    val identity = c.cellIdentity as CellIdentityNr
                    val signal = c.cellSignalStrength as CellSignalStrengthNr
                    val bands = NrScanEvidence.validBands(identity.bands)
                    val arfcn = identity.nrarfcn
                    JSONObject().put("registered", c.isRegistered)
                        .put("bands", JSONArray(bands.toList()))
                        .put("nr_arfcn", arfcn.takeIf { it in 1..3279165 } ?: JSONObject.NULL)
                        .put("n79_evidence", NrScanEvidence.n79(bands, arfcn))
                        .put("ss_rsrp_dbm", signal.ssRsrp.takeIf { it in -156..-31 } ?: JSONObject.NULL)
                        .put("ss_rsrq_db", signal.ssRsrq.takeIf { it in -43..20 } ?: JSONObject.NULL)
                        .put("ss_sinr_db", signal.ssSinr.takeIf { it in -23..40 } ?: JSONObject.NULL)
                }))
        } catch (_: SecurityException) {
            JSONObject().put("offset_ms", now - begin).put("state", "denied")
        } catch (_: Exception) {
            JSONObject().put("offset_ms", now - begin).put("state", "unavailable")
        }
        var previousAt = begin
        var peakMbps: Double? = null
        val transports = linkedSetOf<String>()
        val rateSamples = JSONArray()
        report.put("carrier_config_start", config())
        publish(report)
        try {
            if (Build.VERSION.SDK_INT >= 33)
                tm.registerTelephonyCallback(if (enhanced && ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED)
                    TelephonyManager.INCLUDE_LOCATION_DATA_FINE else TelephonyManager.INCLUDE_LOCATION_DATA_NONE, executor, callback)
            else tm.registerTelephonyCallback(executor, callback)
            registered = true
            while (SystemClock.elapsedRealtime() - begin < RadioDiagnosticStore.DURATION_MS) {
                if (!keepGoing() || Thread.currentThread().isInterrupted) { state = "interrupted"; break }
                if (SubscriptionManager.getActiveDataSubscriptionId() != sub ||
                    sm.activeSubscriptionInfoList.orEmpty().none { it.subscriptionId == sub && it.simSlotIndex == info.simSlotIndex }) {
                    state = "sim_changed"; break
                }
                val now = SystemClock.elapsedRealtime()
                if (trial != null && now - begin >= 5000L) trial.start()
                val activeTransport = transport()
                transports.add(activeTransport)
                val rx = TrafficStats.getMobileRxBytes()
                val tx = TrafficStats.getMobileTxBytes()
                if (enhanced && now - lastCellSample >= 5000L) {
                    cellSamples.put(cachedCells(now)); lastCellSample = now
                }
                if (rx >= 0 && previousRx >= 0 && rx >= previousRx && now > previousAt) {
                    val rate = (rx - previousRx).toDouble() * 8 / (now - previousAt) / 1000
                    peakMbps = maxOf(peakMbps ?: 0.0, rate)
                    val sample = JSONObject().put("offset_ms", now - begin).put("interval_ms", now - previousAt)
                        .put("mobile_rx_mbps", rate).put("default_transport", activeTransport)
                    if (tx >= 0 && previousTx >= 0 && tx >= previousTx) {
                        val txRate = (tx - previousTx).toDouble() * 8 / (now - previousAt) / 1000
                        peakTxMbps = maxOf(peakTxMbps ?: 0.0, txRate)
                        sample.put("mobile_tx_mbps", txRate)
                    }
                    rateSamples.put(sample)
                }
                previousRx = rx; previousTx = tx; previousAt = now
                synchronized(lock) {
                    report.put("physical_channel_events", events)
                    report.put("latest", latest?.let(::encode) ?: JSONObject.NULL)
                    report.put("best_simultaneous_nr", best?.let(::encode) ?: JSONObject.NULL)
                    .put("n79_serving_callbacks", n79Callbacks)
                    .put("best_with_n79", bestN79?.let(::encode) ?: JSONObject.NULL)
                    .put("n79_serving_frequency_candidate_callbacks", n79FrequencyCallbacks)
                    .put("best_with_n79_frequency_candidate", bestN79Frequency?.let(::encode) ?: JSONObject.NULL)
                    report.put("observations", JSONArray(observations.toList()))
                }
                report.put("elapsed_seconds", (now - begin) / 1000)
                    .put("data_network_type", runCatching { tm.dataNetworkType }.getOrNull() ?: JSONObject.NULL)
                    .put("cached_nr_signal", signal())
                    .put("transports", JSONArray(transports.toList()))
                    .put("device_mobile_rx_peak_mbps", peakMbps ?: JSONObject.NULL)
                    .put("mobile_rx_scope", "device_wide_mobile_interfaces_not_vpn_or_sim_specific")
                    .put("mobile_rx_samples", rateSamples)
                    .put("device_mobile_tx_peak_mbps", peakTxMbps ?: JSONObject.NULL)
                if (enhanced) report.put("cached_cell_info_samples", cellSamples)
                    .put("cell_info_scope", "device_cached_observations_not_proof_of_serving_carriers")
                if (trial != null) report.put("active_trial", trial.snapshot())
                publish(report)
                Thread.sleep(1000)
            }
        } catch (_: InterruptedException) {
            state = "interrupted"; Thread.currentThread().interrupt()
        } catch (_: SecurityException) { state = "denied" }
        catch (_: Exception) { state = "failed" }
        finally {
            trial?.close()
            if (trial != null) report.put("active_trial", trial.snapshot())
                .put("policy_end", ActiveCellularTrial.policy(ctx))
            if (registered) runCatching { tm.unregisterTelephonyCallback(callback) }
            executor.shutdownNow()
            synchronized(lock) {
                report.put("physical_channel_events", events)
                    .put("latest", latest?.let(::encode) ?: JSONObject.NULL)
                    .put("best_simultaneous_nr", best?.let(::encode) ?: JSONObject.NULL)
                    .put("n79_serving_callbacks", n79Callbacks)
                    .put("best_with_n79", bestN79?.let(::encode) ?: JSONObject.NULL)
                    .put("n79_serving_frequency_candidate_callbacks", n79FrequencyCallbacks)
                    .put("best_with_n79_frequency_candidate", bestN79Frequency?.let(::encode) ?: JSONObject.NULL)
                    .put("observations", JSONArray(observations.toList()))
                if (state == "complete" && events == 0) state = "no_callback"
            }
            report.put("carrier_config_end", config())
                .put("elapsed_seconds", (SystemClock.elapsedRealtime() - begin) / 1000)
                .put("state", state)
            publish(report)
        }
    }
}
