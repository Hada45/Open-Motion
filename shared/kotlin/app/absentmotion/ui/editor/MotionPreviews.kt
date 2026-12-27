package app.absentmotion.ui.editor

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import app.absentmotion.model.Motion
import app.absentmotion.model.MotionCategory
import app.absentmotion.model.TransitionCategory
import app.absentmotion.model.TransitionKind
import app.absentmotion.model.parseColor
import app.absentmotion.ui.theme.Am
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

internal enum class TilePicture { Move, Bounce, Shake, BlurShake, Split, Glitch, Light, Blur, MotionBlur, Warp, Flip }

internal fun Motion.tilePicture(): TilePicture {
    val ids = fx.map { it.id.removePrefix("absent.") }.toSet()
    fun uses(vararg names: String) = names.any { it in ids }
    return when {
        uses("glitch", "pixelate", "blocknoise", "vhs") -> TilePicture.Glitch
        uses("rgbsplit", "chromaticzoomblur") -> TilePicture.Split
        uses("exposure", "lightglow", "saturationvibrance") -> TilePicture.Light
        uses("flip") -> TilePicture.Flip
        uses("autoshake", "randomjitter") -> if (uses("motionblur", "radialblur")) TilePicture.BlurShake else TilePicture.Shake
        uses("bulge", "wavewarp", "twirl") -> TilePicture.Warp
        uses("blur") -> TilePicture.Blur
        uses("directionalblur", "smear", "motionblur", "radialblur", "spinblur", "echo") -> TilePicture.MotionBlur
        category == MotionCategory.Bounce -> TilePicture.Bounce
        else -> TilePicture.Move
    }
}

internal fun loopPicture(id: String): TilePicture = when (id) {
    "pulse", "heartbeat", "wobble", "sway" -> TilePicture.Bounce
    "camera-shake", "jitter", "handheld" -> TilePicture.Shake
    "flicker" -> TilePicture.Light
    else -> TilePicture.Move
}

internal fun TransitionCategory.pictures(): Pair<TilePicture, TilePicture> = when (this) {
    TransitionCategory.Basic -> TilePicture.Move to TilePicture.Bounce
    TransitionCategory.Slide -> TilePicture.MotionBlur to TilePicture.Move
    TransitionCategory.Wipe -> TilePicture.Split to TilePicture.Light
    TransitionCategory.Zoom -> TilePicture.Warp to TilePicture.BlurShake
    TransitionCategory.Blur -> TilePicture.Blur to TilePicture.MotionBlur
    TransitionCategory.Light -> TilePicture.Light to TilePicture.Bounce
    TransitionCategory.Shake -> TilePicture.Shake to TilePicture.BlurShake
    TransitionCategory.Glitch -> TilePicture.Glitch to TilePicture.Split
}

private val RedChannelFilter = ColorFilter.colorMatrix(
    ColorMatrix(
        floatArrayOf(
            1f, 0f, 0f, 0f, 0f,
            0f, 0.18f, 0f, 0f, 0f,
            0f, 0f, 0.18f, 0f, 0f,
            0f, 0f, 0f, 1f, 0f,
        ),
    ),
)

private val CyanChannelFilter = ColorFilter.colorMatrix(
    ColorMatrix(
        floatArrayOf(
            0.18f, 0f, 0f, 0f, 0f,
            0f, 1f, 0f, 0f, 0f,
            0f, 0f, 1f, 0f, 0f,
            0f, 0f, 0f, 1f, 0f,
        ),
    ),
)

private val MotionPicturesLock = Any()
private var cachedMotionPictures: Map<TilePicture, ImageBitmap>? = null

private fun decodeTilePicture(context: Context, picture: TilePicture): ImageBitmap? = runCatching {
    context.assets.open("motions/${picture.name.lowercase()}.webp").use { BitmapFactory.decodeStream(it) }?.asImageBitmap()
}.getOrNull()

