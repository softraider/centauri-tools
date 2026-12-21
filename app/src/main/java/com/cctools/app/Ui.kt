package com.cctools.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

private val Dark = darkColorScheme(
    primary = Color(0xFFFF8A50), onPrimary = Color(0xFF3A1400),
    primaryContainer = Color(0xFF5A2A10), onPrimaryContainer = Color(0xFFFFDBCB),
    secondary = Color(0xFFB9C6D2), onSecondary = Color(0xFF22303B),
    secondaryContainer = Color(0xFF33404B), onSecondaryContainer = Color(0xFFDCE6EF),
    background = Color(0xFF0E1216), onBackground = Color(0xFFE6EAEE),
    surface = Color(0xFF0E1216), onSurface = Color(0xFFE6EAEE),
    surfaceVariant = Color(0xFF28313A), onSurfaceVariant = Color(0xFFA5B0BA),
    surfaceContainer = Color(0xFF171D23), surfaceContainerHigh = Color(0xFF1F262D),
    surfaceContainerHighest = Color(0xFF28313A), surfaceContainerLow = Color(0xFF141A1F),
    outline = Color(0xFF56626D), outlineVariant = Color(0xFF333D46),
    error = Color(0xFFFF8F86), onError = Color(0xFF4A0906), errorContainer = Color(0xFF5C1512), onErrorContainer = Color(0xFFFFDAD6),
)
private val Light = lightColorScheme(
    primary = Color(0xFFA83E0B), onPrimary = Color.White,
    primaryContainer = Color(0xFFFFDBCB), onPrimaryContainer = Color(0xFF3A1400),
    secondary = Color(0xFF475764), onSecondary = Color.White,
    secondaryContainer = Color(0xFFDCE5ED), onSecondaryContainer = Color(0xFF1C2A35),
    background = Color(0xFFF3F5F7), onBackground = Color(0xFF171C20),
    surface = Color(0xFFF3F5F7), onSurface = Color(0xFF171C20),
    surfaceVariant = Color(0xFFE1E6EA), onSurfaceVariant = Color(0xFF55616B),
    surfaceContainer = Color.White, surfaceContainerHigh = Color(0xFFF8F9FA),
    surfaceContainerHighest = Color(0xFFE6EAED), surfaceContainerLow = Color.White,
    outline = Color(0xFF84909A), outlineVariant = Color(0xFFD0D7DD),
)

@Composable
fun AppTheme(dark: Boolean, content: @Composable () -> Unit) = MaterialTheme(if (dark) Dark else Light, content = content)

/** Chart colours: validated pair, one per surface. Nozzle is always orange, bed always blue. */
data class SeriesColors(val nozzle: Color, val bed: Color)
@Composable
fun seriesColors(): SeriesColors =
    if (MaterialTheme.colorScheme.background.red < 0.5f) SeriesColors(Color(0xFFE76624), Color(0xFF338CED))
    else SeriesColors(Color(0xFFF47230), Color(0xFF257DE0))

@Composable
fun Ic(@DrawableRes id: Int, desc: String? = null, modifier: Modifier = Modifier, tint: Color = androidx.compose.material3.LocalContentColor.current) =
    Icon(painterResource(id), desc, modifier, tint)

@Composable
fun Section(@StringRes title: Int? = null, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    Card(
        modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (title != null) Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(title), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                action?.invoke()
            }
            content()
        }
    }
}

@Composable
fun Banner(title: String, text: String, error: Boolean = true, action: (@Composable () -> Unit)? = null) {
    val c = MaterialTheme.colorScheme
    Card(
        Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(if (error) c.errorContainer else c.secondaryContainer, if (error) c.onErrorContainer else c.onSecondaryContainer),
    ) {
        Row(Modifier.padding(14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Ic(R.drawable.ic_warning)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, fontWeight = FontWeight.SemiBold)
                if (text.isNotBlank()) Text(text.trim(), style = MaterialTheme.typography.bodyMedium)
                action?.invoke()
            }
        }
    }
}

/** Confirmation dialog. With [check] the action stays locked until the box is ticked. */
@Composable
fun Confirm(title: String, text: String, ok: String, check: String? = null, danger: Boolean = false, onDismiss: () -> Unit, onOk: () -> Unit) {
    var ticked by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (text.isNotEmpty()) Text(text)
                if (check != null) CheckRow(check, ticked) { ticked = it }
            }
        },
        confirmButton = {
            TextButton(
                { onDismiss(); onOk() }, enabled = check == null || ticked,
                colors = if (danger) ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error) else ButtonDefaults.textButtonColors(),
            ) { Text(ok) }
        },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.back)) } },
    )
}

