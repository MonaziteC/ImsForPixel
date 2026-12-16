package com.svenuks.imsforpixel

import android.content.Context
import android.os.SystemClock
import android.util.AtomicFile
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** Nine bounded, opt-in reports. No raw radio dumps or subscriber identifiers. */
internal object RadioDiagnosticStore {
    const val DURATION_MS = 60_000L
    private const val START_TIMEOUT_MS = 30_000L
    private fun root(ctx: Context) = GuardianStore.root(ctx)
    private fun read(file: File): JSONObject? = runCatching {
        JSONObject(AtomicFile(file).readFully().toString(Charsets.UTF_8))
    }.getOrNull()
    private fun write(file: File, value: JSONObject) {
        val atomic = AtomicFile(file)
        val out = atomic.startWrite()
        try { out.write(value.toString().toByteArray(Charsets.UTF_8)); atomic.finishWrite(out) }
        catch (e: Exception) { atomic.failWrite(out); throw e }
    }
    private fun reportFile(ctx: Context, label: String): File {
        require(label in listOf("A", "B", "N79", "N41", "NR_ALL", "N79_AUTO", "N79_ACTIVE", "N79_POLICY", "N79_RESTORE"))
        return File(root(ctx), "radio-$label.json")
    }
    fun report(ctx: Context, label: String) = read(reportFile(ctx, label))
    fun request(ctx: Context) = read(File(root(ctx), "radio-request.json"))
    fun pending(ctx: Context): JSONObject? {
        val req = request(ctx) ?: return null
        if (req.optInt("boot", -2) != GuardianStore.boot(ctx)) return null
        val label = req.optString("label")
        if (label !in listOf("A", "B", "N79", "N41", "NR_ALL", "N79_AUTO", "N79_ACTIVE", "N79_POLICY", "N79_RESTORE")) return null
        val id = req.optString("id")
        val result = report(ctx, label)
        val age = SystemClock.elapsedRealtime() - req.optLong("created", -1)
        val duration = when (label) { "N79_AUTO" -> 135_000L; "N79_POLICY", "N79_RESTORE" -> 150_000L; else -> DURATION_MS }
        if (age !in 0..(START_TIMEOUT_MS + duration + 15_000L)) return null
        if (result != null && result.optString("id") == id) {
            if (result.optString("state") == "queued" && age > START_TIMEOUT_MS) return null
            if (result.optString("state") !in listOf("queued", "capturing")) return null
        } else if (age > START_TIMEOUT_MS) return null
        return req
    }
    @Synchronized
    fun newRequest(ctx: Context, label: String, owner: String): JSONObject {
        check(pending(ctx) == null) { "Capture already running" }
        require(label in listOf("A", "B", "N79", "N41", "NR_ALL", "N79_AUTO", "N79_ACTIVE", "N79_POLICY", "N79_RESTORE"))
        require(owner == "standalone" || GuardianStore.validId(owner))
        val req = JSONObject().put("id", UUID.randomUUID().toString())
            .put("label", label).put("owner", owner)
            .put("created", SystemClock.elapsedRealtime()).put("boot", GuardianStore.boot(ctx))
        write(File(root(ctx), "radio-request.json"), req)
        publish(ctx, req, JSONObject().put("schema", 1).put("state", "queued"))
        return req
    }
    fun publish(ctx: Context, req: JSONObject, report: JSONObject) {
        // Late callbacks from an obsolete session cannot overwrite a newer report.
        if (request(ctx)?.optString("id") != req.optString("id")) return
        write(reportFile(ctx, req.getString("label")), report.put("id", req.getString("id"))
            .put("label", req.getString("label")))
    }
    fun fail(ctx: Context, req: JSONObject, reason: String) =
        publish(ctx, req, JSONObject().put("state", reason).put("schema", 1))
}