internal suspend fun loadMotionPictures(context: Context): Map<TilePicture, ImageBitmap> {
    synchronized(MotionPicturesLock) { cachedMotionPictures }?.let { return it }
    val loaded = withContext(Dispatchers.IO) {
        TilePicture.entries.mapNotNull { picture -> decodeTilePicture(context, picture)?.let { picture to it } }.toMap()
    }
    if (loaded.isNotEmpty()) synchronized(MotionPicturesLock) { cachedMotionPictures = loaded }
    return loaded
}

@Composable
internal fun rememberMotionPictures(): Map<TilePicture, ImageBitmap> {
    val context = LocalContext.current
    val initial = remember { synchronized(MotionPicturesLock) { cachedMotionPictures }.orEmpty() }
    val pictures by produceState(initial, context) {
        if (value.isEmpty()) value = loadMotionPictures(context)
    }
    return pictures
}

private class Pose(
    var dx: Float = 0f,
    var dy: Float = 0f,
    var scale: Float = 1f,
    var turn: Float = 0f,
    var alpha: Float = 1f,
    var tint: Color = Color.Transparent,
    var glow: Float = 0f,
    var smear: Float = 0f,
    var zoomSmear: Float = 0f,
    var spinSmear: Float = 0f,
    var blur: Float = 0f,
    var split: Float = 0f,
    var glitch: Float = 0f,
    var shakeX: Float = 0f,
    var shakeY: Float = 0f,
    var jitter: Float = 0f,
    var bulge: Float = 0f,
    var wave: Float = 0f,
    var saturation: Float = 1f,
    var wipe: Float = 0f,
    var wipeAngle: Float = 90f,
    var clock: Boolean = false,
    var clockFrom: Float = 0f,
    var rotX: Float = 0f,
    var rotY: Float = 0f,
    var mirrored: Boolean = false,
)

private fun Motion.pose(u: Float, inSide: Boolean, w: Float, h: Float): Pose {
    val clamped = u.coerceIn(0f, 1f)
    val curve = curve(inSide)
    val eased = curve.at(clamped)
    val prev = curve.at((clamped - 0.04f).coerceIn(0f, 1f))
    val speed = if (u in 0f..1f) (abs(eased - prev) * 10f).coerceIn(0f, 1f) else 0f
    val f = if (inSide) 1f - eased else eased
    val sign = if (inSide) -1f else 1f
    val pose = Pose()
    for (look in looks) when (look.prop) {
        "opacity" -> pose.alpha *= 1f + (look.away(floatArrayOf(1f), w, h, sign)[0] - 1f) * f
        "location" -> look.away(floatArrayOf(0f, 0f, 0f), w, h, sign).let { pose.dx += it[0] * f; pose.dy += it[1] * f }
        "scale" -> pose.scale *= 1f + (look.away(floatArrayOf(1f, 1f), w, h, sign)[0] - 1f) * f
        "rotation" -> pose.turn += look.away(floatArrayOf(0f), w, h, sign)[0] * f
    }
    val amount = f.coerceIn(0f, 1f)
    for (effect in fx) {
        when (effect.id) {
            "absent.solid" -> pose.tint = Color(parseColor(effect.fixed["color"]) ?: 0).copy(alpha = amount)
            "absent.exposure" -> applyExposure(pose, effect.keyed, amount)
            "absent.blur" -> pose.blur = max(pose.blur, amount)
            "absent.smear", "absent.directionalblur" -> pose.smear = max(pose.smear, amount)
            "absent.motionblur" -> {
                if (looks.any { it.prop == "rotation" }) pose.spinSmear = max(pose.spinSmear, speed)
                else pose.smear = max(pose.smear, speed)
            }
            "absent.radialblur" -> pose.zoomSmear = max(pose.zoomSmear, amount)
            "absent.chromaticzoomblur" -> {
                pose.zoomSmear = max(pose.zoomSmear, amount)
                pose.split = max(pose.split, amount)
            }
            "absent.spinblur" -> pose.spinSmear = max(pose.spinSmear, amount)
            "absent.rgbsplit" -> pose.split = max(pose.split, amount)
            "absent.glitch" -> {
                pose.glitch = max(pose.glitch, amount)
                pose.split = max(pose.split, amount)
            }
            "absent.autoshake" -> {
                val angle = effect.fixed["angle"]?.toFloatOrNull()
                val sx = if (angle == 90f) amount * 0.25f else amount
                val sy = if (angle == 0f) amount * 0.25f else amount
                pose.shakeX = max(pose.shakeX, sx)
                pose.shakeY = max(pose.shakeY, sy)
            }
            "absent.randomjitter" -> pose.jitter = max(pose.jitter, amount)
            "absent.bulge" -> pose.bulge = max(pose.bulge, amount)
            "absent.wavewarp" -> pose.wave = max(pose.wave, amount)
            "absent.lightglow" -> pose.glow = max(pose.glow, amount)
            "absent.saturationvibrance" -> {
                val sat = effect.keyed["saturation"]?.let { it.first + (it.second - it.first) * amount } ?: 0f
                pose.saturation = (1f + sat).coerceIn(0f, 2f)
            }
            "absent.wipe" -> {
                pose.wipe = max(pose.wipe, amount)
                pose.wipeAngle = effect.fixed["angle"]?.toFloatOrNull() ?: 90f
            }
            "absent.radialwipe" -> {
                pose.wipe = max(pose.wipe, amount)
                pose.clock = true
                pose.clockFrom = if (effect.fixed["direction"] == "1") 1f else 0f
            }
            "absent.tiles" -> pose.mirrored = true
            "absent.dissolve" -> pose.alpha *= 1f - amount
            "absent.pixelate", "absent.blocknoise" -> pose.glitch = max(pose.glitch, amount)
            "absent.vhs" -> {
                pose.glitch = max(pose.glitch, amount)
                pose.split = max(pose.split, amount)
            }
            "absent.echo" -> pose.zoomSmear = max(pose.zoomSmear, amount)
            "absent.twirl" -> pose.turn += 40f * amount
            "absent.flip" -> {
                pose.rotX += (effect.keyed["rotX"]?.second ?: 0f) * amount
                pose.rotY += (effect.keyed["rotY"]?.second ?: 0f) * amount
            }
        }
    }
    return pose
}

