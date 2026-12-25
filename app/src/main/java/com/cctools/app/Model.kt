package com.cctools.app

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.max

enum class Conn { OFFLINE, CONNECTING, KLIPPY_DOWN, READY }

data class Heater(val key: String, val name: String, val temp: Double, val target: Double?)
data class Fan(val key: String, val name: String, val speed: Double, val settable: Boolean)
data class Led(val name: String, val on: Boolean)
data class Lane(
    val name: String, val map: String, val material: String, val color: String,
    val filamentName: String, val vendor: String, val spoolId: Int?, val weight: Double,
    val prep: Boolean, val load: Boolean, val toolLoaded: Boolean, val status: String, val temp: Int?,
)
data class TempSample(val t: Long, val nozzle: Float, val bed: Float)
data class Webcam(val name: String, val stream: String, val snapshot: String)

data class JobMeta(
    val file: String, val estimated: Double, val layers: Int, val layerHeight: Double, val firstLayerHeight: Double,
    val filamentMm: Double, val filamentG: Double, val filamentType: String,
    val startByte: Long, val endByte: Long, val thumb: String?, val tools: List<Int>,
)

data class PrinterState(
    val conn: Conn = Conn.OFFLINE,
    val message: String = "",
    val job: String = "standby",
    val file: String = "",
    val jobMessage: String = "",
    val layer: Int = 0,
    val layers: Int = 0,
    val progress: Double = 0.0,
    val printDuration: Double = 0.0,
    val remaining: Double? = null,
    val filamentUsed: Double = 0.0,
    val totalDuration: Double = 0.0, val estimate: Double? = null, val slicerLeft: Double? = null,
    val velocity: Double = 0.0, val volumetric: Double = 0.0,
    val heaters: List<Heater> = emptyList(),
    val fans: List<Fan> = emptyList(),
    val leds: List<Led> = emptyList(),
    val x: Double = 0.0, val y: Double = 0.0, val z: Double = 0.0,
    val homed: String = "",
    val speed: Double = 1.0, val flow: Double = 1.0, val zOffset: Double = 0.0,
    val busy: Boolean = false,
    val lanes: List<Lane> = emptyList(),
    val hasAfc: Boolean = false,
    val afcError: Boolean = false, val afcMessage: String = "", val afcState: String = "",
    val macros: List<String> = emptyList(),
    val objects: List<String> = emptyList(), val excluded: Set<String> = emptySet(), val currentObject: String? = null,
    val meta: JobMeta? = null,
) {
    val printing get() = job == "printing"
    val paused get() = job == "paused"
    val active get() = printing || paused
    val ready get() = conn == Conn.READY
    val allHomed get() = "xyz".all { it in homed }
    val nozzle get() = heaters.firstOrNull { it.key == "extruder" }
    val bed get() = heaters.firstOrNull { it.key == "heater_bed" }
}

fun JSONObject.str(k: String, def: String = ""): String = if (isNull(k)) def else optString(k, def)
fun JSONObject.dbl(k: String, def: Double = 0.0): Double = if (isNull(k)) def else optDouble(k, def).let { if (it.isNaN()) def else it }
fun JSONObject.bool(k: String): Boolean = when (val v = opt(k)) {
    is Boolean -> v
    is Number -> v.toDouble() != 0.0
    is String -> v.equals("true", true)
    else -> false
}
fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }
fun JSONArray?.strings(): List<String> = if (this == null) emptyList() else (0 until length()).map { optString(it) }

fun prettyName(s: String) = s.replace('_', ' ').replaceFirstChar { it.uppercase() }

/** Which printer objects the app listens to, out of everything Klipper reports. */
fun wantedObjects(all: List<String>): List<String> {
    val fixed = setOf(
        "webhooks", "print_stats", "virtual_sdcard", "toolhead", "gcode_move", "extruder", "heater_bed",
        "idle_timeout", "exclude_object", "fan", "AFC", "motion_report",
    )
    val prefixes = listOf("fan_generic ", "heater_fan ", "temperature_fan ", "temperature_sensor ", "heater_generic ", "led ")
    // AFC reports the same lane under several types (AFC_lane, AFC_stepper, AFC_canvas_lane); one of them is enough.
    val lanes = all.filter(::isLane).distinctBy { it.substringAfter(' ') }.toSet()
    return all.filter { o -> o in fixed || prefixes.any { o.startsWith(it) } || o in lanes }
}

