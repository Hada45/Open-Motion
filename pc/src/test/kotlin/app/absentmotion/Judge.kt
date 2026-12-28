package app.absentmotion

import app.absentmotion.R
import app.absentmotion.export.AudioCodec
import app.absentmotion.export.AudioFormat
import app.absentmotion.export.Codec
import app.absentmotion.export.Container
import app.absentmotion.export.DeskEncoders
import app.absentmotion.export.ExportError
import app.absentmotion.export.ExportSettings
import app.absentmotion.export.videoBitrate
import app.absentmotion.i18n.AppText
import app.absentmotion.i18n.txt
import app.absentmotion.media.FrameSinkSpec
import app.absentmotion.media.GifPlan
import app.absentmotion.media.MediaEngine
import app.absentmotion.media.MediaPacket
import app.absentmotion.media.MediaSink
import app.absentmotion.media.MediaStream
import app.absentmotion.media.ReverseParts
import app.absentmotion.media.firstShownUs
import app.absentmotion.pc.engine.VideoFrame
import app.absentmotion.pc.engine.VideoInfo
import app.absentmotion.pc.engine.VideoSource
import app.absentmotion.tools.AudioJob
import app.absentmotion.tools.Plan
import app.absentmotion.tools.SaveMode
import app.absentmotion.tools.VideoJob
import app.absentmotion.ui.camera.CameraInput
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import java.awt.image.BufferedImage
import java.io.File
import java.io.InputStream
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.ceil
import kotlin.math.min
import kotlin.math.roundToInt
import javax.imageio.ImageIO

object FfmpegArgs {
    fun tool(name: String): String = System.getProperty("am.$name") ?: System.getenv("AM_${name.uppercase()}")
        ?: listOf("/opt/homebrew/bin/$name", "/usr/local/bin/$name").firstOrNull { File(it).canExecute() } ?: name

    private fun vaapi(name: String) = name.endsWith("_vaapi")

    private val renderNode: String? by lazy {
        System.getenv("AM_VAAPI_DEVICE") ?: File("/dev/dri").listFiles { f -> f.name.startsWith("renderD") }?.map { it.path }?.minOrNull()
    }

    fun device(name: String): List<String> = if (vaapi(name)) listOf("-init_hw_device", "vaapi=am:$renderNode", "-filter_hw_device", "am") else emptyList()

    fun filter(name: String): List<String> = listOf("-vf", "scale=out_color_matrix=bt709:out_range=tv" + if (vaapi(name)) ",format=nv12,hwupload" else "")

    fun audioExtra(name: String): List<String> = if (name == "opus") listOf("-strict", "-2") else emptyList()

    fun rateArgs(name: String, bitrate: Int, exact: Boolean): List<String> = when {
        name.endsWith("_videotoolbox") -> listOf("-maxrate", "${bitrate.toLong() * 10 / 7}", "-bufsize", "${bitrate.toLong() * 2}")
        name == "libvpx-vp9" || exact && name in setOf("libx264", "libx265") -> listOf("-minrate", "$bitrate", "-maxrate", "$bitrate", "-bufsize", "$bitrate")
        name == "libx264" -> listOf("-maxrate", "$bitrate", "-bufsize", "${bitrate.toLong() * 2}")
        name.endsWith("_amf") -> listOf("-rc", "vbr_latency")
        else -> emptyList()
    }

    fun videoArgs(name: String, s: ExportSettings, width: Int, height: Int, bitrate: Int = videoBitrate(width, height, s)): List<String> {
        val tuned = when {
            name.endsWith("_videotoolbox") -> listOf("-realtime", "0") + if (s.codec == Codec.H264) listOf("-profile:v", "high") else emptyList()
            name == "libx264" -> listOf("-preset", "veryfast", "-profile:v", "high")
            name == "libx265" -> listOf("-preset", "fast", "-x265-params", "log-level=error")
            name == "libsvtav1" -> listOf("-preset", "10")
            name == "libaom-av1" -> listOf("-cpu-used", "8", "-row-mt", "1")
            name == "libvpx-vp9" -> listOf("-deadline", "realtime", "-cpu-used", "8", "-row-mt", "1")
            name.endsWith("_nvenc") -> listOf("-preset", "p4")
            else -> emptyList()
        }
        return listOf("-c:v", name) + tuned + listOf("-b:v", "$bitrate") + rateArgs(name, bitrate, s.bitrate > 0) + listOf("-g", "${s.fps}") + (if (vaapi(name)) emptyList() else listOf("-pix_fmt", "yuv420p")) +
            listOf("-colorspace", "bt709", "-color_primaries", "bt709", "-color_trc", "bt709", "-color_range", "tv")
    }
}

