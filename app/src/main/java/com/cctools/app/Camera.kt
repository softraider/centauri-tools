package com.cctools.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okio.BufferedSource
import okio.ByteString.Companion.decodeHex
import java.io.IOException
import java.util.concurrent.atomic.AtomicReference

private val SOI = "ffd8ff".decodeHex()
private val EOI = "ffd9".decodeHex()

/** Reads the next JPEG from an MJPEG (multipart/x-mixed-replace) stream, or null at the end. */
fun nextJpeg(src: BufferedSource): ByteArray? {
    var length = -1L
    while (true) {
        // Binary data would only show up here if the server sends no part headers at all.
        if (src.request(3) && src.buffer.rangeEquals(0, SOI)) break
        val line = src.readUtf8Line() ?: return null
        if (line.startsWith("Content-Length:", true)) length = line.substringAfter(':').trim().toLongOrNull() ?: -1
        if (line.isEmpty() && length > 0) break
    }
    if (length in 1..20_000_000) return src.readByteArray(length)
    val end = src.indexOf(EOI, 2)
    return if (end < 0) null else src.readByteArray(end + 2)
}

/** Live camera frames; reconnects by itself. Emits null when the stream is not available. */
fun mjpeg(m: Moonraker, url: String): Flow<Bitmap?> = callbackFlow {
    val u = url.toHttpUrlOrNull()
    if (u == null) { trySend(null); awaitClose {}; return@callbackFlow }
    val current = AtomicReference(http.newCall(m.authed(u)))
    val job = launch(Dispatchers.IO) {
        while (true) {
            ensureActive()
            try {
                current.get().execute().use { r ->
                    if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
                    val src = r.body.source()
                    while (true) {
                        ensureActive()
                        val jpg = nextJpeg(src) ?: break
                        BitmapFactory.decodeByteArray(jpg, 0, jpg.size)?.let { trySend(it) }
                    }
                }
            } catch (_: IOException) {
                trySend(null)
            }
            delay(3000)
            current.set(http.newCall(m.authed(u)))
        }
    }
    awaitClose { job.cancel(); current.get().cancel() }
}.conflate().flowOn(Dispatchers.IO)

@Composable
fun CameraView(m: Moonraker, cam: Webcam) {
    var frame by remember(cam) { mutableStateOf<Bitmap?>(null) }
    var failed by remember(cam) { mutableStateOf(false) }
    var full by remember { mutableStateOf(false) }
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(m, cam) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            mjpeg(m, cam.stream).collect { if (it == null) failed = true else { frame = it; failed = false } }
        }
    }
    Box(
        Modifier.fillMaxWidth().aspectRatio(frame?.let { it.width.toFloat() / it.height } ?: (864f / 480f))
            .clip(RoundedCornerShape(14.dp)).background(Color.Black).clickable(enabled = frame != null) { full = true },
        contentAlignment = Alignment.Center,
    ) {
        frame?.let { Image(it.asImageBitmap(), stringResource(R.string.camera), Modifier.fillMaxSize(), contentScale = ContentScale.Fit, alpha = if (failed) 0.4f else 1f) }
        if (frame == null || failed) Text(stringResource(if (failed) R.string.cam_fail else R.string.cam_wait), color = Color.White)
        if (frame != null) Ic(R.drawable.ic_fullscreen, null, Modifier.align(Alignment.BottomEnd).padding(10.dp), Color.White)
    }
    if (full) Dialog({ full = false }, DialogProperties(usePlatformDefaultWidth = false)) {
        var scale by remember { mutableFloatStateOf(1f) }
        var offset by remember { mutableStateOf(Offset.Zero) }
        Box(
            Modifier.fillMaxSize().background(Color.Black).pointerInput(Unit) {
                detectTransformGestures { _, pan, zoom, _ ->
                    scale = (scale * zoom).coerceIn(1f, 6f)
                    val mx = size.width * (scale - 1) / 2
                    val my = size.height * (scale - 1) / 2
                    offset = Offset((offset.x + pan.x).coerceIn(-mx, mx), (offset.y + pan.y).coerceIn(-my, my))
                }
            },
            contentAlignment = Alignment.Center,
        ) {
            frame?.let {
                Image(it.asImageBitmap(), stringResource(R.string.camera), Modifier.fillMaxSize().graphicsLayer {
                    scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y
                }, contentScale = ContentScale.Fit)
            }
            IconButton({ full = false }, Modifier.align(Alignment.TopEnd).padding(24.dp)) { Ic(R.drawable.ic_close, stringResource(R.string.back), tint = Color.White) }
        }
    }
}
