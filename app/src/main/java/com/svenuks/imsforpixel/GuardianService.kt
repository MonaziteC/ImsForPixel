package com.svenuks.imsforpixel

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import java.util.concurrent.Semaphore

internal object GuardianRuntime {
    @Volatile var id: String? = null
    val wake = Semaphore(0)
    fun signal() { if (wake.availablePermits() == 0) wake.release() }
}

class GuardianStopReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra("guardian_id") ?: return
        if (GuardianStore.validId(id)) {
            val action = intent.getStringExtra("action") ?: "stop"
            if (action !in listOf("stop", "edit", "restore")) return
            GuardianStore.stop(context, id, action)
            GuardianRuntime.signal()
        }
    }
}

internal fun guardianPhaseLabel(phase: String): Int = when (phase) {
    "starting" -> R.string.guard_starting
    "waiting_debug_off", "settling" -> R.string.guard_wait_off
    "matching", "verified" -> R.string.guard_matching
    "write_sent", "waiting_readback" -> R.string.guard_repairing
    "call_active" -> R.string.guard_call
    "target_missing" -> R.string.guard_sim_missing
    "permission_unavailable", "write_denied", "needs_authorization" -> R.string.guard_reauthorize
    "cooldown", "rate_limited", "readback_timeout", "write_failed" -> R.string.guard_retry
    "stopped" -> R.string.guard_stopped
    "restoring" -> R.string.ui_restoring
    "restored" -> R.string.ui_restored
    "restore_sent" -> R.string.ui_restore_sent
    "restore_failed" -> R.string.ui_restore_failed
    "failed" -> R.string.guard_failed
    else -> R.string.guard_unreadable
}