object Judge {
    private fun found(path: String): String {
        assumeTrue("this test needs the ffmpeg and ffprobe programs to make its files or to judge the result", File(path).canExecute())
        return path
    }

    val ffmpeg: String get() = found(FfmpegArgs.tool("ffmpeg"))
    val ffprobe: String get() = found(FfmpegArgs.tool("ffprobe"))
    val engine: MediaEngine get() { ffmpeg; return FfmpegJudge }
}

object FfmpegJudge : MediaEngine {
    private val ffmpeg: String get() = FfmpegArgs.tool("ffmpeg")
    private val ffprobe: String get() = FfmpegArgs.tool("ffprobe")

    private fun start(command: List<String>) = ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.DISCARD).start()

    override fun probe(file: File, entries: String?): String {
        val shown = entries?.let { listOf("-show_entries", it) } ?: listOf("-show_streams", "-show_format")
        val process = start(listOf(ffprobe, "-v", "error") + shown + listOf("-of", "json", file.path))
        val text = process.inputStream.bufferedReader().readText()
        process.waitFor()
        return text
    }

    override fun packets(file: File, stream: Int): List<MediaPacket> {
        val list = ArrayList<MediaPacket>()
        val process = start(listOf(ffprobe, "-v", "error", "-select_streams", "$stream",
            "-show_entries", "packet=pts_time,dts_time,size,pos,flags", "-of", "compact=p=0", file.path))
        process.inputStream.bufferedReader().forEachLine { line ->
            val kv = line.split('|').associate { it.substringBefore('=') to it.substringAfter('=') }
            val time = (kv["pts_time"]?.toDoubleOrNull() ?: kv["dts_time"]?.toDoubleOrNull() ?: return@forEachLine)
            list += MediaPacket(time, kv["size"]?.toIntOrNull() ?: 0, kv["flags"]?.startsWith("K") == true)
        }
        process.waitFor()
        return list
    }

    override fun still(file: File, timeMs: Long, maxSide: Int): BufferedImage? =
        stillImage(listOf("-ss", "%.3f".format(Locale.ROOT, timeMs / 1000.0), "-i", file.path), maxSide)

    private fun stillImage(input: List<String>, maxSide: Int): BufferedImage? {
        val process = start(listOf(ffmpeg, "-nostdin", "-v", "error") + input + listOf("-frames:v", "1",
            "-vf", "scale='min($maxSide,iw)':'min($maxSide,ih)':force_original_aspect_ratio=decrease", "-f", "image2pipe", "-vcodec", "png", "-"))
        try {
            val bytes = process.inputStream.use { it.readBytes() }
            process.waitFor()
            return ImageIO.read(bytes.inputStream())
        } finally {
            if (process.isAlive) process.destroyForcibly()
        }
    }

    override fun pcm(file: File, beforeUs: Long, afterUs: Long, rate: Int, channels: Int): MediaStream {
        val command = mutableListOf(ffmpeg, "-nostdin", "-v", "error")
        if (beforeUs > 0) command += listOf("-ss", seconds(beforeUs))
        command += listOf("-i", file.path)
        if (afterUs > 0) command += listOf("-ss", seconds(afterUs))
        command += listOf("-map", "0:a:0", "-vn", "-sn", "-dn", "-af", "aresample=async=1:first_pts=0", "-ar", "$rate", "-ac", "$channels", "-f", "f32le", "-")
        val started = start(command)
        return MediaStream(started.inputStream.buffered(1 shl 16), started, true)
    }

    override fun playback(file: File, fromMs: Long, rate: Int): MediaStream {
        val started = start(listOf(ffmpeg, "-nostdin", "-v", "error", "-ss", "%.3f".format(Locale.ROOT, fromMs / 1000.0), "-i", file.path,
            "-map", "0:a:0", "-vn", "-ar", "$rate", "-ac", "2", "-f", "s16le", "-"))
        return MediaStream(started.inputStream.buffered(1 shl 16), started, true)
    }

    override fun yuv(file: File, seconds: String, count: Int, batch: Boolean): MediaStream {
        val started = start(listOf(ffmpeg, "-nostdin", "-v", "error", "-ss", seconds, "-noautorotate", "-i", file.path, "-map", "0:v:0", "-frames:v", "$count") +
            (if (batch) listOf("-fps_mode", "passthrough") else emptyList()) + listOf("-pix_fmt", "yuv420p", "-f", "rawvideo", "-"))
        return MediaStream(started.inputStream, started)
    }

    override fun play(file: File, fromMs: Long, width: Int, height: Int, loop: Boolean): MediaStream {
        val from = if (loop) listOf("-re", "-stream_loop", "-1") else listOf("-ss", "%.3f".format(Locale.ROOT, fromMs / 1000.0), "-re")
        val started = start(listOf(ffmpeg, "-v", "error") + from + listOf("-i", file.path, "-an", "-vf", "scale=$width:$height", "-f", "rawvideo", "-pix_fmt", "rgba", "-"))
        return MediaStream(started.inputStream, started)
    }

    override fun videoSource(file: File, maxSide: Int, maxPixels: Int, software: Boolean): VideoSource = FfmpegVideoSource(file, ffmpeg, ffprobe, maxSide, maxPixels)

    private fun seconds(us: Long) = "%.6f".format(Locale.ROOT, us / 1e6)

    private val listed: Set<String> by lazy {
        runCatching {
            val process = start(listOf(ffmpeg, "-hide_banner", "-encoders"))
            val names = process.inputStream.bufferedReader().readLines().mapNotNull { line ->
                line.trim().split(Regex("\\s+")).takeIf { it.size >= 2 && it[0].length == 6 && it[0][0] in "VAS" }?.get(1)
            }.toSet()
            process.waitFor()
            names
        }.getOrDefault(emptySet())
    }

    override fun encoders(): Set<String> = listed

    override fun encoderWorks(name: String, s: ExportSettings, width: Int, height: Int): Boolean = runCatching {
        val args = listOf(ffmpeg, "-v", "error") + FfmpegArgs.device(name) + listOf("-f", "lavfi", "-i", "color=c=black:s=${width}x$height:r=${s.fps}:d=0.2") +
            FfmpegArgs.filter(name) + FfmpegArgs.videoArgs(name, s, width, height) + listOf("-frames:v", "2", "-f", "null", "-")
        val process = ProcessBuilder(args).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
        try { process.waitFor(20, TimeUnit.SECONDS) && process.exitValue() == 0 } finally { process.destroyForcibly() }
    }.getOrDefault(false)

    override fun videoExport(encoder: String, s: ExportSettings, width: Int, height: Int, pcm: File?, result: File, log: File): MediaSink {
        val sound = if (pcm == null) emptyList() else {
            val coder = DeskEncoders.audio(s.audio.codec, s.audio.bitrateKbps).firstOrNull() ?: throw ExportError(txt(R.string.export_support_no_encoder, s.audio.codec.label))
            listOf("-map", "1:a", "-c:a", coder) + FfmpegArgs.audioExtra(coder) + listOf("-b:a", "${s.audio.bitrateKbps}k", "-ar", "${s.audio.effectiveRate}", "-ac", "${s.audio.channels}")
        }
        val inputs = listOf("-f", "rawvideo", "-pix_fmt", "rgb0", "-s", "${width}x$height", "-r", "${s.fps}", "-i", "-") +
            (if (pcm == null) emptyList() else listOf("-f", "s16le", "-ar", "${s.audio.effectiveRate}", "-ac", "2", "-i", pcm.path))
        val tag = if (s.codec == Codec.Hevc && (s.container == Container.Mp4 || s.container == Container.Mov)) listOf("-tag:v", "hvc1") else emptyList()
        val format = when (s.container) {
            Container.Mp4 -> listOf("-f", "mp4", "-movflags", "+faststart")
            Container.Mov -> listOf("-f", "mov", "-movflags", "+faststart")
            Container.WebM -> listOf("-f", "webm")
            Container.Mkv -> listOf("-f", "matroska")
        }
        return FfmpegSink(FfmpegArgs.device(encoder) + inputs + listOf("-map", "0:v") + FfmpegArgs.filter(encoder) +
            FfmpegArgs.videoArgs(encoder, s, width, height) + tag + sound + format + listOf("-y", result.path), log)
    }

    override fun audioExport(s: ExportSettings, rate: Int, floats: Boolean, result: File, log: File): MediaSink {
        val bitrate = listOf("-b:a", "${s.audio.bitrateKbps}k")
        fun coder(name: String, label: String) = name.takeIf { it in DeskEncoders.available } ?: throw ExportError(txt(R.string.export_support_no_encoder, label))
        val encode = when (s.audioFormat) {
            AudioFormat.Wav16 -> listOf("-c:a", "pcm_s16le", "-f", "wav")
            AudioFormat.Wav24 -> listOf("-c:a", "pcm_s24le", "-f", "wav")
            AudioFormat.Flac -> listOf("-c:a", coder("flac", "FLAC"), "-compression_level", "5", "-f", "flac")
            AudioFormat.Flac24 -> listOf("-c:a", coder("flac", "FLAC"), "-sample_fmt", "s32", "-compression_level", "5", "-f", "flac")
            AudioFormat.M4a -> listOf("-c:a", DeskEncoders.audio(AudioCodec.Aac, s.audio.bitrateKbps).firstOrNull() ?: coder("aac", AudioCodec.Aac.label)) + bitrate + listOf("-f", "ipod")
            AudioFormat.Ogg -> (DeskEncoders.audio(AudioCodec.Opus).firstOrNull() ?: coder("libopus", AudioCodec.Opus.label)).let { listOf("-c:a", it) + FfmpegArgs.audioExtra(it) } + bitrate + listOf("-f", "ogg")
            AudioFormat.Mp3 -> listOf("-c:a", coder("libmp3lame", "MP3")) + bitrate + listOf("-f", "mp3")
        }
        return FfmpegSink(listOf("-f", if (floats) "f32le" else "s16le", "-ar", "$rate", "-ac", "2", "-i", "-", "-ar", "$rate", "-ac", "${s.audio.channels}") + encode + listOf("-y", result.path), log)
    }

    override fun frameTimes(file: File, decoded: Boolean, from: String): List<Long> {
        val process = start(listOf(ffprobe, "-v", "error", "-select_streams", "v:0", "-read_intervals", from, "-show_entries", "${if (decoded) "frame" else "packet"}=pts_time", "-of", "csv=p=0", file.path))
        return process.inputStream.bufferedReader().readText().also { process.waitFor() }.lines().mapNotNull { it.trim().trimEnd(',').toDoubleOrNull()?.let { t -> (t * 1e6).toLong() } }
    }

    private fun watched(command: List<String>, spanUs: Long, most: Float, failed: () -> ExportError, progress: (Float) -> Unit, alive: () -> Boolean) {
        val process = try { start(command) } catch (_: java.io.IOException) { throw failed() }
        try {
            process.inputStream.bufferedReader().forEachLine { line ->
                if (!alive()) throw CancellationException()
                if (line.startsWith("out_time_us=") && spanUs > 0) line.substringAfter('=').toLongOrNull()?.let { progress((it.toFloat() / spanUs).coerceIn(0f, most)) }
            }
            if (process.waitFor() != 0) throw failed()
        } finally {
            process.destroyForcibly()
            process.waitFor(5, TimeUnit.SECONDS)
        }
    }

    override fun compress(input: File, job: VideoJob, audio: Boolean, durationUs: Long, out: File, startUs: Long, endUs: Long, progress: (Float) -> Unit, alive: () -> Boolean) {
        val color = runCatching { app.absentmotion.desk.DeskProbe.of(input).video }.getOrNull()
        val kept = job.fps <= 0
        val settings = ExportSettings(min(job.width, job.height), if (kept) color?.fps?.roundToInt()?.coerceIn(1, 240) ?: 30 else job.fps)
        val encoder = DeskEncoders.video(Codec.H264).filterNot { it.endsWith("_ffamp") || it.endsWith("_vaapi") }.firstOrNull { DeskEncoders.works(it, settings, job.width, job.height) } ?: "libx264"
        val args = FfmpegArgs.videoArgs(encoder, settings, job.width, job.height, job.bitrate).toMutableList()
        for ((flag, value) in listOf("-colorspace" to color?.space, "-color_primaries" to color?.primaries, "-color_trc" to color?.transfer, "-color_range" to color?.range)) {
            if (!value.isNullOrBlank() && value != "unknown" && value != "gbr" && !value.startsWith("reserved") && flag in args) args[args.indexOf(flag) + 1] = value
        }
        val sound = when { !audio || job.audioKbps <= 0 -> listOf("-an"); job.copyAudio -> listOf("-c:a", "copy"); else -> listOf("-c:a", DeskEncoders.audio(AudioCodec.Aac, job.audioKbps).firstOrNull() ?: "aac", "-b:a", "${job.audioKbps}k") }
        val shownUs = if (startUs > 0 && endUs > startUs) shownFrom(input, startUs, endUs) else startUs
        val late = audio && shownUs < startUs
        val range = (if (startUs > 0) listOf("-ss", seconds(shownUs)) else emptyList()) + listOf("-noautorotate", "-i", input.path) +
            (if (late) listOf("-ss", seconds(startUs), "-i", input.path) else emptyList()) + (if (endUs > startUs) listOf("-t", seconds(endUs - startUs)) else emptyList())
        val upload = if (encoder.endsWith("_vaapi")) ",format=nv12,hwupload" else ""
        val command = listOf(ffmpeg, "-y", "-v", "error", "-progress", "pipe:1", "-nostats") + FfmpegArgs.device(encoder) + range + listOf("-map", "0:v:0") +
            (if (audio) listOf("-map", if (late) "1:a:0?" else "0:a:0?") else emptyList()) + listOf("-vf", "scale=${job.width}:${job.height}${if (kept) "" else ",fps=${job.fps}"}$upload") + args + sound +
            (if (kept) listOf("-fps_mode", "passthrough", "-enc_time_base", "demux") else emptyList()) + listOf("-movflags", "+faststart", "-f", "mp4", out.path)
        watched(command, durationUs, 1f, { ExportError(txt(R.string.library_text_value, "ffmpeg")) }, progress, alive)
    }

    private fun shownFrom(input: File, startUs: Long, endUs: Long): Long = runCatching {
        val process = start(listOf(ffprobe, "-v", "error", "-select_streams", "v:0", "-read_intervals", "${seconds(startUs)}%${seconds(endUs)}",
            "-show_entries", "packet=pts_time", "-of", "csv=p=0", input.path))
        val times = process.inputStream.bufferedReader().readLines().mapNotNull { line -> line.trim().trimEnd(',').toDoubleOrNull()?.let { Math.round(it * 1_000_000) } }
        process.waitFor()
        firstShownUs(times.asSequence(), startUs, endUs)
    }.getOrDefault(startUs)

    private fun tool(args: List<String>, spanUs: Long, progress: (Float) -> Unit, alive: () -> Boolean) =
        watched(listOf(ffmpeg, "-y", "-v", "error", "-progress", "pipe:1", "-nostats") + args, spanUs, 0.99f, { ExportError(txt(R.string.tools_engine_stopped)) }, progress, alive)

    override fun extractAudio(input: File, job: AudioJob, durationUs: Long, out: File, progress: (Float) -> Unit, alive: () -> Boolean) {
        val coder = when {
            job.copy -> listOf("-c:a", "copy")
            job.mp3 -> listOf("-c:a", "libmp3lame".takeIf { it in DeskEncoders.available } ?: throw ExportError(txt(R.string.export_support_no_encoder, "MP3")), "-b:a", "${job.kbps}k")
            else -> listOf("-c:a", DeskEncoders.audio(AudioCodec.Aac, job.kbps).firstOrNull() ?: "aac", "-b:a", "${job.kbps}k")
        }
        tool(listOf("-i", input.path, "-vn", "-map", "0:a:0") + coder + (if (job.mp3) emptyList() else listOf("-movflags", "+faststart")) + out.path, durationUs, progress, alive)
    }

    override fun trim(input: File, startUs: Long, endUs: Long, out: File, progress: (Float) -> Unit, alive: () -> Boolean) {
        val range = (if (startUs > 0) listOf("-ss", seconds(startUs)) else emptyList()) + listOf("-i", input.path, "-t", seconds(endUs - startUs))
        tool(range + listOf("-map", "0:v:0", "-map", "0:a:0?", "-c", "copy", "-avoid_negative_ts", "make_zero", "-movflags", "+faststart", out.path), endUs - startUs, progress, alive)
    }

    private fun waited(args: List<String>, alive: () -> Boolean, problem: String) {
        val process = ProcessBuilder(args).redirectError(ProcessBuilder.Redirect.DISCARD).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
        try {
            while (!process.waitFor(200, TimeUnit.MILLISECONDS)) if (!alive()) throw CancellationException()
            check(process.exitValue() == 0) { problem }
        } finally {
            if (process.isAlive) { process.destroyForcibly(); process.waitFor() }
        }
    }

    override fun reverse(parts: ReverseParts, progress: (Float) -> Unit, alive: () -> Boolean): Pair<Int, Int>? {
        val count = ceil(parts.total.toDouble() / parts.perPart).toInt()
        val problem = AppText.get(R.string.ai_unable_to_process)
        fun time(us: Long) = String.format(Locale.US, "%.6f", us / 1_000_000.0)
        val list = File(parts.folder, "list.txt")
        list.bufferedWriter().use { writer ->
            for (i in count - 1 downTo 0) {
                if (!alive()) throw CancellationException()
                val from = i.toLong() * parts.perPart
                val frames = minOf(parts.perPart, parts.total - i * parts.perPart)
                val start = maxOf(parts.firstUs, parts.firstUs + Math.round((from - 0.5) * 1_000_000 / parts.fps))
                val part = File(parts.folder, "$i.mkv")
                val args = mutableListOf(ffmpeg, "-nostdin", "-v", "error", "-y", "-noautorotate", "-ss", time(start), "-t", time(Math.round(frames * 1_000_000 / parts.fps)), "-i", parts.input.path,
                    "-map", "0:v:0", "-map", "0:a:0?", "-frames:v", "$frames", "-vf", "reverse,setpts=PTS-STARTPTS,pad=ceil(iw/2)*2:ceil(ih/2)*2", "-c:v", "mpeg4", "-q:v", "2", "-pix_fmt", "yuv420p")
                if (parts.sound) args += listOf("-af", "areverse,asetpts=PTS-STARTPTS", "-c:a", "pcm_s16le")
                args += part.path
                waited(args, alive, problem)
                writer.write("file '$i.mkv'\n")
                progress((count - i).toFloat() / (count + 1))
            }
        }
        waited(listOf(ffmpeg, "-nostdin", "-v", "error", "-y", "-f", "concat", "-safe", "0", "-i", list.path, "-c:v", "copy", "-c:a", "aac", parts.output.path), alive, problem)
        return null
    }

    override fun gifVideo(plan: GifPlan, alive: () -> Boolean): GifPlan {
        val encoder = if ("libx264" in DeskEncoders.available) listOf("-c:v", "libx264")
            else DeskEncoders.video(Codec.H264).filterNot { it.endsWith("_ffamp") || it.endsWith("_vaapi") }.firstOrNull { DeskEncoders.works(it, ExportSettings(minOf(plan.width, plan.height), 30), plan.width, plan.height) }?.let { listOf("-c:v", it, "-b:v", "20M") } ?: listOf("-c:v", "libx264")
        fun encode(file: File, mask: Boolean) {
            if (!alive()) throw CancellationException()
            val filter = "scale=${plan.width}:${plan.height}:flags=neighbor,format=rgba," +
                if (mask) "alphaextract,format=yuv420p" else "premultiply=inplace=1,format=yuv420p"
            val process = start(listOf(ffmpeg, "-nostdin", "-v", "error", "-y", "-ignore_loop", "1", "-min_delay", "2", "-default_delay", "10",
                "-i", plan.source.path, "-vf", filter, "-fps_mode", "vfr") + encoder + listOf("-pix_fmt", "yuv420p", "-an", file.path))
            try {
                while (!process.waitFor(200, TimeUnit.MILLISECONDS)) if (!alive()) throw CancellationException()
                check(process.exitValue() == 0) { "GIF conversion failed" }
            } finally { if (process.isAlive) process.destroyForcibly() }
            if (!alive()) throw CancellationException()
        }
        encode(plan.colour, false)
        plan.matte?.let { encode(it, true) }
        return plan
    }

    override fun steadyFrames(file: File, start: String, length: String, rate: String, width: Int, height: Int): MediaStream {
        val started = start(listOf(ffmpeg, "-nostdin", "-v", "error", "-ss", start, "-noautorotate", "-i", file.path, "-t", length,
            "-vf", "fps=$rate" + (if (width > 0) ",scale=$width:$height" else ""), "-pix_fmt", "rgb24", "-f", "rawvideo", "-"))
        return MediaStream(started.inputStream, started)
    }

    override fun frameSink(out: File, spec: FrameSinkSpec): MediaSink {
        val args = mutableListOf(ffmpeg, "-nostdin", "-v", "error", "-y", "-f", "rawvideo", "-pix_fmt", spec.format, "-s", "${spec.width}x${spec.height}", "-r", spec.rate, "-i", "-")
        if (spec.audioFrom != null) {
            if (spec.audioStart != null) args += listOf("-ss", spec.audioStart, "-t", spec.audioLength.orEmpty())
            args += listOf("-i", spec.audioFrom.path, "-map", "0:v:0", "-map", "1:a:0?")
        }
        if (spec.start != null) args += listOf("-vf", "setpts=if(eq(N\\,0)\\,0\\,(N-1)/${spec.rate}/TB+${spec.start}/TB)", "-fps_mode", "vfr")
        if (spec.audioFrom == null) args += "-an"
        args += listOf("-c:v", "mpeg4", "-q:v", "2", "-pix_fmt", "yuv420p")
        if (spec.audioFrom != null) args += listOf("-c:a", "aac")
        if (spec.limit != null) args += listOf("-t", spec.limit)
        args += out.path
        val process = ProcessBuilder(args).redirectError(ProcessBuilder.Redirect.DISCARD).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
        return object : MediaSink() {
            override val output = process.outputStream
            override fun finish(): Boolean { runCatching { output.close() }; return process.waitFor() == 0 }
            override fun problem() = "ffmpeg stopped"
            override fun close() { if (process.isAlive) process.destroyForcibly() }
        }
    }

    override fun speech(input: File, out: File, rate: Int, tempo: Float, pitch: Float, timeoutMs: Long): Boolean {
        val process = ProcessBuilder(speechCommand(input, tempo, pitch, out))
            .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        process.outputStream.close()
        try { return process.waitFor(timeoutMs, TimeUnit.MILLISECONDS) && process.exitValue() == 0 } finally { if (process.isAlive) process.destroyForcibly() }
    }

    private fun speechCommand(input: File, tempo: Float, pitch: Float, out: File): List<String> {
        val rate = 44100
        fun number(value: Float) = String.format(Locale.ROOT, "%.5f", value)
        val steps = mutableListOf<String>()
        if (pitch != 1f) steps += listOf("aresample=$rate", "asetrate=${(rate * pitch).roundToInt()}", "aresample=$rate", "atempo=${number(1f / pitch)}")
        if (tempo != 1f) steps += "atempo=${number(tempo)}"
        return listOf(ffmpeg, "-nostdin", "-v", "error", "-y", "-i", input.path) + (if (steps.isEmpty()) emptyList() else listOf("-af", steps.joinToString(","))) +
            listOf("-ar", "$rate", "-ac", "1", "-c:a", "pcm_s16le", "-f", "wav", out.path)
    }

    override fun merge(inputs: List<File>, clips: List<app.absentmotion.tools.MergeFacts>, job: app.absentmotion.tools.MergeJob, out: File, progress: (Float) -> Unit, alive: () -> Boolean) = error("not a judge")
    override fun cameraDevices() = error("not a judge")
    override fun camera(input: CameraInput, record: File?, onFrame: (ByteArray, Int, Int) -> Unit, onEnd: (Int, String) -> Unit) = error("not a judge")
    override fun downloadOptions(plan: Plan, mode: SaveMode, dir: File) = error("not a judge")
    override fun downloaded(plan: Plan, mode: SaveMode, dir: File) = error("not a judge")
    override fun withoutAudio(file: File) = error("not a judge")
}

