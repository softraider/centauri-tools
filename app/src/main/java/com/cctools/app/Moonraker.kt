package com.cctools.app

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.BufferedSink
import okio.source
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class RpcException(message: String) : Exception(message)

val http: OkHttpClient = OkHttpClient.Builder()
    .connectTimeout(5, TimeUnit.SECONDS)
    .readTimeout(30, TimeUnit.SECONDS)
    .writeTimeout(60, TimeUnit.SECONDS)
    .build()
private val wsHttp = http.newBuilder().pingInterval(10, TimeUnit.SECONDS).build()

fun parseBase(host: String): HttpUrl? {
    val h = host.trim().trimEnd('/')
    if (h.isEmpty()) return null
    return (if (h.contains("://")) h else "http://$h").toHttpUrlOrNull()
}

/** Moonraker connection: websocket JSON-RPC with live status, plus HTTP for files. */
class Moonraker(val base: HttpUrl, private val apiKey: String, private val scope: CoroutineScope) {
    val state = MutableStateFlow(PrinterState())
    val temps = MutableStateFlow<List<TempSample>>(emptyList())
    val console = MutableStateFlow<List<String>>(emptyList())
    val webcams = MutableStateFlow<List<Webcam>>(emptyList())
    val errors = MutableSharedFlow<String>(extraBufferCapacity = 20)
    val filesChanged = MutableStateFlow(0)
    val spoolmanUrl = MutableStateFlow<String?>(null)
    val uploads = AtomicInteger(0)

    private val lock = Any()
    private val status = LinkedHashMap<String, JSONObject>()
    private var allObjects: List<String> = emptyList()
    private var meta: JobMeta? = null
    private var metaFor: String? = null
    private var conn = Conn.OFFLINE
    private var message = ""

    private val ids = AtomicInteger(1)
    private val pending = ConcurrentHashMap<Int, CompletableDeferred<Any?>>()
    @Volatile private var ws: WebSocket? = null
    private var loop: Job? = null

    fun start() {
        if (loop?.isActive == true) return
        loop = scope.launch(Dispatchers.IO) {
            var wait = 1000L
            while (isActive) {
                setConn(Conn.CONNECTING, "")
                val closed = CompletableDeferred<String>()
                val opened = CompletableDeferred<Unit>()
                val url = base.newBuilder().addPathSegment("websocket").build()
                val socket = wsHttp.newWebSocket(request(url).build(), Listener(opened, closed))
                ws = socket
                try {
                    val session = launch {
                        opened.await()
                        wait = 1000L
                        try {
                            onOpen()
                        } catch (e: RpcException) {
                            closed.complete(e.message ?: "")
                        } catch (_: kotlinx.coroutines.TimeoutCancellationException) {
                            closed.complete("timeout")
                        }
                    }
                    val reason = closed.await()
                    session.cancel()
                    setConn(Conn.OFFLINE, reason)
                } finally {
                    ws = null
                    socket.cancel()
                    failPending()
                }
                delay(wait)
                wait = (wait * 2).coerceAtMost(10_000)
            }
        }
    }

    fun stop() {
        loop?.cancel()
        loop = null
        setConn(Conn.OFFLINE, "")
    }

    private fun failPending() {
        pending.keys.toList().forEach { pending.remove(it)?.completeExceptionally(RpcException("Connection lost")) }
    }

    private fun request(url: HttpUrl) = Request.Builder().url(url).apply { if (apiKey.isNotEmpty()) header("X-Api-Key", apiKey) }

