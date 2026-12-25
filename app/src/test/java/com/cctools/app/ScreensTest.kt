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

/** Drives the real UI against the fake printer and saves screenshots to app/build/shots. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "uk-w400dp-h860dp-night-xhdpi", application = App::class)
class ScreensTest {
    @get:Rule val rule = createAndroidComposeRule<androidx.activity.ComponentActivity>()
    private lateinit var fake: FakePrinter
    private val app get() = ApplicationProvider.getApplicationContext<App>()

    private fun open(job: String = "standby", tab: Int = 0, dark: Boolean = true, settings: Boolean = false) {
        fake = FakePrinter(job).start()
        app.prefs.monitor = MonitorMode.OFF; app.prefs.autoUpdate = false
        app.prefs.printers = listOf(PrinterProfile("Centauri Carbon", fake.host))
        app.reload(); app.acquire()
        rule.setContent { AppTheme(dark) { Root(app, {}, tab, settings) } }
        settle { app.client.value!!.state.value.ready }
    }
    private fun settle(ms: Long = 1500, cond: () -> Boolean = { true }) {
        rule.waitUntil(15_000) { cond() }
        repeat((ms / 100).toInt()) { Thread.sleep(100); org.robolectric.shadows.ShadowLooper.idleMainLooper(); rule.mainClock.advanceTimeBy(100) }
        rule.waitForIdle()
    }
    private fun shot(name: String, overlay: Boolean = false) {
        val f = File("build/shots/$name.png").apply { parentFile!!.mkdirs() }
        val b = (if (overlay) rule.onNode(isRoot() and hasAnyDescendant(isToggleable())) else rule.onAllNodes(isRoot()).onLast()).captureToImage().asAndroidBitmap()
        f.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    private fun tap(t: String) { rule.onAllNodesWithText(t).onLast().performClick(); settle(500) }
    @After fun down() { app.release(); if (::fake.isInitialized) fake.server.close() }

    @Test fun dashboardPrinting() {
        open("printing"); shot("1_dashboard")
        rule.onNodeWithText("Світло в камері").performClick()
        waitFor("light") { fake.scripts.contains("SET_LED LED=case WHITE=0") }
        rule.onNodeWithText("2.2 мм³/с").assertExists(); rule.onNodeWithText("8.12 м").assertExists()
        tap("Скасувати"); shot("1c_cancel")
        assertFalse(fake.calls.contains("printer.print.cancel"))
        tap("Скасувати")
        waitFor("cancel") { fake.calls.contains("printer.print.cancel") }
        rule.onNode(hasScrollToIndexAction()).performScrollToIndex(2); settle(300); shot("1b_chart")
    }
    @Test fun monitorServiceNotifies() {
        open("printing")
        app.prefs.monitor = MonitorMode.PRINTING
        org.robolectric.Shadows.shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        val c = org.robolectric.Robolectric.buildService(MonitorService::class.java).create().startCommand(0, 1)
        val nm = org.robolectric.Shadows.shadowOf(app.getSystemService(android.app.NotificationManager::class.java))
        fun titles() = nm.allNotifications.map { it.extras.getCharSequence("android.title").toString() }
        settle(4000)
        assertTrue(titles().toString(), titles().any { it.startsWith("49% · phone_stand") })
        fake.push("print_stats", """{"state":"complete"}""")
        settle(1500)
        assertTrue(titles().toString(), titles().contains("Друк завершено"))
        c.destroy()
        assertFalse(MonitorService.running)
    }
    @Test fun dashboardLight() { open("printing", dark = false); shot("1_light") }
    @Test fun control() {
        open(tab = 1); shot("2_control")
        rule.onNodeWithContentDescription("X+").performClick()
        waitFor("jog") { fake.scripts.any { it.contains("G1 X10 F6000") } }
        tap("Паркувати всі осі"); shot("2c_home")
        rule.onAllNodesWithText("Паркувати всі осі").onLast().assertIsNotEnabled()
        assertFalse(fake.scripts.contains("G28"))
        rule.onNode(hasScrollToIndexAction()).performScrollToIndex(3)
    }
    @Test fun controlLockedWhilePrinting() {
        open("printing", tab = 1); rule.onNodeWithContentDescription("X+").assertIsNotEnabled(); shot("2b_locked")
    }
    @Test fun filesAndPrint() {
        open(tab = 2); shot("3_files")
        tap("phone_stand_PETG"); settle(1000)
        rule.onNodeWithText("Друкувати").assertIsNotEnabled()
        rule.onNode(isToggleable()).performClick(); settle(300)
        rule.onNodeWithText("Друкувати").assertIsEnabled().performClick(); settle(500)
        waitFor("start") { fake.calls.any { it == "printer.print.start ${fake.file}" } }
    }
    @Test fun printSheetLook() {
        fake = FakePrinter("standby").start(); fake.gcodeBody = "M729\n"
        app.prefs.monitor = MonitorMode.OFF; app.prefs.autoUpdate = false
        app.prefs.printers = listOf(PrinterProfile("x", fake.host)); app.reload(); app.acquire()
        val m = app.client.value!!
        waitFor("ready") { m.state.value.ready }
        val meta = JobMeta("drawer.gcode", 8200.0, 112, 0.2, 0.2, 0.0, 61.0, "PETG", 100, 10000, ".thumbs/a.png", listOf(0, 2))
        rule.setContent { AppTheme(true) { androidx.compose.material3.Surface { FileSheet(m, m.state.value, FileEntry("drawer.gcode", "drawer.gcode", 1, 1.0, meta), {}, {}, {}) } } }
        settle(1500); shot("3d_sheet_look")
    }
    @Test fun stockGcodeBlocked() {
        open(tab = 2); fake.gcodeBody = "M8213\n"
        tap("phone_stand_PETG"); settle(1000)
        rule.onNode(isToggleable()).performClick(); settle(300)
        rule.onNodeWithText("Друкувати").assertIsNotEnabled()
    }
    @Test fun filament() {
        open(tab = 3); settle(1000); shot("4_filament")
        rule.onAllNodesWithText("Подати")[1].performClick(); settle(400); shot("4b_load")
        rule.onNode(isToggleable()).performClick(); settle(200)
        rule.onAllNodesWithText("Подати").onLast().performClick(); settle(300)
        waitFor("load") { fake.scripts.any { it == "M109 S240\nCHANGE_TOOL LANE=CANVAS_2\nM104 S0" } }
    }
    @Test fun history() { open(tab = 4); settle(800); shot("5_history") }
    @Test fun settings() { open(settings = true); shot("6_settings")
        app.updater.state.value = UpdateState(Release("9.9", "", "", 0, ""))
        rule.onNode(hasScrollToIndexAction()).performScrollToIndex(2); settle(300); shot("6b_updates")
        app.updater.state.value = UpdateState()
    }
    @Test @Config(qualifiers = "en-w360dp-h740dp-notnight-xhdpi", application = App::class) fun englishSmall() { open("printing", dark = false); shot("7_en") }
    @Test fun welcome() {
        app.prefs.printers = emptyList(); app.reload()
        rule.setContent { AppTheme(true) { Root(app, {}) } }
        app.acquire(); settle(300); shot("0_welcome")
    }
}