private fun applyExposure(pose: Pose, keyed: Map<String, Pair<Float, Float>>, amount: Float) {
    val stops = keyed["stops"]?.let { it.first + (it.second - it.first) * amount } ?: 0f
    val offset = keyed["offset"]?.let { it.first + (it.second - it.first) * amount } ?: 0f
    val gamma = keyed["gamma"]?.let { it.first + (it.second - it.first) * amount } ?: 1f
    when {
        stops < -0.01f -> {
            val dark = (-stops / 3f).coerceIn(0f, 1f)
            pose.tint = Color.Black.copy(alpha = 0.88f * dark)
        }
        gamma > 1.01f -> {
            val lift = ((gamma - 1f) / 1.4f + stops * 0.25f).coerceIn(0f, 1f)
            pose.tint = Color.White.copy(alpha = 0.62f * lift)
            pose.glow = max(pose.glow, 0.35f * lift)
        }
        else -> {
            val flash = (stops / 1.8f + offset * 2.5f).coerceIn(0f, 1f)
            pose.tint = Color.White.copy(alpha = 0.9f * flash)
        }
    }
}

private fun DrawScope.drawPose(pose: Pose, color: Color, clip: Boolean, clock: Float, picture: ImageBitmap?) {
    val w = size.width
    val h = size.height
    if (w < 1f || h < 1f) return
    val box = if (clip) size else Size(w * 0.74f, h * 0.82f)
    val at = Offset((w - box.width) / 2f, (h - box.height) / 2f)
    val corner = CornerRadius(if (clip) 3f else 6f)
    val shakeX = sin(clock * 191f) * pose.shakeX * w * 0.08f
    val shakeY = cos(clock * 157f) * pose.shakeY * h * 0.08f
    val jitterStep = floor(clock * 28f)
    val jitterX = sin(jitterStep * 12.9898f) * pose.jitter * w * 0.09f
    val jitterY = cos(jitterStep * 78.233f) * pose.jitter * h * 0.09f
    val alpha = pose.alpha.coerceIn(0f, 1f)
    val satFilter = if (abs(pose.saturation - 1f) > 0.01f) {
        ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(pose.saturation.coerceIn(0f, 2f)) })
    } else null
    val fallbackColor = if (abs(pose.saturation - 1f) > 0.01f) {
        val lum = 0.299f * color.red + 0.587f * color.green + 0.114f * color.blue
        val s = pose.saturation.coerceIn(0f, 1f)
        Color(lum + (color.red - lum) * s, lum + (color.green - lum) * s, lum + (color.blue - lum) * s, color.alpha)
    } else color

    fun DrawScope.photo(pos: Offset, opacity: Float = alpha, filter: ColorFilter? = satFilter) {
        val a = opacity.coerceIn(0f, 1f)
        if (a <= 0.001f) return
        if (picture == null) {
            drawRoundRect(fallbackColor.copy(alpha = a), pos, box, corner)
        } else {
            val scale = max(box.width / picture.width, box.height / picture.height)
            val source = IntSize(
                (box.width / scale).roundToInt().coerceIn(1, picture.width),
                (box.height / scale).roundToInt().coerceIn(1, picture.height),
            )
            val dstSize = IntSize(box.width.roundToInt().coerceAtLeast(1), box.height.roundToInt().coerceAtLeast(1))
            val drawPic: DrawScope.() -> Unit = {
                drawImage(
                    picture,
                    srcOffset = IntOffset((picture.width - source.width) / 2, (picture.height - source.height) / 2),
                    srcSize = source,
                    dstOffset = IntOffset(pos.x.roundToInt(), pos.y.roundToInt()),
                    dstSize = dstSize,
                    alpha = a,
                    colorFilter = filter,
                    filterQuality = FilterQuality.Low,
                )
            }
            if (clip) drawPic()
            else {
                val frame = Path().apply { addRoundRect(RoundRect(pos.x, pos.y, pos.x + box.width, pos.y + box.height, corner)) }
                clipPath(frame, block = drawPic)
            }
        }
    }

    val overscan = if (clip) 1f + 2f * (0.08f * max(abs(pose.shakeX), abs(pose.shakeY)) + 0.09f * abs(pose.jitter)) else 1f
    val totalScale = (pose.scale * overscan * (1f + 0.14f * pose.bulge)).coerceAtLeast(0.01f)
    fun squash(degrees: Float) = cos(degrees * PI.toFloat() / 180f).let { if (abs(it) < 0.02f) 0.02f else it }
    withTransform({
        translate(pose.dx + shakeX + jitterX, pose.dy + shakeY + jitterY)
        rotate(-pose.turn, center)
        scale(totalScale * squash(pose.rotY), totalScale * squash(pose.rotX), center)
    }) {
        if (pose.mirrored) for (x in -2..2) for (y in -2..2) if (x != 0 || y != 0) withTransform({
            translate(x * box.width, y * box.height)
            scale(if (x % 2 == 0) 1f else -1f, if (y % 2 == 0) 1f else -1f, center)
        }) { photo(at) }
        if (pose.spinSmear > 0.01f) {
            for (i in 1..2) {
                val deg = 11f * i * pose.spinSmear
                val ghost = (0.22f - 0.05f * i) * alpha
                withTransform({ rotate(deg, center) }) { photo(at, ghost) }
                withTransform({ rotate(-deg, center) }) { photo(at, ghost) }
            }
        }
        if (pose.zoomSmear > 0.01f) {
            for (i in 1..3) {
                val grow = 1f + 0.08f * i * pose.zoomSmear
                val ghost = (0.2f - 0.04f * i) * alpha
                withTransform({ scale(grow, grow, center) }) { photo(at, ghost) }
            }
            if (pose.split > 0.01f) {
                val redScale = 1f + 0.18f * pose.split
                val cyanScale = (1f - 0.12f * pose.split).coerceAtLeast(0.5f)
                withTransform({ scale(redScale, redScale, center) }) { photo(at, 0.42f * alpha, RedChannelFilter) }
                withTransform({ scale(cyanScale, cyanScale, center) }) { photo(at, 0.42f * alpha, CyanChannelFilter) }
            }
        }
        val trail = pose.smear * w * 0.07f
        if (trail > 0.2f) {
            for (i in 1..3) {
                val ghost = (0.2f - 0.04f * i) * alpha
                photo(at + Offset(i * trail, 0f), ghost)
                photo(at + Offset(-i * trail, 0f), ghost)
            }
        }
        if (pose.blur > 0.01f) {
            val r1 = pose.blur * w * 0.05f
            val r2 = pose.blur * w * 0.095f
            for (k in 0 until 6) {
                val rad = k * (PI.toFloat() / 3f)
                val cx = cos(rad)
                val sy = sin(rad)
                photo(at + Offset(cx * r2, sy * r2), 0.11f * alpha)
                photo(at + Offset(cx * r1, sy * r1), 0.2f * alpha)
            }
        }
        val side = pose.split * w * 0.08f
        if (side > 0.2f && pose.zoomSmear <= 0.01f && pose.glitch <= 0.01f) {
            photo(at + Offset(-side, 0f), 0.42f * alpha, RedChannelFilter)
            photo(at + Offset(side, 0f), 0.42f * alpha, CyanChannelFilter)
        }
        when {
            pose.wipe > 0f && pose.clock -> {
                val v = 1f - pose.wipe.coerceIn(0f, 1f)
                val start = if (pose.clockFrom > 0f) -90f else -90f + 360f * (1f - v)
                val wedge = Path().apply {
                    val c = Offset(at.x + box.width / 2f, at.y + box.height / 2f)
                    val r = max(box.width, box.height)
                    moveTo(c.x, c.y)
                    arcTo(Rect(c.x - r, c.y - r, c.x + r, c.y + r), start, 360f * v, false)
                    close()
                }
                clipPath(wedge) { photo(at) }
            }
            pose.wipe > 0f -> {
                val v = 1f - pose.wipe.coerceIn(0f, 1f)
                val horizontal = pose.wipeAngle == 0f || pose.wipeAngle == 180f
                val forward = pose.wipeAngle == 0f || pose.wipeAngle == 90f
                val a = if (forward) 1f - v else 0f
                if (horizontal) clipRect(at.x + box.width * a, at.y, at.x + box.width * (a + v), at.y + box.height) { photo(at) }
                else clipRect(at.x, at.y + box.height * a, at.x + box.width, at.y + box.height * (a + v)) { photo(at) }
            }
            pose.wave > 0.01f -> {
                val strips = 10
                val band = box.height / strips
                val amp = pose.wave * w * 0.12f
                for (i in 0 until strips) {
                    val shift = sin(i * 0.85f + clock * 14f) * amp
                    clipRect(at.x - amp, at.y + i * band, at.x + box.width + amp, at.y + (i + 1) * band) {
                        photo(at + Offset(shift, 0f))
                    }
                }
            }
            pose.glitch > 0.01f -> {
                val band = box.height / 4f
                val glitchSide = max(pose.glitch, pose.split) * w * 0.09f
                for (i in 0 until 4) {
                    val shift = (if (i % 2 == 0) 1 else -1) * glitchSide * (0.5f + 0.5f * sin(clock * 97f + i))
                    clipRect(at.x, at.y + i * band, at.x + box.width, at.y + (i + 1) * band) {
                        if (pose.split > 0.01f) {
                            photo(at + Offset(shift - glitchSide * 0.45f, 0f), 0.45f * alpha, RedChannelFilter)
                            photo(at + Offset(shift + glitchSide * 0.45f, 0f), 0.45f * alpha, CyanChannelFilter)
                        }
                        photo(at + Offset(shift, 0f))
                    }
                }
            }
            else -> photo(at, alpha * (1f - 0.52f * pose.blur))
        }
        if (pose.bulge > 0.02f) {
            val rx = box.width * 0.38f
            val ry = box.height * 0.38f
            val cx = at.x + box.width * 0.5f
            val cy = at.y + box.height * 0.5f
            val lens = Path().apply { addOval(Rect(cx - rx, cy - ry, cx + rx, cy + ry)) }
            val swell = 1f + 0.32f * pose.bulge
            clipPath(lens) {
                withTransform({ scale(swell, swell, Offset(cx, cy)) }) { photo(at, 0.88f * alpha) }
                drawOval(
                    Brush.radialGradient(
                        listOf(Color.White.copy(alpha = 0.24f * pose.bulge * alpha), Color.Transparent),
                        Offset(cx, cy),
                        max(rx, ry),
                    ),
                    Offset(cx - rx, cy - ry),
                    Size(rx * 2f, ry * 2f),
                )
            }
        }
        if (pose.glow > 0.01f) {
            val radius = max(box.width, box.height) * 0.85f
            val c = Offset(at.x + box.width * 0.5f, at.y + box.height * 0.5f)
            drawCircle(
                Brush.radialGradient(
                    listOf(
                        Color.White.copy(alpha = 0.88f * pose.glow * alpha),
                        Color.White.copy(alpha = 0.36f * pose.glow * alpha),
                        Color.Transparent,
                    ),
                    c,
                    radius,
                ),
                radius,
                c,
            )
        }
        if (pose.tint.alpha > 0f && !clip) drawRoundRect(pose.tint.copy(alpha = pose.tint.alpha * alpha), at, box, corner)
    }
    if (clip && pose.tint.alpha > 0f) drawRect(pose.tint)
}

