package app.absentmotion.editor

import app.absentmotion.model.Contour
import app.absentmotion.model.Layer
import app.absentmotion.model.Scene
import app.absentmotion.model.XmlNode
import app.absentmotion.model.effectProperty
import app.absentmotion.model.effects
import app.absentmotion.model.finiteFloat
import app.absentmotion.model.keyframes
import app.absentmotion.model.nestedTime
import app.absentmotion.model.parseSvgPath
import app.absentmotion.model.valueAt
import app.absentmotion.model.withHoles
import app.absentmotion.physics.Affine2D
import app.absentmotion.physics.PVertex
import app.absentmotion.physics.PhysicsBody
import app.absentmotion.physics.PhysicsMesh
import app.absentmotion.physics.PhysicsPose
import app.absentmotion.physics.PhysicsShape
import app.absentmotion.physics.TextGlyphBox
import app.absentmotion.physics.TextPhysicsCollider
import app.absentmotion.physics.TextPhysicsExtraCollider
import app.absentmotion.physics.TextPhysicsParams
import app.absentmotion.physics.TextPhysicsSimulation
import app.absentmotion.physics.physicsMesh
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.round
import kotlin.math.roundToInt
import kotlin.math.sin


internal fun hasTextPhysics(node: XmlNode): Boolean {
    if (node.name == "effect" && node["id"] == TEXT_PHYSICS_EFFECT && node["hidden"] != "true") return true
    return node.children.any(::hasTextPhysics)
}

internal class PhysicsTextCache(private val maxEntries: Int = 8) {
    private data class CacheKey(
        val width: Int,
        val height: Int,
        val fps: Int,
        val layerId: Long,
        val layerNode: XmlNode,
        val parentNodes: List<XmlNode>,
        val colliderNodes: List<XmlNode>,
        val extraColliderNodes: List<List<XmlNode>>,
        val startTransform: Affine2D,
        val params: TextPhysicsParams,
    )

