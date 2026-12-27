package android.media

import android.content.Context
import android.net.Uri
import android.content.mime
import android.view.Surface
import java.nio.ByteBuffer

fun notOnIos(what: String): Nothing = throw UnsupportedOperationException("$what is not available on iOS")

class MediaCodec private constructor(val name: String) {
    class BufferInfo {
        @JvmField var offset: Int = 0
        @JvmField var size: Int = 0
        @JvmField var presentationTimeUs: Long = 0
        @JvmField var flags: Int = 0
        fun set(newOffset: Int, newSize: Int, newTimeUs: Long, newFlags: Int) {
            offset = newOffset
            size = newSize
            presentationTimeUs = newTimeUs
            flags = newFlags
        }
    }

    class CodecException(message: String? = null) : IllegalStateException(message) {
        val isTransient: Boolean get() = false
        val isRecoverable: Boolean get() = false
        val errorCode: Int get() = 0
        val diagnosticInfo: String get() = message.orEmpty()

        companion object {
            const val ERROR_INSUFFICIENT_RESOURCE = 1100
            const val ERROR_RECLAIMED = 1101
        }
    }

    class CryptoException(message: String? = null) : RuntimeException(message)

    abstract class Callback {
        abstract fun onInputBufferAvailable(codec: MediaCodec, index: Int)
        abstract fun onOutputBufferAvailable(codec: MediaCodec, index: Int, info: BufferInfo)
        abstract fun onError(codec: MediaCodec, e: CodecException)
        abstract fun onOutputFormatChanged(codec: MediaCodec, format: MediaFormat)
    }

    val codecInfo: MediaCodecInfo get() = notOnIos("MediaCodec")
    val outputFormat: MediaFormat get() = notOnIos("MediaCodec")
    val inputFormat: MediaFormat get() = notOnIos("MediaCodec")
    val canonicalName: String get() = name
    fun configure(format: MediaFormat?, surface: Surface?, crypto: Any?, flags: Int): Unit = notOnIos("MediaCodec")
    fun setCallback(callback: Callback?): Unit = notOnIos("MediaCodec")
    fun setCallback(callback: Callback?, handler: android.os.Handler?): Unit = notOnIos("MediaCodec")
    fun createInputSurface(): Surface = notOnIos("MediaCodec")
    fun setInputSurface(surface: Surface): Unit = notOnIos("MediaCodec")
    fun setOutputSurface(surface: Surface): Unit = notOnIos("MediaCodec")
    fun start(): Unit = notOnIos("MediaCodec")
    fun stop() = Unit
    fun reset() = Unit
    fun release() = Unit
    fun flush(): Unit = notOnIos("MediaCodec")
    fun signalEndOfInputStream(): Unit = notOnIos("MediaCodec")
    fun dequeueInputBuffer(timeoutUs: Long): Int = notOnIos("MediaCodec")
    fun dequeueOutputBuffer(info: BufferInfo, timeoutUs: Long): Int = notOnIos("MediaCodec")
    fun getInputBuffer(index: Int): ByteBuffer? = notOnIos("MediaCodec")
    fun getOutputBuffer(index: Int): ByteBuffer? = notOnIos("MediaCodec")
    fun getInputImage(index: Int): Image? = notOnIos("MediaCodec")
    fun getOutputImage(index: Int): Image? = notOnIos("MediaCodec")
    fun getOutputFormat(index: Int): MediaFormat = notOnIos("MediaCodec")
    fun queueInputBuffer(index: Int, offset: Int, size: Int, presentationTimeUs: Long, flags: Int): Unit = notOnIos("MediaCodec")
    fun releaseOutputBuffer(index: Int, render: Boolean): Unit = notOnIos("MediaCodec")
    fun releaseOutputBuffer(index: Int, renderTimestampNs: Long): Unit = notOnIos("MediaCodec")
    fun setParameters(params: android.os.Bundle?): Unit = notOnIos("MediaCodec")
    fun setVideoScalingMode(mode: Int) = Unit

