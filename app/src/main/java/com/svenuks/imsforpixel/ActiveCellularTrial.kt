package com.svenuks.imsforpixel

import android.annotation.SuppressLint
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/** Explicit, finite data demand on the user's existing default cellular network.
 * No process binding, VPN bypass, frequency locks or protected settings writes. */
internal class ActiveCellularTrial(private val ctx: Context, private val monitorStart: Long) : AutoCloseable {
    companion object {
        const val DOWNLOAD_LIMIT = 200_000_000L
        const val UPLOAD_LIMIT = 16_000_000L
        private const val DOWNLOAD_CHUNK = 50_000_000
        private const val UPLOAD_CHUNK = 4_000_000
        private const val BASE = "https://speed.cloudflare.com"
        fun policy(ctx: Context): JSONObject {
            val adaptive = runCatching {
                Settings.Secure.getInt(ctx.contentResolver, "adaptive_connectivity_enabled", -1)
            }.getOrDefault(-1)
            return JSONObject()
                .put("adaptive_connectivity", when (adaptive) { 0 -> "off"; 1 -> "on"; else -> "unknown" })
                .put("battery_saver", ctx.getSystemService(PowerManager::class.java).isPowerSaveMode)
        }
    }
    private val cm = ctx.getSystemService(ConnectivityManager::class.java)
    private val stopped = AtomicBoolean(false)
    private val downloaded = AtomicLong(0)
    private val uploaded = AtomicLong(0)
    private val connection = AtomicReference<HttpURLConnection?>(null)
    private val available = CountDownLatch(1)
    @Volatile private var network: Network? = null
    @Volatile private var state = "baseline"
    @Volatile private var phaseStart = 0L
    @Volatile private var dlStart = -1L
    @Volatile private var dlEnd = -1L
    @Volatile private var ulStart = -1L
    @Volatile private var ulEnd = -1L
    @Volatile private var requested = false
    @Volatile private var registered = false
    private var worker: Thread? = null
    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(n: Network) {
            if (!stopped.get() && n == cm.activeNetwork) { network = n; available.countDown() }
        }
        override fun onUnavailable() { available.countDown() }
        override fun onLost(n: Network) {
            if (n == network) { stopped.set(true); available.countDown(); connection.get()?.disconnect() }
        }
    }

    private fun offset() = SystemClock.elapsedRealtime() - monitorStart
    private fun defaultCellular(): Boolean {
        val n = cm.activeNetwork ?: return false
        val c = cm.getNetworkCapabilities(n) ?: return false
        return c.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) &&
            !c.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
            c.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }
    private fun allowed(deadline: Long): Boolean = !stopped.get() &&
        SystemClock.elapsedRealtime() < deadline && defaultCellular() && network == cm.activeNetwork

    @SuppressLint("MissingPermission")
    @Synchronized fun start() {
        if (worker != null || stopped.get()) return
        worker = Thread({
            try {
                if (!defaultCellular()) { state = "requires_default_cellular_no_vpn"; return@Thread }
                state = "requesting_cellular"
                val req = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN).build()
                cm.requestNetwork(req, callback, 8_000)
                requested = true; registered = true
                if (!available.await(8, TimeUnit.SECONDS) || network == null || !defaultCellular() || network != cm.activeNetwork) {
                    state = "network_request_unavailable"; return@Thread
                }
                phaseStart = offset()
                val buffer = ByteArray(32 * 1024)
                state = "download"
                dlStart = offset()
                val dlDeadline = SystemClock.elapsedRealtime() + 20_000L
                while (downloaded.get() < DOWNLOAD_LIMIT && allowed(dlDeadline)) {
                    val amount = minOf(DOWNLOAD_CHUNK.toLong(), DOWNLOAD_LIMIT - downloaded.get()).toInt()
                    val c = open("/__down?bytes=$amount")
                    try {
                        if (c.responseCode != 200) { state = "download_http_" + c.responseCode; return@Thread }
                        var remaining = amount
                        c.inputStream.use { stream ->
                            while (remaining > 0 && allowed(dlDeadline)) {
                                val n = stream.read(buffer, 0, minOf(buffer.size, remaining))
                                if (n < 0) break
                                if (n > 0) { downloaded.addAndGet(n.toLong()); remaining -= n }
                            }
                        }
                        if (remaining == amount) break
                    } finally { connection.compareAndSet(c, null); c.disconnect() }
                }
                dlEnd = offset()
                if (stopped.get() || !defaultCellular() || network != cm.activeNetwork) {
                    state = "network_changed_or_stopped"; return@Thread
                }
                state = "upload"; ulStart = offset()
                val ulDeadline = SystemClock.elapsedRealtime() + 12_000L
                // Generated, non-personal payload; no data from device files is sent.
                java.util.Random().nextBytes(buffer)
                while (uploaded.get() < UPLOAD_LIMIT && allowed(ulDeadline)) {
                    val amount = minOf(UPLOAD_CHUNK.toLong(), UPLOAD_LIMIT - uploaded.get()).toInt()
                    val c = open("/__up")
                    try {
                        c.requestMethod = "POST"; c.doOutput = true
                        c.setRequestProperty("Content-Type", "application/octet-stream")
                        c.setFixedLengthStreamingMode(amount)
                        var remaining = amount
                        c.outputStream.use { stream ->
                            while (remaining > 0 && allowed(ulDeadline)) {
                                val n = minOf(buffer.size, remaining)
                                stream.write(buffer, 0, n)
                                uploaded.addAndGet(n.toLong()); remaining -= n
                            }
                        }
                        if (remaining != 0) break
                        if (c.responseCode !in 200..299) { state = "upload_http_" + c.responseCode; return@Thread }
                    } finally { connection.compareAndSet(c, null); c.disconnect() }
                }
                ulEnd = offset()
                state = if (stopped.get()) "stopped" else if (!defaultCellular() || network != cm.activeNetwork) "network_changed"
                    else if (downloaded.get() > 0 && uploaded.get() > 0) "complete" else "incomplete"
            } catch (_: SecurityException) { state = "denied" }
            catch (_: InterruptedException) { state = "stopped"; Thread.currentThread().interrupt() }
            catch (_: Exception) { state = if (stopped.get()) "stopped" else "transfer_failed" }
            finally {
                if (dlStart >= 0 && dlEnd < 0) dlEnd = offset()
                if (ulStart >= 0 && ulEnd < 0) ulEnd = offset()
                connection.getAndSet(null)?.disconnect()
                release()
            }
        }, "active-cellular-trial").apply { isDaemon = true; start() }
    }

    private fun open(path: String): HttpURLConnection {
        // Use the ordinary default network, never bind around a VPN.
        check(!stopped.get() && defaultCellular() && network == cm.activeNetwork)
        val c = URL(BASE + path).openConnection() as HttpURLConnection
        c.connectTimeout = 4000; c.readTimeout = 4000
        c.instanceFollowRedirects = false; c.useCaches = false
        c.setRequestProperty("Accept-Encoding", "identity")
        connection.set(c)
        check(!stopped.get())
        return c
    }

    @Synchronized private fun release() {
        if (registered) { registered = false; runCatching { cm.unregisterNetworkCallback(callback) } }
    }
    fun snapshot(): JSONObject = JSONObject().put("state", state)
        .put("network_requested", requested).put("request_ready_offset_ms", phaseStart.takeIf { it > 0 } ?: JSONObject.NULL)
        .put("download_bytes", downloaded.get()).put("upload_bytes_written", uploaded.get())
        .put("download_limit_bytes", DOWNLOAD_LIMIT).put("upload_limit_bytes", UPLOAD_LIMIT)
        .put("download_start_ms", dlStart.takeIf { it >= 0 } ?: JSONObject.NULL)
        .put("download_end_ms", dlEnd.takeIf { it >= 0 } ?: JSONObject.NULL)
        .put("upload_start_ms", ulStart.takeIf { it >= 0 } ?: JSONObject.NULL)
        .put("upload_end_ms", ulEnd.takeIf { it >= 0 } ?: JSONObject.NULL)
        .put("endpoint", BASE).put("scope", "application_payload_not_radio_throughput")
    override fun close() {
        stopped.set(true); available.countDown()
        connection.getAndSet(null)?.disconnect()
        worker?.interrupt()
        release()
        runCatching { worker?.join(1500) }
        if (state in listOf("baseline", "requesting_cellular", "download", "upload")) state = "stopped"
    }
}
