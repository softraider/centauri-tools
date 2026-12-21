package com.cctools.app

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.*
import androidx.compose.ui.res.*
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.style.*
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle

import org.json.JSONObject

private data class HistJob(val id: String, val file: String, val status: String, val start: Double, val duration: Double, val filament: Double, val meta: JobMeta, val exists: Boolean)

@Composable
fun HistoryScreen(m: Moonraker, s: PrinterState) {
    val ctx = LocalContext.current
    var jobs by remember(m) { mutableStateOf<List<HistJob>?>(null) }
    var totals by remember(m) { mutableStateOf<JSONObject?>(null) }
    var error by remember(m) { mutableStateOf<String?>(null) }
    val online = s.conn == Conn.READY || s.conn == Conn.KLIPPY_DOWN
    LaunchedEffect(m, online, s.job) {
        if (!online) return@LaunchedEffect
        try {
            val r = m.call("server.history.list", JSONObject().put("limit", 100).put("order", "desc")) as JSONObject
            jobs = r.optJSONArray("jobs").objects().map {
                val file = it.str("filename")
                HistJob(it.str("job_id"), file, it.str("status"), it.dbl("start_time"), it.dbl("print_duration"), it.dbl("filament_used"),
                    parseMeta(file, it.optJSONObject("metadata") ?: JSONObject()), it.bool("exists"))
            }
            totals = (m.call("server.history.totals") as JSONObject).optJSONObject("job_totals")
            error = null
        } catch (e: RpcException) { error = e.message }
        catch (_: kotlinx.coroutines.TimeoutCancellationException) { error = "Timeout" }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        totals?.let { t ->
            item {
                Section(R.string.totals) {
                    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                        Total(R.string.t_jobs, "${t.optInt("total_jobs")}")
                        Total(R.string.t_time, duration(ctx, t.dbl("total_print_time")))
                        Total(R.string.t_filament, "${fmt(t.dbl("total_filament_used") / 1000, 0)} ${stringResource(R.string.unit_m)}")
                    }
                }
            }
        }
        error?.let { item { Banner(stringResource(R.string.load_failed), it) } }
        if (jobs == null && error == null) item { Text(stringResource(if (online) R.string.loading else R.string.need_connection), Modifier.padding(16.dp)) }
        items(jobs ?: emptyList(), key = { it.id }) { j ->
            Card(colors = CardDefaults.cardColors(MaterialTheme.colorScheme.surfaceContainer), shape = RoundedCornerShape(14.dp)) {
                Row(Modifier.padding(10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Thumb(m, j.meta.thumb.takeIf { j.exists }, 52.dp, j.start.toLong())
                    Column(Modifier.weight(1f)) {
                        Text(j.file.substringAfterLast('/').removeSuffix(".gcode"), maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                        Text("${dateTime(ctx, j.start)} · ${duration(ctx, j.duration)} · ${fmt(j.filament / 1000)} ${stringResource(R.string.unit_m)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        val ok = j.status == "completed"
                        Text(
                            stringResource(when (j.status) {
                                "completed" -> R.string.h_completed
                                "cancelled" -> R.string.h_cancelled
                                "in_progress" -> R.string.st_printing
                                else -> R.string.h_error
                            }),
                            style = MaterialTheme.typography.labelMedium,
                            color = if (ok || j.status == "in_progress") MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun Total(label: Int, v: String) = Column {
    Text(stringResource(label), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(v, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
}