    companion object {
        const val BUFFER_FLAG_SYNC_FRAME = 1
        const val BUFFER_FLAG_KEY_FRAME = 1
        const val BUFFER_FLAG_CODEC_CONFIG = 2
        const val BUFFER_FLAG_END_OF_STREAM = 4
        const val BUFFER_FLAG_PARTIAL_FRAME = 8
        const val CONFIGURE_FLAG_ENCODE = 1
        const val INFO_TRY_AGAIN_LATER = -1
        const val INFO_OUTPUT_FORMAT_CHANGED = -2
        const val INFO_OUTPUT_BUFFERS_CHANGED = -3
        const val PARAMETER_KEY_REQUEST_SYNC_FRAME = "request-sync"
        const val PARAMETER_KEY_VIDEO_BITRATE = "video-bitrate"
        const val VIDEO_SCALING_MODE_SCALE_TO_FIT = 1
        @JvmStatic fun createByCodecName(name: String): MediaCodec = notOnIos("MediaCodec $name")
        @JvmStatic fun createDecoderByType(type: String): MediaCodec = notOnIos("MediaCodec $type")
        @JvmStatic fun createEncoderByType(type: String): MediaCodec = notOnIos("MediaCodec $type")
        @JvmStatic fun createPersistentInputSurface(): Surface = notOnIos("MediaCodec")
    }
}

class MediaCodecInfo private constructor(val name: String) {
    val canonicalName: String get() = name
    val isEncoder: Boolean get() = false
    val isHardwareAccelerated: Boolean get() = false
    val isSoftwareOnly: Boolean get() = true
    val isVendor: Boolean get() = false
    val isAlias: Boolean get() = false
    val supportedTypes: Array<String> get() = emptyArray()
    fun getCapabilitiesForType(type: String): CodecCapabilities = notOnIos("MediaCodecInfo")

    class CodecProfileLevel {
        @JvmField var profile: Int = 0
        @JvmField var level: Int = 0

        companion object {
            const val AVCProfileBaseline = 1
            const val AVCProfileMain = 2
            const val AVCProfileHigh = 8
            const val HEVCProfileMain = 1
            const val HEVCProfileMain10 = 2
            const val AACObjectLC = 2
            const val AACObjectHE = 5
            const val AV1ProfileMain8 = 1
            const val VP9Profile0 = 1
        }
    }

    class CodecCapabilities {
        @JvmField var colorFormats: IntArray = IntArray(0)
        @JvmField var profileLevels: Array<CodecProfileLevel> = emptyArray()
        val mimeType: String get() = ""
        val maxSupportedInstances: Int get() = 0
        val videoCapabilities: VideoCapabilities? get() = null
        val audioCapabilities: AudioCapabilities? get() = null
        val encoderCapabilities: EncoderCapabilities? get() = null
        fun isFeatureSupported(name: String): Boolean = false
        fun isFeatureRequired(name: String): Boolean = false
        fun isFormatSupported(format: MediaFormat): Boolean = false

        companion object {
            const val FEATURE_SecurePlayback = "secure-playback"
            const val FEATURE_TunneledPlayback = "tunneled-playback"
            const val COLOR_FormatSurface = 0x7F000789
            const val COLOR_FormatYUV420Flexible = 0x7F420888
            const val COLOR_FormatYUV420Planar = 19
            const val COLOR_FormatYUV420SemiPlanar = 21
            const val COLOR_Format32bitABGR8888 = 0x7F00A000
            const val FEATURE_AdaptivePlayback = "adaptive-playback"
            const val FEATURE_LowLatency = "low-latency"
            const val FEATURE_HdrEditing = "hdr-editing"
        }
    }

