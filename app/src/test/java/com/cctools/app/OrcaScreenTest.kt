package com.cctools.app

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "uk-w360dp-h800dp-night-xhdpi", application = App::class)
class OrcaScreenTest {
    @get:Rule val rule = createAndroidComposeRule<androidx.activity.ComponentActivity>()
    private lateinit var fake: FakePrinter
    private val orca = FakeOrca()
    private val app get() = ApplicationProvider.getApplicationContext<App>()

    private fun open(job: String = "standby") {
        fake = FakePrinter(job).start(); orca.start()
        app.prefs.monitor = MonitorMode.OFF; app.prefs.autoUpdate = false
        app.prefs.printers = listOf(PrinterProfile("Centauri Carbon", fake.host, "", "", orca.url, "secret"))
        app.reload(); app.acquire()
        rule.setContent { AppTheme(true) { Root(app, {}) } }
        settle { app.client.value!!.state.value.ready }
        rule.onNodeWithText("Orca").performClick()
        settle(1200) { app.orca.value!!.state.value.loaded }
    }
    private fun settle(ms: Long = 600, cond: () -> Boolean = { true }) {
        rule.waitUntil(15_000) { cond() }
        repeat((ms / 100).toInt()) { Thread.sleep(100); org.robolectric.shadows.ShadowLooper.idleMainLooper(); rule.mainClock.advanceTimeBy(100) }
        rule.waitForIdle()
    }
    private fun shot(name: String) {
        val f = File("build/shots/$name.png").apply { parentFile!!.mkdirs() }
        val b = rule.onAllNodes(isRoot()).onFirst().captureToImage().asAndroidBitmap()
        f.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    private fun bottom() { rule.onNode(hasScrollToIndexAction()).performScrollToIndex(3); settle(200) }
    @After fun down() { app.release(); if (::fake.isInitialized) fake.server.close(); orca.server.close() }

    @Test fun printsFromChosenLane() {
        open(); shot("8_orca"); bottom()
        rule.onNodeWithText("CANVAS 2", substring = true).performClick(); settle(200); shot("8b_orca_bottom")
        rule.onNodeWithText("Друкувати…").performClick(); settle()
        rule.onNodeWithText("Друкувати").assertIsNotEnabled()
        rule.onNode(isToggleable()).performClick(); settle(200)
        rule.onNodeWithText("Друкувати").assertIsEnabled().performClick()
        settle(500) { fake.calls.any { it == "printer.print.start box-vent_x3_PETG_plate1_PETG.gcode" } }
        assertTrue(fake.uploads.single().contains("TOOL=1\nT1\n"))
    }
    /** The sheet lives in its own window, so its look is captured separately. */
    @Test fun printSheetLook() {
        fake = FakePrinter("standby").start(); orca.start()
        app.prefs.monitor = MonitorMode.OFF; app.prefs.autoUpdate = false
        app.prefs.printers = listOf(PrinterProfile("x", fake.host)); app.reload(); app.acquire()
        val m = app.client.value!!
        waitFor("ready") { m.state.value.ready }
        val st = OrcaState(filaments = listOf(OrcaFilament(1, "PETG CC1 Cosmos 20flow", "PETG", "#2E8B57")))
        rule.setContent { AppTheme(true) { androidx.compose.material3.Surface { OrcaPrintSheet(m, m.state.value, st, OrcaPlate(3, "", listOf(1 to "a"), true, listOf(1)), listOf(1 to 3), fake.host) {} } } }
        settle(1200); shot("8c_orca_sheet")
    }
    @Test fun lockedWhilePrinting() {
        open("printing"); bottom()
        rule.onNodeWithText("Друкувати…").performClick(); settle()
        rule.onNode(isToggleable()).performClick(); settle(200)
        rule.onNodeWithText("Друкувати").assertIsNotEnabled()
        rule.onNodeWithText("Лише надіслати файл").performClick()
        settle(500) { fake.uploads.isNotEmpty() && app.orca.value!!.state.value.step == null }
        assertFalse(fake.calls.any { it.startsWith("printer.print.start") })
    }
    @Test fun emptyLaneBlocksAndSlicing() {
        open()
        rule.onNodeWithText("Стіл 2").performClick(); settle(400) { app.orca.value!!.state.value.current == 1 }
        bottom()
        rule.onNodeWithText("Нарізати").performClick()
        settle(400) { app.orca.value!!.state.value.plate!!.sliced }
        bottom(); rule.onNodeWithText("Друкувати…").performClick(); settle()
        rule.onAllNodes(isToggleable())[0].performClick(); settle(200)
        rule.onNodeWithText("Друкувати").assertIsNotEnabled()
        rule.onAllNodes(isToggleable())[1].performClick(); settle(200)
        rule.onNodeWithText("Друкувати").assertIsEnabled()
    }
}
