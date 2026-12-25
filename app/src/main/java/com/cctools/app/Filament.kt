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

import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Full removal of filament, in the order that is known to leave the hub and tool sensors clear. */
fun unloadScript(l: Lane): String =
    if (l.toolLoaded) "MOVE_TO_TRAY\nM109 S${l.temp ?: 240}\nTOOL_UNLOAD\nM104 S0\nLANE_UNLOAD LANE=${l.name}" else "LANE_UNLOAD LANE=${l.name}"

fun loadScript(l: Lane, homed: Boolean): String =
    (if (homed) "" else "G28\n") + "M109 S${l.temp ?: 240}\nCHANGE_TOOL LANE=${l.name}\nM104 S0"

@Composable
fun FilamentScreen(m: Moonraker, s: PrinterState, spoolman: String, toast: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    var spools by remember(spoolman) { mutableStateOf<List<Spool>?>(null) }
    var error by remember(spoolman) { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var pickFor by remember { mutableStateOf<Lane?>(null) }
    var edit by remember { mutableStateOf<Spool?>(null) }
    var ask by remember { mutableStateOf<Pair<Lane, Boolean>?>(null) }
    LaunchedEffect(spoolman, reload) {
        if (spoolman.isEmpty()) return@LaunchedEffect
        try { spools = Spoolman.spools(spoolman); error = null }
        catch (e: java.io.IOException) { error = e.message ?: "" }
        catch (e: org.json.JSONException) { error = "JSON" }
    }
    val free = s.ready && !s.active && !s.busy
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (s.lanes.isNotEmpty()) item {
            Section(R.string.canvas) {
                if (s.afcError) Banner(stringResource(R.string.al_afc), s.afcMessage)
                s.lanes.forEachIndexed { i, l ->
                    if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    LaneRow(l, spools?.firstOrNull { it.id == l.spoolId }, free && !s.afcError, spoolman.isNotEmpty(), { pickFor = l }, { ask = l to true }, { ask = l to false })
                }
            }
        }
        item {
            Section(R.string.spools, action = { IconButton({ reload++ }) { Ic(R.drawable.ic_refresh, stringResource(R.string.refresh)) } }) {
                if (spoolman.isEmpty()) Text(stringResource(R.string.no_spoolman))
                error?.let { Banner(stringResource(R.string.load_failed), it) }
                if (spoolman.isNotEmpty() && spools == null && error == null) Text(stringResource(R.string.loading))
                spools?.forEach { sp -> SpoolRow(sp) { edit = sp } }
                if (spools?.isEmpty() == true) Text(stringResource(R.string.no_spools))
            }
        }
    }
    pickFor?.let { l -> SpoolPicker(m, l, spools ?: emptyList()) { pickFor = null } }
    edit?.let { sp ->
        NumberDialog(stringResource(R.string.remaining_for, "#${sp.id} ${sp.name}"), (sp.remaining ?: sp.initial).roundToInt().toString(), stringResource(R.string.unit_g), maxOf(sp.initial, 5000.0), onDismiss = { edit = null }) { g ->
            scope.launch {
                try { Spoolman.setRemaining(spoolman, sp.id, g); reload++ } catch (e: java.io.IOException) { toast(e.message ?: "") }
            }
        }
    }
    ask?.let { (l, load) ->
        val temp = l.temp ?: 240
        Confirm(
            stringResource(if (load) R.string.load_q else R.string.unload_q, l.name),
            (if (load) stringResource(R.string.load_text, temp) else if (l.toolLoaded) stringResource(R.string.unload_text, temp) else stringResource(R.string.eject_text)) +
                (if (!s.allHomed && (load || l.toolLoaded)) "\n\n" + stringResource(R.string.will_home) else ""),
            stringResource(if (load) R.string.load else R.string.unload),
            if (load || l.toolLoaded) stringResource(R.string.plate_clear) else null, onDismiss = { ask = null },
        ) { m.gcode(if (load) loadScript(l, s.allHomed) else unloadScript(l)) }
    }
}

/** Links a Spoolman spool to a CANVAS lane; the lane then heats to that spool's temperature. */
@Composable
fun SpoolPicker(m: Moonraker, l: Lane, spools: List<Spool>, onDismiss: () -> Unit) = AlertDialog(
    onDismiss, { TextButton(onDismiss) { Text(stringResource(R.string.back)) } },
    title = { Text(stringResource(R.string.spool_for, l.name)) },
    text = { LazyColumn { items(spools) { sp -> SpoolRow(sp) { onDismiss(); m.gcode("SET_SPOOL_ID LANE=${l.name} SPOOL_ID=${sp.id}") } } } },
)

@Composable
fun Swatch(hex: String, size: Dp) = Box(
    Modifier.size(size).background(parseColor(hex) ?: MaterialTheme.colorScheme.surfaceVariant, CircleShape).border(1.dp, MaterialTheme.colorScheme.outline, CircleShape),
)

@Composable
private fun LaneRow(l: Lane, sp: Spool?, free: Boolean, canAssign: Boolean, onSpool: () -> Unit, onLoad: () -> Unit, onUnload: () -> Unit) {
    val present = l.prep || l.load
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Swatch(if (present) l.color else "", 34.dp)
            Column(Modifier.weight(1f)) {
                Text("${l.map} · ${prettyName(l.name)}", fontWeight = FontWeight.SemiBold)
                val what = sp?.let { "${it.vendor} ${it.name}".trim() } ?: listOf(l.vendor, l.filamentName.ifEmpty { l.material }).filter { it.isNotEmpty() }.joinToString(" ")
                Text(
                    if (!present) stringResource(R.string.empty) else listOfNotNull(
                        what.ifEmpty { null },
                        (sp?.remaining ?: l.weight).takeIf { it > 0 }?.let { "${it.roundToInt()} ${stringResource(R.string.unit_g)}" },
                    ).joinToString(" · ").ifEmpty { stringResource(R.string.unknown_filament) },
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (l.toolLoaded) Text(stringResource(R.string.in_nozzle), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onLoad, enabled = free && present && !l.toolLoaded) { Text(stringResource(R.string.load)) }
            TextButton(onUnload, enabled = free && present) { Text(stringResource(R.string.unload)) }
            if (canAssign) TextButton(onSpool, enabled = free) { Text(stringResource(R.string.assign_spool)) }
        }
    }
}

@Composable
private fun SpoolRow(sp: Spool, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Swatch(sp.color, 28.dp)
        Column(Modifier.weight(1f)) {
            Text("#${sp.id} ${sp.name}", maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(listOf(sp.vendor, sp.material).filter { it.isNotEmpty() }.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (sp.remaining != null && sp.initial > 0) LinearProgressIndicator({ (sp.remaining / sp.initial).toFloat().coerceIn(0f, 1f) }, Modifier.fillMaxWidth().padding(top = 4.dp).height(4.dp), drawStopIndicator = {})
        }
        Text(sp.remaining?.let { "${it.roundToInt()} ${stringResource(R.string.unit_g)}" } ?: "—", fontWeight = FontWeight.SemiBold)
    }
}