    class VideoCapabilities {
        val bitrateRange: android.util.Range<Int> get() = android.util.Range(0, 0)
        val supportedWidths: android.util.Range<Int> get() = android.util.Range(0, 0)
        val supportedHeights: android.util.Range<Int> get() = android.util.Range(0, 0)
        val supportedFrameRates: android.util.Range<Int> get() = android.util.Range(0, 0)
        val widthAlignment: Int get() = 2
        val heightAlignment: Int get() = 2
        fun isSizeSupported(width: Int, height: Int): Boolean = false
        fun areSizeAndRateSupported(width: Int, height: Int, rate: Double): Boolean = false
        fun getSupportedHeightsFor(width: Int): android.util.Range<Int> = android.util.Range(0, 0)
        fun getSupportedWidthsFor(height: Int): android.util.Range<Int> = android.util.Range(0, 0)
        fun getSupportedFrameRatesFor(width: Int, height: Int): android.util.Range<Double> = android.util.Range(0.0, 0.0)
        fun getAchievableFrameRatesFor(width: Int, height: Int): android.util.Range<Double>? = null
    }

    class AudioCapabilities {
        val bitrateRange: android.util.Range<Int> get() = android.util.Range(0, 0)
        val supportedSampleRates: IntArray? get() = null
        val supportedSampleRateRanges: Array<android.util.Range<Int>> get() = emptyArray()
        val maxInputChannelCount: Int get() = 2
        fun isSampleRateSupported(rate: Int): Boolean = false
    }

    class EncoderCapabilities {
        val complexityRange: android.util.Range<Int> get() = android.util.Range(0, 0)
        val qualityRange: android.util.Range<Int> get() = android.util.Range(0, 0)
        fun isBitrateModeSupported(mode: Int): Boolean = false

        companion object {
            const val BITRATE_MODE_CQ = 0
            const val BITRATE_MODE_VBR = 1
            const val BITRATE_MODE_CBR = 2
        }
    }
}

class MediaCodecList(kind: Int) {
    val codecInfos: Array<MediaCodecInfo> get() = notOnIos("MediaCodecList")
    fun findDecoderForFormat(format: MediaFormat): String? = null
    fun findEncoderForFormat(format: MediaFormat): String? = null

    companion object {
        const val REGULAR_CODECS = 0
        const val ALL_CODECS = 1
        @JvmStatic fun getCodecCount(): Int = 0
        @JvmStatic fun getCodecInfoAt(index: Int): MediaCodecInfo = notOnIos("MediaCodecList")
    }
}

class MediaMuxer(path: String, format: Int) {
    constructor(fd: java.io.FileDescriptor, format: Int) : this("", format)
    fun addTrack(format: MediaFormat): Int = notOnIos("MediaMuxer")
    fun setOrientationHint(degrees: Int) = Unit
    fun setLocation(latitude: Float, longitude: Float) = Unit
    fun start(): Unit = notOnIos("MediaMuxer")
    fun stop() = Unit
    fun release() = Unit
    fun writeSampleData(track: Int, buffer: ByteBuffer, info: MediaCodec.BufferInfo): Unit = notOnIos("MediaMuxer")

    object OutputFormat {
        const val MUXER_OUTPUT_MPEG_4 = 0
        const val MUXER_OUTPUT_WEBM = 1
        const val MUXER_OUTPUT_3GPP = 2
        const val MUXER_OUTPUT_HEIF = 3
        const val MUXER_OUTPUT_OGG = 4
    }
}

open class MediaExtractor {
    private var file: java.io.File? = null
    private var probe: app.absentmotion.desk.DeskProbe? = null
    private val selected = sortedSetOf<Int>()
    private var samples: List<Sample>? = null
    private var at = 0

    private class Sample(val track: Int, val timeUs: Long, val size: Int, val sync: Boolean)

