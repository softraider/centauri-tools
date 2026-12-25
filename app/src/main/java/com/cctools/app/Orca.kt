package com.cctools.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

enum class OrcaFail { OFFLINE, TOKEN, CHANGED, BAD_GCODE, STOCK, API }
class OrcaException(val fail: OrcaFail, message: String = "") : IOException(message)

data class OrcaFilament(val slot: Int, val preset: String, val type: String, val color: String)
data class OrcaPlate(val index: Int, val name: String, val objects: List<Pair<Int, String>>, val sliced: Boolean, val slots: List<Int>)
data class SliceInfo(val seconds: Double, val grams: Double, val warnings: List<String>)
enum class OrcaStep { SLICING, FETCHING, SENDING }

data class OrcaState(
    val loaded: Boolean = false, val fail: OrcaException? = null,
    val project: String = "", val dirty: Boolean = false, val current: Int = 0,
    val plates: List<OrcaPlate> = emptyList(), val filaments: List<OrcaFilament> = emptyList(),
    val slice: SliceInfo? = null, val step: OrcaStep? = null, val percent: Int = 0,
) {
    val plate get() = plates.firstOrNull { it.index == current }
}

fun parsePlates(plates: JSONObject, objects: JSONObject): List<OrcaPlate> {
    val slot = objects.optJSONArray("objects").objects().associate { it.optInt("id") to ((it.optJSONObject("config")?.str("extruder")?.toIntOrNull() ?: 0).coerceAtLeast(1)) }
    return plates.optJSONArray("plates").objects().map { p ->
        val ids = p.optJSONArray("objects").objects().map { it.optInt("id") to it.str("name") }
        OrcaPlate(p.optInt("index"), p.str("name"), ids, p.bool("slice_result_valid"), ids.mapNotNull { slot[it.first] }.distinct().sorted())
    }
}

/** What the G-code itself says: filament slots it prints with (from 1), and a stock-firmware command if there is one. */
data class GcodeCheck(val slots: List<Int>, val stock: String?, val replaced: Int, val toolTemps: Boolean)

private val TOOL_ARG = Regex("^(PRINT_START\\b.*\\bTOOL=)\\d+")
private val TOOL_LINE = Regex("^T\\d+\\b")
private val TOOL_TEMP = Regex("^M10[49]\\b[^;]*\\bT\\d")
private val STOCK_CMD = Regex("^\\s*(M729|M8213)\\b")

/** Copies G-code, pointing its single tool at CANVAS lane [tool] when that is not null. */
fun retool(src: File, dst: File, tool: Int?): GcodeCheck {
    var slots = emptyList<Int>()
    var stock: String? = null
    var start = 0; var change = 0; var temps = false
    dst.bufferedWriter().use { out ->
        src.forEachLine { l ->
            var line = l
            when (l.firstOrNull()) {
                ';' -> if (slots.isEmpty() && l.startsWith("; filament: ")) slots = l.removePrefix("; filament: ").split(',').mapNotNull { it.trim().toIntOrNull() }
                'P' -> if (TOOL_ARG.containsMatchIn(l)) { start++; if (tool != null) line = TOOL_ARG.replace(l) { "${it.groupValues[1]}$tool" } }
                'T' -> if (TOOL_LINE.containsMatchIn(l)) { change++; if (tool != null) line = TOOL_LINE.replace(l, "T$tool") }
                'M', ' ', '\t' -> {
                    if (stock == null) stock = STOCK_CMD.find(l)?.groupValues?.get(1)
                    if (!temps) temps = TOOL_TEMP.containsMatchIn(l)
                }
            }
            out.write(line); out.write("\n")
        }
    }
    return GcodeCheck(slots, stock, minOf(start, change), temps)
}

/** File name on the printer; the same plate always overwrites its own file. */
fun plateFile(project: String, plate: Int, type: String): String {
    val base = project.ifEmpty { "orca" }.replace(Regex("[^\\p{L}\\p{N}._ -]"), "_").trim().take(80)
    return "${base}_plate${plate + 1}${if (type.isEmpty()) "" else "_$type"}.gcode"
}