private fun isLane(o: String): Boolean {
    val type = o.substringBefore(' ', "")
    return type.startsWith("AFC_") && (type.endsWith("_lane") || type == "AFC_stepper")
}

fun parseMeta(file: String, m: JSONObject): JobMeta {
    val dir = file.substringBeforeLast('/', "")
    val best = m.optJSONArray("thumbnails").objects().maxByOrNull { it.optInt("width") }?.str("relative_path")
    val tools = m.optJSONArray("referenced_tools")?.let { a -> (0 until a.length()).map { a.optInt(it) } } ?: emptyList()
    return JobMeta(
        file, m.dbl("estimated_time"), m.optInt("layer_count"), m.dbl("layer_height"), m.dbl("first_layer_height"),
        m.dbl("filament_total"), m.dbl("filament_weight_total"), m.str("filament_type"),
        m.optLong("gcode_start_byte"), m.optLong("gcode_end_byte"),
        best?.takeIf { it.isNotEmpty() }?.let { if (dir.isEmpty()) it else "$dir/$it" }, tools,
    )
}

/** Time left in seconds, worked out the way Mainsail does it, so the app and the web page show the same numbers. */
data class TimeLeft(val estimate: Double?, val slicer: Double?) {
    /** Mainsail's finish time weighs file progress, filament and slicer equally; [parts] is how many of the first two are known. */
    fun combined(parts: Int): Double? = when {
        estimate != null && slicer != null -> (estimate * parts + slicer) / (parts + 1)
        else -> estimate ?: slicer
    }
}

fun timeLeft(progress: Double, printed: Double, usedMm: Double, totalMm: Double, slicerTotal: Double): Pair<TimeLeft, Double?> {
    fun by(done: Double) = if (printed > 0 && done > 0) max(0.0, printed / done.coerceAtMost(1.0) - printed) else null
    val known = listOfNotNull(by(progress), if (totalMm > 0) by(usedMm / totalMm) else null)
    val slicer = if (slicerTotal > 0) max(0.0, slicerTotal - printed) else null
    // In the first seconds the extrapolations swing by hours, so only the slicer is used until then.
    val steady = known.isNotEmpty() && (progress > 0.005 || slicer == null)
    val t = TimeLeft(if (steady) known.average() else null, slicer)
    return t to t.combined(known.size)
}

/** Area of 1.75 mm filament: turns extruder speed into volumetric flow. */
private const val FILAMENT_AREA = Math.PI * 1.75 * 1.75 / 4

