package app.absentmotion.model

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

const val BONES_ID = "absent.bones"
const val MAX_JOINTS = 32
private const val DEGREES = (180 / PI).toFloat()
private const val MIN_STRETCH = 0.01f
private const val MAX_STRETCH = 20f

data class BoneJoint(val number: Int, val rest: Pt, val parent: Int?, val turn: Float = 0f, val stretch: Float = 1f, val move: Pt = Pt(0f, 0f), val loose: Boolean = false, val order: Int = 0)

data class PosedJoint(val at: Pt, val angle: Float)

private val JOINT_FIELDS = listOf("joint", "parent", "turn", "stretch", "move", "loose", "order")

private fun jointNumber(name: String?): Int? =
    name?.takeIf { it.startsWith("joint") }?.drop(5)?.takeIf { d -> d.length in 1..6 && d[0] != '0' && d.all { it in '0'..'9' } }?.toInt()

private fun pair(text: String?): Pt? = text?.split(',')?.map { it.trim().finiteFloat() }?.let { v -> Pt(v.getOrNull(0) ?: return null, v.getOrNull(1) ?: return null) }

fun XmlNode.boneJoints(t: Float): List<BoneJoint> {
    val read = children.mapNotNull { p ->
        val number = jointNumber(p["name"].takeIf { p.name == "property" }) ?: return@mapNotNull null
        fun number(name: String, fallback: Float) = effectProperty("$name$number")?.valueAt(t)?.finiteFloat() ?: fallback
        BoneJoint(number, pair(p.valueAt(0f)) ?: return@mapNotNull null, number("parent", 0f).roundToInt().takeIf { it > 0 && it != number },
            number("turn", 0f), number("stretch", 1f).coerceIn(MIN_STRETCH, MAX_STRETCH), pair(effectProperty("move$number")?.valueAt(t)) ?: Pt(0f, 0f),
            number("loose", 0f) >= 0.5f, number("order", 0f).roundToInt().coerceIn(-1, 1))
    }.distinctBy { it.number }.take(MAX_JOINTS)
    val numbers = read.map { it.number }.toSet()
    val sorted = LinkedHashMap<Int, BoneJoint>()
    val waiting = read.map { if (it.parent in numbers) it else it.copy(parent = null) }.toMutableList()
    while (waiting.isNotEmpty()) {
        val ready = waiting.filter { it.parent == null || it.parent in sorted }.ifEmpty { break }
        ready.forEach { sorted[it.number] = it }
        waiting -= ready.toSet()
    }
    return sorted.values.toList()
}

private fun Pt.turned(degrees: Float): Pt {
    val c = cos(degrees / DEGREES); val s = sin(degrees / DEGREES)
    return Pt(x * c - y * s, x * s + y * c)
}

private val Pt.heading: Float get() = atan2(y, x) * DEGREES

private fun shortest(degrees: Float): Float = degrees - (degrees / 360f).roundToInt() * 360f

fun List<BoneJoint>.posed(): Map<Int, PosedJoint> {
    val rests = associate { it.number to it.rest }
    val out = LinkedHashMap<Int, PosedJoint>()
    for (j in this) {
        val up = j.parent?.let { out[it] }
        out[j.number] = if (up == null) PosedJoint(j.rest + j.move, j.turn)
            else (up.angle + j.turn).let { angle -> PosedJoint(up.at + ((j.rest - rests.getValue(j.parent)) * j.stretch).turned(angle), angle) }
    }
    return out
}

fun List<BoneJoint>.restFor(parent: Int?, at: Pt): Pt {
    val up = parent?.let { posed()[it] } ?: return at
    return first { it.number == parent }.rest + (at - up.at).turned(-up.angle)
}

fun List<BoneJoint>.restMoved(number: Int, to: Pt): Pt {
    val joint = first { it.number == number }
    val posed = posed()
    val up = joint.parent?.let { posed[it] } ?: return to - joint.move
    return first { it.number == joint.parent }.rest + ((to - up.at) * (1 / joint.stretch)).turned(-posed.getValue(number).angle)
}

