package com.cctools.app

import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.security.MessageDigest

@RunWith(RobolectricTestRunner::class)
@Config(application = App::class)
class UpdaterTest {
    private val app get() = ApplicationProvider.getApplicationContext<App>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val server = MockWebServer()
    private val apk = "pretend apk".repeat(5000)
    private var tag = "v99.0"
    private var sha = MessageDigest.getInstance("SHA-256").digest(apk.toByteArray()).joinToString("") { "%02x".format(it) }
    private lateinit var u: Updater

    @Before fun up() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = MockResponse.Builder().body(
                if (request.url.encodedPath == "/latest") """{"tag_name":"$tag","body":"notes","assets":[{"name":"a.apk","size":${apk.length},"digest":"sha256:$sha","browser_download_url":"${server.url("/a.apk")}"}]}""" else apk).build()
        }
        server.start()
        u = Updater(app, scope, server.url("/latest").toString())
    }
    @After fun down() { scope.cancel(); server.close() }

    @Test fun comparesVersions() {
        assertTrue(newer("1.10", "1.9")); assertTrue(newer("v2.0", "1.9.9")); assertTrue(newer("1.2.1", "1.2"))
        assertFalse(newer("1.2", "1.2")); assertFalse(newer("1.2", "1.2.0")); assertFalse(newer("1.1", "1.2"))
        assertNull(parseRelease(org.json.JSONObject("""{"tag_name":"v9","assets":[{"name":"a.apk"}]}""")))
    }

    @Test fun downloadsAndInstalls() = runBlocking {
        u.check(); u.download()
        assertTrue(u.state.value.toString(), u.state.value.ready)
        assertEquals(apk, File(app.cacheDir, "update.apk").readText())
        u.install(byUser = true)
        assertNull(u.state.value.error)
        assertEquals(1, app.packageManager.packageInstaller.mySessions.size)
    }

    @Test fun rejectsWrongChecksum() = runBlocking {
        sha = "00"; u.check(); u.download()
        assertFalse(u.state.value.ready); assertEquals("SHA-256", u.state.value.error)
        assertFalse(File(app.cacheDir, "update.apk").exists())
    }

    @Test fun currentVersionIsLatest() = runBlocking {
        tag = "v" + u.current; u.check()
        assertTrue(u.state.value.upToDate); assertNull(u.state.value.release)
    }

    @Test fun asksForPermissionFirst() {
        shadowOf(app.packageManager).setCanRequestPackageInstalls(false)
        u.updateNow(app)
        assertEquals("android.settings.MANAGE_UNKNOWN_APP_SOURCES", shadowOf(app).nextStartedActivity.action)
    }

    @Test fun waitsForPrintToEnd() {
        runBlocking { u.check(); u.download() }
        shadowOf(app.packageManager).setCanRequestPackageInstalls(true)
        val fake = FakePrinter("printing").start()
        app.prefs.monitor = MonitorMode.OFF
        app.prefs.printers = listOf(PrinterProfile("x", fake.host)); app.reload(); app.acquire()
        waitFor("printing") { app.client.value!!.state.value.active }
        u.onBackground(); Thread.sleep(6000)
        assertEquals(0, app.packageManager.packageInstaller.mySessions.size)
        fake.push("print_stats", """{"state":"complete"}""")
        waitFor("done") { !app.client.value!!.state.value.active }
        u.onBackground()
        waitFor("session") { app.packageManager.packageInstaller.mySessions.size == 1 }
        app.release(); fake.server.close()
    }

    /** The real release page: GITHUB_LIVE=1. */
    @Test fun liveGithub() = runBlocking {
        assumeTrue(System.getenv("GITHUB_LIVE") != null)
        val r = http.newCall(okhttp3.Request.Builder().url(Updater.API).build()).execute().use { parseRelease(org.json.JSONObject(it.body.string())) }!!
        println("LIVE $r")
        val live = Updater(app, scope); live.state.value = UpdateState(r); live.download()
        assertTrue(live.state.value.toString(), live.state.value.ready)
        println("LIVE downloaded ${File(app.cacheDir, "update.apk").length()} bytes, checksum ok, app version ${live.current}")
    }
}