    fun setDataSource(context: Context?, uri: Uri, headers: Map<String, String>?) = open(uri.toFile() ?: throw java.io.IOException("Cannot open $uri"))
    fun setDataSource(path: String) = open(Uri.parse(path).toFile() ?: java.io.File(path))
    fun setDataSource(path: String, headers: Map<String, String>?) = setDataSource(path)
    fun setDataSource(fd: java.io.FileDescriptor): Unit = throw java.io.IOException("File descriptors are not supported on this computer")
    fun setDataSource(fd: java.io.FileDescriptor, offset: Long, length: Long): Unit = setDataSource(fd)

    private fun open(source: java.io.File) {
        val found = app.absentmotion.desk.DeskProbe.of(source)
        if (found.streams.isEmpty()) throw java.io.IOException("No tracks in ${source.name}")
        file = source
        probe = found
        selected.clear()
        samples = null
        at = 0
    }

    val trackCount: Int get() = probe?.streams?.size ?: 0

    fun getTrackFormat(index: Int): MediaFormat = format(probe!!.streams[index])

    fun selectTrack(index: Int) { require(index in 0 until trackCount); selected += index; samples = null }
    fun unselectTrack(index: Int) { selected -= index; samples = null }

    val sampleTime: Long get() = current()?.timeUs ?: -1L
    val sampleSize: Long get() = current()?.size?.toLong() ?: -1L
    val sampleFlags: Int get() = current()?.let { if (it.sync) SAMPLE_FLAG_SYNC else 0 } ?: -1
    val sampleTrackIndex: Int get() = current()?.track ?: -1
    val cachedDuration: Long get() = -1L

    fun advance(): Boolean { if (current() == null) return false; at++; return current() != null }

    fun seekTo(timeUs: Long, mode: Int) {
        val list = index()
        val syncs = list.indices.filter { list[it].sync || !list[it].trackIsVideo() }
        val before = syncs.lastOrNull { list[it].timeUs <= timeUs }
        val after = syncs.firstOrNull { list[it].timeUs >= timeUs }
        at = when (mode) {
            SEEK_TO_NEXT_SYNC -> after ?: list.size
            SEEK_TO_CLOSEST_SYNC -> listOfNotNull(before, after).minByOrNull { kotlin.math.abs(list[it].timeUs - timeUs) } ?: 0
            else -> before ?: syncs.firstOrNull() ?: 0
        }
    }

    fun readSampleData(buffer: ByteBuffer, offset: Int): Int = throw UnsupportedOperationException("Compressed samples are not available on this computer")

    fun release() { probe = null; samples = null; selected.clear() }

    private fun Sample.trackIsVideo() = probe?.streams?.getOrNull(track)?.type == "video"

    private fun current(): Sample? = index().getOrNull(at)

    private fun index(): List<Sample> {
        samples?.let { return it }
        val source = file ?: return emptyList()
        val streams = probe?.streams ?: return emptyList()
        val list = ArrayList<Sample>()
        for (track in selected) {
            val stream = streams[track]
            app.absentmotion.media.MediaEngine.current.packets(source, stream.index).forEach { list += Sample(track, Math.round(it.seconds * 1_000_000) - stream.startUs, it.size, it.sync) }
        }
        if (selected.size > 1) list.sortBy { it.timeUs }
        at = 0
        return list.also { samples = it }
    }

