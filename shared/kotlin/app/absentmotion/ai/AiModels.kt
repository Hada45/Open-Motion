package app.absentmotion.ai

import android.content.Context
import app.absentmotion.globalState
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import app.absentmotion.R
import app.absentmotion.i18n.AppText
import app.absentmotion.ui.home.UPSTREAM_HOME
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

internal const val CUTOUT_PARAM_768 = "absent-cutout-768.param"
internal const val CUTOUT_PARAM_1024 = "absent-cutout-1024.param"
internal const val CUTOUT_SMALL_PARAM = "absent-cutout-s-512.param"

internal class ModelFile(val name: String, val url: String, val bytes: Long, val sha256: String, val wrong: Int = R.string.ai_model_download_wrong, val follow: Boolean = true)

internal const val MODEL_RELEASE = "$UPSTREAM_HOME/releases/download/ai-models-1/"
internal const val MODEL_RELEASE_3 = "$UPSTREAM_HOME/releases/download/ai-models-3/"
internal const val MODEL_RELEASE_5 = "$UPSTREAM_HOME/releases/download/ai-models-5/"
internal const val MODEL_RELEASE_7 = "$UPSTREAM_HOME/releases/download/ai-models-7/"
internal const val MODEL_RELEASE_8 = "$UPSTREAM_HOME/releases/download/ai-models-8/"
internal const val MODEL_RELEASE_9 = "$UPSTREAM_HOME/releases/download/ai-models-9/"
internal const val MODEL_RELEASE_10 = "$UPSTREAM_HOME/releases/download/ai-models-10/"
internal const val STEM_VOICE_PARAM = "spleeter-2stems-voice.param"
internal const val STEM_VOICE_BIN = "spleeter-2stems-voice.bin"
internal const val STEM_REST_PARAM = "spleeter-2stems-rest.param"
internal const val STEM_REST_BIN = "spleeter-2stems-rest.bin"
internal const val NOISE_MODEL = "deepfilternet3.amdf"

internal object AddonRelease {
    @Volatile var base = "$UPSTREAM_HOME/releases/download/ai-models-4/"
}

internal fun addon(name: String, bytes: Long, sha: String) = ModelFile(name, AddonRelease.base + name, bytes, sha)
private const val RIFE_SOURCE = "https://raw.githubusercontent.com/TNTwise/rife-ncnn-vulkan/13338e38debe2e400b3eeecf6792312d01a692f9/models/"

private fun rife(folder: String, paramBytes: Long, paramSha: String, binBytes: Long, binSha: String) = listOf(
    ModelFile("flownet.param", "$RIFE_SOURCE$folder/flownet.param", paramBytes, paramSha),
    ModelFile("flownet.bin", "$RIFE_SOURCE$folder/flownet.bin", binBytes, binSha),
)

private fun hosted(name: String, bytes: Long, sha: String, release: String = MODEL_RELEASE) = ModelFile(name, release + name, bytes, sha)

