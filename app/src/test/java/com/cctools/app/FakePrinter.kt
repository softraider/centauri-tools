package com.cctools.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.CopyOnWriteArrayList

/** Moonraker stand-in shaped like a Centauri Carbon on COSMOS with a CANVAS. */
class FakePrinter(var job: String = "printing") {
    val server = MockWebServer()
    val scripts = CopyOnWriteArrayList<String>()
    val calls = CopyOnWriteArrayList<String>()
    val uploads = CopyOnWriteArrayList<String>()
    val patches = CopyOnWriteArrayList<String>()
    @Volatile var socket: WebSocket? = null
    var klippy = "ready"
    var gcodeBody = "; start\nPRINT_START EXTRUDER=245 BED=75 TOOL=0\nG1 X1\n"
    val file = "phone_stand_PETG.gcode"

    val objects = mapOf(
        "webhooks" to """{"state":"ready"}""",
        "print_stats" to """{"state":"$job","filename":"${if (job == "standby") "" else file}","message":"","print_duration":3000,"total_duration":3300,"filament_used":8123,"info":{"total_layer":null,"current_layer":null}}""",
        "virtual_sdcard" to """{"progress":0.4,"file_position":5000,"is_active":true}""",
        "toolhead" to """{"homed_axes":"xyz","position":[120,130,9.2,0]}""",
        "gcode_move" to """{"speed_factor":1.0,"extrude_factor":0.98,"gcode_position":[120.5,130.1,9.2,0],"homing_origin":[0,0,-0.04,0]}""",
        "extruder" to """{"temperature":245.3,"target":245,"power":0.4}""",
        "heater_bed" to """{"temperature":74.9,"target":75,"power":0.2}""",
        "idle_timeout" to """{"state":"${if (job == "printing") "Printing" else "Idle"}"}""",
        "exclude_object" to """{"objects":[{"name":"MOUNT_ID_0"},{"name":"CLIP_ID_1"}],"excluded_objects":[],"current_object":"MOUNT_ID_0"}""",
        "fan" to """{"speed":0.6}""", "fan_generic aux_fan" to """{"speed":0.3}""", "fan_generic case_fan" to """{"speed":0}""",
        "heater_fan extruder" to """{"speed":1}""", "temperature_fan mainboard" to """{"speed":0.5,"temperature":44.1}""",
        "temperature_sensor chamber" to """{"temperature":38.2}""", "temperature_sensor mcu_bed" to """{"temperature":41.0}""",
        "motion_report" to """{"live_velocity":31.2,"live_extruder_velocity":0.915}""",
        "led case" to """{"color_data":[[0,0,0,1]]}""", "led hotend" to """{"color_data":[[0,0,0,0]]}""",
        "AFC" to """{"error_state":false,"current_load":"CANVAS_1","current_state":"Idle","message":{"message":"","type":""}}""",
        "AFC_canvas_lane CANVAS_1" to """{"map":"T0","prep":true,"load":true,"tool_loaded":true,"material":"PETG","color":"#FF9800","spool_id":1,"weight":2100,"extruder_temp":245,"status":"Tooled"}""",
        "AFC_canvas_lane CANVAS_2" to """{"map":"T1","prep":true,"load":true,"tool_loaded":false,"material":"PETG","color":"#1E66D0","spool_id":2,"weight":900,"extruder_temp":null,"status":"Loaded"}""",
        "AFC_canvas_lane CANVAS_3" to """{"map":"T2","prep":false,"load":false,"tool_loaded":false,"material":"","color":"","spool_id":null,"weight":0}""",
        "AFC_canvas_lane CANVAS_4" to """{"map":"T3","prep":true,"load":true,"tool_loaded":false,"material":"PLA","color":"#F0F0F0","spool_id":null,"weight":0}""",
    ).toMutableMap().apply {
        // The real printer lists every lane three times
        for (n in 1..4) for (t in listOf("AFC_lane", "AFC_stepper")) put("$t CANVAS_$n", getValue("AFC_canvas_lane CANVAS_$n"))
    }

