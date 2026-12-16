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
    fun capture(ctx: Context, req: JSONObject, keepGoing: () -> Boolean) {
        if (Build.VERSION.SDK_INT < 33) { RadioDiagnosticStore.fail(ctx, req, "unsupported"); return }
        if (req.optString("owner") == "standalone" ||
            ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED ||
            !ctx.getSystemService(LocationManager::class.java).isLocationEnabled) {
            RadioDiagnosticStore.fail(ctx, req, "denied"); return
        }
        val sub = SubscriptionManager.getActiveDataSubscriptionId()
        val sm = ctx.getSystemService(SubscriptionManager::class.java)
        val info = sm.activeSubscriptionInfoList.orEmpty().firstOrNull { it.subscriptionId == sub }
        if (info == null) { RadioDiagnosticStore.fail(ctx, req, "no_data_sim"); return }
        if (!keepGoing()) { RadioDiagnosticStore.fail(ctx, req, "interrupted"); return }
        val tm = ctx.getSystemService(TelephonyManager::class.java).createForSubscriptionId(sub)
        val report = JSONObject().put("schema", 1).put("state", "capturing")
            .put("app_version", BuildConfig.VERSION_NAME).put("model", Build.MODEL)
            .put("baseband", Build.getRadioVersion() ?: JSONObject.NULL)
            .put("requested_band", 79).put("data_slot", info.simSlotIndex + 1)
            .put("registered_plmn", tm.networkOperator.takeIf { it.matches(Regex("[0-9]{5,6}")) } ?: JSONObject.NULL)
        val executor = Executors.newSingleThreadExecutor()
        val finished = CountDownLatch(1)
        val lock = Any()
        var terminal = "capturing"
        var error: Int? = null
        var callbacks = 0
        var nrRecords = 0
        // Only coarse radio summary, never store location, PCI, NCI or raw CellInfo.
        val n79Plmns = linkedSetOf<String>()
        var n79Seen = false
        var n79UnknownPlmn = false
        var maxRsrp: Int? = null
        val begin = SystemClock.elapsedRealtime()
        fun update() = synchronized(lock) {
            report.put("state", terminal).put("scan_error", error ?: JSONObject.NULL)
                .put("result_callbacks", callbacks).put("nr_result_records", nrRecords)
                .put("n79_observed", n79Seen).put("n79_plmns", JSONArray(n79Plmns.toList()))
                .put("n79_unknown_plmn", n79UnknownPlmn)
                .put("n79_best_rsrp_dbm", maxRsrp ?: JSONObject.NULL)
                .put("elapsed_seconds", (SystemClock.elapsedRealtime() - begin) / 1000)
            RadioDiagnosticStore.publish(ctx, req, report)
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
                    for (cell in results.filterIsInstance<CellInfoNr>()) {
                        nrRecords++
                        val identity = cell.cellIdentity as? android.telephony.CellIdentityNr ?: continue
                        if (!identity.bands.contains(79)) continue
                        n79Seen = true
                        val plmn = identity.mccString.orEmpty() + identity.mncString.orEmpty()
                        if (plmn.matches(Regex("[0-9]{5,6}"))) n79Plmns.add(plmn)
                        else n79UnknownPlmn = true
                        val rsrp = (cell.cellSignalStrength as? android.telephony.CellSignalStrengthNr)?.ssRsrp
                        if (rsrp != null && rsrp in -156..-31) maxRsrp = maxOf(maxRsrp ?: rsrp, rsrp)
                    }
                }
            }
            override fun onError(error: Int) { end("scan_error", error) }
            override fun onComplete() { end("complete") }
        }
        var scan: NetworkScan? = null
        try {
            update()
            val spec = RadioAccessSpecifier(AccessNetworkConstants.AccessNetworkType.NGRAN, intArrayOf(79), null)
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
}
