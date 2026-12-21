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

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import kotlinx.coroutines.launch
import org.json.JSONObject

data class FileEntry(val path: String, val name: String, val size: Long, val modified: Double, val meta: JobMeta)
data class DirList(val dirs: List<String>, val files: List<FileEntry>)

fun parseDir(dir: String, r: JSONObject): DirList {
    val prefix = if (dir.isEmpty()) "" else "$dir/"
    val dirs = r.optJSONArray("dirs").objects().map { it.str("dirname") }.filter { !it.startsWith(".") }.sorted()
    val files = r.optJSONArray("files").objects().filter { it.str("filename").endsWith(".gcode", true) || it.str("filename").endsWith(".g", true) }
        .map { FileEntry(prefix + it.str("filename"), it.str("filename"), it.optLong("size"), it.dbl("modified"), parseMeta(prefix + it.str("filename"), it)) }
        .sortedByDescending { it.modified }
    return DirList(dirs, files)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FilesScreen(m: Moonraker, s: PrinterState, toast: (String) -> Unit, onStarted: () -> Unit) {
    val ctx = LocalContext.current
    val res = LocalResources.current
    val scope = rememberCoroutineScope()
    var dir by remember(m) { mutableStateOf("") }
    var list by remember(m, dir) { mutableStateOf<DirList?>(null) }
    var error by remember(m, dir) { mutableStateOf<String?>(null) }
    var q by remember { mutableStateOf("") }
    var picked by remember { mutableStateOf<FileEntry?>(null) }
    var up by remember { mutableStateOf<Float?>(null) }
    val changed by m.filesChanged.collectAsStateWithLifecycle()
    val online = s.conn == Conn.READY || s.conn == Conn.KLIPPY_DOWN

    LaunchedEffect(m, dir, changed, online) {
        if (!online) return@LaunchedEffect
        try {
            val path = if (dir.isEmpty()) "gcodes" else "gcodes/$dir"
            list = parseDir(dir, m.call("server.files.get_directory", JSONObject().put("path", path).put("extended", true), 30_000) as JSONObject)
            error = null
        } catch (e: RpcException) { error = e.message }
        catch (e: kotlinx.coroutines.TimeoutCancellationException) { error = "Timeout" }
    }
    BackHandler(dir.isNotEmpty()) { dir = dir.substringBeforeLast('/', "") }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        val (name, size) = fileInfo(ctx.contentResolver, uri)
        if (!name.endsWith(".gcode", true)) { toast(res.getString(R.string.not_gcode, name)); return@rememberLauncherForActivityResult }
        ctx.app.scope.launch {
            up = 0f
            val msg = try {
                m.upload(name, dir, size, { ctx.contentResolver.openInputStream(uri) ?: throw java.io.IOException("open") }) { up = it }
                res.getString(R.string.uploaded, name)
            } catch (e: java.io.IOException) { res.getString(R.string.upload_failed, e.message ?: "") }
            catch (e: SecurityException) { res.getString(R.string.upload_failed, e.message ?: "") }
            up = null
            toast(msg)
        }
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(q, { q = it }, Modifier.weight(1f), singleLine = true, placeholder = { Text(stringResource(R.string.search)) }, leadingIcon = { Ic(R.drawable.ic_search) })
                FilledTonalIconButton({ picker.launch(arrayOf("*/*")) }, Modifier.size(54.dp), enabled = online && up == null) { Ic(R.drawable.ic_upload, stringResource(R.string.upload)) }
            }
        }
        up?.let { p -> item { LinearProgressIndicator({ p }, Modifier.fillMaxWidth()) } }
        if (dir.isNotEmpty()) item {
            ListItem({ Text(dir) }, Modifier.clickable { dir = dir.substringBeforeLast('/', "") }, leadingContent = { Ic(R.drawable.ic_arrow_back, stringResource(R.string.back)) })
        }
        error?.let { item { Banner(stringResource(R.string.load_failed), it) } }
        val l = list
        if (l == null) {
            if (error == null) item { Text(stringResource(if (online) R.string.loading else R.string.need_connection), Modifier.padding(16.dp)) }
        } else {
            val files = l.files.filter { it.name.contains(q.trim(), true) }
            items(l.dirs.filter { it.contains(q.trim(), true) }, key = { "d:$it" }) { d ->
                Row(Modifier.fillMaxWidth().clickable { dir = if (dir.isEmpty()) d else "$dir/$d" }.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Ic(R.drawable.ic_folder, tint = MaterialTheme.colorScheme.primary); Text(d)
                }
            }
            items(files, key = { it.path }) { f ->
                Card({ picked = f }, colors = CardDefaults.cardColors(MaterialTheme.colorScheme.surfaceContainer), shape = RoundedCornerShape(14.dp)) {
                    Row(Modifier.padding(10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Thumb(m, f.meta.thumb, 60.dp, f.modified.toLong())
                        Column(Modifier.weight(1f)) {
                            Text(f.name.removeSuffix(".gcode"), maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                            Text(metaLine(f.meta), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(dateTime(ctx, f.modified), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            if (files.isEmpty() && l.dirs.isEmpty()) item { Text(stringResource(R.string.no_files), Modifier.padding(16.dp)) }
        }
    }
    picked?.let { f ->
        ModalBottomSheet({ picked = null }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
            FileSheet(m, s, f, { picked = null }, { scope.launch { toast(it) } }, onStarted)
        }
    }
}

@Composable
private fun metaLine(x: JobMeta): String {
    val ctx = LocalContext.current
    val res = LocalResources.current
    return listOfNotNull(
        x.estimated.takeIf { it > 0 }?.let { duration(ctx, it) },
        x.filamentG.takeIf { it > 0 }?.let { "${fmt(it, 0)} ${stringResource(R.string.unit_g)}" },
        x.layerHeight.takeIf { it > 0 }?.let { "${fmt(it, 2)} ${stringResource(R.string.unit_mm)}" },
        x.filamentType.substringBefore(';').takeIf { it.isNotEmpty() },
    ).joinToString(" · ")
}

/** Tools the file needs that have no filament in the matching CANVAS slot. */
fun missingLanes(meta: JobMeta, lanes: List<Lane>): List<Int> {
    if (lanes.isEmpty()) return emptyList()
    return meta.tools.ifEmpty { listOf(0) }.filter { t -> lanes.none { l -> "T$t" in l.map.split(',') && (l.prep || l.load) } }
}

@Composable
fun FileSheet(m: Moonraker, s: PrinterState, f: FileEntry, close: () -> Unit, toast: (String) -> Unit, onStarted: () -> Unit) {
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    val res = LocalResources.current
    var clear by remember { mutableStateOf(false) }
    var del by remember { mutableStateOf(false) }
    // null = still checking, "" = clean, otherwise the stock command that was found
    var stock by remember(f) { mutableStateOf<String?>(null) }
    var checkFailed by remember(f) { mutableStateOf(false) }
    LaunchedEffect(f) {
        try { stock = m.findStockGcode(f.meta) ?: "" } catch (_: java.io.IOException) { stock = ""; checkFailed = true }
    }
    Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Thumb(m, f.meta.thumb, 110.dp, f.modified.toLong())
            Column(Modifier.weight(1f)) {
                Text(f.name, fontWeight = FontWeight.SemiBold)
                Text(metaLine(f.meta), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        val missing = missingLanes(f.meta, s.lanes)
        if (!stock.isNullOrEmpty()) Banner(stringResource(R.string.stock_title), stringResource(R.string.stock_text, stock!!))
        if (checkFailed) Banner(stringResource(R.string.check_failed), "", error = false)
        if (missing.isNotEmpty()) Banner(stringResource(R.string.lane_empty, missing.joinToString { "T$it" }), "", error = false)
        CheckRow(stringResource(R.string.plate_clear), clear) { clear = it }
        Button({
            close()
            m.send("printer.print.start", JSONObject().put("filename", f.path))
            onStarted()
        }, Modifier.fillMaxWidth().height(52.dp), enabled = clear && stock == "" && s.ready && !s.active && !s.busy) {
            Ic(R.drawable.ic_print); Spacer(Modifier.width(8.dp)); Text(stringResource(R.string.print))
        }
        if (s.active || s.busy) Text(stringResource(R.string.printer_busy), color = MaterialTheme.colorScheme.onSurfaceVariant)
        TextButton({ del = true }, Modifier.fillMaxWidth(), enabled = !(s.active && s.file == f.path), colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) {
            Ic(R.drawable.ic_delete); Text(stringResource(R.string.delete))
        }
    }
    if (del) Confirm(stringResource(R.string.delete_q), f.name, stringResource(R.string.delete), danger = true, onDismiss = { del = false }) {
        scope.launch {
            try { m.call("server.files.delete_file", JSONObject().put("path", "gcodes/${f.path}")); close() }
            catch (e: RpcException) { toast(e.message ?: "") }
            catch (_: kotlinx.coroutines.TimeoutCancellationException) { toast(res.getString(R.string.load_failed)) }
        }
    }
}

private fun fileInfo(cr: ContentResolver, uri: Uri): Pair<String, Long> {
    cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
        if (c.moveToFirst()) return (c.getString(0) ?: "file.gcode") to (if (c.isNull(1)) -1L else c.getLong(1))
    }
    return (uri.lastPathSegment ?: "file.gcode") to -1L
}