    companion object {
        const val SAMPLE_FLAG_SYNC = 1
        const val SAMPLE_FLAG_ENCRYPTED = 2
        const val SAMPLE_FLAG_PARTIAL_FRAME = 4
        const val SEEK_TO_PREVIOUS_SYNC = 0
        const val SEEK_TO_NEXT_SYNC = 1
        const val SEEK_TO_CLOSEST_SYNC = 2

        fun format(s: app.absentmotion.desk.DeskStream): MediaFormat = MediaFormat().apply {
            setString(MediaFormat.KEY_MIME, s.mime)
            if (s.durationUs > 0) setLong(MediaFormat.KEY_DURATION, s.durationUs)
            if (s.bitRate > 0) setInteger(MediaFormat.KEY_BIT_RATE, s.bitRate)
            if (s.language.isNotEmpty()) setString("language", s.language)
            if (s.title.isNotEmpty()) setString("am-title", s.title)
            if (s.type == "audio") {
                setInteger(MediaFormat.KEY_SAMPLE_RATE, s.sampleRate)
                setInteger(MediaFormat.KEY_CHANNEL_COUNT, s.channels)
            }
            if (s.type == "video") {
                setInteger(MediaFormat.KEY_WIDTH, s.width)
                setInteger(MediaFormat.KEY_HEIGHT, s.height)
                if (s.profile.isNotEmpty()) setString("am-profile", s.profile)
                if (s.fps > 0) { if (s.fps == Math.rint(s.fps)) setInteger(MediaFormat.KEY_FRAME_RATE, s.fps.toInt()) else setFloat(MediaFormat.KEY_FRAME_RATE, s.fps.toFloat()) }
                if (s.rotation != 0) setInteger(MediaFormat.KEY_ROTATION, s.rotation)
                when (s.transfer) {
                    "smpte2084" -> MediaFormat.COLOR_TRANSFER_ST2084
                    "arib-std-b67" -> MediaFormat.COLOR_TRANSFER_HLG
                    "bt709", "bt601", "smpte170m", "bt470bg" -> MediaFormat.COLOR_TRANSFER_SDR_VIDEO
                    else -> null
                }?.let { setInteger(MediaFormat.KEY_COLOR_TRANSFER, it) }
                when (s.range) { "pc" -> MediaFormat.COLOR_RANGE_FULL; "tv" -> MediaFormat.COLOR_RANGE_LIMITED; else -> null }?.let { setInteger(MediaFormat.KEY_COLOR_RANGE, it) }
                when (s.primaries) { "bt709" -> MediaFormat.COLOR_STANDARD_BT709; "bt470bg" -> MediaFormat.COLOR_STANDARD_BT601_PAL; "smpte170m" -> MediaFormat.COLOR_STANDARD_BT601_NTSC; else -> null }
                    ?.let { setInteger(MediaFormat.KEY_COLOR_STANDARD, it) }
            }
        }
    }
}

open class MediaMetadataRetriever : AutoCloseable {
    private var file: java.io.File? = null
    private var stills: app.absentmotion.media.Stills? = null
    private var probed: Pair<java.io.File?, app.absentmotion.desk.DeskProbe?>? = null
    private val probe: app.absentmotion.desk.DeskProbe?
        get() {
            probed?.let { if (it.first == file) return it.second }
            return file?.let { runCatching { app.absentmotion.desk.DeskProbe.of(it) }.getOrNull() }.also { probed = file to it }
        }

    private var syncs: LongArray? = null