    private val touched = HashSet<CacheKey>()
    private val cache = object : LinkedHashMap<CacheKey, TextPhysicsSimulation>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<CacheKey, TextPhysicsSimulation>): Boolean = size > maxEntries && eldest.key !in touched
    }

    @Synchronized
    fun reset() {
        cache.clear()
        touched.clear()
    }

    fun apply(
        scene: Scene,
        timeMs: Int,
        layerMatrix: (Long, Double) -> FloatArray?,
        textGlyphs: (Long, Double) -> FloatArray?,
        setTextGlyphs: (Long, FloatArray?) -> Boolean,
        layerOutline: (Long, Double) -> String? = { _, _ -> null },
    ) {
        synchronized(this) { touched.clear() }
        walk(scene, timeMs.toDouble(), depth = 0, layerMatrix, textGlyphs, setTextGlyphs, layerOutline)
    }

    private fun walk(
        scene: Scene,
        timeMs: Double,
        depth: Int,
        layerMatrix: (Long, Double) -> FloatArray?,
        textGlyphs: (Long, Double) -> FloatArray?,
        setTextGlyphs: (Long, FloatArray?) -> Boolean,
        layerOutline: (Long, Double) -> String?,
    ) {
        for (layer in scene.layers) {
            if (layer.hidden) continue
            if (layer.kind == "embedScene" && depth < 4 && layer.activeAt(timeMs.toInt())) {
                val inner = layer.nested ?: continue
                walk(inner, layer.nestedTime(timeMs, scene.fps).ms, depth + 1, layerMatrix, textGlyphs, setTextGlyphs, layerOutline)
                continue
            }
            if (layer.kind != "text") continue
            val effect = layer.effects.lastOrNull { it["id"] == TEXT_PHYSICS_EFFECT && it["hidden"] != "true" } ?: continue
            val params = parseParams(scene, layer, effect)
            if (!layer.activeAt(timeMs.toInt()) || timeMs <= params.startMs) {
                setTextGlyphs(layer.id, null)
                continue
            }
            val startTransform = layerAffine(scene, layer, params.startMs, depth == 0, layerMatrix)
            val nowTransform = layerAffine(scene, layer, timeMs, depth == 0, layerMatrix)
            val colliderMode = effectFloat(effect, "colliderMode", 2f).roundToInt()
            val colliderId = if (colliderMode == 1) effectString(effect, "colliderLayer").toLongOrNull()?.takeIf { it != layer.id } else null
            val colliderLayer = colliderId?.let(scene::layer)?.takeUnless { it.hidden }
            val colliderChain = if (colliderLayer != null) scene.chain(colliderLayer).map { it.node } else emptyList()
            val extraColliderLayers = scene.layers.filter {
                it.id != layer.id && !it.hidden && it.enabledColliders().isNotEmpty()
            }
            val extraColliderNodes = extraColliderLayers.map { target -> scene.chain(target).map { it.node } }
            val parentChain = scene.chain(layer).drop(1).map { it.node }
            val key = CacheKey(
                scene.width,
                scene.height,
                scene.fps,
                layer.id,
                layer.node,
                parentChain,
                colliderChain,
                extraColliderNodes,
                startTransform,
                params,
            )
            var sim = synchronized(this) { touched += key; cache[key] }
            if (sim == null) {
                val rawGlyphs = textGlyphs(layer.id, params.startMs)
                val boxes = parseGlyphBoxes(rawGlyphs)
                if (boxes.isEmpty()) {
                    setTextGlyphs(layer.id, null)
                    continue
                }
                val collider = buildCollider(scene, colliderMode, colliderLayer, params, layerOutline)
                val primaryBodyId = (collider as? TextPhysicsCollider.BodyShape)?.body?.id
                val extras = buildExtraColliders(scene, layer, extraColliderLayers, primaryBodyId, params)
                val built = TextPhysicsSimulation(boxes, startTransform, params, collider, extras)
                synchronized(this) {
                    sim = cache[key] ?: built.also { cache[key] = it }
                }
            }
            setTextGlyphs(layer.id, sim!!.sample(timeMs, nowTransform))
        }
    }

    private fun buildCollider(
        scene: Scene,
        colliderMode: Int,
        colliderLayer: Layer?,
        params: TextPhysicsParams,
        layerOutline: (Long, Double) -> String?,
    ): TextPhysicsCollider {
        when (colliderMode) {
            0 -> return TextPhysicsCollider.Floor(params.floorY)
            1 -> Unit
            else -> return TextPhysicsCollider.ScreenEdges(scene.width.toDouble(), scene.height.toDouble())
        }
        if (colliderLayer == null) return TextPhysicsCollider.Floor(params.floorY)
        val unlocked = if (colliderLayer.locked) colliderLayer.copy(node = colliderLayer.node.with("lock", null)) else colliderLayer
        val first = scene.frameAt(params.startMs.toInt()).coerceIn(0, scene.lastFrame.coerceAtLeast(0))
        val last = maxOf(first, scene.lastFrame, scene.lastShownFrame(unlocked.endTime)).coerceAtLeast(first)
        val outline = if (unlocked.kind == "text") {
            runCatching {
                layerOutline(unlocked.id, params.startMs)?.takeIf { it.length <= 200_000 }?.let { parseSvgPath(it).withHoles() }
            }.getOrNull()
        } else null
        val body = physicsBody(scene, unlocked, first, last, outline = outline)
            ?: return TextPhysicsCollider.Floor(params.floorY)
        val animated = isTransformAnimated(scene, unlocked)
        return TextPhysicsCollider.BodyShape(body, poseAt = if (animated) { ms ->
            val frame = ((ms - scene.frameStart(0)) * scene.fps / 1000.0).coerceIn(0.0, scene.lastFrame.toDouble())
            body.source?.invoke(frame) ?: PhysicsPose(body.x, body.y, body.angle)
        } else null)
    }

    private fun buildExtraColliders(
        scene: Scene,
        textLayer: Layer,
        colliderLayers: List<Layer>,
        skipId: Long?,
        params: TextPhysicsParams,
    ): List<TextPhysicsExtraCollider> {
        if (colliderLayers.isEmpty()) return emptyList()
        val out = ArrayList<TextPhysicsExtraCollider>(colliderLayers.size)
        for (colLayer in colliderLayers) {
            if (colLayer.id == skipId) continue
            if (colLayer.endTime.toDouble() < params.startMs || colLayer.startTime > textLayer.endTime) continue
            val sampleMs = params.startMs.toInt().coerceIn(colLayer.startTime, maxOf(colLayer.startTime, colLayer.endTime))
            val p0 = scene.place(colLayer, sampleMs)
            if (!p0.x.isFinite() || !p0.y.isFinite() || !p0.rot.isFinite() || !p0.sx.isFinite() || !p0.sy.isFinite()) continue
            if (abs(p0.sx) < 1e-4f || abs(p0.sy) < 1e-4f) continue
            val origin0 = colliderOrigin(p0)
            val r0 = Math.toRadians(origin0.angle)
            val cs0 = cos(r0)
            val sn0 = sin(r0)
            val parts = ArrayList<List<PVertex>>()
            for (colEffect in colLayer.enabledColliders()) {
                val outline = scene.colliderOutline(colLayer, colEffect, sampleMs)
                val count = outline.size / 2
                if (count < 3) continue
                val local = ArrayList<PVertex>(count)
                var valid = true
                for (i in 0 until count) {
                    val dx = outline[i * 2].toDouble() - origin0.x
                    val dy = outline[i * 2 + 1].toDouble() - origin0.y
                    val lx = dx * cs0 + dy * sn0
                    val ly = -dx * sn0 + dy * cs0
                    if (!lx.isFinite() || !ly.isFinite()) {
                        valid = false
                        break
                    }
                    local.add(PVertex(lx, ly))
                }
                if (!valid) continue
                var area = 0.0
                for (i in local.indices) {
                    val a = local[i]
                    val b = local[(i + 1) % local.size]
                    area += a.x * b.y - b.x * a.y
                }
                if (!area.isFinite() || abs(area) < 1e-3) continue
                parts.add(if (area < 0.0) local.asReversed() else local)
            }
            if (parts.isEmpty()) continue
            val vertices = parts.flatten()
            val width = vertices.maxOf { it.x } - vertices.minOf { it.x }
            val height = vertices.maxOf { it.y } - vertices.minOf { it.y }
            if (!width.isFinite() || !height.isFinite() || width <= 0.0 || height <= 0.0) continue
            val body = PhysicsBody(
                colLayer.id,
                PhysicsShape.Mesh,
                width,
                height,
                origin0.x,
                origin0.y,
                origin0.angle,
                0,
                0,
                fixed = true,
                mesh = PhysicsMesh(parts),
            )
            val animated = isTransformAnimated(scene, colLayer)
            out.add(
                TextPhysicsExtraCollider(
                    body = body,
                    poseAt = if (animated) { ms -> colliderOrigin(scene.place(colLayer, ms.toInt())) } else null,
                    startMs = colLayer.startTime.toDouble(),
                    endMs = colLayer.endTime.toDouble(),
                ),
            )
        }
        return out
    }

    private fun isTransformAnimated(scene: Scene, target: Layer): Boolean =
        scene.chain(target).any { node ->
            node.node.child("transform")?.children.orEmpty().any { it.name in AnimatedTransformNames && it.keyframes.isNotEmpty() }
        }

    private fun colliderOrigin(p: Place): PhysicsPose {
        val r = Math.toRadians(p.rot.toDouble())
        val cs = cos(r)
        val sn = sin(r)
        return PhysicsPose(
            p.x - (p.px * p.sx * cs - p.py * p.sy * sn),
            p.y - (p.px * p.sx * sn + p.py * p.sy * cs),
            p.rot.toDouble(),
        )
    }

    private fun layerAffine(
        scene: Scene,
        layer: Layer,
        timeMs: Double,
        topLevel: Boolean,
        layerMatrix: (Long, Double) -> FloatArray?,
    ): Affine2D {
        if (topLevel) {
            val m = layerMatrix(layer.id, timeMs)
            if (m != null && m.size >= 9) return Affine2D.fromSkMatrix(m)
        }
        val p = scene.place(layer, timeMs.toInt())
        return Affine2D.fromPlace(p.x.toDouble(), p.y.toDouble(), p.px.toDouble(), p.py.toDouble(), p.sx.toDouble(), p.sy.toDouble(), p.rot.toDouble())
    }

    private fun parseParams(scene: Scene, layer: Layer, effect: XmlNode): TextPhysicsParams {
        val startOffsetSec = effectFloat(effect, "startTime", 0.3f).toDouble().coerceAtLeast(0.0)
        val floorNorm = effectFloat(effect, "floorY", 0.85f).toDouble()
        return TextPhysicsParams(
            startMs = layer.startTime + startOffsetSec * 1000.0,
            gravity = effectFloat(effect, "gravity", 9.8f).toDouble().coerceIn(0.0, 50.0),
            gravityAngleDeg = effectFloat(effect, "gravityAngle", 90f).toDouble(),
            floorY = floorNorm * scene.height.coerceAtLeast(1),
            solidUntilImpact = effectBool(effect, "solidUntilImpact", true),
            shatterForce = effectFloat(effect, "shatterForce", 2.5f).toDouble().coerceIn(0.0, 30.0),
            bounce = effectFloat(effect, "bounce", 0.45f).toDouble().coerceIn(0.0, 1.0),
            spin = effectFloat(effect, "spin", 1f).toDouble().coerceIn(0.0, 5.0),
            friction = effectFloat(effect, "friction", 0.5f).toDouble().coerceIn(0.0, 4.0),
            fadeAfterImpact = effectBool(effect, "fadeAfterImpact", false),
            fadeDelaySec = effectFloat(effect, "fadeDelay", 0.3f).toDouble().coerceAtLeast(0.0),
            fadeDurationSec = effectFloat(effect, "fadeDuration", 0.6f).toDouble().coerceAtLeast(0.05),
            seed = effectFloat(effect, "seed", 1f).roundToInt(),
        )
    }

    private fun parseGlyphBoxes(raw: FloatArray?): List<TextGlyphBox> {
        if (raw == null || raw.size < 5) return emptyList()
        val count = raw.size / 5
        val out = ArrayList<TextGlyphBox>(count)
        for (i in 0 until count) {
            val base = i * 5
            val index = raw[base].roundToInt()
            val l = raw[base + 1].toDouble()
            val t = raw[base + 2].toDouble()
            val r = raw[base + 3].toDouble()
            val b = raw[base + 4].toDouble()
            if (index >= 0 && l.isFinite() && t.isFinite() && r.isFinite() && b.isFinite() && r > l && b > t) {
                out.add(TextGlyphBox(index, l, t, r, b))
            }
        }
        return out
    }

    private fun effectFloat(effect: XmlNode, name: String, fallback: Float): Float {
        val raw = effect.effectProperty(name)?.valueAt(0f) ?: return fallback
        return when (raw) {
            "true" -> 1f
            "false" -> 0f
            else -> raw.toFloatOrNull()?.takeIf { it.isFinite() } ?: fallback
        }
    }

    private fun effectBool(effect: XmlNode, name: String, fallback: Boolean): Boolean {
        val raw = effect.effectProperty(name)?.valueAt(0f) ?: return fallback
        return raw == "true" || raw.toFloatOrNull()?.let { it >= 0.5f } == true
    }

    private fun effectString(effect: XmlNode, name: String): String =
        effect.effectProperty(name)?.valueAt(0f).orEmpty()

    companion object {
        private val AnimatedTransformNames = setOf("location", "rotation", "scale", "pivot")
    }
}

