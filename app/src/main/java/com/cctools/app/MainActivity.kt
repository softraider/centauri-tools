package com.cctools.app

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.*
import androidx.compose.ui.res.*
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.style.*
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle

import android.Manifest
import android.content.Context
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun attachBaseContext(base: Context) = super.attachBaseContext(base.localized())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = app
        val sysDark = resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK == android.content.res.Configuration.UI_MODE_NIGHT_YES
        val dark = when (app.prefs.theme) { "dark" -> true; "light" -> false; else -> sysDark }
        val bars = if (dark) SystemBarStyle.dark(android.graphics.Color.TRANSPARENT) else SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(bars, bars)
        setContent { AppTheme(dark) { Root(app, onLook = { recreate() }) } }
    }

    override fun onStart() { super.onStart(); app.acquire(); app.updater.auto() }
    override fun onStop() { super.onStop(); app.release(); if (!isChangingConfigurations) app.updater.onBackground() }
}

private enum class Tab(val title: Int, val icon: Int) {
    PRINTER(R.string.tab_printer, R.drawable.ic_print),
    CONTROL(R.string.tab_control, R.drawable.ic_tune),
    FILES(R.string.tab_files, R.drawable.ic_folder),
    FILAMENT(R.string.tab_filament, R.drawable.ic_album),
    HISTORY(R.string.tab_history, R.drawable.ic_history),
    ORCA(R.string.tab_orca, R.drawable.ic_layers),
}

/** Bottom bar order; the Orca tab is there only when its address is set. */
private fun tabs(orca: Boolean) = listOfNotNull(Tab.PRINTER, Tab.CONTROL, if (orca) Tab.ORCA else null, Tab.FILES, Tab.FILAMENT, Tab.HISTORY)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Root(app: App, onLook: () -> Unit, startTab: Int = 0, startSettings: Boolean = false) {
    val ctx = LocalContext.current
    val profile by app.profile.collectAsStateWithLifecycle()
    val client by app.client.collectAsStateWithLifecycle()
    val orca by app.orca.collectAsStateWithLifecycle()
    val update by app.updater.state.collectAsStateWithLifecycle()
    var tab by androidx.compose.runtime.saveable.rememberSaveable { mutableIntStateOf(startTab) }
    var settings by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(startSettings) }
    var stop by remember { mutableStateOf(false) }
    val snack = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val toast: (String) -> Unit = { scope.launch { snack.showSnackbar(it, withDismissAction = true) } }
    val m = client
    val s = m?.state?.collectAsStateWithLifecycle()?.value ?: PrinterState()

    LaunchedEffect(m) { m?.errors?.collect { snack.showSnackbar(it, withDismissAction = true, duration = SnackbarDuration.Long) } }
    val liveSpoolman = m?.spoolmanUrl?.collectAsStateWithLifecycle()?.value
    LaunchedEffect(liveSpoolman) { if (liveSpoolman != null) profile?.let { app.prefs.cacheSpoolman(it.host, liveSpoolman) } }
    val spoolman = profile?.let { it.spoolman.ifEmpty { liveSpoolman ?: app.prefs.cachedSpoolman(it.host) } } ?: ""

    val askNotify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(s.active, profile != null) {
        val mode = app.prefs.monitor
        if (profile == null || mode == MonitorMode.OFF) return@LaunchedEffect
        if (Build.VERSION.SDK_INT >= 33 && ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) askNotify.launch(Manifest.permission.POST_NOTIFICATIONS)
        if (s.active || mode == MonitorMode.ALWAYS) MonitorService.start(ctx)
    }
    BackHandler(settings) { settings = false }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(if (settings) stringResource(R.string.settings) else profile?.name ?: stringResource(R.string.app_name), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (!settings && profile != null) Text(stateText(ctx, s), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                },
                navigationIcon = { if (settings) IconButton({ settings = false }) { Ic(R.drawable.ic_arrow_back, stringResource(R.string.back)) } },
                actions = {
                    if (!settings) {
                        if (s.ready) IconButton({ stop = true }) { Ic(R.drawable.ic_dangerous, stringResource(R.string.estop), tint = MaterialTheme.colorScheme.error) }
                        IconButton({ settings = true }) { Ic(R.drawable.ic_settings, stringResource(R.string.settings)) }
                    }
                },
            )
        },
        bottomBar = {
            if (!settings && m != null) NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                tabs(orca != null).forEach { t ->
                    NavigationBarItem(t.ordinal == tab, { tab = t.ordinal }, { Ic(t.icon) }, label = { Text(stringResource(t.title), maxLines = 1, softWrap = false, fontSize = if (orca != null) 10.sp else 11.sp, letterSpacing = 0.sp) })
                }
            }
        },
        snackbarHost = { SnackbarHost(snack) },
    ) { pad ->
        Box(Modifier.padding(pad).consumeWindowInsets(pad).imePadding()) {
            when {
                settings -> SettingsScreen(app.prefs, app.updater, { app.reload() }, onLook) {
                    if (it == MonitorMode.ALWAYS || (it == MonitorMode.PRINTING && s.active)) MonitorService.start(ctx)
                }
                m == null -> Welcome { p -> app.prefs.printers = listOf(p); app.prefs.selected = 0; app.reload() }
                else -> Column {
                    if (update.release != null && !s.active) Box(Modifier.padding(12.dp, 12.dp, 12.dp, 0.dp)) { UpdateBanner(app.updater, update) }
                    if (s.conn == Conn.OFFLINE || s.conn == Conn.CONNECTING) Box(Modifier.padding(12.dp, 12.dp, 12.dp, 0.dp)) {
                        Banner(stringResource(R.string.no_link, profile?.host ?: ""), stringResource(R.string.no_link_text), error = false)
                    }
                    when (Tab.entries[tab]) {
                        Tab.PRINTER -> DashboardScreen(m, s)
                        Tab.CONTROL -> ControlScreen(m, s, app.prefs)
                        Tab.FILES -> FilesScreen(m, s, toast) { tab = 0 }
                        Tab.FILAMENT -> FilamentScreen(m, s, spoolman, toast)
                        Tab.HISTORY -> HistoryScreen(m, s)
                        Tab.ORCA -> orca?.let { OrcaScreen(it, m, s, spoolman, toast) { tab = 0 } } ?: DashboardScreen(m, s)
                    }
                }
            }
        }
    }
    if (stop) Confirm(stringResource(R.string.estop_q), stringResource(R.string.estop_text), stringResource(R.string.estop), danger = true, onDismiss = { stop = false }) { m?.send("printer.emergency_stop") }
}

@Composable
private fun Welcome(onSave: (PrinterProfile) -> Unit) {
    var host by remember { mutableStateOf("") }
    Column(Modifier.fillMaxSize().padding(24.dp), Arrangement.spacedBy(16.dp, Alignment.CenterVertically)) {
        Text(stringResource(R.string.welcome), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
        Text(stringResource(R.string.welcome_text), color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedTextField(host, { host = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(stringResource(R.string.p_host)) }, placeholder = { Text("192.168.1.50") })
        Button({ onSave(PrinterProfile("Centauri Carbon", host.trim())) }, Modifier.fillMaxWidth().height(52.dp), enabled = parseBase(host) != null) { Text(stringResource(R.string.connect)) }
    }
}
