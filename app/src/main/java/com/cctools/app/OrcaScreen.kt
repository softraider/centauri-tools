package com.cctools.app

import android.graphics.Bitmap
import android.content.res.Resources
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import org.json.JSONObject

fun failText(res: Resources, e: OrcaException): String = when (e.fail) {
    OrcaFail.OFFLINE -> res.getString(R.string.o_offline)
    OrcaFail.TOKEN -> res.getString(R.string.o_token)
    OrcaFail.CHANGED -> res.getString(R.string.o_changed)
    OrcaFail.BAD_GCODE -> res.getString(R.string.o_bad_gcode)
    OrcaFail.STOCK -> res.getString(R.string.stock_text, e.message ?: "")
    OrcaFail.API -> "OrcaSlicer: ${e.message}"
}

/** One choice of a list; the whole row can be tapped. */
@Composable
private fun PickRow(selected: Boolean, enabled: Boolean, onClick: () -> Unit, content: @Composable RowScope.() -> Unit) =
    Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onClick).heightIn(min = 48.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        RadioButton(selected, null, enabled = enabled)
        content()
    }

fun Lane.has(tool: Int) = "T$tool" in map.split(',')

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OrcaScreen(o: Orca, m: Moonraker, s: PrinterState, spoolman: String, toast: (String) -> Unit, onStarted: () -> Unit) {
    val res = LocalResources.current
    val ctx = LocalContext.current
    val st by o.state.collectAsStateWithLifecycle()
    val owner = LocalLifecycleOwner.current
    val fail: (OrcaException) -> Unit = { toast(failText(res, it)) }
    LaunchedEffect(o) { owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { while (true) { o.refresh(); delay(3000) } } }

    val plate = st.plate
    val idle = st.step == null && st.fail == null
    // The lane is picked per plate; by default filament 1 of the project prints from T0, 2 from T1 and so on.
    var lane by remember(plate?.index, plate?.slots) { mutableStateOf(plate?.slots?.singleOrNull()?.minus(1)) }
    var ask by remember { mutableStateOf(false) }
    val key = plate?.let { p -> listOf(st.project, p.index, p.objects, p.slots, st.filaments.map { it.color }) }
    val picture by produceState<Bitmap?>(null, o, key) { value = null; if (plate != null && plate.objects.isNotEmpty()) value = o.picture(plate.index) }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        st.fail?.let { e -> item { Banner(failText(res, e), if (e.fail == OrcaFail.OFFLINE) stringResource(R.string.no_link_text) else "", error = e.fail != OrcaFail.OFFLINE) } }
        if (!st.loaded) { if (st.fail == null) item { Text(stringResource(R.string.loading), Modifier.padding(16.dp)) }; return@LazyColumn }
        item {
            Column {
                Text(st.project.ifEmpty { stringResource(R.string.o_untitled) }, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (st.dirty) Text(stringResource(R.string.o_unsaved), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    st.plates.forEach { p ->
                        FilterChip(p.index == st.current, { if (p.index != st.current) o.select(p.index, fail) }, { Text(p.name.ifEmpty { stringResource(R.string.o_plate, p.index + 1) }) }, enabled = idle)
                    }
                }
            }
        }
        if (plate == null || plate.objects.isEmpty()) { item { Text(stringResource(R.string.o_empty), Modifier.padding(16.dp)) }; return@LazyColumn }
        item {
            Section {
                Box(Modifier.fillMaxWidth().aspectRatio(1.5f).clip(MaterialTheme.shapes.medium), contentAlignment = Alignment.Center) {
                    picture?.let { Image(it.asImageBitmap(), stringResource(R.string.o_plate, plate.index + 1), Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
                        ?: Ic(R.drawable.ic_layers, tint = MaterialTheme.colorScheme.outline)
                }
                Text(plate.objects.groupingBy { it.second.removeSuffix(".stl") }.eachCount().entries.joinToString("\n") { (n, c) -> if (c > 1) "$c × $n" else n })
                val sl = st.slice
                Text(
                    if (plate.sliced && sl != null) "${duration(ctx, sl.seconds)} · ${fmt(sl.grams, 0)} ${stringResource(R.string.unit_g)}" else stringResource(R.string.o_not_sliced),
                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                )
                if (plate.sliced) sl?.warnings?.forEach { Text("⚠ $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
        item {
            Section(R.string.o_filament) {
                st.filaments.forEach { f ->
                    PickRow(plate.slots == listOf(f.slot), idle, { if (plate.slots != listOf(f.slot)) o.setFilament(plate, f.slot, fail) }) {
                        Swatch(f.color, 22.dp)
                        Text("${f.slot}. ${f.preset}", Modifier.weight(1f))
                    }
                }
                if (plate.slots.size > 1) Text(stringResource(R.string.o_multi, plate.slots.joinToString()), color = MaterialTheme.colorScheme.onSurfaceVariant)
                else if (s.lanes.isNotEmpty()) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Text(stringResource(R.string.o_lane), fontWeight = FontWeight.SemiBold)
                    s.lanes.forEachIndexed { i, l ->
                        val tool = (0..15).firstOrNull { l.has(it) } ?: i
                        val present = l.prep || l.load
                        PickRow(lane == tool, idle, { lane = tool }) {
                            Swatch(if (present) l.color else "", 22.dp)
                            Text(prettyName(l.name), Modifier.weight(1f))
                            Text(if (present) l.filamentName.ifEmpty { l.material }.ifEmpty { stringResource(R.string.unknown_filament) } else stringResource(R.string.empty), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                st.step?.let { step ->
                    Text(when (step) {
                        OrcaStep.SLICING -> stringResource(R.string.o_slicing, st.percent)
                        OrcaStep.FETCHING -> stringResource(R.string.o_fetching)
                        OrcaStep.SENDING -> stringResource(R.string.o_sending, st.percent)
                    })
                    LinearProgressIndicator({ st.percent / 100f }, Modifier.fillMaxWidth().height(6.dp).clip(CircleShape), drawStopIndicator = {})
                }
                if (plate.sliced) Button({ ask = true }, Modifier.fillMaxWidth().height(52.dp), enabled = idle) { Ic(R.drawable.ic_print); Spacer(Modifier.width(8.dp)); Text(stringResource(R.string.o_print)) }
                else Button({ o.slice(plate.index, fail) }, Modifier.fillMaxWidth().height(52.dp), enabled = idle) { Ic(R.drawable.ic_layers); Spacer(Modifier.width(8.dp)); Text(stringResource(R.string.o_slice)) }
            }
        }
    }
    if (ask && plate != null) ModalBottomSheet({ ask = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        val tools = if (plate.slots.size == 1) listOf(plate.slots[0] to (lane ?: (plate.slots[0] - 1))) else plate.slots.map { it to it - 1 }
        OrcaPrintSheet(m, s, st, plate, tools, spoolman) { start ->
            ask = false
            val type = plate.slots.mapNotNull { n -> st.filaments.firstOrNull { it.slot == n }?.type }.distinct().joinToString("-")
            val own = plate.slots.singleOrNull()?.minus(1)
            o.send(m, plate, lane.takeIf { own != null && it != own }, type, fail) { name ->
                // The upload takes a while: look at the printer again right before starting.
                val now = m.state.value
                if (!start) toast(res.getString(R.string.o_sent, name))
                else if (now.ready && !now.active && !now.busy) {
                    m.send("printer.print.start", JSONObject().put("filename", name))
                    toast(res.getString(R.string.o_started)); onStarted()
                } else toast(res.getString(R.string.o_not_free))
            }
        }
    }
}

/** Last check before printing. [tools]: filament slot of the project to the tool (lane) that will feed it. */
@Composable
fun OrcaPrintSheet(m: Moonraker, s: PrinterState, st: OrcaState, plate: OrcaPlate, tools: List<Pair<Int, Int>>, spoolman: String, onSend: (Boolean) -> Unit) {
    var clear by remember { mutableStateOf(false) }
    var anyway by remember { mutableStateOf(false) }
    var pick by remember { mutableStateOf<Lane?>(null) }
    val spools by produceState(emptyList<Spool>(), spoolman) { if (spoolman.isNotEmpty()) try { value = Spoolman.spools(spoolman) } catch (_: java.io.IOException) {} catch (_: org.json.JSONException) {} }
    Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.o_print_q, plate.index + 1), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        var empty = false
        var doubt = false
        if (s.lanes.isNotEmpty()) tools.forEach { (slot, tool) ->
            val f = st.filaments.firstOrNull { it.slot == slot }
            val l = s.lanes.firstOrNull { it.has(tool) }
            Text("${f?.preset ?: "#$slot"} → ${l?.let { prettyName(it.name) } ?: "T$tool"}")
            when {
                l == null || !(l.prep || l.load) -> { empty = true; Banner(stringResource(R.string.o_lane_empty, l?.let { prettyName(it.name) } ?: "T$tool"), "") }
                l.spoolId == null || (f != null && l.material.isNotEmpty() && !l.material.equals(f.type, true)) -> {
                    doubt = true
                    val mismatch = f != null && l.material.isNotEmpty() && !l.material.equals(f.type, true)
                    Banner(if (mismatch) stringResource(R.string.o_lane_mismatch, prettyName(l.name), l.material, f.type) else stringResource(R.string.o_lane_nospool, prettyName(l.name)), "", error = mismatch) {
                        if (spools.isNotEmpty()) TextButton({ pick = l }, enabled = s.ready && !s.active && !s.busy) { Text(stringResource(R.string.assign_spool)) }
                    }
                }
            }
        }
        CheckRow(stringResource(R.string.plate_clear), clear) { clear = it }
        if (doubt) CheckRow(stringResource(R.string.o_anyway), anyway) { anyway = it }
        Button({ onSend(true) }, Modifier.fillMaxWidth().height(52.dp), enabled = clear && !empty && (!doubt || anyway) && s.ready && !s.active && !s.busy) {
            Ic(R.drawable.ic_print); Spacer(Modifier.width(8.dp)); Text(stringResource(R.string.print))
        }
        if (s.active || s.busy) Text(stringResource(R.string.printer_busy), color = MaterialTheme.colorScheme.onSurfaceVariant)
        TextButton({ onSend(false) }, Modifier.fillMaxWidth(), enabled = s.conn == Conn.READY || s.conn == Conn.KLIPPY_DOWN) { Text(stringResource(R.string.o_send_only)) }
    }
    pick?.let { l -> SpoolPicker(m, l, spools) { pick = null } }
}
