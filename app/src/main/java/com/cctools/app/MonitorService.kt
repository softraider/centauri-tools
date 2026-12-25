package com.cctools.app

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.launch

enum class Alert { DONE, PAUSED, ERROR, CANCELLED, AFC, SHUTDOWN, LOST }

/** Turns state changes into alerts. Pure, so it can be tested without a phone. */
class AlertTracker {
    private var prev: PrinterState? = null
    private var wasPrinting = false
    private var offlineSince = 0L
    private var lostSent = false

    fun next(s: PrinterState, now: Long): Alert? {
        if (s.conn == Conn.OFFLINE || s.conn == Conn.CONNECTING) {
            if (!wasPrinting) return null
            if (offlineSince == 0L) offlineSince = now
            if (!lostSent && now - offlineSince > LOST_AFTER) { lostSent = true; return Alert.LOST }
            return null
        }
        offlineSince = 0
        lostSent = false
        val p = prev
        if (s.conn == Conn.KLIPPY_DOWN) {
            val alert = if (wasPrinting) Alert.SHUTDOWN else null
            wasPrinting = false
            prev = null
            return alert
        }
        prev = s
        val before = wasPrinting
        wasPrinting = s.active
        if (p == null && !before) return null
        return when {
            s.afcError && p?.afcError != true -> Alert.AFC
            s.job != p?.job && s.paused -> Alert.PAUSED
            before && s.job == "complete" -> Alert.DONE
            before && s.job == "error" -> Alert.ERROR
            before && s.job == "cancelled" -> Alert.CANCELLED
            else -> null
        }
    }

    companion object { const val LOST_AFTER = 60_000L }
}

class MonitorService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var ctx: Context
    private lateinit var nm: NotificationManager
    private var wake: PowerManager.WakeLock? = null
    private var wifi: WifiManager.WifiLock? = null
    private var started = false
    private var idleSince = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ctx = localized()
        nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_PROGRESS, ctx.getString(R.string.ch_progress), NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(CH_ALERT, ctx.getString(R.string.ch_alert), NotificationManager.IMPORTANCE_HIGH))
        wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "cctools:monitor").apply { setReferenceCounted(false) }
        @Suppress("DEPRECATION")
        wifi = applicationContext.getSystemService(WifiManager::class.java)
            .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "cctools:monitor").apply { setReferenceCounted(false) }
    }

    @OptIn(kotlinx.coroutines.FlowPreview::class, ExperimentalCoroutinesApi::class)
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val n = progressNotification(app.client.value?.state?.value ?: PrinterState())
        if (Build.VERSION.SDK_INT >= 29) startForeground(ID_PROGRESS, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        else startForeground(ID_PROGRESS, n)
        if (!started) {
            started = true
            running = true
            app.acquire()
            scope.launch {
                app.client.collectLatest { c ->
                    if (c == null) { stopSelf(); return@collectLatest }
                    val tracker = AlertTracker()
                    // Alerts follow every state change; the ticker also catches "nothing arrives any more".
                    launch { c.state.collect { check(tracker, it) } }
                    launch {
                        while (true) {
                            kotlinx.coroutines.delay(5000)
                            check(tracker, c.state.value)
                            tick(c.state.value)
                        }
                    }
                    c.state.sample(3000).collect { nm.notify(ID_PROGRESS, progressNotification(it)) }
                }
            }
        }
        return START_STICKY
    }

    private fun check(t: AlertTracker, s: PrinterState) {
        t.next(s, System.currentTimeMillis())?.let { alert(it, s) }
    }

    private fun tick(s: PrinterState) {
        val mode = app.prefs.monitor
        val now = System.currentTimeMillis()
        if (s.active && s.ready) idleSince = 0 else if (idleSince == 0L) idleSince = now
        // When the link drops mid-print the last known job stays "active"; keep trying for ten minutes.
        val grace = if (s.active) 600_000 else 20_000
        val expired = idleSince != 0L && now - idleSince > grace
        if (s.active && !expired) {
            // Re-armed every tick, so a stuck service can never hold the CPU for long.
            wake?.acquire(60_000)
            if (wifi?.isHeld == false) wifi?.acquire()
        } else if (wifi?.isHeld == true) wifi?.release()
        if (mode == MonitorMode.OFF || (mode == MonitorMode.PRINTING && expired)) stopSelf()
    }

    private fun open() = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)

    private fun progressNotification(s: PrinterState): Notification {
        val b = Notification.Builder(this, CH_PROGRESS).setSmallIcon(R.drawable.ic_print).setOngoing(true)
            .setOnlyAlertOnce(true).setContentIntent(open())
        if (s.active) {
            val pct = (s.progress * 100).toInt()
            b.setContentTitle("$pct% · ${s.file.substringAfterLast('/')}").setProgress(100, pct, false)
            b.setContentText(listOfNotNull(
                ctx.getString(if (s.paused) R.string.st_paused else R.string.st_printing),
                s.remaining?.let { ctx.getString(R.string.left, duration(ctx, it)) },
                s.remaining?.let { "→ " + clock(it) },
            ).joinToString(" · "))
        } else {
            b.setContentTitle(app.profile.value?.name ?: ctx.getString(R.string.app_name)).setContentText(stateText(ctx, s))
        }
        return b.build()
    }

    private fun alert(a: Alert, s: PrinterState) {
        val title = ctx.getString(when (a) {
            Alert.DONE -> R.string.al_done
            Alert.PAUSED -> R.string.al_paused
            Alert.ERROR -> R.string.al_error
            Alert.CANCELLED -> R.string.al_cancelled
            Alert.AFC -> R.string.al_afc
            Alert.SHUTDOWN -> R.string.al_shutdown
            Alert.LOST -> R.string.al_lost
        })
        val text = when (a) {
            Alert.AFC -> s.afcMessage
            Alert.ERROR -> s.jobMessage
            Alert.SHUTDOWN -> s.message
            else -> s.file.substringAfterLast('/')
        }
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        nm.notify(ID_ALERT + a.ordinal, Notification.Builder(this, CH_ALERT).setSmallIcon(R.drawable.ic_print)
            .setContentTitle(title).setContentText(text).setStyle(Notification.BigTextStyle().bigText(text))
            .setAutoCancel(true).setContentIntent(open()).build())
    }

    override fun onDestroy() {
        running = false
        scope.cancel()
        if (wake?.isHeld == true) wake?.release()
        if (wifi?.isHeld == true) wifi?.release()
        if (started) app.release()
        super.onDestroy()
    }

    companion object {
        private const val CH_PROGRESS = "progress"
        private const val CH_ALERT = "alert"
        private const val ID_PROGRESS = 1
        private const val ID_ALERT = 10
        @Volatile var running = false

        fun start(ctx: Context) {
            if (running) return
            try {
                ctx.startForegroundService(Intent(ctx, MonitorService::class.java))
            } catch (_: IllegalStateException) {
                // Android refuses foreground services started from the background; the next time the app opens it retries.
            }
        }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        // An update closes the app, so permanent monitoring has to be started again after it as well.
        if ((intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) && ctx.app.prefs.monitor == MonitorMode.ALWAYS) MonitorService.start(ctx)
    }
}