internal enum class AiModel(val folder: String, @StringRes val title: Int, val licence: String, val gmacPerMegapixel: Double, val files: List<ModelFile>) {
    SmoothLow("rife-v4.25-lite", R.string.ai_model_smooth_low, "RIFE 4.25 lite (MIT)", 10.7, rife("rife-v4.25-lite",
        35_830, "e55b76f197b89637dc824ce89e64878df419214d3cf6a10aea0283c61b93a908",
        11_276_252, "350a15e464bea5ad378e06c0fb43996e90a0d35653d5a6ef6bc980d832538fb7")),
    SmoothMedium("rife-v4.25", R.string.ai_model_smooth_medium, "RIFE 4.25 (MIT)", 22.2, rife("rife-v4.25",
        31_289, "6ba231fb00e4ae82b120f938d9b2df91db32fbf322bd110f29450efaf61848d6",
        11_360_684, "10de487a095e61cb2971c39e3b5e17005a70fba6201c77fb96e063f4423b583f")),
    SmoothHigh("rife-v4.26-large", R.string.ai_model_smooth_high, "RIFE 4.26 large (MIT)", 25.3, rife("rife-v4.26-large",
        35_833, "5b26d92a5d67f95f8d95dc2d3360c30ec4576128dc7505a5475127a022234e86",
        11_483_660, "6b2606352ff5c7da1c0affcea3a572e651c02ead1d2514b9670f1d67769cbdd2")),
    Detail("realesr-general-x4v3", R.string.ai_model_detail, "Real-ESRGAN general x4v3 (BSD-3-Clause)", 1209.0, listOf(
        hosted("realesr-general-x4v3.param", 5_585, "88b2c9de3a4702dd1f3d6c73a55ef9539e3d955891e5cd33a9d300d623a1de86"),
        hosted("realesr-general-x4v3.bin", 2_435_272, "01450f4a79b81c0f1f3eeefc31121167886125c25e41a6d4773e8ec8062528a1"))),
    Grain("realesr-general-wdn-x4v3", R.string.ai_model_grain, "Real-ESRGAN general wdn x4v3 (BSD-3-Clause)", 1209.0, listOf(
        hosted("realesr-general-wdn-x4v3.bin", 2_435_272, "bdd5bdc7da2c83411ced54c37a6646aebfe1b3f780bb7e6f877dd8934fbd3cc5"))),
    Cartoon("realesr-animevideov3", R.string.ai_model_cartoon, "Real-ESRGAN animevideov3 (BSD-3-Clause)", 619.2, listOf(
        hosted("realesr-animevideov3-x4.param", 3_077, "850a248e7c14c27e5bd8cf7265113a9441036a7db63963bb8aa5169d788a435e"),
        hosted("realesr-animevideov3-x4.bin", 1_247_368, "548a36f9c3f4ab8da56cd3b13badf23968bee207b396dad14d04b830e5f2ab2d"))),
    DetailMax("realesrgan-x4plus", R.string.ai_model_detail_max, "Real-ESRGAN x4plus (BSD-3-Clause)", 17926.848, listOf(
        hosted("realesrgan-x4plus.param", 116_029, "35330ececcea33b6c397a72548e788d5d53becee4734c50b7fada36e89f10a86", MODEL_RELEASE_5),
        hosted("realesrgan-x4plus.bin", 33_424_520, "713ee713b0353afaa27976f0563a64a5043bd70b9bd8936c2e26e25ebcdbcddf", MODEL_RELEASE_5))),
    CartoonMax("realesrgan-x4plus-anime", R.string.ai_model_cartoon_max, "Real-ESRGAN x4plus anime (BSD-3-Clause)", 5706.432, listOf(
        hosted("realesrgan-x4plus-anime.param", 30_290, "2b8fb6e0ae4d2d85704ca08c119a2f5ea40add4f2ecd512eb7f4cd44b6127ed4", MODEL_RELEASE_5),
        hosted("realesrgan-x4plus-anime.bin", 8_943_500, "fe01c269cfd10cdef8e018ab66ebe750cf79c7af4d1f9c16c737e1295229bacc", MODEL_RELEASE_5))),
    Cutout("cutout-2", R.string.ai_model_cutout, "AbsentMotion cut-out (Apache-2.0)", 79.0, listOf(
        hosted(CUTOUT_PARAM_768, 19_350, "f5f6b00c7d7e313590c4150252bce38d292b51a77cc46f887175afe2a8577c48", MODEL_RELEASE_3),
        hosted(CUTOUT_PARAM_1024, 19_356, "12cbc7eb86afccbee2dbcd79bee799171ee4adcf4d59f1ff0e9278341885b262", MODEL_RELEASE_3),
        hosted("absent-cutout.bin", 64_875_088, "14d86bb8fa66fc57d900dcf8bba6c823008917bcf2db4207188ba844957acff7", MODEL_RELEASE_3))),
    CutoutSmall("cutout-s1", R.string.cutout_standard, "AbsentMotion cut-out small (Apache-2.0)", 43.0, listOf(
        hosted(CUTOUT_SMALL_PARAM, 15_590, "90f29adf857c2c206eb139389e80907c6873a5a89dc238efdfc5e1c11ceebf8b", MODEL_RELEASE_9),
        hosted("absent-cutout-s.bin", 16_815_884, "7f7faf281eb7e1f6e5382856f809ac9e7f082000d5d101cb553af5b3f58e51a2", MODEL_RELEASE_9))),
    Noise("deepfilternet3", R.string.ai_model_noise, "DPDFNet (Apache-2.0)", 0.35, listOf(
        hosted("dpdfnet2_48khz_hr.param", 34_409, "1f3b7a165ade5af678ff16617a252cd30a7a81ad0d184bd194050852277edd5c", MODEL_RELEASE_9),
        hosted("dpdfnet2_48khz_hr.bin", 10_327_188, "fb1e77583c6e1aa4e384345c431838068f6cf55f33ada51bef5446451e756e65", MODEL_RELEASE_9))),
    RemoveLight("migan-512", R.string.ai_model_remove_light, "MI-GAN 512 (MIT)", 59.8, listOf(
        hosted("migan-512.param", 32_365, "8d19a11820581e616e61c7a94351ce71d7052cd73a644f76791b045b3f84de25", MODEL_RELEASE_7),
        hosted("migan-512.bin", 16_166_264, "0ffaf6b31639df0dc2e1fc82574a4c25d01d4473b74d496851b582f8ad4cfcdb", MODEL_RELEASE_7))),
    RemoveStrong("big-lama", R.string.ai_model_remove_strong, "LaMa big-lama (Apache-2.0)", 883.0, listOf(
        hosted("big-lama.param", 128_590, "c4e3aa29169731720e08f5768f67e2ca4fae846890d58522b4c0aabbaf5e755f", MODEL_RELEASE_7),
        hosted("big-lama.bin", 102_172_944, "9aade5ef3043ca152e2bf2d74099c709f644c9bf088b379a66a3975d730f11e2", MODEL_RELEASE_7))),
    SplitParts("mobilesam-1", R.string.ai_model_split, "MobileSAM (Apache-2.0)", 40.0, listOf(
        hosted(ENCODER_PARAM, 35_461, "566f71ddf61067a455790c61387fcb85e48e241bb2169c38b541d53a04296f65", MODEL_RELEASE_8),
        hosted(ENCODER_BIN, 14_601_812, "970e5d9c9ffa1e9676b1262d6b5a17d45db14277f1fae73728158a38d9258622", MODEL_RELEASE_8),
        hosted(DECODER_PARAM, 17_204, "b7046704fcad0d4d46186aa06e3fb137dce19e2dd50ed1e7db4e97406c28232c", MODEL_RELEASE_8),
        hosted(DECODER_BIN, 9_951_920, "96189b4802d3927fc5555415e261105277d6d0f5c5f3444c739ebf9b0d006fa9", MODEL_RELEASE_8))),
    SoundSplit("spleeter-2stems", R.string.ai_model_sound_split, "Spleeter 2 stems (MIT)", 1.0, listOf(
        hosted(STEM_VOICE_PARAM, 4_538, "600a44c6166a1128ed051e7a7998a8b838cbd658fe69c77c078cafc26dccc1a4", MODEL_RELEASE_10),
        hosted(STEM_VOICE_BIN, 19_660_432, "12a6f03f66dc2daee30035acde9606aeb5f11823890b12148f3972d5cbd85acd", MODEL_RELEASE_10),
        hosted(STEM_REST_PARAM, 4_538, "600a44c6166a1128ed051e7a7998a8b838cbd658fe69c77c078cafc26dccc1a4", MODEL_RELEASE_10),
        hosted(STEM_REST_BIN, 19_660_432, "2b65f73be0c174391adefaddc69e09796ed313f16d4eac08c6a1a8e130b3460c", MODEL_RELEASE_10))),
    Depth("depth-anything-v2-small", R.string.ai_model_depth, "Depth Anything V2 Small (Apache-2.0)", 380.0, listOf(
        hosted("depth-anything-v2-small-392.param", 22_779, "8bb14284c48401df369cad3b7eb4d122bc94852450e5bd9768d90c9764bb8202", MODEL_RELEASE_10),
        hosted("depth-anything-v2-small-392.bin", 49_685_216, "5dff8a825304cf32a7a41fd9bf35c395553ddb52fa203cdbc8c94a850253e8e8", MODEL_RELEASE_10)));

