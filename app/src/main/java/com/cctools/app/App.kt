package com.cctools.app

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

data class PrinterProfile(val name: String, val host: String, val apiKey: String = "", val spoolman: String = "", val orca: String = "", val orcaKey: String = "")

enum class MonitorMode { OFF, PRINTING, ALWAYS }

class Prefs(ctx: Context) {
    private val p: SharedPreferences = ctx.getSharedPreferences("cctools", Context.MODE_PRIVATE)

    var printers: List<PrinterProfile>
        get() = p.getString("printers", null)?.let { s ->
            JSONArray(s).objects().map { PrinterProfile(it.str("name"), it.str("host"), it.str("key"), it.str("spoolman"), it.str("orca"), it.str("orca_key")) }
        } ?: emptyList()
        set(v) = p.edit().putString("printers", JSONArray(v.map {
            JSONObject().put("name", it.name).put("host", it.host).put("key", it.apiKey).put("spoolman", it.spoolman).put("orca", it.orca).put("orca_key", it.orcaKey)
        }).toString()).apply()
    var selected: Int
        get() = p.getInt("selected", 0)
        set(v) = p.edit().putInt("selected", v).apply()
    var lang: String
        get() = p.getString("lang", "") ?: ""
        set(v) = p.edit().putString("lang", v).apply()
    var theme: String
        get() = p.getString("theme", "") ?: ""
        set(v) = p.edit().putString("theme", v).apply()
    var monitor: MonitorMode
        get() = MonitorMode.entries.getOrElse(p.getInt("monitor", 1)) { MonitorMode.PRINTING }
        set(v) = p.edit().putInt("monitor", v.ordinal).apply()
    var autoUpdate: Boolean
        get() = p.getBoolean("auto_update", true)
        set(v) = p.edit().putBoolean("auto_update", v).apply()
    var updateChecked: Long
        get() = p.getLong("update_checked", 0)
        set(v) = p.edit().putLong("update_checked", v).apply()
    var starred: Set<String>
        get() = p.getStringSet("starred", emptySet())!!.toSet()
        set(v) = p.edit().putStringSet("starred", v).apply()

    /** Spoolman address last reported by a printer, so spools stay visible while that printer is off. */
    fun cachedSpoolman(host: String) = p.getString("spoolman:$host", "") ?: ""
    fun cacheSpoolman(host: String, url: String) = p.edit().putString("spoolman:$host", url).apply()
}

class App : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    lateinit var prefs: Prefs
    val profile = MutableStateFlow<PrinterProfile?>(null)
    val client = MutableStateFlow<Moonraker?>(null)
    val orca = MutableStateFlow<Orca?>(null)
    val updater by lazy { Updater(this, scope) }

    private var users = 0

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        reload()
    }

    /** Rebuilds the client after the printer list or the selection changed. */
    @Synchronized fun reload() {
        val list = prefs.printers
        val pr = list.getOrNull(prefs.selected) ?: list.firstOrNull()
        if (pr == profile.value && client.value != null) return
        client.value?.stop()
        profile.value = pr
        client.value = pr?.let { p -> parseBase(p.host)?.let { Moonraker(it, p.apiKey, scope) } }
        orca.value?.close()
        orca.value = pr?.let { p -> parseBase(p.orca)?.let { Orca(it, p.orcaKey, java.io.File(cacheDir, "orca")) } }
        if (users > 0) client.value?.start()
    }

    /** The connection lives while the UI is visible or the monitor service runs. */
    @Synchronized fun acquire() { if (users++ == 0) client.value?.start() }
    @Synchronized fun release() { if (--users <= 0) { users = 0; client.value?.stop() } }
}

val Context.app get() = applicationContext as App

/** Applies the language picked in settings; empty means "same as the phone". */
fun Context.localized(): Context {
    val lang = getSharedPreferences("cctools", Context.MODE_PRIVATE).getString("lang", "") ?: ""
    if (lang.isEmpty()) return this
    return createConfigurationContext(Configuration(resources.configuration).apply { setLocale(Locale.forLanguageTag(lang)) })
}
