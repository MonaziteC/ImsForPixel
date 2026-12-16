package com.svenuks.imsforpixel.ui

import android.content.Intent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.svenuks.imsforpixel.RadioDiagnosticStore
import com.svenuks.imsforpixel.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.Locale

@Composable
internal fun RadioDiagnosticPage(modifier: Modifier, busy: Boolean, guardianActive: Boolean, onCapture: (String) -> Unit) {
    val ctx = LocalContext.current
    var reports by remember { mutableStateOf<List<JSONObject?>>(listOf(null, null)) }
    var pending by remember { mutableStateOf<JSONObject?>(null) }
    LaunchedEffect(Unit) {
        while (true) {
            val data = withContext(Dispatchers.IO) {
                listOf(RadioDiagnosticStore.report(ctx, "A"), RadioDiagnosticStore.report(ctx, "B")) to RadioDiagnosticStore.pending(ctx)
            }
            reports = data.first; pending = data.second
            delay(1000)
        }
    }
    val unknown = stringResource(R.string.ui_unknown)
    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item {
            Text(stringResource(R.string.radio_title), style = MaterialTheme.typography.headlineSmall)
            Text(stringResource(R.string.radio_explain), style = MaterialTheme.typography.bodyMedium)
            Text(stringResource(if (guardianActive) R.string.radio_guard else R.string.radio_standalone))
        }
        items(2) { index ->
            val label = if (index == 0) "A" else "B"
            val report = reports[index]
            val running = pending?.optString("label") == label
            OutlinedCard {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(if (index == 0) R.string.radio_a else R.string.radio_b),
                        style = MaterialTheme.typography.titleMedium)
                    if (running) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    if (report != null) {
                        val state = report.optString("state")
                        val status = when {
                            state in listOf("queued", "capturing") && !running -> "interrupted"
                            state == "queued" -> "capturing"
                            else -> state
                        }
                        Text(stringResource(when (status) {
                            "complete" -> R.string.radio_complete
                            "capturing" -> R.string.radio_running
                            "denied" -> R.string.radio_denied
                            "unsupported" -> R.string.radio_unsupported
                            "no_data_sim" -> R.string.radio_no_sim
                            "no_callback" -> R.string.radio_no_callback
                            "sim_changed" -> R.string.radio_sim_changed
                            else -> R.string.radio_incomplete
                        }))
                        val best = report.optJSONObject("best_simultaneous_nr")
                        val latest = report.optJSONObject("latest")
                        val nr = best?.takeUnless { it.isNull("nr_serving_records") }?.optInt("nr_serving_records")
                        val bw = best?.takeUnless { it.isNull("nr_downlink_total_khz") }?.optLong("nr_downlink_total_khz")
                        val rx = report.takeUnless { it.isNull("device_mobile_rx_peak_mbps") }?.optDouble("device_mobile_rx_peak_mbps")
                        Text(stringResource(R.string.radio_nr_count, nr?.toString() ?: unknown))
                        Text(stringResource(R.string.radio_bandwidth, bw?.let { String.format(Locale.ROOT, "%.1f MHz", it / 1000.0) } ?: unknown))
                        Text(stringResource(R.string.radio_current_nr, latest?.takeUnless { it.isNull("nr_serving_records") }?.optInt("nr_serving_records")?.toString() ?: unknown))
                        Text(stringResource(R.string.radio_traffic, rx?.takeIf { it.isFinite() }?.let { String.format(Locale.ROOT, "%.1f Mbps", it) } ?: unknown))
                        val channels = best?.optJSONArray("channels")
                        if (channels != null) for (i in 0 until channels.length()) {
                            val c = channels.getJSONObject(i)
                            val rat = when (c.optInt("rat")) { 20 -> "NR"; 13 -> "LTE"; else -> "RAT ${c.optInt("rat")}" }
                            val role = when (c.optInt("role")) { 1 -> stringResource(R.string.radio_primary); 2 -> stringResource(R.string.radio_secondary); else -> unknown }
                            val band = c.takeUnless { it.isNull("band") }?.optInt("band")?.toString() ?: unknown
                            val down = c.takeUnless { it.isNull("down_khz") }?.optInt("down_khz")?.let { String.format(Locale.ROOT, "%.1f MHz", it / 1000.0) } ?: unknown
                            Text("$rat · $role · $band · $down", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    Button(onClick = { onCapture(label) }, enabled = !busy && pending == null, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.radio_start))
                    }
                }
            }
        }
        item {
            OutlinedButton(enabled = !busy && pending == null && reports.any { it != null }, modifier = Modifier.fillMaxWidth(), onClick = {
                val body = JSONObject().put("schema", 1).put("A", reports[0] ?: JSONObject.NULL).put("B", reports[1] ?: JSONObject.NULL).toString(2)
                ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, body), null))
            }) { Text(stringResource(R.string.radio_export)) }
        }
    }
}
