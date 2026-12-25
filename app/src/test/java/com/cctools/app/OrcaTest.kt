package com.cctools.app

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

@RunWith(RobolectricTestRunner::class)
class OrcaTest {
    private val fake = FakeOrca()
    private val dir = File("build/tmp/orca-${System.nanoTime()}")
    private lateinit var o: Orca
    private val fails = CopyOnWriteArrayList<OrcaException>()
    private val fail: (OrcaException) -> Unit = { fails += it }

    @Before fun up() { fake.start(); o = Orca(parseBase(fake.url)!!, "secret", dir); runBlocking { o.refresh() } }
    @After fun down() { o.close(); fake.server.close(); dir.deleteRecursively() }

    @Test fun readsProject() {
        val s = o.state.value
        assertNull(s.fail)
        assertEquals("box-vent_x3_PETG", s.project)
        assertEquals(listOf(listOf(1), listOf(2)), s.plates.map { it.slots })
        assertEquals(10558.0, s.slice!!.seconds, 0.0)
        assertEquals(listOf("The bed is hot. Open the door."), s.slice.warnings)
        runBlocking { assertNotNull(o.picture(0)); assertNull(o.picture(1)) }
    }

    @Test fun reportsTokenAndOffline() = runBlocking {
        val bad = Orca(parseBase(fake.url)!!, "wrong", dir); bad.refresh()
        assertEquals(OrcaFail.TOKEN, bad.state.value.fail!!.fail)
        val off = Orca(parseBase("127.0.0.1:1")!!, "", dir); off.refresh()
        assertEquals(OrcaFail.OFFLINE, off.state.value.fail!!.fail)
    }

    @Test fun slicesAnotherPlate() {
        o.slice(1, fail)
        waitFor("sliced") { o.state.value.let { it.step == null && it.current == 1 && it.plate!!.sliced && it.slice != null } }
        assertEquals(listOf("POST plates/1/select", "POST slice"), fake.calls.toList())
        assertTrue(fails.isEmpty())
    }

    @Test fun changesFilamentOfEveryObject() {
        o.setFilament(o.state.value.plates[0], 2, fail)
        waitFor("filament") { o.state.value.plates[0].slots == listOf(2) }
        assertEquals(2, fake.calls.count { it.startsWith("PUT objects/") && it.endsWith("""{"extruder":2}""") })
        assertFalse(o.state.value.plates[0].sliced)
    }

    @Test fun movesGcodeToAnotherLane() {
        val p = o.state.value.plates[0]
        assertEquals(fake.gcode(), o.fetch(p, null).readText())
        val t = o.fetch(p, 2).readText()
        assertTrue(t.contains("CHAMBER=0 TOOL=2\nT2\nM104 S250\n"))
        assertTrue(t.contains("; T0 in a comment") && t.contains("TOOL={initial_tool}"))
        assertFalse(File(dir, "raw.gcode").exists())
    }

    private fun refused(tool: Int?): OrcaFail = try { o.fetch(o.state.value.plates[0], tool); fail("must be refused"); OrcaFail.API } catch (e: OrcaException) { e.fail }
    private fun fail(s: String) { throw AssertionError(s) }

    @Test fun refusesUnsafeGcode() {
        fake.extra = "M104 S240 T0\n"; assertEquals(OrcaFail.BAD_GCODE, refused(1))
        fake.extra = "M729\n"; assertEquals(OrcaFail.STOCK, refused(null))
        fake.extra = ""; fake.switchTo = 1; assertEquals(OrcaFail.CHANGED, refused(null))
        assertEquals(OrcaFail.CHANGED, refused(null)) // another plate is current now
    }

    @Test fun fileNames() {
        assertEquals("box vent_plate3_PETG.gcode", plateFile("box vent", 2, "PETG"))
        assertEquals("a_b_plate1.gcode", plateFile("a/b", 0, ""))
    }

    /** Reads a real OrcaSlicer, changing nothing there: ORCA_LIVE_URL and ORCA_LIVE_TOKEN. */
    @Test fun liveOrca() {
        val url = System.getenv("ORCA_LIVE_URL"); assumeTrue(url != null)
        val live = Orca(parseBase(url!!)!!, System.getenv("ORCA_LIVE_TOKEN")!!, dir)
        runBlocking { live.refresh() }
        val s = live.state.value
        assertNull(s.fail?.message, s.fail)
        println("LIVE project=${s.project} current=${s.current} slice=${s.slice?.seconds}s ${s.slice?.grams}g filaments=${s.filaments.map { it.preset }}")
        s.plates.forEach { println("LIVE plate ${it.index}: ${it.objects.size} objects, slots ${it.slots}, sliced ${it.sliced}") }
        val pic = runBlocking { live.picture(s.current) }!!
        println("LIVE picture ${pic.width}x${pic.height}")
        val p = s.plate!!
        if (p.sliced && p.slots.size == 1) {
            val asIs = live.fetch(p, null).readLines()
            val t = System.currentTimeMillis()
            val moved = live.fetch(p, 3).readLines()
            val diff = asIs.indices.filter { asIs[it] != moved[it] }
            println("LIVE gcode ${asIs.size} lines, ${System.currentTimeMillis() - t} ms, changed: ${diff.map { asIs[it] + " => " + moved[it] }}")
            assertEquals(asIs.size, moved.size); assertEquals(2, diff.size)
        }
    }
}