@Composable
fun CheckRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked, onChange)
        Text(label, Modifier.weight(1f))
    }
}

@Composable
fun NumberDialog(title: String, initial: String, suffix: String, max: Double, presets: List<Int> = emptyList(), onDismiss: () -> Unit, onOk: (Double) -> Unit) {
    var v by remember { mutableStateOf(initial) }
    val num = v.replace(',', '.').toDoubleOrNull()
    val ok = num != null && num in 0.0..max
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    v, { v = it }, singleLine = true, suffix = { Text(suffix) }, isError = !ok,
                    supportingText = { Text("0–${max.roundToInt()} $suffix") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    presets.forEach { p -> TextButton({ onDismiss(); onOk(p.toDouble()) }) { Text(if (p == 0) stringResource(R.string.off) else "$p") } }
                }
            }
        },
        confirmButton = { TextButton({ onDismiss(); onOk(num!!) }, enabled = ok) { Text(stringResource(R.string.set)) } },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.back)) } },
    )
}

private val images = object : LruCache<String, Bitmap>(24 * 1024) {
    override fun sizeOf(key: String, value: Bitmap) = value.byteCount / 1024
}

suspend fun loadBitmap(m: Moonraker, url: HttpUrl): Bitmap? {
    images.get(url.toString())?.let { return it }
    return withContext(Dispatchers.IO) {
        try {
            http.newCall(m.authed(url)).execute().use { r ->
                if (r.isSuccessful) r.body.bytes().let { BitmapFactory.decodeByteArray(it, 0, it.size) } else null
            }
        } catch (_: java.io.IOException) { null }
    }?.also { images.put(url.toString(), it) }
}

@Composable
fun Thumb(m: Moonraker, path: String?, size: Dp, version: Long = 0) {
    val bmp by produceState<Bitmap?>(null, path, version) {
        value = path?.let { loadBitmap(m, m.fileUrl(it).newBuilder().addQueryParameter("v", "$version").build()) }
    }
    Box(
        Modifier.size(size).background(MaterialTheme.colorScheme.surfaceContainerHighest, RoundedCornerShape(10.dp)),
        contentAlignment = Alignment.Center,
    ) {
        bmp?.let { androidx.compose.foundation.Image(it.asImageBitmap(), null, Modifier.size(size).padding(2.dp), contentScale = ContentScale.Fit) }
            ?: Ic(R.drawable.ic_print, tint = MaterialTheme.colorScheme.outline)
    }
}

fun duration(ctx: Context, sec: Double): String {
    val min = (sec / 60).roundToInt()
    return when {
        min < 1 -> ctx.getString(R.string.d_less_min)
        min < 60 -> ctx.getString(R.string.d_min, min)
        else -> ctx.getString(R.string.d_hm, min / 60, min % 60)
    }
}

fun locale(ctx: Context): Locale = ctx.resources.configuration.locales[0]
fun clock(inSeconds: Double): String = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(System.currentTimeMillis() + (inSeconds * 1000).toLong()))
fun dateTime(ctx: Context, unix: Double): String =
    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, locale(ctx)).format(Date((unix * 1000).toLong()))
fun fmt(v: Double, digits: Int = 1): String = String.format(Locale.US, "%.${digits}f", v)

fun stateText(ctx: Context, s: PrinterState): String = ctx.getString(
    when (s.conn) {
        Conn.OFFLINE -> R.string.st_offline
        Conn.CONNECTING -> R.string.st_connecting
        Conn.KLIPPY_DOWN -> R.string.st_klippy
        Conn.READY -> when (s.job) {
            "printing" -> R.string.st_printing
            "paused" -> R.string.st_paused
            "complete" -> R.string.st_complete
            "cancelled" -> R.string.st_cancelled
            "error" -> R.string.st_error
            else -> if (s.busy) R.string.st_busy else R.string.st_idle
        }
    },
)

fun parseColor(hex: String): Color? {
    val h = hex.trim().removePrefix("#").take(6)
    return if (h.length == 6) h.toLongOrNull(16)?.let { Color(0xFF000000 or it) } else null
}