    private inner class Listener(val opened: CompletableDeferred<Unit>, val closed: CompletableDeferred<String>) : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) { opened.complete(Unit) }
        override fun onMessage(webSocket: WebSocket, text: String) {
            if (webSocket === ws) try { handle(JSONObject(text)) } catch (_: org.json.JSONException) {}
        }
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { closed.complete(reason) }
        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            closed.complete(response?.let { "HTTP ${it.code}" } ?: t.message ?: t.javaClass.simpleName)
        }
    }

    private suspend fun onOpen() {
        call("server.connection.identify", JSONObject().put("client_name", "Centauri Tools").put("version", "1.2")
            .put("type", "mobile").put("url", "http://localhost").apply { if (apiKey.isNotEmpty()) put("api_key", apiKey) })
        scope.launch(Dispatchers.IO) {
            quiet { loadWebcams() }
            quiet {
                val c = call("server.config") as? JSONObject
                spoolmanUrl.value = c?.optJSONObject("config")?.optJSONObject("spoolman")?.str("server")?.takeIf { it.isNotEmpty() }
            }
        }
        while (true) {
            val info = call("server.info") as JSONObject
            when (val k = info.str("klippy_state")) {
                "ready" -> { subscribe(); return }
                else -> {
                    val msg = try { (call("printer.info") as? JSONObject)?.str("state_message") ?: k } catch (_: RpcException) { k }
                    setConn(Conn.KLIPPY_DOWN, msg)
                }
            }
            delay(3000)
        }
    }

    private suspend fun subscribe() {
        val all = (call("printer.objects.list") as JSONObject).optJSONArray("objects").strings()
        val objs = JSONObject()
        wantedObjects(all).forEach { objs.put(it, JSONObject.NULL) }
        val r = call("printer.objects.subscribe", JSONObject().put("objects", objs)) as JSONObject
        synchronized(lock) {
            allObjects = all
            status.clear()
            merge(r.optJSONObject("status") ?: JSONObject())
        }
        setConn(Conn.READY, "")
        scope.launch(Dispatchers.IO) { quiet { loadTempHistory() } }
        scope.launch(Dispatchers.IO) {
            quiet {
                val s = call("server.gcode_store", JSONObject().put("count", 100)) as JSONObject
                console.value = s.optJSONArray("gcode_store").objects().map { (if (it.str("type") == "command") "> " else "") + it.str("message") }
            }
        }
    }

    private suspend fun quiet(f: suspend () -> Unit) {
        try { f() } catch (_: RpcException) {} catch (_: IOException) {} catch (_: ClassCastException) {}
        catch (_: kotlinx.coroutines.TimeoutCancellationException) {}
    }

    private fun handle(m: JSONObject) {
        if (m.has("id") && !m.isNull("id")) {
            val d = pending.remove(m.optInt("id")) ?: return
            val err = m.optJSONObject("error")
            if (err != null) d.completeExceptionally(RpcException(cleanError(err.str("message", "Error")))) else d.complete(m.opt("result"))
            return
        }
        val params = m.optJSONArray("params")
        when (m.str("method")) {
            "notify_status_update" -> {
                synchronized(lock) { merge(params?.optJSONObject(0) ?: JSONObject()) }
                publish()
            }
            "notify_gcode_response" -> addConsole(params?.optString(0) ?: "")
            "notify_klippy_disconnected", "notify_klippy_shutdown" -> {
                setConn(Conn.KLIPPY_DOWN, "Klipper: " + m.str("method").substringAfterLast('_'))
                scope.launch(Dispatchers.IO) {
                    quiet { setIfDown((call("printer.info") as? JSONObject)?.str("state_message") ?: "") }
                }
            }
            "notify_klippy_ready" -> scope.launch(Dispatchers.IO) { quiet { subscribe() } }
            "notify_filelist_changed" -> filesChanged.value++
            "notify_webcams_changed" -> scope.launch(Dispatchers.IO) { quiet { loadWebcams() } }
        }
    }

    private fun setIfDown(msg: String) { if (conn == Conn.KLIPPY_DOWN && msg.isNotEmpty()) setConn(Conn.KLIPPY_DOWN, msg) }

    private fun addConsole(s: String) {
        synchronized(lock) { console.value = (console.value + s).takeLast(300) }
    }

    private fun merge(update: JSONObject) {
        for (k in update.keys()) {
            val v = update.optJSONObject(k) ?: continue
            val cur = status.getOrPut(k) { JSONObject() }
            for (f in v.keys()) cur.put(f, v.get(f))
        }
    }

    private fun setConn(c: Conn, msg: String) {
        synchronized(lock) { conn = c; message = msg }
        publish()
    }

    private fun publish() {
        synchronized(lock) {
            val s = buildState(conn, message, status, allObjects, meta)
            state.value = s
            if (conn == Conn.READY) {
                val now = System.currentTimeMillis()
                val last = temps.value.lastOrNull()
                if (last == null || now - last.t >= 2000) {
                    temps.value = (temps.value + TempSample(now, s.nozzle?.temp?.toFloat() ?: 0f, s.bed?.temp?.toFloat() ?: 0f))
                        .dropWhile { now - it.t > HISTORY_MS }
                }
                if (s.file.isNotEmpty() && s.file != metaFor) {
                    metaFor = s.file
                    scope.launch(Dispatchers.IO) {
                        quiet {
                            val m = metadata(s.file)
                            synchronized(lock) { meta = m }
                            publish()
                        }
                    }
                }
            }
        }
    }

    private suspend fun loadTempHistory() {
        val r = call("server.temperature_store", JSONObject().put("include_monitors", false)) as JSONObject
        val n = r.optJSONObject("extruder")?.optJSONArray("temperatures") ?: return
        val b = r.optJSONObject("heater_bed")?.optJSONArray("temperatures")
        val now = System.currentTimeMillis()
        val size = n.length()
        val off = size - (b?.length() ?: 0)
        val list = (0 until size step 3).map { i ->
            TempSample(now - (size - i) * 1000L, n.optDouble(i, 0.0).toFloat(), (if (b != null && i >= off) b.optDouble(i - off, 0.0) else 0.0).toFloat())
        }.filter { now - it.t < HISTORY_MS }
        synchronized(lock) { temps.value = list }
    }

    private suspend fun loadWebcams() {
        val r = call("server.webcams.list") as JSONObject
        webcams.value = r.optJSONArray("webcams").objects().filter { it.optBoolean("enabled", true) }.map {
            Webcam(it.str("name"), camUrl(it.str("stream_url")), camUrl(it.str("snapshot_url")))
        }
    }

    /** Webcam URLs may be absolute, "/path", or ":port/path"; a loopback address means the printer itself. */
    fun camUrl(u: String): String = when {
        u.isEmpty() -> ""
        u.startsWith(":") -> "${base.scheme}://${base.host}$u"
        u.contains("://") -> u.toHttpUrlOrNull()?.let { if (it.host == "127.0.0.1" || it.host == "localhost") it.newBuilder().host(base.host).build().toString() else u } ?: u
        else -> base.resolve(u)?.toString() ?: ""
    }

    suspend fun call(method: String, params: JSONObject? = null, timeoutMs: Long = 15_000): Any? {
        val socket = ws ?: throw RpcException("Not connected")
        val id = ids.getAndIncrement()
        val d = CompletableDeferred<Any?>()
        pending[id] = d
        val msg = JSONObject().put("jsonrpc", "2.0").put("method", method).put("id", id)
        if (params != null) msg.put("params", params)
        if (!socket.send(msg.toString())) { pending.remove(id); throw RpcException("Not connected") }
        return try {
            if (timeoutMs > 0) withTimeout(timeoutMs) { d.await() } else d.await()
        } finally { pending.remove(id) }
    }

    /** Fire a command; the reply only comes when Klipper has finished it, so there is no timeout. */
    fun send(method: String, params: JSONObject? = null) {
        scope.launch(Dispatchers.IO) {
            try { call(method, params, 0) } catch (e: RpcException) { errors.tryEmit(e.message ?: "Error") }
        }
    }

    fun gcode(script: String) {
        script.lines().forEach { addConsole("> $it") }
        send("printer.gcode.script", JSONObject().put("script", script))
    }

    suspend fun metadata(file: String) = parseMeta(file, call("server.files.metadata", JSONObject().put("filename", file)) as JSONObject)

    fun fileUrl(path: String): HttpUrl = base.newBuilder().addPathSegments("server/files/gcodes")
        .apply { path.split('/').forEach { addPathSegment(it) } }.build()

    /**
     * G-code sliced for the stock Elegoo firmware contains M729/M8213, which COSMOS answers with an emergency stop.
     * Returns the offending command, or null if the beginning of the file is clean.
     */
    suspend fun findStockGcode(m: JobMeta): String? = withContext(Dispatchers.IO) {
        val from = m.startByte
        val r = request(fileUrl(m.file)).header("Range", "bytes=$from-${from + 65_535}").build()
        http.newCall(r).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
            val src = resp.body.source()
            if (resp.code != 206 && from > 0) src.skip(from)
            src.request(65_536)
            val text = src.buffer.snapshot(minOf(src.buffer.size, 65_536).toInt()).utf8()
            STOCK.find(text)?.groupValues?.get(1)
        }
    }

    suspend fun upload(name: String, dir: String, size: Long, open: () -> InputStream, onProgress: (Float) -> Unit) = withContext(Dispatchers.IO) {
        val body = object : RequestBody() {
            override fun contentType() = "application/octet-stream".toMediaType()
            override fun contentLength() = size
            override fun writeTo(sink: BufferedSink) {
                open().source().use { s ->
                    var sent = 0L
                    while (true) {
                        val n = s.read(sink.buffer, 65_536)
                        if (n < 0) break
                        sink.emitCompleteSegments()
                        sent += n
                        if (size > 0) onProgress(sent.toFloat() / size)
                    }
                }
            }
        }
        val mp = MultipartBody.Builder().setType(MultipartBody.FORM).addFormDataPart("root", "gcodes")
            .apply { if (dir.isNotEmpty()) addFormDataPart("path", dir) }.addFormDataPart("file", name, body).build()
        val r = request(base.newBuilder().addPathSegments("server/files/upload").build()).post(mp).build()
        uploads.incrementAndGet()
        try {
            http.newBuilder().readTimeout(5, TimeUnit.MINUTES).writeTimeout(5, TimeUnit.MINUTES).build().newCall(r).execute().use {
                if (!it.isSuccessful) throw IOException("HTTP ${it.code}")
            }
        } finally { uploads.decrementAndGet() }
    }

    fun authed(url: HttpUrl): Request = request(url).build()

    companion object {
        const val HISTORY_MS = 15 * 60_000L
        private val STOCK = Regex("^\\s*(M729|M8213)\\b", RegexOption.MULTILINE)

        fun cleanError(s: String): String {
            // Klipper wraps messages as a Python dict repr: {'error': 'WebRequestError', 'message': '...'}
            val m = Regex("'message':\\s*(['\"])(.*)\\1\\s*\\}?$", RegexOption.DOT_MATCHES_ALL).find(s)
            return (m?.groupValues?.get(2) ?: s).replace("\\n", "\n").trim()
        }
    }
}

