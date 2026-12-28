package app.absentmotion.export

import app.absentmotion.R
import app.absentmotion.i18n.AppText
import app.absentmotion.i18n.UiText
import app.absentmotion.i18n.txt
import app.absentmotion.library.CrashReason
import app.absentmotion.library.crashReason
import app.absentmotion.platform.PlatformFeatures
import app.absentmotion.platform.Uri
import java.io.File
import java.io.FileDescriptor
import java.io.OutputStream

interface ExportStore {
    fun save(folder: String?, name: String, mime: String, write: (OutputStream) -> Unit): Uri

    fun open(folder: String?, name: String, mime: String): OpenExport

    fun location(where: String): String = where

    fun storage(mime: String): ExportSpace = ExportSpace(location(exportFolder(mime)), null)

    fun delete(uri: Uri)

    fun sequenceFolder(name: String, mime: String): String
}

fun <T> savedIn(chosen: ExportStore?, store: ExportStore, save: (ExportStore) -> T): Pair<T, ExportStore> =
    if (chosen == null || chosen === store) save(store) to store
    else try { save(chosen) to chosen } catch (e: ExportError) {
        if (isStorageFailure(e)) throw e
        save(store) to store
    }

internal fun freeFolder(parent: java.io.File, name: String): String =
    generateSequence(1) { it + 1 }.map { if (it == 1) name else "$name ($it)" }.first { !java.io.File(parent, it).exists() }

class OpenExport(val fd: FileDescriptor, private val close: () -> Unit, private val finish: () -> Uri, private val remove: () -> Unit) {
    fun publish(): Uri {
        close()
        return finish()
    }

    fun discard() {
        runCatching(close)
        runCatching(remove).onFailure { android.util.Log.w("AMExport", "the unfinished export is removed at the next start", it) }
    }
}

const val AppFolder = "Open Motion Native"

const val MinFreeBytes = 32L shl 20

const val LowStorageBytes = 1L shl 30

sealed interface StorageStatus {
    data object Enough : StorageStatus
    data class Low(val message: UiText) : StorageStatus
    data class NotEnough(val message: UiText) : StorageStatus
}

fun bytesNeeded(estimate: Long): Long = (estimate.coerceAtLeast(0) * 1.1).toLong().coerceAtMost(Long.MAX_VALUE - MinFreeBytes) + MinFreeBytes

fun storageStatus(estimate: Long, free: Long): StorageStatus {
    val needed = bytesNeeded(estimate)
    return when {
        needed > free -> StorageStatus.NotEnough(txt(R.string.export_storage_not_enough, formatBytes(needed), formatBytes(free.coerceAtLeast(0))))
        free - needed < LowStorageBytes -> StorageStatus.Low(txt(R.string.export_storage_low, formatBytes(free - needed)))
        else -> StorageStatus.Enough
    }
}

data class ExportSpace(val location: String, val availableBytes: Long?) {
    fun details(estimate: Long, exact: Boolean = false): UiText {
        val free = availableBytes?.let(::formatBytes) ?: AppText.get(R.string.export_time_unknown)
        val size = AppText.get(if (exact) R.string.community_size else R.string.export_estimated_size)
        return txt(R.string.library_text_value, "$location\n${AppText.get(R.string.export_available_space)} · $free\n$size · ${formatBytes(estimate)}")
    }
}

internal fun exportFolder(mime: String): String = when {
    mime.startsWith("video/") -> "Movies/$AppFolder"
    mime.startsWith("image/") -> "Pictures/$AppFolder"
    mime.startsWith("audio/") -> "Music/$AppFolder"
    else -> "Documents/$AppFolder"
}

internal fun ExportKind.outputMime(settings: ExportSettings): String = when (this) {
    ExportKind.Video -> settings.fixedFormat(app.absentmotion.platform.platformSdk).container.mime
    ExportKind.Gif -> "image/gif"
    ExportKind.Audio -> settings.audioFormat.mime
    ExportKind.Frame -> ImageKind.Png.mime
    ExportKind.FrameAs, ExportKind.Sequence -> settings.image.mime
    ExportKind.Package -> "application/octet-stream"
    ExportKind.Xml -> "text/xml"
}

internal fun exportSpaceAt(dir: File, location: String = dir.path, useParent: Boolean = true): ExportSpace =
    ExportSpace(location, ExportDebug.fakeFreeBytes.takeIf { it >= 0 } ?: runCatching {
        generateSequence(dir.absoluteFile) { it.parentFile.takeIf { useParent } }.firstOrNull { it.isDirectory }
            ?.let { android.os.StatFs(it.path).availableBytes }?.takeUnless { it == Long.MAX_VALUE }
    }.getOrNull())

internal fun ExportSpace.requireStorage() {
    if (availableBytes?.let { it < MinFreeBytes } == true) throw StorageFullException(this)
}

internal fun isStorageFailure(error: Throwable): Boolean =
    error !is kotlinx.coroutines.CancellationException && (crashReason(error, "") == CrashReason.Storage ||
        generateSequence(error) { it.cause }.take(16).any {
            it.message.orEmpty().let { text -> "ENOSPC" in text || text.contains("no space left on device", ignoreCase = true) }
        })

internal inline fun storageFailure(error: Throwable, space: () -> ExportSpace): StorageFullException? {
    if (!isStorageFailure(error)) return null
    val existing = generateSequence(error) { it.cause }.take(16).filterIsInstance<StorageFullException>().firstOrNull()
    return existing?.takeIf { it.space != null } ?: StorageFullException(space(), error, existing?.fileBytes)
}

class StorageFullException(
    val space: ExportSpace? = null,
    cause: Throwable? = null,
    val fileBytes: Long? = null,
) : java.io.IOException(cause) {
    override val message: String get() = AppText.get(if (PlatformFeatures.desktop) R.string.export_storage_full_computer else R.string.export_storage_full)
}

class ExportError(val text: UiText, cause: Throwable? = null) : IllegalStateException(cause) {
    override val message: String get() = AppText.get(text)
}

inline fun exportCheck(ok: Boolean, text: () -> UiText) {
    if (!ok) throw ExportError(text())
}