/** Builds the typed state from merged Klipper status objects. */
fun buildState(conn: Conn, message: String, o: Map<String, JSONObject>, all: List<String>, meta: JobMeta?): PrinterState {
    val ps = o["print_stats"] ?: JSONObject()
    val sd = o["virtual_sdcard"] ?: JSONObject()
    val th = o["toolhead"] ?: JSONObject()
    val gm = o["gcode_move"] ?: JSONObject()
    val info = ps.optJSONObject("info") ?: JSONObject()
    val file = ps.str("filename")
    val m = meta?.takeIf { it.file == file }
    val pos = gm.optJSONArray("gcode_position") ?: th.optJSONArray("position")
    val z = pos?.optDouble(2, 0.0) ?: 0.0
    val job = ps.str("state", "standby")

    var progress = sd.dbl("progress")
    if (m != null && m.endByte > m.startByte && sd.has("file_position")) {
        progress = ((sd.dbl("file_position") - m.startByte) / (m.endByte - m.startByte)).coerceIn(0.0, 1.0)
    }
    if (job == "complete") progress = 1.0
    val printed = ps.dbl("print_duration")
    val layers = info.optInt("total_layer").takeIf { it > 0 } ?: m?.layers ?: 0
    val layer = info.optInt("current_layer").takeIf { it > 0 } ?: if (m != null && m.layerHeight > 0 && printed > 0 && job != "standby")
        (((z - m.firstLayerHeight) / m.layerHeight) + 1).let { Math.round(it).toInt() }.coerceIn(0, max(layers, 0)) else 0

    val heaters = mutableListOf<Heater>()
    val fans = mutableListOf<Fan>()
    val leds = mutableListOf<Led>()
    val lanes = mutableListOf<Lane>()
    for ((k, v) in o) {
        val name = k.substringAfter(' ', k)
        when {
            k == "extruder" || k == "heater_bed" || k.startsWith("heater_generic ") -> heaters += Heater(k, name, v.dbl("temperature"), v.dbl("target"))
            k.startsWith("temperature_sensor ") -> heaters += Heater(k, name, v.dbl("temperature"), null)
            k.startsWith("temperature_fan ") -> {
                heaters += Heater(k, name, v.dbl("temperature"), null)
                fans += Fan(k, name, v.dbl("speed"), false)
            }
            k == "fan" -> fans += Fan(k, name, v.dbl("speed"), true)
            k.startsWith("fan_generic ") -> fans += Fan(k, name, v.dbl("speed"), true)
            k.startsWith("heater_fan ") -> fans += Fan(k, name, v.dbl("speed"), false)
            k.startsWith("led ") -> {
                val c = v.optJSONArray("color_data")?.optJSONArray(0)
                leds += Led(name, c != null && (0 until c.length()).any { c.optDouble(it) > 0 })
            }
            isLane(k) -> lanes += Lane(
                name, v.optJSONArray("map")?.strings()?.joinToString(",") ?: v.str("map"), v.str("material"), v.str("color"),
                v.str("filament_name"), v.str("spool_vendor"),
                if (v.isNull("spool_id")) null else v.optInt("spool_id").takeIf { it > 0 },
                v.dbl("weight"), v.bool("prep"), v.bool("load"), v.bool("tool_loaded"), v.str("status"),
                v.dbl("extruder_temp").toInt().takeIf { it > 0 },
            )
        }
    }
    val order = listOf("extruder", "heater_bed")
    heaters.sortBy { h -> order.indexOf(h.key).let { if (it < 0) if (h.target != null) 5 else if (h.name == "chamber") 6 else 9 else it } }
    fans.sortBy { if (it.key == "fan") 0 else if (it.settable) 1 else 2 }
    lanes.sortBy { it.name }

    val used = ps.dbl("filament_used")
    val (left, combined) = if (job == "printing" || job == "paused") timeLeft(progress, printed, used, m?.filamentMm ?: 0.0, m?.estimated ?: 0.0) else TimeLeft(null, null) to null
    val motion = o["motion_report"] ?: JSONObject()
    val afc = o["AFC"]
    val ex = o["exclude_object"]
    return PrinterState(
        conn, message, job, file, ps.str("message"), layer, layers, progress, printed,
        combined, used, ps.dbl("total_duration"), left.estimate, left.slicer,
        motion.dbl("live_velocity"), max(0.0, motion.dbl("live_extruder_velocity") * FILAMENT_AREA), heaters, fans, leds,
        pos?.optDouble(0, 0.0) ?: 0.0, pos?.optDouble(1, 0.0) ?: 0.0, z, th.str("homed_axes"),
        gm.dbl("speed_factor", 1.0), gm.dbl("extrude_factor", 1.0), gm.optJSONArray("homing_origin")?.optDouble(2, 0.0) ?: 0.0,
        o["idle_timeout"]?.str("state") == "Printing",
        lanes, afc != null, afc?.bool("error_state") ?: false, afc?.optJSONObject("message")?.str("message") ?: "", afc?.str("current_state") ?: "",
        all.filter { it.startsWith("gcode_macro ") }.map { it.removePrefix("gcode_macro ") }.filter { !it.startsWith("_") }.sorted(),
        ex?.optJSONArray("objects").objects().map { it.str("name") },
        ex?.optJSONArray("excluded_objects").strings().toSet(),
        ex?.str("current_object")?.takeIf { it.isNotEmpty() }, m,
    )
}