/** OrcaSlicer Remote API (OrcaSlicer MCP build). Works on whatever plate is current in the Orca window. */
class Orca(private val base: HttpUrl, private val token: String, private val dir: File) {
    val state = MutableStateFlow(OrcaState())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    private val client = http.newBuilder().readTimeout(60, TimeUnit.SECONDS).build()

    fun close() = scope.cancel()

    private fun <T> request(method: String, path: String, body: JSONObject? = null, query: Map<String, String> = emptyMap(), read: (Response) -> T): T {
        val url = base.newBuilder().addPathSegments("api/v1/$path").apply { query.forEach { (k, v) -> addQueryParameter(k, v) } }.build()
        val b = if (method == "GET") null else (body?.toString() ?: "").toRequestBody("application/json".toMediaType())
        val resp = try { client.newCall(Request.Builder().url(url).header("X-Api-Token", token).method(method, b).build()).execute() }
            catch (e: IOException) { throw OrcaException(OrcaFail.OFFLINE, e.message ?: "") }
        return resp.use {
            if (it.code == 401) throw OrcaException(OrcaFail.TOKEN)
            if (!it.isSuccessful) {
                val j = try { JSONObject(it.body.string()) } catch (_: org.json.JSONException) { JSONObject() }
                throw OrcaException(OrcaFail.API, listOf(j.str("error"), j.str("detail")).filter { s -> s.isNotEmpty() }.joinToString(": ").ifEmpty { "HTTP ${it.code}" })
            }
            try { read(it) } catch (e: OrcaException) { throw e } catch (e: IOException) { throw OrcaException(OrcaFail.OFFLINE, e.message ?: "") }
        }
    }
    private fun json(method: String, path: String, body: JSONObject? = null) = request(method, path, body) {
        try { JSONObject(it.body.string()) } catch (_: org.json.JSONException) { throw OrcaException(OrcaFail.API, "JSON") }
    }

    private fun load() {
        val st = json("GET", "status")
        val pl = json("GET", "plates")
        val plates = parsePlates(pl, json("GET", "objects"))
        val fil = json("GET", "filaments").optJSONArray("filaments").objects().map { OrcaFilament(it.optInt("index") + 1, it.str("preset"), it.str("filament_type"), it.str("colour")) }
        val current = pl.optInt("current")
        val slice = if (plates.firstOrNull { it.index == current }?.sliced == true) parseSlice(json("GET", "slice/status")) else null
        state.update { it.copy(loaded = true, fail = null, project = st.str("project_name"), dirty = st.bool("project_dirty"), current = current, plates = plates, filaments = fil, slice = slice) }
    }

    private fun parseSlice(j: JSONObject): SliceInfo? {
        val s = j.optJSONObject("stats") ?: return null
        if (j.str("state") != "done") return null
        val w = j.optJSONArray("warnings").objects().map { it.str("text").ifEmpty { it.str("message") } }
            .flatMap { it.lines() }.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        return SliceInfo(s.dbl("estimated_time_seconds"), s.dbl("filament_used_g"), w)
    }

    /** Polled while the tab is open; skipped while something longer runs. */
    suspend fun refresh() = withContext(Dispatchers.IO) {
        if (!lock.tryLock()) return@withContext
        try { load() } catch (e: OrcaException) { state.update { it.copy(fail = e) } } finally { lock.unlock() }
    }

    /** Picture of the current plate. */
    suspend fun picture(plate: Int): Bitmap? = withContext(Dispatchers.IO) {
        lock.withLock {
            try {
                if (json("GET", "plates").optInt("current") != plate) return@withLock null
                request("GET", "plate/render", query = mapOf("view" to "editor", "angle" to "iso", "width" to "900", "height" to "600")) { r -> r.body.bytes().let { BitmapFactory.decodeByteArray(it, 0, it.size) } }
            } catch (_: OrcaException) { null }
        }
    }