private val NonPhysicsLayerKinds = setOf("audio", "camera", "light")
private val BodyTransformNames = setOf("location", "rotation", "scale", "pivot", "tilt", "skew")
private val BodyShapeKinds = setOf("shape", "drawing", "text", "embedScene")

private fun colliderLocalPart(layer: Layer, effect: XmlNode, t: Float, sx: Double, sy: Double): List<PVertex>? {
    fun number(name: String, fallback: Float) = effect.effectProperty(name)?.valueAt(t)?.finiteFloat() ?: fallback
    val w = number("width", 200f).coerceAtLeast(1f) / 2.0
    val h = number("height", 200f).coerceAtLeast(1f) / 2.0
    val raw = effect.fittedOutline(layer, t)?.let { p -> List(p.size / 2) { PVertex(p[2 * it] * sx, p[2 * it + 1] * sy) } } ?: when (number("shape", 0f).roundToInt()) {
        1 -> listOf(
            PVertex(0.0, -h * sy),
            PVertex(w * sx, h * sy),
            PVertex(-w * sx, h * sy),
        )
        2 -> List(32) { i ->
            val a = i * 2.0 * PI / 32.0
            PVertex(cos(a) * w * sx, sin(a) * h * sy)
        }
        else -> listOf(
            PVertex(-w * sx, -h * sy),
            PVertex(w * sx, -h * sy),
            PVertex(w * sx, h * sy),
            PVertex(-w * sx, h * sy),
        )
    }
    if (raw.any { !it.x.isFinite() || !it.y.isFinite() }) return null
    var area = 0.0
    for (i in raw.indices) {
        val a = raw[i]
        val b = raw[(i + 1) % raw.size]
        area += a.x * b.y - b.x * a.y
    }
    if (!area.isFinite() || abs(area) < 1e-6) return null
    return if (area < 0.0) raw.asReversed() else raw
}