    private fun open(source: java.io.File?) {
        file = source
        probed = null
        syncs = null
        stills?.close()
        stills = null
    }
    fun setDataSource(path: String) = open(java.io.File(path))
    fun setDataSource(context: Context?, uri: Uri) = open(uri.toFile())
    fun setDataSource(fd: java.io.FileDescriptor) {
        open(null)
        throw java.io.IOException("File descriptors are not supported on iOS")
    }
    fun setDataSource(fd: java.io.FileDescriptor, offset: Long, length: Long) = setDataSource(fd)
    fun extractMetadata(key: Int): String? {
        val found = probe ?: return null
        val video = found.video
        return when (key) {
            METADATA_KEY_DURATION -> (found.durationUs / 1000).takeIf { it > 0 }?.toString()
            METADATA_KEY_VIDEO_WIDTH -> video?.width?.toString()
            METADATA_KEY_VIDEO_HEIGHT -> video?.height?.toString()
            METADATA_KEY_VIDEO_ROTATION -> (video?.rotation ?: 0).toString()
            METADATA_KEY_HAS_VIDEO -> if (video != null) "yes" else null
            METADATA_KEY_HAS_AUDIO -> if (found.audio != null) "yes" else null
            METADATA_KEY_MIMETYPE -> file?.name?.let { android.content.Desk.mime(it) }
            METADATA_KEY_TITLE -> found.tags["title"]
            METADATA_KEY_ARTIST -> found.tags["artist"]
            METADATA_KEY_ALBUM -> found.tags["album"]
            else -> null
        }
    }
    fun getFrameAtTime(timeUs: Long, option: Int): android.graphics.Bitmap? = getScaledFrameAtTime(timeUs, option, 4096, 4096)
    fun getFrameAtTime(timeUs: Long): android.graphics.Bitmap? = getFrameAtTime(timeUs, OPTION_CLOSEST_SYNC)
    fun getFrameAtTime(): android.graphics.Bitmap? = getFrameAtTime(0)
    fun getScaledFrameAtTime(timeUs: Long, option: Int, width: Int, height: Int): android.graphics.Bitmap? {
        val source = file ?: return null
        val targetUs = if (option == OPTION_CLOSEST) timeUs else {
            val table = syncs ?: app.absentmotion.media.syncTimestampsUs(source).also { syncs = it }
            app.absentmotion.media.syncTimeUs(table, timeUs, option)
        }
        return tileAt(targetUs, 0, width, height)
    }
    fun getFrameAtIndex(index: Int): android.graphics.Bitmap? = null
    fun tileAt(timeUs: Long, nearUs: Long, width: Int, height: Int): android.graphics.Bitmap? {
        val source = file ?: return null
        val side = maxOf(width, height)
        val reader = stills?.takeIf { it.maxSide == side } ?: runCatching { app.absentmotion.media.Stills(source, side) }.getOrNull()?.also { stills?.close(); stills = it } ?: return null
        return runCatching { reader.at(timeUs / 1000, nearUs / 1000) }.getOrNull()?.let { android.graphics.Bitmap(it) }
    }
    val embeddedPicture: ByteArray? get() = null
    fun release() { stills?.close(); stills = null; file = null; probed = null; syncs = null }
    override fun close() = release()

    companion object {
        const val OPTION_PREVIOUS_SYNC = 0
        const val OPTION_NEXT_SYNC = 1
        const val OPTION_CLOSEST_SYNC = 2
        const val OPTION_CLOSEST = 3
        const val METADATA_KEY_ALBUM = 1
        const val METADATA_KEY_ARTIST = 2
        const val METADATA_KEY_TITLE = 7
        const val METADATA_KEY_MIMETYPE = 12
        const val METADATA_KEY_DURATION = 9
        const val METADATA_KEY_HAS_AUDIO = 16
        const val METADATA_KEY_HAS_VIDEO = 17
        const val METADATA_KEY_VIDEO_WIDTH = 18
        const val METADATA_KEY_VIDEO_HEIGHT = 19
        const val METADATA_KEY_BITRATE = 20
        const val METADATA_KEY_VIDEO_ROTATION = 24
        const val METADATA_KEY_CAPTURE_FRAMERATE = 25
        const val METADATA_KEY_VIDEO_FRAME_COUNT = 32
        const val METADATA_KEY_COLOR_STANDARD = 35
        const val METADATA_KEY_COLOR_TRANSFER = 36
        const val METADATA_KEY_COLOR_RANGE = 37
        const val METADATA_KEY_SAMPLERATE = 38
    }
}

