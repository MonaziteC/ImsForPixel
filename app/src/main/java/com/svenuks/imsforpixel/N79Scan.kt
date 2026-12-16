package com.svenuks.imsforpixel

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build
import android.os.SystemClock
import android.telephony.AccessNetworkConstants
import android.telephony.CellInfo
import android.telephony.CellInfoNr
import android.telephony.NetworkScan
import android.telephony.NetworkScanRequest
import android.telephony.RadioAccessSpecifier
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import android.telephony.TelephonyScanManager
import androidx.annotation.RequiresApi
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Explicit one-shot scan; no network selection, band locks, or modem writes. */
internal object N79Scan {
    @RequiresApi(31)
    @SuppressLint("MissingPermission")
    fun capture(ctx: Context, req: JSONObject, keepGoing: () -> Boolean,
        publish: (JSONObject) -> Unit = { RadioDiagnosticStore.publish(ctx, req, it) }) {
        fun fail(reason: String) = publish(JSONObject().put("schema", 1).put("state", reason))
        if (Build.VERSION.SDK_INT < 33) { fail("unsupported"); return }
        if (req.optString("owner") == "standalone" ||
            ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED ||
            !ctx.getSystemService(LocationManager::class.java).isLocationEnabled) {
            fail("denied"); return
        }
        val sub = SubscriptionManager.getActiveDataSubscriptionId()
        val sm = ctx.getSystemService(SubscriptionManager::class.java)
        val info = sm.activeSubscriptionInfoList.orEmpty().firstOrNull { it.subscriptionId == sub }
        if (info == null) { fail("no_data_sim"); return }
        if (!keepGoing()) { fail("interrupted"); return }
        val tm = ctx.getSystemService(TelephonyManager::class.java).createForSubscriptionId(sub)
        val label = req.getString("label")
        val requested = NrScanEvidence.requestedBands(label)
        val report = JSONObject().put("schema", 1).put("state", "capturing")
            .put("app_version", BuildConfig.VERSION_NAME).put("model", Build.MODEL)
            .put("baseband", Build.getRadioVersion() ?: JSONObject.NULL)
            .put("scan_mode", label).put("requested_bands", requested?.let { JSONArray(it.toList()) } ?: JSONObject.NULL)
            .put("data_slot", info.simSlotIndex + 1)
            .put("registered_plmn", tm.networkOperator.takeIf { it.matches(Regex("[0-9]{5,6}")) } ?: JSONObject.NULL)
        val executor = Executors.newSingleThreadExecutor()
        val finished = CountDownLatch(1)
        val lock = Any()
        var terminal = "capturing"
        var error: Int? = null
        var callbacks = 0
        var nrRecords = 0
        var totalRecords = 0
        var emptyCallbacks = 0
        var noBandRecords = 0
        var n79ArfcnCandidates = 0
        var n79Conflicts = 0
        var n41ArfcnCandidates = 0
        var n41ReportedRecords = 0
        val observedBands = sortedSetOf<Int>()
        val observedArfcns = sortedSetOf<Int>()
        val n79FrequencyEvidence = linkedMapOf<String, JSONObject>()
        // Only coarse radio summary, never store location, PCI, NCI or raw CellInfo.
        val n79Plmns = linkedSetOf<String>()
        var n79Seen = false
        var n79UnknownPlmn = false
        var maxRsrp: Int? = null
        val begin = SystemClock.elapsedRealtime()
        fun update() = synchronized(lock) {
            report.put("state", terminal).put("scan_error", error ?: JSONObject.NULL)
                .put("result_callbacks", callbacks).put("nr_result_records", nrRecords)
                .put("total_result_records", totalRecords).put("empty_callbacks", emptyCallbacks)
                .put("nr_missing_band_records", noBandRecords)
                .put("reported_nr_bands", JSONArray(observedBands.toList()))
                .put("observed_nr_arfcn", JSONArray(observedArfcns.toList()))
                .put("n79_arfcn_candidate_records", n79ArfcnCandidates)
                .put("n79_conflicting_records", n79Conflicts)
                .put("n79_frequency_evidence", JSONArray(n79FrequencyEvidence.values.toList()))
                .put("n41_reported_records", n41ReportedRecords)
                .put("n41_frequency_candidate_records", n41ArfcnCandidates)
                .put("n79_observed", n79Seen).put("n79_plmns", JSONArray(n79Plmns.toList()))
                .put("n79_unknown_plmn", n79UnknownPlmn)
                .put("n79_best_rsrp_dbm", maxRsrp ?: JSONObject.NULL)
                .put("elapsed_seconds", (SystemClock.elapsedRealtime() - begin) / 1000)
            publish(report)
        }
        fun end(state: String, code: Int? = null) = synchronized(lock) {
            if (terminal == "capturing") { terminal = state; error = code }
            finished.countDown()
        }
        val callback = object : TelephonyScanManager.NetworkScanCallback() {
            override fun onResults(results: MutableList<CellInfo>) {
                synchronized(lock) {
                    if (terminal != "capturing") return
                    callbacks++
                    totalRecords += results.size
                    if (results.isEmpty()) emptyCallbacks++
                    for (cell in results.filterIsInstance<CellInfoNr>()) {
                        nrRecords++
                        val identity = cell.cellIdentity as? android.telephony.CellIdentityNr ?: continue
                        val bands = NrScanEvidence.validBands(identity.bands)
                        val arfcn = identity.nrarfcn
                        observedBands.addAll(bands.filter { it > 0 })
                        if (arfcn in 0..3279165 && observedArfcns.size < 128) observedArfcns.add(arfcn)
                        if (bands.isEmpty()) noBandRecords++
                        if (41 in bands) n41ReportedRecords++
                        else if (bands.isEmpty() && NrScanEvidence.n41FrequencyCandidate(arfcn)) n41ArfcnCandidates++
                        val evidence = NrScanEvidence.n79(bands, arfcn)
                        when (evidence) {
                            "reported_band" -> n79Seen = true
                            "arfcn_candidate" -> n79ArfcnCandidates++
                            "conflicting_band_and_arfcn" -> n79Conflicts++
                            else -> Unit
                        }
                        if (evidence == "not_observed") continue
                        val plmn = identity.mccString.orEmpty() + identity.mncString.orEmpty()
                        val rsrp = (cell.cellSignalStrength as? android.telephony.CellSignalStrengthNr)?.ssRsrp
                        val validPlmn = plmn.takeIf { it.matches(Regex("[0-9]{5,6}")) }
                        val key = "$arfcn:$evidence:${validPlmn.orEmpty()}"
                        if (n79FrequencyEvidence.containsKey(key) || n79FrequencyEvidence.size < 64) {
                            val prior = n79FrequencyEvidence[key]?.optInt("ss_rsrp_dbm", Int.MIN_VALUE) ?: Int.MIN_VALUE
                            val validRsrp = rsrp?.takeIf { it in -156..-31 }
                            n79FrequencyEvidence[key] = JSONObject().put("evidence", evidence)
                                .put("nr_arfcn", arfcn.takeIf { it in 0..3279165 } ?: JSONObject.NULL)
                                .put("frequency_mhz", if (arfcn in 693334..733333) 3000.0 + (arfcn - 600000) * 0.015 else JSONObject.NULL)
                                .put("reported_bands", JSONArray(bands.toList()))
                                .put("plmn", validPlmn ?: JSONObject.NULL)
                                .put("ss_rsrp_dbm", maxOf(prior, validRsrp ?: Int.MIN_VALUE).takeUnless { it == Int.MIN_VALUE } ?: JSONObject.NULL)
                        }
                        if (evidence != "reported_band") continue
                        if (plmn.matches(Regex("[0-9]{5,6}"))) n79Plmns.add(plmn)
                        else n79UnknownPlmn = true
                        if (rsrp != null && rsrp in -156..-31) maxRsrp = maxOf(maxRsrp ?: rsrp, rsrp)
                    }
                }
            }
            override fun onError(error: Int) { end("scan_error", error) }
            override fun onComplete() { end("complete") }
        }
        var scan: NetworkScan? = null
        try {
            report.put("selection_policy_before", selectionPolicy(tm))
            update()
            val spec = RadioAccessSpecifier(AccessNetworkConstants.AccessNetworkType.NGRAN, requested, null)
            val request = NetworkScanRequest(NetworkScanRequest.SCAN_TYPE_ONE_SHOT, arrayOf(spec),
                5, 60, true, 1, arrayListOf<String>())
            scan = tm.requestNetworkScan(TelephonyManager.INCLUDE_LOCATION_DATA_FINE, request, executor, callback)
            if (scan == null) end("scan_error")
            while (!finished.await(1, TimeUnit.SECONDS)) {
                if (!keepGoing()) { end("interrupted"); break }
                if (SubscriptionManager.getActiveDataSubscriptionId() != sub) { end("sim_changed"); break }
                if (SystemClock.elapsedRealtime() - begin >= 65_000) { end("timeout"); break }
                update()
            }
        } catch (_: SecurityException) { end("denied") }
        catch (_: UnsupportedOperationException) { end("unsupported") }
        catch (_: InterruptedException) { end("interrupted"); Thread.currentThread().interrupt() }
        catch (_: Exception) { end("failed") }
        finally {
            if (synchronized(lock) { terminal != "complete" }) runCatching { scan?.stopScan() }
            executor.shutdownNow()
            update()
        }
    }

    /** System API may be absent or denied. Never change the selection policy. */
    private fun selectionPolicy(tm: TelephonyManager): JSONObject = try {
        val raw = TelephonyManager::class.java.getMethod("getSystemSelectionChannels").invoke(tm)
        val entries = raw as? List<*> ?: error("No policy result")
        val nr = entries.filterIsInstance<RadioAccessSpecifier>().filter {
            it.radioAccessNetwork == AccessNetworkConstants.AccessNetworkType.NGRAN
        }
        JSONObject().put("state", if (entries.isEmpty()) "empty_or_unreported" else "reported")
            .put("total_specifiers", entries.size)
            .put("nr_specifiers", JSONArray(nr.map { spec ->
                JSONObject().put("bands", JSONArray(spec.bands?.toList().orEmpty()))
                    .put("channels", JSONArray(spec.channels?.toList().orEmpty()))
            }))
    } catch (_: Exception) {
        JSONObject().put("state", "unavailable_or_denied")
    }
}