internal fun physicsBody(scene: Scene, layer: Layer, first: Int, last: Int, outline: List<Contour>? = null): PhysicsBody? {
    val colliderEffects = layer.enabledColliders()
    if (layer.hidden || layer.locked || layer.kind in NonPhysicsLayerKinds || (colliderEffects.isEmpty() && layer.kind !in BodyShapeKinds)) return null
    val start = maxOf(first, scene.firstShownFrame(layer.startTime))
    val end = minOf(last, scene.lastShownFrame(layer.endTime))
    if (end < start) return null
    val ms = scene.frameTime(start)
    val at = layer.at(ms, scene.fps)
    val chain = scene.chain(layer)
    if (chain.size > 16 || chain.map { it.id }.distinct().size != chain.size || chain.last().node["parent"] != null) return null
    if (chain.any { ancestor ->
        val evaluated = ancestor.at(ms, scene.fps)
        evaluated.tilt.any { it != 0f } || evaluated.skew.any { it != 0f } || evaluated.scale.any { !it.isFinite() || it == 0f } ||
            ancestor.node.child("transform")?.children.orEmpty().any { it.name in BodyTransformNames && it.child("valueLink") != null }
    }) return null
    if (chain.drop(1).any { ancestor ->
        val scale = ancestor.at(ms, scene.fps).scale
        scale[0] * scale[1] <= 0f || abs(abs(scale[0]) - abs(scale[1])) > 0.0001f
    }) return null
    val place = scene.place(layer, ms)
    val dx = place.sx * place.px
    val dy = place.sy * place.py
    val angle = place.rot.toDouble()
    val r = Math.toRadians(angle)
    val x = place.x - dx * cos(r) + dy * sin(r)
    val y = place.y - dx * sin(r) - dy * cos(r)
    if (!x.isFinite() || !y.isFinite() || !angle.isFinite()) return null
    val size = at.prop("size") ?: floatArrayOf(100f, 100f)
    val width = abs(2.0 * size.getOrElse(0) { 0f } * place.sx)
    val height = abs(2.0 * size.getOrElse(1) { 0f } * place.sy)
    val source: (Double) -> PhysicsPose = { f ->
        val base = floor(f).toInt().coerceIn(0, scene.lastFrame)
        val t = if (base >= scene.lastFrame) scene.frameTime(base) else scene.frameTime(base) +
            round((scene.frameTime(base + 1) - scene.frameTime(base)) * (f - base).coerceIn(0.0, 1.0)).toInt()
        val q = scene.place(layer, t)
        val a = Math.toRadians(q.rot.toDouble())
        val ux = q.sx * q.px
        val uy = q.sy * q.py
        PhysicsPose(q.x - ux * cos(a) + uy * sin(a), q.y - ux * sin(a) - uy * cos(a), q.rot.toDouble())
    }
    if (colliderEffects.isNotEmpty()) {
        if (colliderEffects.size == 1 && colliderEffects[0].fittedOutline(at, at.t) == null) {
            val effect = colliderEffects[0]
            val shapeKind = (effect.effectProperty("shape")?.valueAt(at.t)?.finiteFloat() ?: 0f).roundToInt()
            val cw = abs((effect.effectProperty("width")?.valueAt(at.t)?.finiteFloat() ?: 200f).coerceAtLeast(1f).toDouble() * place.sx)
            val ch = abs((effect.effectProperty("height")?.valueAt(at.t)?.finiteFloat() ?: 200f).coerceAtLeast(1f).toDouble() * place.sy)
            if (cw <= 0.0 || ch <= 0.0 || !cw.isFinite() || !ch.isFinite()) return null
            if (shapeKind != 1 && shapeKind != 2) {
                return PhysicsBody(layer.id, PhysicsShape.Box, cw, ch, x, y, angle, start, end, fixed = true, source = source)
            }
            if (shapeKind == 2 && abs(cw - ch) < 1e-8) {
                return PhysicsBody(layer.id, PhysicsShape.Circle, cw, cw, x, y, angle, start, end, fixed = true, source = source)
            }
        }
        val parts = colliderEffects.mapNotNull { colliderLocalPart(at, it, at.t, place.sx.toDouble(), place.sy.toDouble()) }
        if (parts.isEmpty()) return null
        val vertices = parts.flatten()
        val mw = vertices.maxOf { it.x } - vertices.minOf { it.x }
        val mh = vertices.maxOf { it.y } - vertices.minOf { it.y }
        if (mw <= 0.0 || mh <= 0.0 || !mw.isFinite() || !mh.isFinite()) return null
        return PhysicsBody(layer.id, PhysicsShape.Mesh, mw, mh, x, y, angle, start, end, fixed = true, mesh = PhysicsMesh(parts), source = source)
    }
    val primitive = if (layer.kind != "shape" || layer.node.child("path") != null) null else when {
        layer.shape == ".rect" -> PhysicsShape.Box
        layer.shape == ".circle" && abs(width - height) < 1e-8 -> PhysicsShape.Circle
        else -> null
    }
    if (primitive != null) {
        if (width <= 0 || height <= 0 || !width.isFinite() || !height.isFinite()) return null
        return PhysicsBody(layer.id, primitive, width, height, x, y, angle, start, end, fixed = true, source = source)
    }
    val (contours, approx) = collisionContours(at, place.sx.toDouble(), place.sy.toDouble(), 2, ms, scene.fps, outline) ?: return null
    val built = physicsMesh(contours, 2) ?: return null
    val mesh = if (approx) built.copy(fallback = true) else built
    val vertices = mesh.parts.flatten()
    return PhysicsBody(
        layer.id,
        PhysicsShape.Mesh,
        vertices.maxOf { it.x } - vertices.minOf { it.x },
        vertices.maxOf { it.y } - vertices.minOf { it.y },
        x,
        y,
        angle,
        start,
        end,
        fixed = true,
        mesh = mesh,
        source = source,
    )
}