    val bytes: Long get() = files.sumOf { it.bytes }
    val param: String? get() = files.firstOrNull { it.name.endsWith(".param") }?.name
    val bin: String get() = files.first { it.name.endsWith(".bin") }.name

    fun dir(context: Context) = File(context.filesDir, "models/ai/$folder")
    fun file(context: Context, name: String) = File(dir(context), name)
    fun installed(context: Context) = files.all { file(context, it.name).let { file -> file.isFile && file.length() == it.bytes } }
    fun onDisk(context: Context): Long = dir(context).listFiles()?.sumOf { it.length() } ?: 0L

    fun delete(context: Context) {
        dir(context).deleteRecursively()
        stamps(context).edit().apply { files.forEach { remove(file(context, it.name).path) } }.apply()
        revision++
    }

    fun verify(context: Context, fresh: Boolean = false) {
        val known = stamps(context)
        for (f in files) {
            val target = file(context, f.name)
            val stamp = "${target.length()}:${target.lastModified()}"
            if (!fresh && known.getString(target.path, null) == stamp) continue
            val intact = target.isFile && target.length() == f.bytes && try {
                target.inputStream().use(CaptionModel::sha256) == f.sha256
            } catch (_: IOException) {
                false
            }
            if (!intact) {
                target.delete()
                known.edit().remove(target.path).apply()
            }
            check(intact) { AppText.get(R.string.ai_model_broken) }
            known.edit().putString(target.path, stamp).apply()
        }
    }