class FfmpegSink(args: List<String>, private val log: File) : MediaSink() {
    val process: Process = ProcessBuilder(listOf(FfmpegArgs.tool("ffmpeg"), "-hide_banner", "-v", "error") + args).redirectError(log).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()

    override val output: java.io.OutputStream get() = process.outputStream

    override fun finish(): Boolean {
        runCatching { process.outputStream.close() }
        return process.waitFor() == 0
    }

    override fun problem(): String = runCatching { log.readLines().lastOrNull { it.isNotBlank() } }.getOrNull() ?: "ffmpeg stopped"

    override fun close() { process.destroyForcibly() }
}

class FfmpegVideoSource(private val file: File, private val ffmpeg: String, ffprobe: String, maxSide: Int = 1080, maxPixels: Int = Int.MAX_VALUE) : VideoSource {
    override val info: VideoInfo
    private val width: Int
    private val height: Int
    private val fps: Double
    private val shiftUs: Long
    private var process: Process? = null
    private var stream: InputStream? = null
    private var decodedFrame = -1L
    private var bytes: ByteArray
    private val exactFrames = object : LinkedHashMap<Long, VideoFrame>(4, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, VideoFrame>?) = size > 6
    }

    init {
        val probe = ProcessBuilder(ffprobe, "-v", "error", "-select_streams", "v:0", "-show_entries", "stream=width,height,avg_frame_rate,r_frame_rate,start_time:format=duration,start_time", "-of", "json", file.absolutePath)
            .redirectError(ProcessBuilder.Redirect.DISCARD).start()
        val json = JSONObject(probe.inputStream.bufferedReader().readText())
        check(probe.waitFor() == 0)
        val video = json.getJSONArray("streams").getJSONObject(0)
        val originalWidth = video.getInt("width")
        val originalHeight = video.getInt("height")
        val scale = minOf(1.0, maxSide.toDouble() / maxOf(originalWidth, originalHeight), kotlin.math.sqrt(maxPixels.toDouble() / (originalWidth.toDouble() * originalHeight)))
        width = maxOf(2, (originalWidth * scale).toInt() / 2 * 2)
        height = maxOf(2, (originalHeight * scale).toInt() / 2 * 2)
        fun rate(key: String): Double? = video.optString(key).split('/').let { parts ->
            val top = parts.getOrNull(0)?.toDoubleOrNull() ?: return null
            val bottom = parts.getOrNull(1)?.toDoubleOrNull() ?: 1.0
            (top / bottom).takeIf { bottom > 0 && it > 0 && it.isFinite() }
        }
        fps = (rate("avg_frame_rate") ?: rate("r_frame_rate") ?: 30.0).coerceIn(0.001, 1000.0)
        val duration = (json.optJSONObject("format")?.optString("duration")?.toDoubleOrNull()?.times(1000) ?: 0.0).toLong()
        info = VideoInfo(originalWidth, originalHeight, duration, fps)
        fun start(node: JSONObject?) = node?.optString("start_time")?.toDoubleOrNull()?.takeIf { it.isFinite() }
        shiftUs = start(video)?.let { stream -> ((stream - (start(json.optJSONObject("format")) ?: stream)) * 1_000_000).toLong().coerceAtLeast(0) } ?: 0L
        bytes = ByteArray(width * height * 4)
    }

    override fun frame(timeMs: Long): VideoFrame? {
        val target = (timeMs.coerceAtLeast(0) * fps / 1000.0).toLong()
        if (target == decodedFrame) return VideoFrame(width, height, bytes)
        if (stream == null || target < decodedFrame || target > decodedFrame + 3) {
            close()
            process = ProcessBuilder(ffmpeg, "-v", "error", "-ss", String.format(java.util.Locale.ROOT, "%.6f", target / fps + shiftUs / 1_000_000.0), "-noautorotate", "-i", file.absolutePath, "-an", "-vf", "scale=$width:$height", "-pix_fmt", "rgba", "-f", "rawvideo", "-").redirectError(ProcessBuilder.Redirect.DISCARD).start()
            stream = process!!.inputStream
            decodedFrame = target - 1
        }
        val input = stream ?: return null
        while (decodedFrame < target) {
            var read = 0
            while (read < bytes.size) {
                val n = input.read(bytes, read, bytes.size - read)
                if (n < 0) return null
                read += n
            }
            decodedFrame++
        }
        return VideoFrame(width, height, bytes)
    }

    override fun frameExact(timeUs: Long): VideoFrame? {
        exactFrames[timeUs]?.let { return it }
        val seconds = String.format(java.util.Locale.ROOT, "%.6f", ((timeUs - 1).coerceAtLeast(0) + shiftUs) / 1_000_000.0)
        val process = ProcessBuilder(ffmpeg, "-nostdin", "-v", "error", "-ss", seconds, "-noautorotate", "-i", file.absolutePath,
            "-frames:v", "1", "-an", "-vf", "scale=$width:$height", "-pix_fmt", "rgba", "-f", "rawvideo", "-")
            .redirectError(ProcessBuilder.Redirect.DISCARD).start()
        try {
            val data = process.inputStream.use { it.readNBytes(width * height * 4) }
            return if (data.size == width * height * 4 && process.waitFor() == 0) VideoFrame(width, height, data).also { exactFrames[timeUs] = it } else null
        } finally { if (process.isAlive) process.destroyForcibly() }
    }

    override fun close() {
        exactFrames.clear()
        stream?.close()
        stream = null
        process?.destroyForcibly()
        process = null
        decodedFrame = -1L
    }
}