data class Spool(
    val id: Int, val name: String, val vendor: String, val material: String, val color: String,
    val remaining: Double?, val initial: Double, val temp: Int?, val comment: String,
)

object Spoolman {
    private fun api(base: String, path: String) = parseBase(base)?.newBuilder()?.addPathSegments("api/v1/$path")?.build()
        ?: throw IOException("Spoolman URL")

    suspend fun spools(base: String): List<Spool> = withContext(Dispatchers.IO) {
        http.newCall(Request.Builder().url(api(base, "spool")).build()).execute().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            parse(JSONArray(r.body.string()))
        }
    }

    fun parse(a: JSONArray): List<Spool> = a.objects().filter { !it.bool("archived") }.map { s ->
        val f = s.optJSONObject("filament") ?: JSONObject()
        Spool(
            s.optInt("id"), f.str("name"), f.optJSONObject("vendor")?.str("name") ?: "", f.str("material"), f.str("color_hex"),
            if (s.isNull("remaining_weight")) null else s.dbl("remaining_weight"),
            s.dbl("initial_weight", f.dbl("weight")), f.optInt("settings_extruder_temp").takeIf { it > 0 }, s.str("comment"),
        )
    }

    suspend fun setRemaining(base: String, id: Int, grams: Double) = withContext(Dispatchers.IO) {
        val body = JSONObject().put("remaining_weight", grams).toString().toRequestBody("application/json".toMediaType())
        http.newCall(Request.Builder().url(api(base, "spool/$id")).patch(body).build()).execute().use {
            if (!it.isSuccessful) throw IOException("HTTP ${it.code}")
        }
    }
}