open class MediaPlayer {
    fun interface OnPreparedListener { fun onPrepared(mp: MediaPlayer) }
    fun interface OnCompletionListener { fun onCompletion(mp: MediaPlayer) }
    fun interface OnErrorListener { fun onError(mp: MediaPlayer, what: Int, extra: Int): Boolean }
    var isLooping = false
    val isPlaying: Boolean get() = false
    val duration: Int get() = -1
    val currentPosition: Int get() = 0
    val videoWidth: Int get() = 0
    val videoHeight: Int get() = 0
    fun setDataSource(context: Context?, uri: Uri): Unit = notOnIos("MediaPlayer")
    fun setDataSource(path: String): Unit = notOnIos("MediaPlayer")
    fun setOnPreparedListener(listener: OnPreparedListener?) = Unit
    fun setOnCompletionListener(listener: OnCompletionListener?) = Unit
    fun setOnErrorListener(listener: OnErrorListener?) = Unit
    fun setSurface(surface: Surface?) = Unit
    fun setVolume(left: Float, right: Float) = Unit
    fun prepare(): Unit = notOnIos("MediaPlayer")
    fun prepareAsync(): Unit = notOnIos("MediaPlayer")
    fun start() = Unit
    fun pause() = Unit
    fun stop() = Unit
    fun seekTo(ms: Int) = Unit
    fun seekTo(ms: Long, mode: Int) = Unit
    fun reset() = Unit
    fun release() = Unit

    companion object {
        const val SEEK_PREVIOUS_SYNC = 0
        const val SEEK_NEXT_SYNC = 1
        const val SEEK_CLOSEST_SYNC = 2
        const val SEEK_CLOSEST = 3
        const val MEDIA_ERROR_UNKNOWN = 1
    }
}

@kotlin.native.ObjCName("DroidImage") abstract class Image : AutoCloseable {
    abstract class Plane {
        abstract val buffer: ByteBuffer
        abstract val rowStride: Int
        abstract val pixelStride: Int
    }
    abstract val format: Int
    abstract val width: Int
    abstract val height: Int
    abstract var timestamp: Long
    abstract val planes: Array<Plane>
    open var cropRect: android.graphics.Rect = android.graphics.Rect()
    open val hardwareBuffer: android.hardware.HardwareBuffer? get() = null
}

class ImageReader private constructor(val width: Int, val height: Int, val imageFormat: Int, val maxImages: Int) : AutoCloseable {
    fun interface OnImageAvailableListener { fun onImageAvailable(reader: ImageReader) }
    val surface: Surface get() = notOnIos("ImageReader")
    fun acquireLatestImage(): Image? = null
    fun acquireNextImage(): Image? = null
    fun setOnImageAvailableListener(listener: OnImageAvailableListener?, handler: android.os.Handler?) = Unit
    override fun close() = Unit

    companion object {
        @JvmStatic fun newInstance(width: Int, height: Int, format: Int, maxImages: Int): ImageReader = notOnIos("ImageReader")
        @JvmStatic fun newInstance(width: Int, height: Int, format: Int, maxImages: Int, usage: Long): ImageReader = notOnIos("ImageReader")
    }
}

class ImageWriter private constructor() : AutoCloseable {
    fun dequeueInputImage(): Image = notOnIos("ImageWriter")
    fun queueInputImage(image: Image): Unit = notOnIos("ImageWriter")
    override fun close() = Unit

    class Builder(surface: Surface) {
        fun setMaxImages(count: Int): Builder = this
        fun setHardwareBufferFormat(format: Int): Builder = this
        fun setUsage(usage: Long): Builder = this
        fun setImageFormat(format: Int): Builder = this
        fun build(): ImageWriter = notOnIos("ImageWriter")
    }

    companion object {
        @JvmStatic fun newInstance(surface: Surface, maxImages: Int): ImageWriter = notOnIos("ImageWriter")
        @JvmStatic fun newInstance(surface: Surface, maxImages: Int, format: Int): ImageWriter = notOnIos("ImageWriter")
    }
}

@kotlin.native.ObjCName("DroidFaceDetector") class FaceDetector(val width: Int, val height: Int, val maxFaces: Int) {
    class Face {
        fun confidence(): Float = 0f
        fun eyesDistance(): Float = 0f
        fun getMidPoint(point: android.graphics.PointF) = Unit
    }
    fun findFaces(bitmap: android.graphics.Bitmap, faces: Array<Face?>): Int = 0
}
