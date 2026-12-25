package com.cctools.app

import android.graphics.Bitmap
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okio.Buffer
import java.io.ByteArrayOutputStream
import java.util.concurrent.CopyOnWriteArrayList

/** OrcaSlicer Remote API stand-in; replies are shaped like those of build 2.5.4. */
class FakeOrca {
    val server = MockWebServer()
    val calls = CopyOnWriteArrayList<String>()
    @Volatile var current = 0
    val sliced = mutableSetOf(0)
    val slots = mutableMapOf(11 to 1, 12 to 1, 21 to 2)
    @Volatile var polls = 0
    @Volatile var extra = ""
    /** Plate that somebody selects in the Orca window while the G-code is being downloaded. */
    @Volatile var switchTo: Int? = null
    val url get() = "http://127.0.0.1:${server.port}"

    private fun plate(i: Int, objs: String) = """{"current":${i == current},"index":$i,"name":"","empty":false,"objects":[$objs],"slice_result_valid":${i in sliced}}"""
    fun gcode(): String { val s = if (current == 0) slots.getValue(11) else slots.getValue(21); return "; HEADER_BLOCK_START\n; filament: $s\n; T0 in a comment\nM104 S0\nPRINT_START EXTRUDER=250 BED=80 CHAMBER=0 TOOL=${s - 1}\nT${s - 1}\nM104 S250\n${extra}G1 X1 E1\n; machine_start_gcode = PRINT_START TOOL={initial_tool}\n" }
    private fun png() = ByteArrayOutputStream().also { Bitmap.createBitmap(90, 60, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF2E8B57.toInt()) }.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()

    fun start(): FakeOrca {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val p = request.url.encodedPath.removePrefix("/api/v1/")
                if (request.headers["X-Api-Token"] != "secret") return MockResponse.Builder().code(401).body("""{"error":"unauthorized"}""").build()
                if (request.method != "GET") calls += "${request.method} $p ${request.body?.utf8() ?: ""}".trim()
                val body = when {
                    p == "status" -> """{"project_name":"box-vent_x3_PETG","project_dirty":false}"""
                    p == "plates" -> """{"count":2,"current":$current,"plates":[${plate(0, """{"id":11,"name":"divider.stl"},{"id":12,"name":"divider.stl"}""")},${plate(1, """{"id":21,"name":"stopper.stl"}""")}]}"""
                    p == "objects" -> """{"objects":[${slots.entries.joinToString { """{"id":${it.key},"config":{"extruder":"${it.value}"}}""" }}]}"""
                    p == "filaments" -> """{"filaments":[{"index":0,"preset":"PETG CC1","filament_type":"PETG","colour":"#2E8B57"},{"index":1,"preset":"Elastan D100","filament_type":"TPU","colour":"#FFD600"}]}"""
                    p == "slice/status" -> if (current in sliced) """{"state":"done","percent":100,"stats":{"estimated_time_seconds":10558,"filament_used_g":69.2},"warnings":[{"text":"The bed is hot. Open the door."}]}"""
                        else if (polls++ < 2) """{"state":"slicing","percent":40}""" else { sliced += current; """{"state":"slicing","percent":99}""" }
                    p == "slice" -> { polls = 0; "{}" }
                    p.endsWith("/select") -> { current = p.split('/')[1].toInt(); "{}" }
                    p.endsWith("/config") -> { slots[p.split('/')[1].toInt()] = org.json.JSONObject(request.body!!.utf8()).getInt("extruder"); sliced -= current; "{}" }
                    p == "gcode" -> gcode().also { switchTo?.let { current = it } }
                    p == "plate/render" -> return MockResponse.Builder().body(Buffer().write(png())).build()
                    else -> return MockResponse.Builder().code(404).build()
                }
                return MockResponse.Builder().body(body).build()
            }
        }
        server.start()
        return this
    }
}
