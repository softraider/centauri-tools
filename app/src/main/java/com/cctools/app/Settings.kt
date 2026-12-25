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

@Composable
fun SettingsScreen(prefs: Prefs, updater: Updater, onPrinters: () -> Unit, onLook: () -> Unit, onMonitor: (MonitorMode) -> Unit) {
    var printers by remember { mutableStateOf(prefs.printers) }
    var selected by remember { mutableIntStateOf(prefs.selected) }
    var edit by remember { mutableStateOf<Int?>(null) }
    var monitor by remember { mutableStateOf(prefs.monitor) }
    var lang by remember { mutableStateOf(prefs.lang) }
    var theme by remember { mutableStateOf(prefs.theme) }
    fun save(l: List<PrinterProfile>, sel: Int) {
        printers = l; selected = sel.coerceIn(0, maxOf(0, l.size - 1)); prefs.printers = l; prefs.selected = selected; onPrinters()
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Section(R.string.printers) {
                printers.forEachIndexed { i, p ->
                    Row(Modifier.fillMaxWidth().clickable { save(printers, i) }, verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(i == selected, { save(printers, i) })
                        Column(Modifier.weight(1f)) {
                            Text(p.name)
                            Text(p.host, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IconButton({ edit = i }) { Ic(R.drawable.ic_edit, stringResource(R.string.edit)) }
                    }
                }
                OutlinedButton({ edit = -1 }) { Ic(R.drawable.ic_add); Text(stringResource(R.string.add_printer)) }
            }
        }
        item {
            Section(R.string.monitoring) {
                Options(listOf(MonitorMode.OFF to R.string.mon_off, MonitorMode.PRINTING to R.string.mon_printing, MonitorMode.ALWAYS to R.string.mon_always), monitor) {
                    monitor = it; prefs.monitor = it; onMonitor(it)
                }
                Text(stringResource(R.string.mon_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        item { UpdateSection(prefs, updater) }
        item {
            Section(R.string.language) {
                Options(listOf("" to R.string.as_system, "uk" to R.string.lang_uk, "en" to R.string.lang_en), lang) { lang = it; prefs.lang = it; onLook() }
            }
        }
        item {
            Section(R.string.theme) {
                Options(listOf("" to R.string.as_system, "dark" to R.string.theme_dark, "light" to R.string.theme_light), theme) { theme = it; prefs.theme = it; onLook() }
            }
        }
    }
    edit?.let { i ->
        PrinterDialog(printers.getOrNull(i), canDelete = i >= 0, onDismiss = { edit = null }, onDelete = {
            edit = null
            save(printers.filterIndexed { k, _ -> k != i }, if (selected > i) selected - 1 else selected)
        }) { p ->
            edit = null
            if (i < 0) save(printers + p, printers.size) else save(printers.mapIndexed { k, old -> if (k == i) p else old }, selected)
        }
    }
}

@Composable
fun UpdateBanner(updater: Updater, u: UpdateState) {
    val ctx = LocalContext.current
    Banner(stringResource(R.string.up_available, u.release!!.version), u.error?.let { stringResource(R.string.up_failed, it) } ?: "", error = false) {
        if (u.progress != null) LinearProgressIndicator({ u.progress }, Modifier.fillMaxWidth().padding(top = 6.dp))
        else TextButton({ updater.updateNow(ctx) }) { Text(stringResource(R.string.up_now)) }
    }
}

@Composable
private fun UpdateSection(prefs: Prefs, updater: Updater) = Section(R.string.updates) {
    val u by updater.state.collectAsStateWithLifecycle()
    var auto by remember { mutableStateOf(prefs.autoUpdate) }
    val set: (Boolean) -> Unit = { auto = it; prefs.autoUpdate = it }
    Row(Modifier.fillMaxWidth().clickable { set(!auto) }, verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.up_auto), Modifier.weight(1f)); Switch(auto, set)
    }
    Text(stringResource(R.string.up_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (u.release != null) UpdateBanner(updater, u)
    else Row(verticalAlignment = Alignment.CenterVertically) {
        Text(when {
            u.checking -> stringResource(R.string.loading)
            u.error != null -> stringResource(R.string.up_failed, u.error!!)
            u.upToDate -> stringResource(R.string.up_latest, updater.current)
            else -> stringResource(R.string.up_version, updater.current)
        }, Modifier.weight(1f))
        TextButton({ updater.checkNow() }, enabled = !u.checking) { Text(stringResource(R.string.up_check)) }
    }
}

@Composable
private fun <T> Options(list: List<Pair<T, Int>>, value: T, onPick: (T) -> Unit) = Column {
    list.forEach { (v, label) ->
        Row(Modifier.fillMaxWidth().clickable { onPick(v) }, verticalAlignment = Alignment.CenterVertically) {
            RadioButton(v == value, { onPick(v) })
            Text(stringResource(label))
        }
    }
}

@Composable
fun PrinterDialog(p: PrinterProfile?, canDelete: Boolean, onDismiss: () -> Unit, onDelete: () -> Unit = {}, onSave: (PrinterProfile) -> Unit) {
    var name by remember { mutableStateOf(p?.name ?: "Centauri Carbon") }
    var host by remember { mutableStateOf(p?.host ?: "") }
    var key by remember { mutableStateOf(p?.apiKey ?: "") }
    var sp by remember { mutableStateOf(p?.spoolman ?: "") }
    var orca by remember { mutableStateOf(p?.orca ?: "") }
    var orcaKey by remember { mutableStateOf(p?.orcaKey ?: "") }
    val hostOk = parseBase(host) != null
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (p == null) R.string.add_printer else R.string.edit)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, singleLine = true, label = { Text(stringResource(R.string.p_name)) })
                OutlinedTextField(host, { host = it }, singleLine = true, label = { Text(stringResource(R.string.p_host)) }, isError = host.isNotEmpty() && !hostOk, placeholder = { Text("192.168.1.50") })
                OutlinedTextField(sp, { sp = it }, singleLine = true, label = { Text(stringResource(R.string.p_spoolman)) }, supportingText = { Text(stringResource(R.string.p_spoolman_hint)) })
                OutlinedTextField(key, { key = it }, singleLine = true, label = { Text(stringResource(R.string.p_key)) })
                OutlinedTextField(orca, { orca = it }, singleLine = true, label = { Text(stringResource(R.string.p_orca)) }, isError = orca.isNotBlank() && parseBase(orca) == null, placeholder = { Text("192.168.1.60:13131") }, supportingText = { Text(stringResource(R.string.p_orca_hint)) })
                if (orca.isNotBlank()) OutlinedTextField(orcaKey, { orcaKey = it }, singleLine = true, label = { Text(stringResource(R.string.p_orca_key)) }, supportingText = { Text(stringResource(R.string.p_orca_key_hint)) })
                if (canDelete) TextButton(onDelete, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text(stringResource(R.string.delete)) }
            }
        },
        confirmButton = {
            TextButton({ onSave(PrinterProfile(name.trim().ifEmpty { host.trim() }, host.trim(), key.trim(), sp.trim(), orca.trim(), orcaKey.trim())) }, enabled = hostOk && (orca.isBlank() || parseBase(orca) != null)) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.back)) } },
    )
}
