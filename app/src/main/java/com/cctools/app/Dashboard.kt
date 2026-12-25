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

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

@Composable
fun DashboardScreen(m: Moonraker, s: PrinterState) {
    val cams by m.webcams.collectAsStateWithLifecycle()
    val temps by m.temps.collectAsStateWithLifecycle()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (s.conn == Conn.KLIPPY_DOWN) item {
            Banner(stringResource(R.string.st_klippy), s.message) {
                Row {
                    TextButton({ m.send("printer.restart") }) { Text(stringResource(R.string.restart)) }
                    TextButton({ m.send("printer.firmware_restart") }) { Text(stringResource(R.string.fw_restart)) }
                }
            }
        }
        if (s.ready && s.afcError) item { Banner(stringResource(R.string.al_afc), s.afcMessage) }
        if (s.ready && s.job == "error") item { Banner(stringResource(R.string.st_error), s.jobMessage) }
        val cam = cams.firstOrNull { it.stream.isNotEmpty() }
        if (cam != null || s.leds.isNotEmpty()) item(key = "cam") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (cam != null) CameraView(m, cam)
                if (s.leds.isNotEmpty()) LightButtons(m, s)
            }
        }
        item { JobCard(m, s) }
        if (s.heaters.isNotEmpty()) item { TempCard(m, s, temps) }
        if (s.ready) item { TuneCard(m, s) }
        if (s.fans.any { it.settable }) item { FanCard(m, s) }
    }
}