    private val extra = listOf("gcode_macro PRINT_START", "gcode_macro CLEAN_NOZZLE", "gcode_macro MOVE_TO_TRAY", "gcode_macro _CG28", "gcode_macro PURGE", "configfile", "AFC_hub toolhead_4way_hub", "AFC_canvas CANVAS_1")
    private fun meta(name: String, h: Double) = JSONObject(
        """{"filename":"$name","size":10100,"modified":1766100000,"estimated_time":${h * 3600},"layer_height":0.2,"first_layer_height":0.2,"layer_count":112,"filament_total":20500,"filament_weight_total":61.4,"filament_type":"PETG","gcode_start_byte":100,"gcode_end_byte":10000,"thumbnails":[{"width":300,"relative_path":".thumbs/a.png"}]}""")

    private fun rpc(method: String, p: JSONObject?): Any = when (method) {
        "server.info" -> JSONObject().put("klippy_state", klippy)
        "printer.info" -> JSONObject().put("state_message", "MCU 'hotend' shutdown: ADC out of range")
        "printer.objects.list" -> JSONObject().put("objects", JSONArray(objects.keys + extra))
        "printer.objects.subscribe" -> JSONObject().put("status", JSONObject().apply {
            p!!.getJSONObject("objects").keys().forEach { k -> put(k, JSONObject(objects.getValue(k))) }
        })
        "server.webcams.list" -> JSONObject().put("webcams", JSONArray().put(JSONObject().put("name", "webcam").put("enabled", true).put("stream_url", "/cam/stream").put("snapshot_url", "/cam/snapshot")))
        "server.config" -> JSONObject().put("config", JSONObject().put("spoolman", JSONObject().put("server", server.url("/").toString().trimEnd('/'))))
        "server.temperature_store" -> JSONObject()
            .put("extruder", JSONObject().put("temperatures", JSONArray((0..1100).map { if (it < 300) 28.0 else minOf(245.0, 28 + (it - 300) * 1.6) })))
            .put("heater_bed", JSONObject().put("temperatures", JSONArray((0..1100).map { if (it < 250) 25.0 else minOf(75.0, 25 + (it - 250) * 0.3) })))
        "server.gcode_store" -> JSONObject().put("gcode_store", JSONArray().put(JSONObject().put("type", "command").put("message", "G28")).put(JSONObject().put("type", "response").put("message", "// Purging 30mm of filament")))
        "server.files.metadata" -> meta(p!!.getString("filename"), 2.28)
        "server.files.get_directory" -> JSONObject().put("dirs", JSONArray().put(JSONObject().put("dirname", "tools")).put(JSONObject().put("dirname", ".thumbs")))
            .put("files", JSONArray().put(meta(file, 2.28)).put(meta("cable_clips.gcode", 0.6)).put(meta("drawer_divider_x4.gcode", 5.1)))
        "server.history.list" -> JSONObject().put("jobs", JSONArray(listOf("completed", "cancelled", "klippy_shutdown", "completed").mapIndexed { i, st ->
            JSONObject().put("job_id", "$i").put("filename", "${listOf("benchy", "hook", "lid", "gear")[i]}.gcode").put("status", st).put("start_time", 1766000000 - i * 90000).put("print_duration", 5400 * (i + 1)).put("filament_used", 9100).put("exists", true).put("metadata", meta("${listOf("benchy", "hook", "lid", "gear")[i]}.gcode", 1.0))
        }))
        "server.history.totals" -> JSONObject().put("job_totals", JSONObject().put("total_jobs", 37).put("total_print_time", 412000).put("total_filament_used", 1893000))
        else -> "ok"
    }