    suspend fun download(context: Context, progress: (Float) -> Unit) = withContext(Dispatchers.IO) {
        val dir = dir(context)
        check(dir.isDirectory || dir.mkdirs()) { AppText.get(R.string.ai_cannot_create_model_storage) }
        val total = bytes.toFloat()
        var before = 0L
        for (f in files) {
            val target = file(context, f.name)
            if (target.length() != f.bytes || target.inputStream().use(CaptionModel::sha256) != f.sha256) {
                target.delete()
                try {
                    fetch(f, target, { ensureActive() }) { progress((before + it * f.bytes) / total) }
                } catch (_: IOException) {
                    error(AppText.get(R.string.ai_model_download_failed))
                }
            }
            before += f.bytes
            progress(before / total)
        }
        revision++
    }

    companion object {
        var revision by globalState { mutableIntStateOf(0) }

        private fun stamps(context: Context) = context.getSharedPreferences("ai_models", Context.MODE_PRIVATE)

        fun downloaded(context: Context) = entries.filter { it.onDisk(context) > 0 }

        fun dropReplaced(context: Context) {
            File(context.filesDir, "models/ai/cutout-1").deleteRecursively()
            CaptionModel.removeOld(context)
        }
    }
}

@Volatile internal var modelConnection: (String) -> HttpURLConnection = { URL(it).openConnection() as HttpURLConnection }

internal suspend fun fetch(file: ModelFile, target: File, active: () -> Unit, progress: (Float) -> Unit) = coroutineScope {
    val part = File(target.path + ".part")
    if (part.length() >= file.bytes) part.delete()
    val have = part.length()
    app.absentmotion.platform.MobileData.check()
    val connection = modelConnection(file.url)
    val closer = launch(start = CoroutineStart.UNDISPATCHED) { try { awaitCancellation() } finally { connection.disconnect() } }
    try {
        connection.instanceFollowRedirects = file.follow
        connection.connectTimeout = 15_000
        connection.readTimeout = 30_000
        if (have > 0) connection.setRequestProperty("Range", "bytes=$have-")
        val code = connection.responseCode
        val resume = have > 0 && code == HttpURLConnection.HTTP_PARTIAL
        check(code == HttpURLConnection.HTTP_OK || resume) { AppText.get(R.string.ai_download_failed_http, code.toString()) }
        connection.inputStream.use { CaptionModel.receive(it, part, target, file.bytes, file.sha256, active, progress, resume, file.wrong) }
    } catch (e: IOException) {
        ensureActive()
        throw e
    } finally {
        closer.cancel()
        connection.disconnect()
    }
}
