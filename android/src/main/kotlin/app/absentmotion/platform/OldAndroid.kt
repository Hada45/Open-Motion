package app.absentmotion.platform

import android.content.Context
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.content.pm.PackageInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.os.Build
import android.os.Process
import android.os.SystemClock
import android.util.Log
import androidx.core.content.pm.PackageInfoCompat
import app.absentmotion.BuildConfig
import app.absentmotion.media.KeyTimes
import java.io.ByteArrayOutputStream
import java.io.InputStream
import kotlin.concurrent.thread

internal fun InputStream.readAtMost(limit: Int): ByteArray {
    val out = ByteArrayOutputStream(minOf(limit, 8192))
    val buffer = ByteArray(8192)
    while (out.size() < limit) {
        val n = read(buffer, 0, minOf(buffer.size, limit - out.size()))
        if (n < 0) break
        out.write(buffer, 0, n)
    }
    return out.toByteArray()
}

internal fun InputStream.readInto(target: ByteArray, offset: Int, length: Int): Int {
    var done = 0
    while (done < length) {
        val n = read(target, offset + done, length - done)
        if (n < 0) break
        done += n
    }
    return done
}

internal fun InputStream.drain() {
    val buffer = ByteArray(8192)
    while (true) if (read(buffer) < 0) return
}

internal fun MediaFormat.intOr(key: String, default: Int): Int = when {
    Build.VERSION.SDK_INT >= 29 -> getInteger(key, default)
    containsKey(key) -> getInteger(key)
    else -> default
}

internal fun MediaFormat.numberOf(key: String): Number? = when {
    Build.VERSION.SDK_INT >= 29 -> getNumber(key)
    !containsKey(key) -> null
    else -> runCatching<Number> { getInteger(key) }.recoverCatching { getFloat(key) }.recoverCatching { getLong(key) }.getOrNull()
}

internal val MediaCodecInfo.hardware: Boolean
    get() = if (Build.VERSION.SDK_INT >= 29) isHardwareAccelerated else !name.startsWith("OMX.google.") && !name.startsWith("c2.android.")

internal val MediaCodecInfo.alias: Boolean
    get() = Build.VERSION.SDK_INT >= 29 && isAlias

internal val PackageInfo.versionCodeLong: Long get() = PackageInfoCompat.getLongVersionCode(this)

internal fun compileForNextStart(context: Context) {
    if (BuildConfig.DEBUG || Build.VERSION.SDK_INT > 32 || SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime() < PROFILE_WRITTEN_MS) return
    val app = context.applicationContext
    thread(isDaemon = true, name = "am-compile", priority = Thread.MIN_PRIORITY) {
        runCatching {
            val installed = app.packageManager.getPackageInfo(app.packageName, 0).lastUpdateTime
            val seen = app.getSharedPreferences("compiled", Context.MODE_PRIVATE)
            if (seen.getLong("installed", 0) == installed) return@thread
            seen.edit().putLong("installed", installed).commit()
            val run = ProcessBuilder("/system/bin/cmd", "package", "compile", "-m", "speed-profile", app.packageName).redirectErrorStream(true).start()
            val said = run.inputStream.bufferedReader().readText().trim().substringBefore('\n')
            Log.i("AMStart", "compiled for the next start: ${run.waitFor()} $said")
        }.onFailure { Log.i("AMStart", "not compiled for the next start: $it") }
    }
}

private const val PROFILE_WRITTEN_MS = 12_000

internal fun MediaMetadataRetriever.scaledFrame(timeUs: Long, option: Int, width: Int, height: Int): Bitmap? =
    grab(timeUs, option, width, height)
        ?: if (option == MediaMetadataRetriever.OPTION_CLOSEST) grab(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, width, height) else null

internal fun MediaMetadataRetriever.tileFrame(timeUs: Long, nearUs: Long, width: Int, height: Int, keys: KeyTimes): Bitmap? {
    if (keys.exact && !keys.within(timeUs, nearUs)) {
        val began = SystemClock.elapsedRealtime()
        grab(timeUs, MediaMetadataRetriever.OPTION_CLOSEST, width, height)?.let { return it }
        keys.exact = SystemClock.elapsedRealtime() - began < SLOW_GRAB_MS
    }
    return grab(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, width, height)
}

private const val SLOW_GRAB_MS = 400

private fun MediaMetadataRetriever.grab(timeUs: Long, option: Int, width: Int, height: Int): Bitmap? =
    if (Build.VERSION.SDK_INT >= 27) getScaledFrameAtTime(timeUs, option, width, height)
    else getFrameAtTime(timeUs, option)?.let { fitBitmap(it, width, height) }

internal fun fitBitmap(full: Bitmap, width: Int, height: Int): Bitmap {
    val scale = minOf(width.toFloat() / full.width, height.toFloat() / full.height)
    if (scale >= 1f) return full
    val fitted = Bitmap.createScaledBitmap(full, maxOf(1, Math.round(full.width * scale)), maxOf(1, Math.round(full.height * scale)), true)
    if (fitted !== full) full.recycle()
    return fitted
}

internal fun sampledBitmap(maxSide: Int, open: () -> InputStream?): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    open()?.use { BitmapFactory.decodeStream(it, null, bounds) }
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    val options = BitmapFactory.Options().apply { inSampleSize = maxOf(1, maxOf(bounds.outWidth, bounds.outHeight) / maxSide) }
    return open()?.use { BitmapFactory.decodeStream(it, null, options) }
}

internal fun systemFontFamily(file: java.io.File): String? = null

internal fun engineOpensFont(bytes: ByteArray, faces: Int): Boolean = try { app.absentmotion.engine.NativeEngine.fontOpens(bytes, faces) } catch (_: LinkageError) { true }
