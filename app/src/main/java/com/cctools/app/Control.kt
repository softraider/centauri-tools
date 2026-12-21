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

import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization

private fun move(axis: String, d: String, feed: Int) = "SAVE_GCODE_STATE NAME=cctools\nG91\nG1 $axis$d F$feed\nRESTORE_GCODE_STATE NAME=cctools"

@Composable
fun ControlScreen(m: Moonraker, s: PrinterState, prefs: Prefs) {
    val free = s.ready && !s.printing && !s.busy
    var homeAsk by remember { mutableStateOf<String?>(null) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (s.ready && (s.printing || s.busy)) item {
            Text(stringResource(if (s.printing) R.string.locked_printing else R.string.locked_busy), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        item {
            Section(R.string.movement) {
                var step by remember { mutableIntStateOf(10) }
                Text("X ${fmt(s.x)}   Y ${fmt(s.y)}   Z ${fmt(s.z, 2)}", fontFamily = FontFamily.Monospace)
                Chips(listOf(1, 10, 50), step, { "$it ${stringResource(R.string.unit_mm)}" }) { step = it }
                Row(Modifier.fillMaxWidth(), Arrangement.SpaceEvenly, Alignment.CenterVertically) {
                    val xy = free && 'x' in s.homed && 'y' in s.homed
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        JogButton(R.drawable.ic_keyboard_arrow_up, "Y+", xy) { m.gcode(move("Y", "$step", 6000)) }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            JogButton(R.drawable.ic_keyboard_arrow_left, "X−", xy) { m.gcode(move("X", "-$step", 6000)) }
                            JogButton(R.drawable.ic_home, stringResource(R.string.home_xy), free) { m.gcode("G28 X Y") }
                            JogButton(R.drawable.ic_keyboard_arrow_right, "X+", xy) { m.gcode(move("X", "$step", 6000)) }
                        }
                        JogButton(R.drawable.ic_keyboard_arrow_down, "Y−", xy) { m.gcode(move("Y", "-$step", 6000)) }
                    }
                    val zOk = free && 'z' in s.homed
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(stringResource(R.string.bed), style = MaterialTheme.typography.labelMedium)
                        JogButton(R.drawable.ic_keyboard_arrow_up, stringResource(R.string.bed_up), zOk) { m.gcode(move("Z", "-${minOf(step, 10)}", 600)) }
                        Text("${minOf(step, 10)} ${stringResource(R.string.unit_mm)}", style = MaterialTheme.typography.labelMedium)
                        JogButton(R.drawable.ic_keyboard_arrow_down, stringResource(R.string.bed_down), zOk) { m.gcode(move("Z", "${minOf(step, 10)}", 600)) }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton({ homeAsk = "G28" }, Modifier.weight(1f), enabled = free) { Text(stringResource(R.string.home_all)) }
                    OutlinedButton({ m.gcode("M84") }, Modifier.weight(1f), enabled = free) { Text(stringResource(R.string.motors_off)) }
                }
            }
        }
        item {
            Section(R.string.preheat) {
                listOf(Triple("PLA", 210, 60), Triple("PETG", 245, 75), Triple("ABS", 250, 100)).forEach { (n, e, b) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(n, Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                        Text("$e° / $b°", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        TextButton({ m.gcode("M104 S$e\nM140 S$b") }, enabled = free) { Text(stringResource(R.string.heat)) }
                    }
                }
                OutlinedButton({ m.gcode("TURN_OFF_HEATERS") }, Modifier.fillMaxWidth(), enabled = free) { Text(stringResource(R.string.cool_down)) }
            }
        }
        item {
            Section(R.string.extruder) {
                var len by remember { mutableIntStateOf(10) }
                val hot = (s.nozzle?.temp ?: 0.0) >= 180
                Chips(listOf(5, 10, 50), len, { "$it ${stringResource(R.string.unit_mm)}" }) { len = it }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(R.string.retract to "-", R.string.extrude to "").forEach { (t, sign) ->
                        FilledTonalButton({ m.gcode("SAVE_GCODE_STATE NAME=cctools\nM83\nG1 E$sign$len F300\nRESTORE_GCODE_STATE NAME=cctools") }, Modifier.weight(1f), enabled = free && hot) { Text(stringResource(t)) }
                    }
                }
                if (!hot) Text(stringResource(R.string.nozzle_cold), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        item { MacroCard(m, s, prefs, free) }
        item { ConsoleCard(m, s) }
    }
    homeAsk?.let { g -> Confirm(stringResource(R.string.home_q), stringResource(R.string.home_text), stringResource(R.string.home_all), stringResource(R.string.plate_clear), onDismiss = { homeAsk = null }) { m.gcode(g) } }
}

@Composable
private fun JogButton(icon: Int, desc: String, enabled: Boolean, onClick: () -> Unit) =
    FilledTonalIconButton(onClick, Modifier.padding(3.dp).size(54.dp), enabled, shape = RoundedCornerShape(12.dp)) { Ic(icon, desc) }

@Composable
private fun Chips(options: List<Int>, selected: Int, label: @Composable (Int) -> String, onPick: (Int) -> Unit) =
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { FilterChip(it == selected, { onPick(it) }, { Text(label(it)) }) }
    }

@Composable
private fun MacroCard(m: Moonraker, s: PrinterState, prefs: Prefs, free: Boolean) {
    var starred by remember { mutableStateOf(prefs.starred) }
    var open by remember { mutableStateOf(false) }
    var q by remember { mutableStateOf("") }
    var run by remember { mutableStateOf<String?>(null) }
    val shown = if (open) s.macros.filter { it.contains(q.trim(), true) }.sortedByDescending { it in starred } else s.macros.filter { it in starred }
    Section(R.string.macros, action = { TextButton({ open = !open }) { Text(stringResource(if (open) R.string.less else R.string.show_all)) } }) {
        if (open) OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth(), singleLine = true, placeholder = { Text(stringResource(R.string.search)) }, leadingIcon = { Ic(R.drawable.ic_search) })
        if (!open && shown.isEmpty()) Text(stringResource(R.string.macros_hint), color = MaterialTheme.colorScheme.onSurfaceVariant)
        shown.forEach { name ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton({ starred = if (name in starred) starred - name else starred + name; prefs.starred = starred }) {
                    Ic(R.drawable.ic_star, stringResource(R.string.star), tint = if (name in starred) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant)
                }
                Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                TextButton({ run = name }, enabled = free) { Text(stringResource(R.string.run)) }
            }
        }
    }
    run?.let { name ->
        var args by remember(name) { mutableStateOf("") }
        AlertDialog(
            { run = null }, { TextButton({ run = null; m.gcode("$name ${args.trim()}".trim()) }) { Text(stringResource(R.string.run)) } },
            dismissButton = { TextButton({ run = null }) { Text(stringResource(R.string.back)) } },
            title = { Text(name) },
            text = { OutlinedTextField(args, { args = it }, singleLine = true, label = { Text(stringResource(R.string.macro_args)) }) },
        )
    }
}

@Composable
private fun ConsoleCard(m: Moonraker, s: PrinterState) {
    val log by m.console.collectAsStateWithLifecycle()
    var cmd by remember { mutableStateOf("") }
    val send = { if (cmd.isNotBlank() && s.ready) { m.gcode(cmd.trim()); cmd = "" } }
    Section(R.string.console) {
        Text(
            log.takeLast(40).joinToString("\n").ifEmpty { "—" },
            Modifier.fillMaxWidth().heightIn(max = 260.dp).verticalScroll(rememberScrollState(Int.MAX_VALUE), reverseScrolling = false),
            fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 17.sp,
        )
        OutlinedTextField(
            cmd, { cmd = it }, Modifier.fillMaxWidth(), singleLine = true, placeholder = { Text("G-code") }, enabled = s.ready,
            trailingIcon = { IconButton(send, enabled = cmd.isNotBlank()) { Ic(R.drawable.ic_play_arrow, stringResource(R.string.run)) } },
            keyboardOptions = KeyboardOptions(KeyboardCapitalization.Characters, autoCorrectEnabled = false, imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { send() }),
        )
    }
}
