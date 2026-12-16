package com.svenuks.imsforpixel.ui

import android.content.Intent
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
    var scanReports by remember { mutableStateOf<Map<String, JSONObject?>>(emptyMap()) }
    var confirmScan by remember { mutableStateOf<String?>(null) }
    var scanLabel by remember { mutableStateOf("N79") }
    var permissionDenied by remember { mutableStateOf(false) }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        if (result[Manifest.permission.ACCESS_FINE_LOCATION] == true) onCapture(scanLabel)
        else permissionDenied = true
    }
    LaunchedEffect(Unit) {
        while (true) {
            val data = withContext(Dispatchers.IO) {
                Triple(listOf(RadioDiagnosticStore.report(ctx, "A"), RadioDiagnosticStore.report(ctx, "B")), RadioDiagnosticStore.pending(ctx), listOf("N79", "N41", "NR_ALL", "N79_AUTO", "N79_ACTIVE", "N79_POLICY", "N79_RESTORE").associateWith { RadioDiagnosticStore.report(ctx, it) })
            }
            reports = data.first; pending = data.second; scanReports = data.third
            delay(1000)
        }
    }
    val unknown = stringResource(R.string.ui_unknown)
    if (confirmScan != null) AlertDialog(onDismissRequest = { confirmScan = null },
        title = { Text(stringResource(when (confirmScan) { "N79_POLICY", "N79_RESTORE" -> R.string.policy_trial_title; "N79_ACTIVE" -> R.string.active_trial_title; "N79_AUTO" -> R.string.auto_radio_title; else -> R.string.n79_title })) },
        text = { Text(stringResource(when (confirmScan) { "N79_POLICY" -> R.string.policy_trial_warning; "N79_RESTORE" -> R.string.policy_restore_warning; "N79_ACTIVE" -> R.string.active_trial_warning; "N79_AUTO" -> R.string.auto_radio_warning; else -> R.string.n79_warning })) },
        confirmButton = { TextButton(onClick = {
            scanLabel = confirmScan ?: "N79"; confirmScan = null; permissionDenied = false
            if (ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) onCapture(scanLabel)
            else permissionLauncher.launch(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION))
        }) { Text(stringResource(android.R.string.ok)) } },
        dismissButton = { TextButton(onClick = { confirmScan = null }) { Text(stringResource(android.R.string.cancel)) } })
    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item {
            Text(stringResource(R.string.radio_title), style = MaterialTheme.typography.headlineSmall)
            Text(stringResource(R.string.radio_explain), style = MaterialTheme.typography.bodyMedium)
            Text(stringResource(if (guardianActive) R.string.radio_guard else R.string.radio_standalone))
        }
        item {
            OutlinedCard {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.auto_radio_title), style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(R.string.auto_radio_help))
                    val result = scanReports["N79_AUTO"]
                    val running = pending?.optString("label") == "N79_AUTO"
                    if (running) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    if (result != null) {
                        val phase = result.optString("phase")
                        val state = result.optString("state")
                        Text(stringResource(when {
                            running && phase == "monitor" -> R.string.auto_radio_monitor
                            running -> R.string.auto_radio_scan
                            state == "complete" -> R.string.radio_complete
                            state == "denied" -> R.string.radio_denied
                            else -> R.string.radio_incomplete
                        }))
                        val scan = result.optJSONObject("scan")
                        val monitor = result.optJSONObject("monitor")
                        if (scan != null) Text("NR-ARFCN: " + (scan.optJSONArray("observed_nr_arfcn")?.toString() ?: unknown))
                        if (monitor != null) {
                            Text(stringResource(R.string.n79_serving, monitor.optInt("n79_serving_callbacks")))
                            Text(stringResource(R.string.auto_radio_candidates, monitor.optInt("n79_serving_frequency_candidate_callbacks")))
                            val bw = monitor.optJSONObject("best_simultaneous_nr")?.takeUnless { it.isNull("nr_downlink_total_khz") }?.optLong("nr_downlink_total_khz")
                            Text(stringResource(R.string.radio_bandwidth, bw?.let { String.format(Locale.ROOT, "%.1f MHz", it / 1000.0) } ?: unknown))
                        }
                        if (!running) OutlinedButton(onClick = {
                            ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, result.toString(2)), null))
                        }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.auto_radio_export)) }
                    }
                    Button(onClick = { confirmScan = "N79_AUTO" }, enabled = guardianActive && Build.VERSION.SDK_INT >= 33 && !busy && pending == null,
                        modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.auto_radio_start)) }
                }
            }
        }
        item {
            OutlinedCard {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.active_trial_title), style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(R.string.active_trial_help))
                    OutlinedButton(onClick = {
                        runCatching { ctx.startActivity(Intent(Settings.ACTION_WIRELESS_SETTINGS)) }
                            .onFailure { ctx.startActivity(Intent(Settings.ACTION_SETTINGS)) }
                    }, enabled = pending == null, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.active_trial_settings))
                    }
                    val result = scanReports["N79_ACTIVE"]
                    val running = pending?.optString("label") == "N79_ACTIVE"
                    if (running) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    result?.let { r ->
                        val trial = r.optJSONObject("active_trial")
                        if (trial != null) {
                            Text("State: " + trial.optString("state"))
                            Text(stringResource(R.string.active_trial_bytes,
                                trial.optLong("download_bytes") / 1000000.0,
                                trial.optLong("upload_bytes_written") / 1000000.0))
                        }
                        r.optJSONObject("policy_start")?.let { policy ->
                            Text("Adaptive connectivity: " + policy.optString("adaptive_connectivity"))
                            Text("Battery saver: " + policy.optBoolean("battery_saver"))
                        }
                        if (r.has("n79_serving_callbacks")) Text(stringResource(R.string.n79_serving, r.optInt("n79_serving_callbacks")))
                        if (r.has("n79_serving_frequency_candidate_callbacks")) Text(stringResource(R.string.auto_radio_candidates, r.optInt("n79_serving_frequency_candidate_callbacks")))
                        val best = r.optJSONObject("best_simultaneous_nr")
                        val bw = best?.takeUnless { it.isNull("nr_downlink_total_khz") }?.optLong("nr_downlink_total_khz")
                        Text(stringResource(R.string.radio_bandwidth, bw?.let { String.format(Locale.ROOT, "%.1f MHz", it / 1000.0) } ?: unknown))
                        if (!running) OutlinedButton(onClick = {
                            ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, r.toString(2)), null))
                        }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.auto_radio_export)) }
                    }
                    Button(onClick = { confirmScan = "N79_ACTIVE" }, enabled = guardianActive && Build.VERSION.SDK_INT >= 33 && !busy && pending == null,
                        modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.active_trial_start)) }
                }
            }
        }
        item {
            OutlinedCard {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.policy_trial_title),style=MaterialTheme.typography.titleMedium)
                    Text(stringResource(R.string.policy_trial_help))
                    val result=scanReports["N79_POLICY"]
                    val recovery=scanReports["N79_RESTORE"]
                    val running=pending?.optString("label") in listOf("N79_POLICY","N79_RESTORE")
                    if (running) LinearProgressIndicator(modifier=Modifier.fillMaxWidth())
                    result?.let { r ->
                        Text("State: "+r.optString("state")+" / "+r.optString("phase"))
                        if(r.has("plan")) Text("Plan: "+r.optString("plan"))
                        if(r.has("restore_state")) Text("Restore: "+r.optString("restore_state"))
                        r.optJSONObject("monitor")?.let { m ->
                            Text(stringResource(R.string.n79_serving,m.optInt("n79_serving_callbacks")))
                            Text(stringResource(R.string.auto_radio_candidates,m.optInt("n79_serving_frequency_candidate_callbacks")))
                        }
                    }
                    recovery?.let { Text("Recovery: "+it.optString("state")+" / "+it.optString("restore_state")) }
                    Button(onClick={confirmScan="N79_POLICY"},enabled=guardianActive && Build.VERSION.SDK_INT>=33 && !busy && pending==null,
                        modifier=Modifier.fillMaxWidth()){ Text(stringResource(R.string.policy_trial_start)) }
                    OutlinedButton(onClick={confirmScan="N79_RESTORE"},enabled=guardianActive && !busy && pending==null,
                        modifier=Modifier.fillMaxWidth()){ Text(stringResource(R.string.policy_restore)) }
                    if(!running && (result!=null || recovery!=null)) OutlinedButton(onClick={
                        val body=JSONObject().put("trial",result?:JSONObject.NULL).put("recovery",recovery?:JSONObject.NULL)
                        ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,body.toString(2)),null))
                    }, modifier=Modifier.fillMaxWidth()){ Text(stringResource(R.string.auto_radio_export)) }
                }
            }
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
                        if (report.has("n79_serving_callbacks")) Text(stringResource(R.string.n79_serving, report.optInt("n79_serving_callbacks")))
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
            OutlinedCard {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.n79_title), style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(R.string.n79_help))
                    if (permissionDenied) Text(stringResource(R.string.radio_denied))
                    for (label in listOf("N79", "N41", "NR_ALL")) {
                        HorizontalDivider()
                        val title = when(label) {
                            "N79" -> R.string.n79_start
                            "N41" -> R.string.n41_scan
                            else -> R.string.nr_all_scan
                        }
                        val running = pending?.optString("label") == label
                        if (running) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        scanReports[label]?.let { result ->
                            val state = result.optString("state")
                            Text(stringResource(when (state) {
                                "queued", "capturing" -> if (running) R.string.radio_running else R.string.radio_incomplete
                                "complete" -> if (!result.has("total_result_records")) R.string.scan_legacy
                                    else if (result.optInt("nr_result_records") == 0) R.string.scan_no_nr
                                    else R.string.radio_complete
                                "denied" -> R.string.radio_denied
                                "unsupported" -> R.string.radio_unsupported
                                else -> R.string.radio_incomplete
                            }))
                            if (result.has("nr_result_records")) Text(stringResource(R.string.scan_records, result.optInt("nr_result_records")))
                            if (result.has("reported_nr_bands")) Text("NR bands: " + result.optJSONArray("reported_nr_bands"))
                            if (result.has("observed_nr_arfcn")) Text("NR-ARFCN: " + result.optJSONArray("observed_nr_arfcn"), style = MaterialTheme.typography.bodySmall)
                            val evidence = result.optJSONArray("n79_frequency_evidence")
                            if (evidence != null) for (i in 0 until evidence.length()) {
                                val entry = evidence.getJSONObject(i)
                                val frequency = entry.optDouble("frequency_mhz")
                                val plmn = if (entry.isNull("plmn")) unknown else entry.optString("plmn")
                                val rsrp = if (entry.isNull("ss_rsrp_dbm")) unknown else entry.optInt("ss_rsrp_dbm").toString() + " dBm"
                                Text("NR-ARFCN " + entry.optString("nr_arfcn") + " · " +
                                    (if (frequency.isFinite()) String.format(Locale.ROOT, "%.3f MHz", frequency) else unknown) +
                                    " · PLMN " + plmn + " · " + rsrp, style = MaterialTheme.typography.bodySmall)
                            }
                            if (label == "N41" && result.has("n41_reported_records")) Text(stringResource(R.string.n41_control_result, result.optInt("n41_reported_records"), result.optInt("n41_frequency_candidate_records")))
                            if (result.optBoolean("n79_observed")) Text(stringResource(R.string.n79_seen))
                            else if (result.optInt("n79_arfcn_candidate_records") > 0) Text(stringResource(R.string.n79_candidate))
                            else if (result.optInt("n79_conflicting_records") > 0 && !result.has("n79_frequency_evidence")) Text(stringResource(R.string.n79_old_conflict))
                            else if (result.optInt("n79_conflicting_records") > 0) Text(stringResource(R.string.n79_conflict))
                            else if (state == "complete" && result.optInt("nr_result_records") > 0 && result.has("total_result_records")) Text(stringResource(R.string.n79_not_seen))
                            if (!result.isNull("scan_error")) Text("Scan error: " + result.optInt("scan_error"))
                            result.optJSONObject("selection_policy_before")?.let { Text("Selection policy: " + it.optString("state")) }
                        }
                        Button(onClick = { confirmScan = label }, enabled = guardianActive && Build.VERSION.SDK_INT >= 33 && !busy && pending == null, modifier = Modifier.fillMaxWidth()) { Text(stringResource(title)) }
                    }
                }
            }
        }
        item {
            OutlinedButton(enabled = !busy && pending == null && (reports.any { it != null } || scanReports.values.any { it != null }), modifier = Modifier.fillMaxWidth(), onClick = {
                val body = JSONObject().put("schema", 1).put("A", reports[0] ?: JSONObject.NULL).put("B", reports[1] ?: JSONObject.NULL).apply { for (label in listOf("N79", "N41", "NR_ALL", "N79_AUTO", "N79_ACTIVE", "N79_POLICY", "N79_RESTORE")) put(label, scanReports[label] ?: JSONObject.NULL) }.toString(2)
                ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, body), null))
            }) { Text(stringResource(R.string.radio_export)) }
        }
    }
}
