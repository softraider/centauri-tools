package com.cctools.app

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okio.Buffer
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LogicTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var fake: FakePrinter
    private lateinit var m: Moonraker

    @Before fun up() { fake = FakePrinter().start(); m = Moonraker(parseBase(fake.host)!!, "", scope) }
    @After fun down() { m.stop(); scope.cancel(); fake.server.close() }
    private fun connect() { m.start(); waitFor("meta") { m.state.value.ready && m.state.value.meta != null } }

    @Test fun readsPrinterState() {
        connect()
        val s = m.state.value
        assertTrue(s.printing)
        assertEquals(245.3, s.nozzle!!.temp, 0.01)
        assertEquals((5000 - 100) / 9900.0, s.progress, 1e-6)
        assertEquals(112, s.layers)
        assertEquals(46, s.layer)
        assertEquals(listOf("CANVAS_1", "CANVAS_2", "CANVAS_3", "CANVAS_4"), s.lanes.map { it.name })
        assertTrue(s.lanes[0].toolLoaded)
        assertNull(s.lanes[2].spoolId)
        assertFalse(s.macros.contains("_CG28"))
        assertTrue(s.leds.first { it.name == "case" }.on)
        assertEquals(31.2, s.velocity, 1e-6)
        assertEquals(2.2, s.volumetric, 0.01)
        assertEquals(3300.0, s.totalDuration, 0.0)
        assertEquals(2.28 * 3600 - 3000, s.slicerLeft!!, 0.01)
        assertTrue(s.remaining!! in 3000.0..6000.0)
        waitFor("spoolman") { m.spoolmanUrl.value != null }
    }

    /** Numbers of a real print, compared with what Mainsail showed at that moment: estimate 4:02:08, slicer 2:28:12, finish in 3:30:49. */
    @Test fun timesMatchMainsail() {
        // Mainsail averages the file and the filament extrapolation; this progress gives its 4:02:08 for 2.20 m of 23.0 m.
        val byFilament = 1666 / (2200.0 / 23008.77) - 1666
        val progress = 1666 / (2 * 14528 - byFilament + 1666)
        val (t, all) = timeLeft(progress, 1666.0, 2200.0, 23008.77, 10558.0)
        assertEquals(14528.0, t.estimate!!, 1.0)
        assertEquals(8892.0, t.slicer!!, 0.0)
        assertEquals(12649.0, all!!, 2.0)
        assertEquals(100.0, timeLeft(0.0, 0.0, 0.0, 0.0, 100.0).second!!, 0.0)
        assertNull(timeLeft(0.0, 0.0, 0.0, 0.0, 0.0).second)
    }

    @Test fun mergesPartialUpdates() {
        connect()
        fake.push("extruder", """{"temperature":200.5}""")
        waitFor("temp") { m.state.value.nozzle!!.temp == 200.5 }
        assertEquals(245.0, m.state.value.nozzle!!.target!!, 0.0)
    }

    @Test fun reconnects() {
        connect()
        fake.socket!!.close(1001, "bye")
        waitFor("offline") { !m.state.value.ready }
        waitFor("back") { m.state.value.ready }
    }

    @Test fun showsKlippyError() {
        fake.klippy = "shutdown"
        m.start()
        waitFor("down") { m.state.value.conn == Conn.KLIPPY_DOWN }
        assertTrue(m.state.value.message.contains("ADC out of range"))
        fake.klippy = "ready"
        waitFor("ready") { m.state.value.ready }
    }

    @Test fun reportsGcodeErrors() {
        connect()
        val got = java.util.concurrent.CopyOnWriteArrayList<String>()
        scope.launch { m.errors.collect { got += it } }
        waitFor("collector") { m.errors.subscriptionCount.value > 0 }
        m.gcode("FAIL")
        waitFor("error") { got.isNotEmpty() }
        assertEquals("Must home axis first", got.single())
    }

    @Test fun findsStockFirmwareGcode() = runBlocking {
        val meta = JobMeta(fake.file, 0.0, 0, 0.0, 0.0, 0.0, 0.0, "", 100, 10000, null, emptyList())
        assertNull(m.findStockGcode(meta))
        fake.gcodeBody = "G90\nM729 ;Clean Nozzle\n"
        assertEquals("M729", m.findStockGcode(meta))
        fake.gcodeBody = "; comment mentions M729 only\nG1 X1\n"
        assertNull(m.findStockGcode(meta))
    }

    @Test fun uploadsFile() = runBlocking {
        val data = "G28\n".repeat(50_000).toByteArray()
        var last = 0f
        m.upload("деталь 1.gcode", "tools", data.size.toLong(), { data.inputStream() }) { last = it }
        assertEquals(1f, last, 0.001f)
        val body = fake.uploads.single()
        assertTrue(body.contains("деталь 1.gcode"))
        assertTrue(body.contains("tools"))
        assertTrue(body.contains("G28\nG28"))
    }

    @Test fun spoolman() = runBlocking {
        val l = Spoolman.spools(fake.host)
        assertEquals(listOf(1, 2), l.map { it.id })
        Spoolman.setRemaining(fake.host, 1, 1500.0)
        assertTrue(fake.patches.single().startsWith("PATCH /api/v1/spool/1"))
        assertEquals(1500.0, org.json.JSONObject(fake.patches.single().substringAfterLast(' ')).getDouble("remaining_weight"), 0.0)
    }

    @Test fun mjpegWithAndWithoutLength() {
        val jpg = byteArrayOf(-1, -40, -1, 1, 2, 10, 3, -1, -39)
        val a = Buffer().writeUtf8("--b\r\nContent-Length: 9\r\n\r\n").write(jpg).writeUtf8("\r\n--b\r\nContent-Length: 9\r\n\r\n").write(jpg)
        assertArrayEquals(jpg, nextJpeg(a)); assertArrayEquals(jpg, nextJpeg(a)); assertNull(nextJpeg(a))
        val b = Buffer().writeUtf8("--b\r\nContent-Type: image/jpeg\r\n\r\n").write(jpg).writeUtf8("\r\n--b\r\n\r\n").write(jpg)
        assertArrayEquals(jpg, nextJpeg(b)); assertArrayEquals(jpg, nextJpeg(b))
    }

    @Test fun webcamUrls() {
        val x = Moonraker(parseBase("192.168.1.50")!!, "", scope)
        assertEquals("http://192.168.1.50:8080/stream", x.camUrl(":8080/stream"))
        assertEquals("http://192.168.1.50:8080/stream", x.camUrl("http://127.0.0.1:8080/stream"))
        assertEquals("http://192.168.1.50:8080/stream", x.camUrl("http://192.168.1.50:8080/stream"))
        assertEquals("http://192.168.1.50/webcam/?action=stream", x.camUrl("/webcam/?action=stream"))
    }

    @Test fun laneScripts() {
        val l = Lane("CANVAS_1", "T0", "", "", "", "", null, 0.0, true, true, true, "", null)
        assertEquals("MOVE_TO_TRAY\nM109 S240\nTOOL_UNLOAD\nM104 S0\nLANE_UNLOAD LANE=CANVAS_1", unloadScript(l))
        assertEquals("LANE_UNLOAD LANE=CANVAS_1", unloadScript(l.copy(toolLoaded = false)))
        assertEquals("G28\nM109 S245\nCHANGE_TOOL LANE=CANVAS_1\nM104 S0", loadScript(l.copy(temp = 245), false))
        val meta = JobMeta("f", 0.0, 0, 0.0, 0.0, 0.0, 0.0, "", 0, 0, null, listOf(0, 1))
        assertEquals(listOf(1), missingLanes(meta, listOf(l)))
    }

    @Test fun alerts() {
        val p = PrinterState(Conn.READY, job = "printing")
        val t = AlertTracker()
        assertNull(t.next(p, 0)); assertNull(t.next(p.copy(layer = 3), 1))
        assertEquals(Alert.PAUSED, t.next(p.copy(job = "paused"), 2))
        assertNull(t.next(p, 3))
        assertEquals(Alert.AFC, t.next(p.copy(afcError = true), 4))
        assertNull(t.next(p.copy(afcError = true), 5))
        assertNull(t.next(p.copy(conn = Conn.OFFLINE), 10))
        assertNull(t.next(p.copy(conn = Conn.CONNECTING), 30_000))
        assertEquals(Alert.LOST, t.next(p.copy(conn = Conn.OFFLINE), 61_000))
        assertNull(t.next(p.copy(conn = Conn.OFFLINE), 90_000))
        assertEquals(Alert.DONE, t.next(p.copy(job = "complete"), 100_000))
        assertNull(t.next(p.copy(job = "complete"), 100_001))
        val k = AlertTracker()
        k.next(p, 0)
        assertEquals(Alert.SHUTDOWN, k.next(p.copy(conn = Conn.KLIPPY_DOWN), 1))
        // Opening the app after a print has already finished must stay quiet
        assertNull(AlertTracker().next(p.copy(job = "complete"), 0))
    }
}