/** One toggle per light, right under the picture they change. */
@Composable
private fun LightButtons(m: Moonraker, s: PrinterState) = Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    s.leds.forEach { l ->
        FilterChip(
            l.on, { m.gcode("SET_LED LED=${l.name} WHITE=${if (l.on) 0 else 1}") },
            { Text(when (l.name) { "case" -> stringResource(R.string.led_case); "hotend" -> stringResource(R.string.led_hotend); else -> prettyName(l.name) }, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            Modifier.weight(1f).height(44.dp), enabled = s.ready, leadingIcon = { Ic(R.drawable.ic_lightbulb, tint = if (l.on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline) },
        )
    }
}

@Composable
private fun JobCard(m: Moonraker, s: PrinterState) {
    val ctx = LocalContext.current
    var ask by remember { mutableStateOf("") }
    Section {
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            if (s.file.isNotEmpty()) Thumb(m, s.meta?.thumb, 76.dp)
            Column(Modifier.weight(1f)) {
                Text(stateText(ctx, s), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                if (s.file.isNotEmpty()) Text(s.file.substringAfterLast('/'), maxLines = 2, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (s.active || s.job == "complete") Text("${(s.progress * 100).toInt()}%", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        }
        if (s.active) {
            LinearProgressIndicator({ s.progress.toFloat() }, Modifier.fillMaxWidth().height(8.dp).clip(CircleShape), drawStopIndicator = {})
            Row(Modifier.fillMaxWidth()) {
                Stat(R.string.layer, if (s.layers > 0) "${s.layer}/${s.layers}" else "${s.layer}", Modifier.weight(1f))
                Stat(R.string.printed_time, duration(ctx, s.printDuration), Modifier.weight(1f))
                Stat(R.string.remaining, s.remaining?.let { duration(ctx, it) } ?: "—", Modifier.weight(1f))
                Stat(R.string.finish, s.remaining?.let { clock(it) } ?: "—", Modifier.weight(1f))
            }
            Row(Modifier.fillMaxWidth()) {
                Stat(R.string.speed, "${fmt(s.velocity, 0)} ${stringResource(R.string.unit_mms)}", Modifier.weight(1f))
                Stat(R.string.flow, "${fmt(s.volumetric)} ${stringResource(R.string.unit_mm3s)}", Modifier.weight(1f))
                Stat(R.string.t_filament, "${fmt(s.filamentUsed / 1000, 2)} ${stringResource(R.string.unit_m)}", Modifier.weight(1f))
            }
            Row(Modifier.fillMaxWidth()) {
                Stat(R.string.estimate, s.estimate?.let { duration(ctx, it) } ?: "—", Modifier.weight(1f))
                Stat(R.string.by_slicer, s.slicerLeft?.let { duration(ctx, it) } ?: "—", Modifier.weight(1f))
                Stat(R.string.total_time, duration(ctx, s.totalDuration), Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (s.paused) Button({ m.send("printer.print.resume") }, Modifier.weight(1f), enabled = s.ready) {
                    Ic(R.drawable.ic_play_arrow); Text(stringResource(R.string.resume))
                } else Button({ ask = "pause" }, Modifier.weight(1f), enabled = s.ready) {
                    Ic(R.drawable.ic_pause); Text(stringResource(R.string.pause))
                }
                OutlinedButton({ ask = "cancel" }, Modifier.weight(1f), enabled = s.ready) {
                    Ic(R.drawable.ic_stop); Text(stringResource(R.string.cancel_print))
                }
            }
            if (s.objects.size > 1) TextButton({ ask = "objects" }, enabled = s.ready) { Text(stringResource(R.string.exclude_object)) }
        } else if (s.file.isNotEmpty() && s.ready && s.job != "standby") {
            Text("${duration(ctx, s.printDuration)} · ${fmt(s.filamentUsed / 1000)} ${stringResource(R.string.unit_m)}", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    when (ask) {
        "pause" -> Confirm(stringResource(R.string.pause_q), "", stringResource(R.string.pause), onDismiss = { ask = "" }) { m.send("printer.print.pause") }
        "cancel" -> Confirm(stringResource(R.string.cancel_q), stringResource(R.string.cancel_text), stringResource(R.string.cancel_print), danger = true, onDismiss = { ask = "" }) { m.send("printer.print.cancel") }
        "objects" -> ObjectsDialog(m, s) { ask = "" }
    }
}

@Composable
private fun Stat(label: Int, value: String, modifier: Modifier) = Column(modifier) {
    Text(stringResource(label), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(value, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
}

@Composable
private fun ObjectsDialog(m: Moonraker, s: PrinterState, onDismiss: () -> Unit) {
    var pick by remember { mutableStateOf<String?>(null) }
    pick?.let { o ->
        Confirm(stringResource(R.string.exclude_q), o, stringResource(R.string.exclude), danger = true, onDismiss = { pick = null }) {
            onDismiss(); m.gcode("EXCLUDE_OBJECT NAME=$o")
        }
        return
    }
    AlertDialog(
        onDismissRequest = onDismiss, title = { Text(stringResource(R.string.exclude_object)) },
        text = {
            LazyColumn {
                items(s.objects) { o ->
                    val gone = o in s.excluded
                    Row(Modifier.fillMaxWidth().clickable(enabled = !gone) { pick = o }.padding(vertical = 12.dp)) {
                        Text(o, Modifier.weight(1f), color = if (gone) MaterialTheme.colorScheme.outline else Color.Unspecified)
                        Text(when { gone -> stringResource(R.string.excluded); o == s.currentObject -> stringResource(R.string.now_printing); else -> "" },
                            style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text(stringResource(R.string.back)) } },
    )
}

@Composable
fun heaterName(h: Heater): String = when (h.name) {
    "extruder" -> stringResource(R.string.nozzle)
    "heater_bed" -> stringResource(R.string.bed)
    "chamber" -> stringResource(R.string.chamber)
    else -> prettyName(h.name)
}

@Composable
private fun TempCard(m: Moonraker, s: PrinterState, temps: List<TempSample>) {
    var edit by remember { mutableStateOf<Heater?>(null) }
    var all by remember { mutableStateOf(false) }
    val c = seriesColors()
    Section(R.string.temperatures) {
        val main = s.heaters.filter { it.target != null || it.name == "chamber" }
        val rest = s.heaters - main.toSet()
        (if (all) main + rest else main).forEach { h ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                val dot = when (h.key) { "extruder" -> c.nozzle; "heater_bed" -> c.bed; else -> Color.Transparent }
                Box(Modifier.size(10.dp).background(dot, CircleShape))
                Text(heaterName(h), Modifier.weight(1f).padding(start = 10.dp))
                Text("${fmt(h.temp)}°", fontWeight = FontWeight.SemiBold)
                if (h.target != null) TextButton({ edit = h }, enabled = s.ready) {
                    Text(if (h.target > 0) "→ ${h.target.roundToInt()}°" else stringResource(R.string.off))
                }
            }
        }
        if (temps.size > 2) TempChart(temps)
        if (rest.isNotEmpty()) TextButton({ all = !all }) { Text(stringResource(if (all) R.string.less else R.string.more_sensors)) }
    }
    edit?.let { h ->
        val bed = h.key == "heater_bed"
        NumberDialog(
            heaterName(h), (h.target ?: 0.0).roundToInt().toString(), "°C", if (bed) 110.0 else 300.0,
            if (bed) listOf(0, 60, 75, 80) else listOf(0, 140, 220, 245), { edit = null },
        ) { m.gcode("SET_HEATER_TEMPERATURE HEATER=${h.name} TARGET=${it.roundToInt()}") }
    }
}

/** Last 15 minutes, nozzle and bed on one °C axis. Touch to read values at a moment. */
@Composable
fun TempChart(data: List<TempSample>) {
    val c = seriesColors()
    val grid = MaterialTheme.colorScheme.outlineVariant
    val ink = MaterialTheme.colorScheme.onSurfaceVariant
    val surface = MaterialTheme.colorScheme.surfaceContainer
    var touch by remember { mutableStateOf<Float?>(null) }
    val top = (ceil((data.maxOf { maxOf(it.nozzle, it.bed) } + 5) / 50) * 50).coerceAtLeast(50f)
    val t1 = data.last().t
    val t0 = minOf(data.first().t, t1 - 60_000)
    fun frac(t: Long) = (t - t0).toFloat() / (t1 - t0)
    val sel = touch?.let { f -> data.minBy { abs(frac(it.t) - f) } }
    val desc = stringResource(R.string.chart_desc)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        val shown = sel ?: data.last()
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Legend(c.nozzle, stringResource(R.string.nozzle), shown.nozzle)
            Legend(c.bed, stringResource(R.string.bed), shown.bed)
            Spacer(Modifier.weight(1f))
            val ago = ((t1 - shown.t) / 60_000).toInt()
            Text(if (ago == 0) stringResource(R.string.now) else stringResource(R.string.min_ago, ago), style = MaterialTheme.typography.labelSmall, color = ink)
        }
        Row(Modifier.height(120.dp)) {
            Column(Modifier.fillMaxHeight().width(34.dp), verticalArrangement = Arrangement.SpaceBetween) {
                listOf(top, top / 2, 0f).forEach { Text("${it.roundToInt()}°", style = MaterialTheme.typography.labelSmall, color = ink) }
            }
            Canvas(Modifier.weight(1f).fillMaxHeight().padding(vertical = 7.dp).pointerInput(Unit) {
                awaitEachGesture {
                    var p = awaitFirstDown()
                    while (p.pressed) {
                        touch = (p.position.x / size.width).coerceIn(0f, 1f)
                        p = awaitPointerEvent().changes.first()
                    }
                    touch = null
                }
            }.semantics(desc)) {
                for (i in 0..2) drawLine(grid, Offset(0f, size.height * i / 2), Offset(size.width, size.height * i / 2), 1f)
                fun line(v: (TempSample) -> Float, col: Color) {
                    val path = Path()
                    data.forEachIndexed { i, d ->
                        val x = frac(d.t) * size.width
                        val y = size.height * (1 - v(d) / top)
                        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                    }
                    drawPath(path, col, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                    sel?.let {
                        val at = Offset(frac(it.t) * size.width, size.height * (1 - v(it) / top))
                        drawCircle(surface, 6.dp.toPx(), at)
                        drawCircle(col, 4.dp.toPx(), at)
                    }
                }
                sel?.let { drawLine(ink, Offset(frac(it.t) * size.width, 0f), Offset(frac(it.t) * size.width, size.height), 1f) }
                line({ it.bed }, c.bed)
                line({ it.nozzle }, c.nozzle)
            }
        }
    }
}

private fun Modifier.semantics(desc: String) = this.semantics { contentDescription = desc }

@Composable
private fun Legend(color: Color, name: String, v: Float) = Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
    Box(Modifier.size(12.dp, 3.dp).background(color, CircleShape))
    Text("$name ${v.roundToInt()}°", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun TuneCard(m: Moonraker, s: PrinterState) = Section(R.string.tuning) {
    ValueSlider(stringResource(R.string.speed), s.speed * 100, 10f..200f, "%") { m.gcode("M220 S$it") }
    ValueSlider(stringResource(R.string.flow), s.flow * 100, 80f..120f, "%") { m.gcode("M221 S$it") }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("${stringResource(R.string.z_offset)}: ${fmt(s.zOffset, 3)}", Modifier.weight(1f))
        FilledTonalButton({ m.gcode("SET_GCODE_OFFSET Z_ADJUST=-0.02 MOVE=1") }, enabled = s.allHomed) { Text("−0.02") }
        Spacer(Modifier.width(8.dp))
        FilledTonalButton({ m.gcode("SET_GCODE_OFFSET Z_ADJUST=0.02 MOVE=1") }, enabled = s.allHomed) { Text("+0.02") }
    }
}

/** Slider that sends only when released and otherwise follows the printer. */
@Composable
fun ValueSlider(label: String, value: Double, range: ClosedFloatingPointRange<Float>, unit: String, enabled: Boolean = true, onSet: (Int) -> Unit) {
    var drag by remember { mutableStateOf<Float?>(null) }
    val v = drag ?: value.toFloat()
    Column {
        Row {
            Text(label, Modifier.weight(1f))
            Text("${v.roundToInt()}$unit", fontWeight = FontWeight.SemiBold)
        }
        Slider(v.coerceIn(range), { drag = it }, Modifier.height(36.dp), enabled, range,
            onValueChangeFinished = { drag?.let { onSet(it.roundToInt()) }; drag = null })
    }
}

@Composable
private fun FanCard(m: Moonraker, s: PrinterState) = Section(R.string.fans) {
    s.fans.filter { it.settable }.forEach { f ->
        ValueSlider(
            when (f.name) { "fan" -> stringResource(R.string.fan_part); "aux_fan" -> stringResource(R.string.fan_aux); "case_fan" -> stringResource(R.string.fan_case); else -> prettyName(f.name) },
            f.speed * 100, 0f..100f, "%", s.ready,
        ) { p -> m.gcode(if (f.key == "fan") "M106 S${(p * 2.55).roundToInt()}" else "SET_FAN_SPEED FAN=${f.name} SPEED=${p / 100.0}") }
    }
}