internal fun DrawScope.drawTransition(kind: TransitionKind, clock: Float, pictures: List<ImageBitmap>) {
    val (outSide, inSide) = kind.sides(bOnTop = true, bothFade = false)
    val u = ((clock - 0.15f) / 0.7f).coerceIn(0f, 1f)
    val w = size.width
    val h = size.height
    if (kind.overlap) {
        if (u < 1f) drawPose(outSide.pose(u, false, w, h), Am.Accent, true, clock, pictures.firstOrNull())
        if (u > 0f) drawPose(inSide.pose(u, true, w, h), Am.Cool, true, clock, pictures.getOrNull(1))
    } else if (u < 0.5f) drawPose(outSide.pose(2 * u, false, w, h), Am.Accent, true, clock, pictures.firstOrNull())
    else drawPose(inSide.pose(2 * u - 1, true, w, h), Am.Cool, true, clock, pictures.getOrNull(1))
}

internal fun DrawScope.drawAnimation(motion: Motion, inSide: Boolean, clock: Float, picture: ImageBitmap?) {
    val u = if (inSide) clock / 0.6f else (clock - 0.25f) / 0.6f
    drawPose(motion.pose(u, inSide, size.width, size.height), Am.Accent, true, clock, picture)
}

internal fun DrawScope.drawLoop(id: String, clock: Float, picture: ImageBitmap?) {
    val wave = sin(2f * PI.toFloat() * clock)
    val pose = when (id) {
        "pulse" -> Pose(scale = 1f + 0.08f * wave)
        "wobble" -> Pose(turn = 7f * wave)
        "float" -> Pose(dy = 0.06f * size.height * wave)
        "camera-shake" -> Pose(shakeX = 0.65f, shakeY = 0.65f)
        "heartbeat" -> Pose(scale = 1f + 0.16f * abs(sin(2f * PI.toFloat() * clock)).let { it * it })
        "flicker" -> {
            val step = floor(clock * 16f)
            val n = abs(sin(step * 12.9898f + 1.7f) * 43758.5453f).let { it - floor(it) }
            Pose(alpha = 1f - 0.55f * n, tint = Color.Black.copy(alpha = 0.25f * n))
        }
        "jitter" -> Pose(jitter = 0.75f)
        "handheld" -> Pose(dx = 0.03f * size.width * wave, dy = 0.03f * size.height * cos(4f * PI.toFloat() * clock), scale = 1.06f + 0.02f * wave)
        "sway" -> Pose(dx = 0.08f * size.width * wave)
        else -> Pose(turn = -360f * clock)
    }
    drawPose(pose, Am.Accent, true, clock, picture)
}
