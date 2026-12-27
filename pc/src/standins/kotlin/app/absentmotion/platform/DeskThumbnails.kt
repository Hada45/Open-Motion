package app.absentmotion.platform

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Codec
import org.jetbrains.skia.Data

private class Animation(val frames: List<ImageBitmap>, val durations: IntArray, val bytes: Long) {
    private val length = durations.sum().coerceAtLeast(1)

    fun at(now: Long): Int {
        var left = (now % length).toInt()
        var at = 0
        while (at < frames.size - 1 && left >= durations[at]) left -= durations[at++]
        return at
    }
}

private val animations = LinkedHashMap<String, Animation>(64, 0.75f, true)

private fun keep(path: String, animation: Animation) = synchronized(animations) {
    animations[path] = animation
    var total = animations.values.sumOf { it.bytes }
    val oldest = animations.values.iterator()
    while (total > CacheBytes && animations.size > 1) { total -= oldest.next().bytes; oldest.remove() }
}

internal fun decodeFrames(bytes: ByteArray): Pair<List<org.jetbrains.skia.Bitmap>, IntArray>? = runCatching {
    val codec = Codec.makeFromData(Data.makeFromBytes(bytes))
    val info = codec.imageInfo.withColorAlphaType(org.jetbrains.skia.ColorAlphaType.PREMUL)
    val count = codec.frameCount.coerceAtLeast(1).let { if (it * info.width.toLong() * info.height * 4 > AnimationBytes) 1 else it }
    val frames = codec.framesInfo
    val decoded = ArrayList<org.jetbrains.skia.Bitmap>(count)
    for (i in 0 until count) {
        val bitmap = org.jetbrains.skia.Bitmap()
        val prior = frames.getOrNull(i)?.requiredFrame?.takeIf { i > 0 && it in 0 until i }
        if (prior == null) {
            bitmap.allocPixels(info)
            bitmap.erase(0)
            codec.readPixels(bitmap, i)
        } else {
            bitmap.installPixels(info, decoded[prior].readPixels(info, info.minRowBytes, 0, 0), info.minRowBytes)
            if (runCatching { codec.readPixels(bitmap, i, prior) }.isFailure) { bitmap.erase(0); codec.readPixels(bitmap, i) }
        }
        bitmap.setImmutable()
        decoded += bitmap
    }
    decoded to IntArray(count) { frames.getOrNull(it)?.duration?.coerceAtLeast(20) ?: 100 }
}.getOrNull()

private fun decode(bytes: ByteArray): Animation? {
    val (frames, durations) = decodeFrames(bytes) ?: return null
    return Animation(frames.map { it.asComposeImageBitmap() }, durations, frames.sumOf { it.width.toLong() * it.height * 4 })
}

private const val PICTURE_TICK_MS = 80L
private const val CacheBytes = 48L shl 20
private const val AnimationBytes = 32L shl 20

private val pictureTime = mutableLongStateOf(0)
private val pictureClock = flow<Unit> {
    while (true) {
        val now = System.nanoTime() / 1_000_000
        pictureTime.longValue = now
        delay(PICTURE_TICK_MS - now % PICTURE_TICK_MS)
    }
}.shareIn(CoroutineScope(Dispatchers.Default), SharingStarted.WhileSubscribed())

@Composable
fun EffectPicture(catalog: app.absentmotion.effects.EffectCatalog, path: String?, scale: ContentScale) {
    if (path == null) return
    val animation by key(path) {
        produceState(synchronized(animations) { animations[path] }, catalog) {
            if (value == null) value = withContext(Dispatchers.IO) { catalog.bytes(path)?.let(::decode) }?.also { keep(path, it) }
        }
    }
    val shown = animation ?: return
    val frame by remember(shown) { derivedStateOf { shown.at(pictureTime.longValue) } }
    if (shown.frames.size > 1 && androidx.compose.ui.platform.LocalWindowInfo.current.isWindowFocused) LaunchedEffect(Unit) { pictureClock.collect {} }
    Image(shown.frames[frame], null, Modifier.fillMaxSize(), contentScale = scale)
}

@Composable
fun EffectMovie(catalog: app.absentmotion.effects.EffectCatalog, path: String, modifier: Modifier, onShown: () -> Unit) {
    var frame by remember(path) { androidx.compose.runtime.mutableStateOf<ImageBitmap?>(null) }
    val focused = androidx.compose.ui.platform.LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(path, focused) {
        if (!focused && frame != null) return@LaunchedEffect
        val file = android.content.AssetManager.root().resolve("effects/$path")
        withContext(Dispatchers.IO) {
            if (file.isFile) runCatching { app.absentmotion.media.MediaEngine.current.videoSource(file) }.getOrNull()?.use { movie ->
                val step = (1000 / movie.info.fps).toLong().coerceAtLeast(10)
                while (true) {
                    val now = System.nanoTime() / 1_000_000
                    val picture = movie.frame(now % movie.info.durationMs.coerceAtLeast(1)) ?: break
                    val info = org.jetbrains.skia.ImageInfo(picture.width, picture.height, org.jetbrains.skia.ColorType.RGBA_8888, org.jetbrains.skia.ColorAlphaType.OPAQUE)
                    val image = org.jetbrains.skia.Image.makeRaster(info, picture.rgba, info.minRowBytes).toComposeImageBitmap()
                    withContext(Dispatchers.Main) { if (frame == null) onShown(); frame = image }
                    delay(step - System.nanoTime() / 1_000_000 % step)
                }
            }
        }
    }
    frame?.let { Image(it, null, modifier, contentScale = ContentScale.Crop) }
}