    private fun jpeg(w: Int, h: Int): ByteArray {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(b).apply { drawColor(Color.rgb(38, 44, 50)); drawRect(w * .2f, h * .7f, w * .8f, h * .75f, Paint().apply { color = Color.GRAY }); drawRect(w * .4f, h * .5f, w * .6f, h * .7f, Paint().apply { color = Color.rgb(255, 152, 0) }) }
        return ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, 80, it) }.toByteArray()
    }

    fun push(obj: String, json: String) {
        socket!!.send(JSONObject().put("jsonrpc", "2.0").put("method", "notify_status_update").put("params", JSONArray().put(JSONObject().put(obj, JSONObject(json))).put(1.0)).toString())
    }

    fun start(): FakePrinter {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.url.encodedPath
                return when {
                    path == "/websocket" -> MockResponse.Builder().webSocketUpgrade(object : WebSocketListener() {
                        override fun onOpen(webSocket: WebSocket, response: okhttp3.Response) { socket = webSocket }
                        override fun onMessage(webSocket: WebSocket, text: String) {
                            val m = JSONObject(text); val method = m.getString("method"); val p = m.optJSONObject("params")
                            calls += method + (p?.optString("filename")?.let { if (it.isEmpty()) "" else " $it" } ?: "")
                            val out = JSONObject().put("jsonrpc", "2.0").put("id", m.getInt("id"))
                            if (method == "printer.gcode.script") {
                                scripts += p!!.getString("script")
                                if (p.getString("script") == "FAIL") out.put("error", JSONObject().put("code", 400).put("message", "{'error': 'WebRequestError', 'message': 'Must home axis first'}"))
                                else out.put("result", "ok")
                            } else out.put("result", rpc(method, p))
                            webSocket.send(out.toString())
                        }
                    }).build()
                    path == "/cam/stream" -> {
                        val j = jpeg(864, 480)
                        MockResponse.Builder().setHeader("Content-Type", "multipart/x-mixed-replace; boundary=f")
                            .body(Buffer().writeUtf8("--f\r\nContent-Type: image/jpeg\r\nContent-Length: ${j.size}\r\n\r\n").write(j).writeUtf8("\r\n--f\r\nContent-Type: image/jpeg\r\nContent-Length: ${j.size}\r\n\r\n").write(j).writeUtf8("\r\n")).build()
                    }
                    path == "/api/v1/spool" -> MockResponse.Builder().body("""[
                        {"id":1,"filament":{"name":"CoPET PETG Помаранчевий","vendor":{"name":"LBL"},"material":"PETG","color_hex":"FF9800","weight":3000,"settings_extruder_temp":245},"remaining_weight":2100,"initial_weight":3000,"archived":false},
                        {"id":2,"filament":{"name":"CoPET PETG Синій","vendor":{"name":"LBL"},"material":"PETG","color_hex":"1E66D0","weight":1000},"remaining_weight":900,"initial_weight":1000,"archived":false},
                        {"id":3,"filament":{"name":"Old","material":"PLA"},"archived":true}]""").build()
                    path.startsWith("/api/v1/spool/") -> { patches += "${request.method} $path ${request.body?.utf8()}"; MockResponse.Builder().body("{}").build() }
                    path == "/server/files/upload" -> { uploads += request.body!!.utf8(); MockResponse.Builder().code(201).body("{}").build() }
                    path.contains(".thumbs") -> MockResponse.Builder().body(Buffer().write(jpeg(200, 200))).build()
                    path.startsWith("/server/files/gcodes/") -> MockResponse.Builder().code(206).body(gcodeBody).build()
                    else -> MockResponse.Builder().code(404).build()
                }
            }
        }
        server.start()
        return this
    }
    val host get() = "http://127.0.0.1:${server.port}"
}

fun waitFor(what: String, ms: Long = 10_000, f: () -> Boolean) {
    val end = System.currentTimeMillis() + ms
    while (!f()) { check(System.currentTimeMillis() < end) { "timeout: $what" }; Thread.sleep(20) }
}
