package com.svenuks.imsforpixel

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.telephony.AccessNetworkConstants
import android.telephony.RadioAccessSpecifier
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.lang.reflect.InvocationTargetException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import java.util.function.Consumer

/** Additive, explicitly authorized system selection experiment. No hidden-API exemptions,
 * raw modem commands, CA capability changes, or narrowing of the existing scan policy. */
internal object N79PolicyTrial {
    private const val NR = AccessNetworkConstants.AccessNetworkType.NGRAN
    internal data class Spec(val rat: Int, val bands: List<Int>, val channels: List<Int>) {
        fun encode() = JSONObject().put("rat",rat).put("bands",JSONArray(bands)).put("channels",JSONArray(channels))
        fun radio() = RadioAccessSpecifier(rat,bands.toIntArray(),channels.toIntArray())
    }
    internal data class Plan(val state: String, val trial: List<Spec>? = null)
    internal fun plan(before: List<Spec>): Plan {
        if (before.isEmpty()) return Plan("empty_policy_no_write")
        val nr = before.filter { it.rat == NR }
        if (nr.size != 1) return Plan("nr_policy_ambiguous_no_write")
        val current = nr.single()
        if (current.bands.isEmpty()) return Plan("nr_unrestricted_no_write")
        if (current.bands.any { it <= 0 || it >= Int.MAX_VALUE }) return Plan("invalid_band_no_write")
        if (79 in current.bands) return Plan("n79_already_allowed_no_write")
        if (current.channels.isNotEmpty()) return Plan("channel_restricted_no_write")
        if (41 !in current.bands) return Plan("n41_missing_no_write")
        return Plan("add_n79", before.map { if (it === current) it.copy(bands = it.bands + 79) else it })
    }
    private fun encode(specs: List<Spec>) = JSONArray(specs.map { it.encode() })
    private fun ints(a: JSONArray): List<Int> = (0 until a.length()).map { a.getInt(it) }
    private fun decode(a: JSONArray): List<Spec> = (0 until a.length()).map {
        val s = a.getJSONObject(it)
        Spec(s.getInt("rat"),ints(s.getJSONArray("bands")),ints(s.getJSONArray("channels")))
    }
    private fun same(a: List<Spec>,b: List<Spec>) =
        a.map { it.copy(bands=it.bands.sorted(),channels=it.channels.sorted()) }.groupingBy { it }.eachCount() ==
        b.map { it.copy(bands=it.bands.sorted(),channels=it.channels.sorted()) }.groupingBy { it }.eachCount()
    private fun journal(ctx: Context) = AtomicFile(File(GuardianStore.root(ctx),"n79-policy-recovery.json"))
    private fun readJournal(ctx: Context): JSONObject? {
        val file = journal(ctx)
        if (!file.baseFile.exists() && !File(file.baseFile.path + ".bak").exists()) return null
        return JSONObject(file.readFully().toString(Charsets.UTF_8))
    }
    private fun saveJournal(ctx: Context,value: JSONObject) {
        val f = journal(ctx); val out = f.startWrite()
        try { out.write(value.toString().toByteArray(Charsets.UTF_8)); f.finishWrite(out) }
        catch (e: Exception) { f.failWrite(out); throw e }
    }
    private fun reason(e: Throwable): String {
        val cause = if (e is InvocationTargetException) e.targetException else e
        return when(cause) {
            is SecurityException -> "permission_denied"
            is NoSuchMethodException, is IllegalAccessException -> "system_api_unavailable"
            is UnsupportedOperationException -> "unsupported"
            is IllegalStateException -> "radio_unavailable"
            else -> "failed"
        }
    }
    private class Api(private val tm: TelephonyManager) {
        private val getter = TelephonyManager::class.java.getMethod("getSystemSelectionChannels")
        private val setter = TelephonyManager::class.java.getMethod("setSystemSelectionChannels",
            List::class.java,Executor::class.java,Consumer::class.java)
        fun read(): List<Spec> {
            val items = getter.invoke(tm) as? List<*> ?: error("policy not returned")
            return items.map { item ->
                val s = item as? RadioAccessSpecifier ?: error("unrecognized specifier")
                Spec(s.radioAccessNetwork,s.bands?.toList().orEmpty(),s.channels?.toList().orEmpty())
            }
        }
        fun write(specs: List<Spec>): String {
            val latch = CountDownLatch(1); val result = AtomicReference<Boolean?>(null)
            setter.invoke(tm,specs.map { it.radio() },Executor { it.run() },
                Consumer<Boolean> { accepted -> result.set(accepted); latch.countDown() })
            return if (!latch.await(5,TimeUnit.SECONDS)) "callback_timeout"
                else if (result.get() == true) "accepted" else "rejected"
        }
    }
    @SuppressLint("MissingPermission")
    private fun idle(ctx: Context): Boolean = runCatching {
        val sm=ctx.getSystemService(SubscriptionManager::class.java)
        val tm=ctx.getSystemService(TelephonyManager::class.java)
        val subs=sm.activeSubscriptionInfoList.orEmpty()
        subs.size == 1 && subs.all { tm.createForSubscriptionId(it.subscriptionId).callState == TelephonyManager.CALL_STATE_IDLE }
    }.getOrDefault(false)
    @SuppressLint("MissingPermission")
    private fun present(ctx: Context,sub: Int,slot: Int): Boolean = runCatching {
        ctx.getSystemService(SubscriptionManager::class.java).activeSubscriptionInfoList.orEmpty()
            .any { it.subscriptionId == sub && it.simSlotIndex == slot }
    }.getOrDefault(false)
    private fun permission(ctx: Context) =
        ctx.checkSelfPermission(Manifest.permission.MODIFY_PHONE_STATE) == PackageManager.PERMISSION_GRANTED &&
        ctx.checkSelfPermission("android.permission.READ_PRIVILEGED_PHONE_STATE") == PackageManager.PERMISSION_GRANTED
    private fun restore(ctx: Context,record: JSONObject,report: JSONObject): String {
        val sub=record.getInt("sub"); val slot=record.getInt("slot")
        if (!permission(ctx)) return "restore_permission_denied"
        if (!present(ctx,sub,slot) || !idle(ctx)) return "restore_requires_same_idle_sim"
        val tm=ctx.getSystemService(TelephonyManager::class.java).createForSubscriptionId(sub)
        if (tm.simOperator != record.getString("operator")) return "restore_sim_mismatch"
        val api=Api(tm)
        val original=decode(record.getJSONArray("original"))
        val trial=decode(record.getJSONArray("trial"))
        val current=api.read()
        if (same(current,original)) { journal(ctx).delete(); return "original_verified" }
        if (!same(current,trial)) return "restore_conflict_no_write"
        report.put("restore_callback",api.write(original))
        val after=api.read()
        report.put("restored_policy",encode(after))
        return if (same(after,original)) { journal(ctx).delete(); "original_verified" } else "restore_unverified"
    }
    @SuppressLint("MissingPermission")
    fun run(ctx: Context,req: JSONObject,keepGoing: () -> Boolean,monitor: ((JSONObject)->Unit)->Unit) {
        if (android.os.Build.VERSION.SDK_INT < 31) {
            RadioDiagnosticStore.fail(ctx,req,"unsupported"); return
        }
        val report=JSONObject().put("schema",1).put("app_version",BuildConfig.VERSION_NAME)
            .put("state","capturing").put("phase","preflight").put("policy_scope","background_scan_not_ca_capability")
        fun save() = RadioDiagnosticStore.publish(ctx,req,report)
        fun done(state: String) { report.put("state",state).put("phase","finished");save() }
        save()
        var record: JSONObject? = null
        var applied = false
        var terminal = "failed"
        try {
            val pending = readJournal(ctx)
            if (req.optString("label") == "N79_RESTORE") {
                if (pending == null) { done("no_recovery_pending");return }
                val outcome = restore(ctx,pending,report)
                report.put("restore_state",outcome)
                done(if (outcome == "original_verified") "complete" else "restore_required");return
            }
            if (pending != null) { done("restore_required");return }
            if (!permission(ctx)) { done("permission_denied");return }
            if (!keepGoing() || !idle(ctx)) { done("requires_one_idle_sim");return }
            val sub=SubscriptionManager.getActiveDataSubscriptionId()
            val info=ctx.getSystemService(SubscriptionManager::class.java).activeSubscriptionInfoList.orEmpty()
                .singleOrNull { it.subscriptionId == sub } ?: run { done("no_data_sim");return }
            val tm=ctx.getSystemService(TelephonyManager::class.java).createForSubscriptionId(sub)
            val api=Api(tm)
            val original=api.read()
            report.put("original_policy",encode(original))
            val plan=plan(original); report.put("plan",plan.state)
            val candidate=plan.trial ?: run { done(plan.state);return }
            if (!keepGoing() || !idle(ctx) || !same(original,api.read()) ||
                SubscriptionManager.getActiveDataSubscriptionId()!=sub) { done("preflight_changed");return }
            report.put("requested_policy",encode(candidate))
            // Write recovery data before invoking any radio setting. Export never includes sub ID.
            record=JSONObject().put("sub",sub).put("slot",info.simSlotIndex).put("operator",tm.simOperator)
                .put("original",encode(original)).put("trial",encode(candidate))
            saveJournal(ctx,record)
            applied=true
            report.put("phase","applying");save()
            report.put("apply_callback",api.write(candidate))
            val readback=api.read(); report.put("policy_readback",encode(readback))
            if (report.optString("apply_callback") != "accepted" || !same(readback,candidate)) {
                terminal="apply_unverified"
            } else if (!keepGoing()) {
                terminal="interrupted"
            } else {
                report.put("phase","monitor");save()
                monitor { captured -> report.put("monitor",captured);save() }
                terminal=if (report.optJSONObject("monitor")?.optString("state") == "complete") "complete" else "monitor_incomplete"
            }
        } catch (e: Exception) { terminal=reason(e);report.put("error",terminal) }
        finally {
            if (applied && record != null) {
                val wasInterrupted=Thread.interrupted()
                report.put("phase","restoring"); runCatching { save() }
                // Do not discard the recovery journal on an unacknowledged asynchronous write.
                // A delayed completion could otherwise arrive after observing the original policy.
                val outcome=if (report.optString("apply_callback") !in listOf("accepted","rejected"))
                    "apply_completion_unknown_manual_recovery"
                else try { restore(ctx,record,report) } catch (e: Exception) { reason(e) }
                report.put("restore_state",outcome)
                if (wasInterrupted) Thread.currentThread().interrupt()
                done(if (outcome == "original_verified") terminal else "restore_required")
            } else if (report.optString("state") == "capturing") done(terminal)
        }
    }
}
