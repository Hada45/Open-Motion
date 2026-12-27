package app.absentmotion.ui.editor

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import app.absentmotion.media.FrameGrabber
import app.absentmotion.media.VideoProxies
import app.absentmotion.media.VideoSources
import app.absentmotion.media.openGrabber
import app.absentmotion.media.ptsAt
import app.absentmotion.model.Layer
import app.absentmotion.model.Scene
import app.absentmotion.model.videoTimeUs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.delay
import kotlin.coroutines.coroutineContext
import kotlin.math.floor
import app.absentmotion.library.openableUri

internal data class FrameKey(val uri: String, val version: String, val timeUs: Long)

private data class StripRequest(val uri: String, val version: String?, val tiles: List<Pair<Int, Long>>)

private val thumbnails = BoundedCache<FrameKey, ImageBitmap>(256)
private val versions = MutableStateFlow(SourceVersions())
private val uriLocks = Array(16) { Mutex() }
private val grabSlots = kotlinx.coroutines.sync.Semaphore(2)
private const val SLOW_TILE_NS = 150_000_000L
@Volatile private var slowTiles = false

private suspend inline fun <T> withStripLock(uri: String, crossinline block: suspend () -> T): T {
    val mutex = uriLocks[Math.floorMod(uri.hashCode(), uriLocks.size)]
    return mutex.withLock { grabSlots.acquire(); try { block() } finally { grabSlots.release() } }
}

internal fun dropVideoThumbnails() {
    thumbnails.clear()
    versions.value = SourceVersions()
}

internal fun distrustVideoThumbnails() = versions.update { it.copy(trusted = false) }

internal suspend fun recheckVideoThumbnails(context: Context) {
    val known = versions.value.versions.keys
    val fresh = withContext(Dispatchers.IO) { known.associateWith { thumbnailVersion(context, it) } }
    versions.update { current -> fresh.entries.fold(current) { next, (uri, version) -> next.with(uri, version) }.copy(trusted = true) }
}

private fun thumbnailVersion(context: Context, uri: String): String? = app.absentmotion.media.mediaVersion(context, uri)

private fun cachedFrames(uri: String, version: String?, tiles: List<Pair<Int, Long>>): List<Pair<Int, ImageBitmap>> =
    if (version == null) emptyList() else cachedTiles(tiles) { thumbnails[FrameKey(uri, version, it)] }

@Composable
internal fun videoLayerPicture(layer: Layer): ImageBitmap? {
    val scene = Scene(app.absentmotion.model.XmlNode("scene", mapOf("fps" to "30"), listOf(layer.node)))
    return videoStripPicture(layer, scene, layer.startTime.toFloat(), layer.startTime.toFloat(), 100f)?.bitmap
}

@Composable
internal fun videoStripPicture(layer: Layer, scene: Scene, fromMs: Float, toMs: Float, tileMs: Float): StripPicture? {
    val context = LocalContext.current.applicationContext
    val uri = layer.mediaFill?.uri ?: return null
    if (fromMs > layer.endTime || toMs < layer.startTime) return null
    val tiles = remember(layer.node, fromMs, toMs, tileMs, scene.fps) { thumbnailTimes(layer, scene, fromMs, toMs, tileMs) }
    val checked by versions.collectAsState()
    val request = StripRequest(uri, checked.versions[uri], tiles)
    val seed = remember(request, checked.trusted) { cachedFrames(uri, checked.seed(uri), tiles) }
    val spacing = remember { floatArrayOf(tileMs) }
    val shown by produceState(null as Stamped<StripRequest, List<Pair<Int, ImageBitmap>>>?, request) {
        if (value != null && spacing[0] != tileMs) kotlinx.coroutines.delay(120)
        spacing[0] = tileMs
        val version = withContext(Dispatchers.IO) { thumbnailVersion(context, uri) }
        if (version != request.version) { versions.update { it.with(uri, version) }; return@produceState }
        val known = cachedFrames(uri, version, tiles)
        if (version == null || known.size == tiles.size || value?.key?.uri != uri) value = Stamped(request, known)
        if (version != null && known.size < tiles.size) value = Stamped(request, withContext(Dispatchers.IO) { withStripLock(uri) { thumbnailsAt(context, uri, version, tiles) } }.ifEmpty { known })
    }
    val pictures = shown.of(request) ?: seed.takeIf { it.size == tiles.size } ?: shown?.takeIf { it.key.uri == uri }?.value?.takeIf { it.size > seed.size } ?: seed
    val bitmap = pictures.firstOrNull()?.second ?: return null
    return StripPicture(bitmap, IntOffset.Zero, IntSize(bitmap.width, bitmap.height), pictures)
}

internal fun thumbnailTimes(layer: Layer, scene: Scene, fromMs: Float, toMs: Float, tileMs: Float): List<Pair<Int, Long>> {
    val step = tileMs.coerceAtLeast(1f)
    val first = floor(((fromMs - layer.startTime).coerceAtLeast(0f)) / step).toInt()
    val last = floor(((toMs.coerceAtMost(layer.endTime.toFloat()) - layer.startTime).coerceAtLeast(0f)) / step).toInt().coerceAtLeast(first)
    val timing = timingOf(layer)
    return (first..last).map { i ->
        val projectTime = (layer.startTime + i * step).toInt()
        projectTime to layer.videoTimeUs(projectTime, scene, timing)
    }
}

internal fun tileReach(tiles: List<Pair<Int, Long>>, index: Int): Long {
    val at = tiles[index].second
    val gaps = listOfNotNull(tiles.getOrNull(index - 1)?.let { at - it.second }, tiles.getOrNull(index + 1)?.let { it.second - at }).map { kotlin.math.abs(it) }
    return (gaps.minOrNull() ?: 0L) / 2
}

internal suspend fun videoFrameSample(context: Context, uri: String, timeUs: Long): ImageBitmap? {
    val version = withContext(Dispatchers.IO) { thumbnailVersion(context, uri) } ?: return null
    return withContext(Dispatchers.IO) { withStripLock(uri) { thumbnailsAt(context, uri, version, listOf(0 to timeUs)) } }.firstOrNull()?.second
}

private suspend fun thumbnailsAt(context: Context, uri: String, version: String, tiles: List<Pair<Int, Long>>): List<Pair<Int, ImageBitmap>> {
    var retriever: FrameGrabber? = null
    return try {
        val pts = VideoSources.timestamps(context, uri)
        val source = VideoProxies.ready(context, uri, version) ?: uri
        tiles.withIndex().mapNotNull { (i, tile) ->
            val (projectTime, timeUs) = tile
            coroutineContext.ensureActive()
            while (VideoProxies.paused || VideoProxies.behind || slowTiles && VideoProxies.playing) {
                retriever?.release()
                retriever = null
                delay(250)
            }
            val time = pts.ptsAt(timeUs)
            val key = FrameKey(uri, version, timeUs)
            val picture = try {
                thumbnails[key] ?: (retriever ?: openGrabber(context, Uri.parse(openableUri(source))).also { retriever = it }).let { reader ->
                    val began = System.nanoTime()
                    reader.tileFrame(time, tileReach(tiles, i), 160, 96).also { slowTiles = System.nanoTime() - began > SLOW_TILE_NS }?.asImageBitmap()?.also { thumbnails[key] = it }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            picture?.let { projectTime to it }
        }
    } catch (e: CancellationException) { throw e } catch (_: Exception) { emptyList() } finally { retriever?.release() }
}
