package com.cctools.app

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.Request
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest

data class Release(val version: String, val notes: String, val url: String, val size: Long, val sha256: String)
data class UpdateState(val release: Release? = null, val progress: Float? = null, val ready: Boolean = false, val checking: Boolean = false, val upToDate: Boolean = false, val error: String? = null)

fun newer(a: String, b: String): Boolean {
    fun parts(s: String) = s.trim().removePrefix("v").split('.').map { p -> p.takeWhile { it.isDigit() }.toIntOrNull() ?: 0 }
    val x = parts(a); val y = parts(b)
    for (i in 0 until maxOf(x.size, y.size)) { val d = x.getOrElse(i) { 0 } - y.getOrElse(i) { 0 }; if (d != 0) return d > 0 }
    return false
}

/** The APK of a GitHub release, or null when it has none with a checksum. */
fun parseRelease(j: JSONObject): Release? {
    val a = j.optJSONArray("assets").objects().firstOrNull { it.str("name").endsWith(".apk") } ?: return null
    val sha = a.str("digest").takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:") ?: return null
    return Release(j.str("tag_name").removePrefix("v"), j.str("body"), a.str("browser_download_url"), a.optLong("size"), sha)
}

/** Finds new versions on GitHub, downloads them and hands them to Android, which itself checks that the signature is the same. */
class Updater(private val app: App, private val scope: CoroutineScope, private val api: String = API) {
    val state = MutableStateFlow(UpdateState())
    val current: String = app.packageManager.getPackageInfo(app.packageName, 0).versionName ?: "0"
    private val lock = Mutex()
    private val file get() = File(app.cacheDir, "update.apk")
    private var pending: Job? = null

    /** On opening the app: at most twice a day, and over mobile data only the check itself. */
    fun auto() {
        pending?.cancel()
        if (!app.prefs.autoUpdate || state.value.release != null || System.currentTimeMillis() - app.prefs.updateChecked < 12 * 3_600_000L) return
        scope.launch(Dispatchers.IO) {
            check()
            if (state.value.release != null && !app.getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered) download()
        }
    }

    fun checkNow() { scope.launch(Dispatchers.IO) { check() } }

    suspend fun check() = lock.withLock {
        state.value = UpdateState(checking = true)
        state.value = try {
            val r = http.newCall(Request.Builder().url(api).header("Accept", "application/vnd.github+json").build()).execute().use {
                if (!it.isSuccessful) throw IOException("HTTP ${it.code}")
                parseRelease(JSONObject(it.body.string()))
            }
            app.prefs.updateChecked = System.currentTimeMillis()
            if (r != null && newer(r.version, current)) UpdateState(r) else UpdateState(upToDate = true)
        } catch (e: IOException) { UpdateState(error = e.message ?: "") } catch (_: JSONException) { UpdateState(error = "JSON") }
    }

    suspend fun download(): Unit = lock.withLock {
        val r = state.value.release ?: return
        if (state.value.ready && file.exists()) return
        state.update { it.copy(progress = 0f, error = null) }
        try {
            val sha = MessageDigest.getInstance("SHA-256")
            http.newCall(Request.Builder().url(r.url).build()).execute().use { resp ->
                if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
                file.outputStream().use { out ->
                    val src = resp.body.byteStream(); val buf = ByteArray(65_536); var done = 0L
                    while (true) {
                        val n = src.read(buf); if (n < 0) break
                        sha.update(buf, 0, n); out.write(buf, 0, n); done += n
                        if (r.size > 0) state.update { it.copy(progress = (done.toFloat() / r.size).coerceAtMost(1f)) }
                    }
                }
            }
            if (!sha.digest().joinToString("") { "%02x".format(it) }.equals(r.sha256, true)) { file.delete(); throw IOException("SHA-256") }
            state.update { it.copy(progress = null, ready = true) }
        } catch (e: IOException) { state.update { it.copy(progress = null, ready = false, error = e.message ?: "") } }
    }

    /** The user pressed "Update". The first time Android asks to allow installs from this app. */
    fun updateNow(ctx: Context) {
        if (!app.packageManager.canRequestPackageInstalls()) {
            ctx.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${app.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }
        scope.launch(Dispatchers.IO) { download(); if (state.value.ready) install(byUser = true) }
    }

    private fun working() = app.client.value?.let { it.state.value.active || it.uploads.get() > 0 } == true || app.orca.value?.state?.value?.step != null

    /** The app went to the background: install without questions where Android 12+ allows it, never during a print or an upload. */
    fun onBackground() {
        if (!app.prefs.autoUpdate || !state.value.ready || Build.VERSION.SDK_INT < 31 || !app.packageManager.canRequestPackageInstalls()) return
        pending = scope.launch(Dispatchers.IO) { delay(5000); if (!working()) install(byUser = false) }
    }

    fun install(byUser: Boolean) {
        val inst = app.packageManager.packageInstaller
        try {
            val p = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                setAppPackageName(app.packageName)
                if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
            val id = inst.createSession(p)
            inst.openSession(id).use { s ->
                s.openWrite("app", 0, file.length()).use { out -> file.inputStream().use { it.copyTo(out) }; s.fsync(out) }
                val i = Intent(app, UpdateReceiver::class.java).putExtra("by_user", byUser)
                s.commit(PendingIntent.getBroadcast(app, id, i, PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)).intentSender)
            }
        } catch (e: IOException) { state.update { it.copy(error = e.message ?: "") } }
        catch (e: SecurityException) { state.update { it.copy(error = e.message ?: "") } }
    }

    companion object { const val API = "https://api.github.com/repos/softraider/centauri-tools/releases/latest" }
}

/** Android's answers to an install session. */
class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_SUCCESS, PackageInstaller.STATUS_FAILURE_ABORTED -> {}
            PackageInstaller.STATUS_PENDING_USER_ACTION ->
                if (intent.getBooleanExtra("by_user", false)) {
                    @Suppress("DEPRECATION") val ask = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                    if (ask != null) ctx.startActivity(ask.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } else try { ctx.packageManager.packageInstaller.abandonSession(intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, 0)) } catch (_: SecurityException) {}
            else -> ctx.app.updater.state.update { it.copy(error = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "") }
        }
    }
}