    private fun work(step: OrcaStep?, onFail: (OrcaException) -> Unit, f: suspend () -> Unit) = scope.launch {
        lock.withLock {
            if (step != null) state.update { it.copy(step = step, percent = 0) }
            try { f(); load() }
            catch (e: OrcaException) { onFail(e) }
            catch (e: IOException) { onFail(OrcaException(OrcaFail.API, e.message ?: "")) }
            finally { state.update { it.copy(step = null) } }
        }
    }

    fun select(plate: Int, onFail: (OrcaException) -> Unit) = work(null, onFail) { json("POST", "plates/$plate/select") }

    /** Prints everything on the plate with another filament of the project. The project stays unsaved. */
    fun setFilament(plate: OrcaPlate, slot: Int, onFail: (OrcaException) -> Unit) = work(null, onFail) {
        plate.objects.map { it.first }.distinct().forEach { json("PUT", "objects/$it/config", JSONObject().put("extruder", slot)) }
    }

    fun slice(plate: Int, onFail: (OrcaException) -> Unit) = work(OrcaStep.SLICING, onFail) {
        json("POST", "plates/$plate/select")
        // Right after another slice Orca may refuse to start; one short pause clears it.
        val r = try { json("POST", "slice") } catch (e: OrcaException) { if ("slice_not_started" !in (e.message ?: "")) throw e; delay(1500); json("POST", "slice") }
        if (r.bool("already_valid")) return@work
        while (true) {
            delay(700)
            val s = json("GET", "slice/status")
            state.update { it.copy(percent = s.optInt("percent").coerceIn(0, 100)) }
            when (s.str("state")) {
                "done" -> return@work
                "error", "idle" -> throw OrcaException(OrcaFail.API, s.str("message").ifEmpty { s.str("state") })
            }
        }
    }

    private fun checkPlate(plate: OrcaPlate) {
        val p = json("GET", "plates")
        val now = p.optJSONArray("plates").objects().firstOrNull { it.optInt("index") == plate.index }
        val same = now != null && now.optJSONArray("objects").objects().map { it.optInt("id") } == plate.objects.map { it.first }
        if (p.optInt("current") != plate.index || !same || !now.bool("slice_result_valid")) throw OrcaException(OrcaFail.CHANGED)
    }

    /** Downloads the sliced plate, checks it, and points it at lane [tool] (null: as sliced). */
    fun fetch(plate: OrcaPlate, tool: Int?): File {
        dir.mkdirs()
        val raw = File(dir, "raw.gcode"); val out = File(dir, "plate.gcode")
        try {
            checkPlate(plate)
            request("GET", "gcode") { r -> raw.outputStream().use { r.body.byteStream().copyTo(it) } }
            checkPlate(plate)
            val c = retool(raw, out, tool)
            if (c.stock != null) throw OrcaException(OrcaFail.STOCK, c.stock)
            if (c.slots.isNotEmpty() && c.slots.sorted() != plate.slots) throw OrcaException(OrcaFail.API, "G-code: ${c.slots.sorted()}, plate: ${plate.slots}")
            if (tool != null && (c.slots.size != 1 || c.replaced == 0 || c.toolTemps)) throw OrcaException(OrcaFail.BAD_GCODE)
            return out
        } finally { raw.delete() }
    }

    /** Sends the plate to the printer and calls [onSent] with the file name. */
    fun send(m: Moonraker, plate: OrcaPlate, tool: Int?, type: String, onFail: (OrcaException) -> Unit, onSent: (String) -> Unit) = work(OrcaStep.FETCHING, onFail) {
        val name = plateFile(state.value.project, plate.index, type)
        val f = fetch(plate, tool)
        try {
            state.update { it.copy(step = OrcaStep.SENDING, percent = 0) }
            m.upload(name, "", f.length(), { f.inputStream() }) { p -> state.update { it.copy(percent = (p * 100).toInt()) } }
        } finally { f.delete() }
        onSent(name)
    }
}