fun List<BoneJoint>.pulled(number: Int, to: Pt, bones: Int): Map<Int, Float> {
    val byNumber = associateBy { it.number }
    val chain = generateSequence(byNumber[number]) { byNumber[it.parent] }.take(max(1, bones).coerceAtMost(MAX_JOINTS) + 1).toList().reversed()
    if (chain.size < 2) return emptyMap()
    val posed = posed()
    val before = chain.map { posed.getValue(it.number).at }
    val lengths = before.zipWithNext { a, b -> a.distanceTo(b) }
    if (lengths.any { it < 1e-3f }) return emptyMap()
    val points = before.toMutableList()
    fun toward(from: Pt, target: Pt, length: Float): Pt? = from.distanceTo(target).takeIf { it > 1e-4f }?.let { from + (target - from) * (length / it) }
    repeat(if (chain.size == 2) 1 else 24) {
        if (chain.size > 2) {
            points[points.lastIndex] = to
            for (i in points.lastIndex - 1 downTo 1) points[i] = toward(points[i + 1], points[i], lengths[i]) ?: points[i]
        } else points[1] = to
        points[0] = before[0]
        for (i in 1..points.lastIndex) points[i] = toward(points[i - 1], points[i], lengths[i - 1]) ?: points[i]
    }
    var turned = 0f
    return buildMap {
        for (i in 1..chain.lastIndex) {
            val change = shortest((points[i] - points[i - 1]).heading - (before[i] - before[i - 1]).heading - turned)
            put(chain[i].number, chain[i].turn + change)
            turned += change
        }
    }
}

fun XmlNode.withJoint(rest: Pt, parent: Int?): Pair<XmlNode, Int> {
    val number = (children.mapNotNull { jointNumber(it["name"]) }.maxOrNull() ?: 0) + 1
    val made = listOfNotNull(
        XmlNode("property", linkedMapOf("name" to "joint$number", "type" to "vec2", "value" to formatFloats(floatArrayOf(rest.x, rest.y)))),
        parent?.let { XmlNode("property", linkedMapOf("name" to "parent$number", "type" to "float", "value" to "$it")) },
    )
    return copy(children = children + made) to number
}

fun XmlNode.withoutJoint(number: Int): XmlNode {
    val up = effectProperty("parent$number")?.get("value")
    val gone = JOINT_FIELDS.map { "$it$number" }.toSet()
    return copy(children = children.mapNotNull { p ->
        when {
            p.name != "property" || p["name"] == null -> p
            p["name"] in gone -> null
            p["name"]!!.startsWith("parent") && p["value"]?.finiteFloat()?.roundToInt() == number -> up?.let { p.with("value", it) }
            else -> p
        }
    })
}

fun XmlNode.withFirstBones(left: Float, top: Float, right: Float, bottom: Float): XmlNode {
    val x = (left + right) / 2; val y = (top + bottom) / 2
    val along = if (bottom - top >= right - left) Pt(0f, (top - bottom) * 0.3f) else Pt((right - left) * 0.3f, 0f)
    val (one, first) = withJoint(Pt(x, y) - along, null)
    val (two, second) = one.withJoint(Pt(x, y), first)
    return two.withJoint(Pt(x, y) + along, second).first
}

fun XmlNode.withoutPose(t: Float, snap: ClosedFloatingPointRange<Float>): XmlNode = boneJoints(t).fold(this) { effect, j ->
    listOf(Triple("turn${j.number}", "float", "0"), Triple("stretch${j.number}", "float", "1"), Triple("move${j.number}", "vec2", "0,0"))
        .filter { effect.effectProperty(it.first) != null }.fold(effect) { e, (name, type, value) -> e.withEffectProperty(name, type, value, t, snap) }
}
