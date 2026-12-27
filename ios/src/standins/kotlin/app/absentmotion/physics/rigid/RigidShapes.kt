package app.absentmotion.physics.rigid

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt

internal const val Tiny = 1.1102230246251565E-16
private const val FullTurn = 2.0 * PI
private const val Third = 1.0 / 3.0

internal fun clamp(value: Double, low: Double, high: Double): Double = if (value <= high && value >= low) value else if (high < value) high else low

class Vector2(var x: Double = 0.0, var y: Double = 0.0) {
    fun copy() = Vector2(x, y)
    fun set(v: Vector2) { x = v.x; y = v.y }
    fun set(px: Double, py: Double) { x = px; y = py }
    fun sameAs(v: Vector2) = this === v || (x == v.x && y == v.y)
    fun distanceSquared(v: Vector2): Double { val dx = x - v.x; val dy = y - v.y; return dx * dx + dy * dy }
    fun distance(v: Vector2): Double = sqrt(distanceSquared(v))
    fun lengthSquared() = x * x + y * y
    fun length() = sqrt(x * x + y * y)
    fun add(v: Vector2): Vector2 { x += v.x; y += v.y; return this }
    fun add(px: Double, py: Double): Vector2 { x += px; y += py; return this }
    fun subtract(v: Vector2): Vector2 { x -= v.x; y -= v.y; return this }
    fun subtract(px: Double, py: Double): Vector2 { x -= px; y -= py; return this }
    fun multiply(s: Double): Vector2 { x *= s; y *= s; return this }
    fun divide(s: Double): Vector2 { x /= s; y /= s; return this }
    fun sum(v: Vector2) = Vector2(x + v.x, y + v.y)
    fun difference(v: Vector2) = Vector2(x - v.x, y - v.y)
    fun to(v: Vector2) = Vector2(v.x - x, v.y - y)
    fun product(s: Double) = Vector2(x * s, y * s)
    fun dot(v: Vector2) = x * v.x + y * v.y
    fun cross(v: Vector2) = x * v.y - y * v.x
    fun cross(z: Double) = Vector2(-y * z, x * z)
    fun isZero() = abs(x) <= Tiny && abs(y) <= Tiny
    fun negate(): Vector2 { x = -x; y = -y; return this }
    fun negative() = Vector2(-x, -y)
    fun zero() { x = 0.0; y = 0.0 }
    fun right(): Vector2 { val t = x; x = -y; y = t; return this }
    fun left(): Vector2 { val t = x; x = y; y = -t; return this }

    fun rotate(c: Double, s: Double): Vector2 {
        val px = x
        val py = y
        x = px * c - py * s
        y = px * s + py * c
        return this
    }

    fun rotate(c: Double, s: Double, aroundX: Double, aroundY: Double): Vector2 {
        val tx = x - aroundX
        val ty = y - aroundY
        x = tx * c - ty * s + aroundX
        y = tx * s + ty * c + aroundY
        return this
    }

    fun normalized(): Vector2 {
        val size = length()
        if (size <= Tiny) return Vector2()
        val m = 1.0 / size
        return Vector2(x * m, y * m)
    }

    fun normalize(): Double {
        val size = sqrt(x * x + y * y)
        if (size <= Tiny) return 0.0
        val m = 1.0 / size
        x *= m
        y *= m
        return size
    }
}

internal fun tripleProduct(a: Vector2, b: Vector2, c: Vector2): Vector2 {
    val dot = a.x * b.y - b.x * a.y
    return Vector2(-c.y * dot, c.x * dot)
}

internal fun closestOnSegment(point: Vector2, from: Vector2, to: Vector2): Vector2 {
    val fromPoint = point.difference(from)
    val line = to.difference(from)
    val squared = line.dot(line)
    val along = fromPoint.dot(line)
    if (squared <= Tiny) return from.copy()
    return line.multiply(clamp(along / squared, 0.0, 1.0)).add(from)
}

class Transform {
    internal var c = 1.0
    internal var s = 0.0
    internal var x = 0.0
    internal var y = 0.0

    val translationX: Double get() = x
    val translationY: Double get() = y
    val rotationAngle: Double get() { val a = acos(c); return if (s >= 0) a else -a }

    fun set(t: Transform) { c = t.c; s = t.s; x = t.x; y = t.y }
    fun setTranslation(px: Double, py: Double) { x = px; y = py }
    fun setRotation(theta: Double) { c = cos(theta); s = sin(theta) }
    fun translate(px: Double, py: Double) { x += px; y += py }
    fun translate(v: Vector2) { x += v.x; y += v.y }

    fun rotate(theta: Double, aroundX: Double, aroundY: Double) {
        val rc = cos(theta)
        val rs = sin(theta)
        turn(rc, rs)
        val cx = x - aroundX
        val cy = y - aroundY
        x = rc * cx - rs * cy + aroundX
        y = rs * cx + rc * cy + aroundY
    }

    private fun turn(rc: Double, rs: Double) {
        val nc = clamp(rc * c - rs * s, -1.0, 1.0)
        val ns = clamp(rs * c + rc * s, -1.0, 1.0)
        c = nc
        s = ns
    }

    fun pointX(v: Vector2) = c * v.x - s * v.y + x
    fun pointY(v: Vector2) = s * v.x + c * v.y + y
    fun point(v: Vector2) = Vector2(c * v.x - s * v.y + x, s * v.x + c * v.y + y)
    fun direction(v: Vector2) = Vector2(c * v.x - s * v.y, s * v.x + c * v.y)
    fun localDirection(v: Vector2) = Vector2(c * v.x + s * v.y, -s * v.x + c * v.y)

    fun localPoint(v: Vector2): Vector2 {
        val tx = v.x - x
        val ty = v.y - y
        return Vector2(c * tx + s * ty, -s * tx + c * ty)
    }

    fun between(end: Transform, alpha: Double, result: Transform) {
        val px = (1.0 - alpha) * x + alpha * end.x
        val py = (1.0 - alpha) * y + alpha * end.y
        val from = rotationAngle
        var diff = end.rotationAngle - from
        if (diff < -PI) diff += FullTurn
        if (diff > PI) diff -= FullTurn
        val a = diff * alpha + from
        result.c = cos(a)
        result.s = sin(a)
        result.x = px
        result.y = py
    }

    fun moved(step: Vector2, turn: Double, alpha: Double, result: Transform) {
        result.set(this)
        result.turn(cos(turn * alpha), sin(turn * alpha))
        result.translate(step.x * alpha, step.y * alpha)
    }
}

class Bounds {
    var minX = 0.0
    var minY = 0.0
    var maxX = 0.0
    var maxY = 0.0

    fun set(b: Bounds): Bounds { minX = b.minX; minY = b.minY; maxX = b.maxX; maxY = b.maxY; return this }
    fun zero() { minX = 0.0; minY = 0.0; maxX = 0.0; maxY = 0.0 }
    fun perimeter() = 2 * (maxX - minX + maxY - minY)
    fun overlaps(b: Bounds) = minX <= b.maxX && maxX >= b.minX && minY <= b.maxY && maxY >= b.minY
    fun contains(b: Bounds) = minX <= b.minX && maxX >= b.maxX && minY <= b.minY && maxY >= b.maxY

    fun union(a: Bounds, b: Bounds): Bounds {
        minX = min(a.minX, b.minX)
        minY = min(a.minY, b.minY)
        maxX = max(a.maxX, b.maxX)
        maxY = max(a.maxY, b.maxY)
        return this
    }

    fun span(a: Vector2, b: Vector2) {
        minX = if (b.x < a.x) b.x else a.x
        maxX = if (b.x < a.x) a.x else b.x
        minY = if (b.y < a.y) b.y else a.y
        maxY = if (b.y < a.y) a.y else b.y
    }

    fun grow(amount: Double) {
        val e = amount * 0.5
        minX -= e
        minY -= e
        maxX += e
        maxY += e
    }
}

enum class MassType { NORMAL, INFINITE, FIXED_ANGULAR_VELOCITY, FIXED_LINEAR_VELOCITY }

class Mass(centre: Vector2, private val ownMass: Double, private val ownInertia: Double, start: MassType? = null) {
    val center = centre.copy()
    private val ownInverseMass = if (ownMass > Tiny) 1.0 / ownMass else 0.0
    private val ownInverseInertia = if (ownInertia > Tiny) 1.0 / ownInertia else 0.0
    var type: MassType = start ?: when {
        ownMass <= Tiny && ownInertia <= Tiny -> MassType.INFINITE
        ownInertia <= Tiny -> MassType.FIXED_ANGULAR_VELOCITY
        ownMass <= Tiny -> MassType.FIXED_LINEAR_VELOCITY
        else -> MassType.NORMAL
    }
        private set

    private val still get() = type == MassType.INFINITE || type == MassType.FIXED_LINEAR_VELOCITY
    private val unturned get() = type == MassType.INFINITE || type == MassType.FIXED_ANGULAR_VELOCITY
    val mass: Double get() = if (still) 0.0 else ownMass
    val inverseMass: Double get() = if (still) 0.0 else ownInverseMass
    val inverseInertia: Double get() = if (unturned) 0.0 else ownInverseInertia

    fun change(to: MassType) {
        if (to == MassType.NORMAL && (ownMass <= 0.0 || ownInertia <= 0.0)) return
        if (to == MassType.FIXED_LINEAR_VELOCITY && ownInertia <= 0.0) return
        if (to == MassType.FIXED_ANGULAR_VELOCITY && ownMass <= 0.0) return
        type = to
    }

    companion object {
        fun none() = Mass(Vector2(), 0.0, 0.0, MassType.INFINITE)

        fun of(masses: List<Mass>): Mass {
            if (masses.size == 1) return masses[0].let { Mass(it.center, it.ownMass, it.ownInertia, it.type) }
            val c = Vector2()
            var m = 0.0
            for (one in masses) {
                c.add(one.center.product(one.ownMass))
                m += one.ownMass
            }
            if (m > 0.0) c.divide(m)
            var inertia = 0.0
            for (one in masses) inertia += one.ownInertia + one.ownMass * one.center.distanceSquared(c)
            return Mass(c, m, inertia)
        }
    }
}

internal class PointFeature(val point: Vector2, val index: Int)

internal class EdgeFeature(val from: PointFeature, val to: PointFeature, val top: PointFeature, val edge: Vector2, val index: Int)

abstract class Shape {
    abstract val center: Vector2
    abstract val radius: Double
    abstract fun radiusFrom(point: Vector2): Double
    abstract fun bounds(transform: Transform, result: Bounds)
    abstract fun farthest(direction: Vector2, transform: Transform): Vector2
    abstract fun mass(density: Double): Mass
}

private fun averageOf(points: Array<out Vector2>): Vector2 {
    val sum = Vector2()
    for (p in points) sum.add(p)
    return sum.divide(points.size.toDouble())
}

private fun centreOf(points: Array<out Vector2>): Vector2 {
    val average = averageOf(points)
    val centre = Vector2()
    var area = 0.0
    for (i in points.indices) {
        val p1 = points[i].difference(average)
        val p2 = (if (i + 1 < points.size) points[i + 1] else points[0]).difference(average)
        val triangle = 0.5 * p1.cross(p2)
        area += triangle
        centre.add(p1.add(p2).multiply(Third).multiply(triangle))
    }
    if (abs(area) <= Tiny) return points[0].copy()
    return centre.divide(area).add(average)
}

private fun reachOf(centre: Vector2, points: Array<out Vector2>): Double {
    var squared = 0.0
    for (p in points) squared = max(squared, centre.distanceSquared(p))
    return sqrt(squared)
}

private fun edgeNormals(points: Array<out Vector2>): Array<Vector2> = Array(points.size) { i ->
    points[i].to(if (i + 1 == points.size) points[0] else points[i + 1]).left().also { it.normalize() }
}

private fun checked(points: Array<out Vector2>): Array<out Vector2> {
    val size = points.size
    require(size >= 3)
    var area = 0.0
    var turn = 0.0
    for (i in 0 until size) {
        val before = if (i - 1 < 0) points[size - 1] else points[i - 1]
        val here = points[i]
        val after = if (i + 1 == size) points[0] else points[i + 1]
        require(!here.sameAs(after))
        val cross = before.to(here).cross(here.to(after))
        val direction = sign(cross)
        area += cross
        if (abs(cross) > Tiny) require(turn == 0.0 || direction == turn)
        turn = direction
    }
    require(abs(area) > Tiny && area >= 0.0)
    return points
}

open class Polygon internal constructor(final override val center: Vector2, final override val radius: Double, internal val vertices: Array<out Vector2>, internal val normals: Array<Vector2>) : Shape() {
    private constructor(points: Array<out Vector2>, centre: Vector2) : this(centre, reachOf(centre, points), points, edgeNormals(points))
    constructor(vararg vertices: Vector2) : this(checked(vertices), centreOf(vertices))

    override fun radiusFrom(point: Vector2) = reachOf(point, vertices)

    fun rotate(theta: Double) {
        val c = cos(theta)
        val s = sin(theta)
        if (!(center.x == 0.0 && center.y == 0.0)) center.rotate(c, s, 0.0, 0.0)
        for (v in vertices) v.rotate(c, s, 0.0, 0.0)
        for (n in normals) n.rotate(c, s)
    }

    fun translate(x: Double, y: Double) {
        center.add(x, y)
        for (v in vertices) v.add(x, y)
    }

    override fun bounds(transform: Transform, result: Bounds) {
        val first = transform.point(vertices[0])
        var minX = first.x
        var maxX = first.x
        var minY = first.y
        var maxY = first.y
        for (i in 1 until vertices.size) {
            val px = transform.pointX(vertices[i])
            val py = transform.pointY(vertices[i])
            if (px < minX) minX = px else if (px > maxX) maxX = px
            if (py < minY) minY = py else if (py > maxY) maxY = py
        }
        result.minX = minX
        result.minY = minY
        result.maxX = maxX
        result.maxY = maxY
    }

    internal fun farthestEdge(direction: Vector2, transform: Transform): EdgeFeature {
        val local = transform.localDirection(direction)
        val index = farthestIndex(local)
        val count = vertices.size
        val top = transform.point(vertices[index])
        val before = normals[if (index == 0) count - 1 else index - 1]
        val after = normals[index]
        val here = PointFeature(top, index)
        if (before.dot(local) < after.dot(local)) {
            val l = if (index == count - 1) 0 else index + 1
            val left = transform.point(vertices[l])
            return EdgeFeature(here, PointFeature(left, l), here, top.to(left), index + 1)
        }
        val r = if (index == 0) count - 1 else index - 1
        val right = transform.point(vertices[r])
        return EdgeFeature(PointFeature(right, r), here, here, right.to(top), index)
    }

    override fun farthest(direction: Vector2, transform: Transform): Vector2 = transform.point(vertices[farthestIndex(transform.localDirection(direction))])

    private fun farthestIndex(v: Vector2): Int {
        val n = vertices.size
        var best = 0
        var most = v.dot(vertices[0])
        var next = v.dot(vertices[1])
        if (most < next) {
            do {
                most = next
                best++
                if (best + 1 >= n) break
                next = v.dot(vertices[best + 1])
            } while (most < next)
            return best
        }
        next = v.dot(vertices[n - 1])
        if (most < next) {
            best = n
            do {
                most = next
                best--
                if (best <= 0) break
                next = v.dot(vertices[best - 1])
            } while (most <= next)
        }
        return best
    }

    override fun mass(density: Double): Mass {
        val centre = Vector2()
        var area = 0.0
        var inertia = 0.0
        val n = vertices.size
        val average = averageOf(vertices)
        var before = n - 1
        for (i in 0 until n) {
            val p1 = vertices[before].difference(average)
            val p2 = vertices[i].difference(average)
            val triangle = 0.5 * p1.cross(p2)
            area += triangle
            centre.x += (p1.x + p2.x) * Third * triangle
            centre.y += (p1.y + p2.y) * Third * triangle
            inertia += triangle * (p2.dot(p2) + p2.dot(p1) + p1.dot(p1))
            before = i
        }
        val m = density * area
        centre.divide(area)
        inertia *= density / 6.0
        inertia -= m * centre.lengthSquared()
        return Mass(centre.sum(average), m, inertia)
    }
}

class Rectangle(private val width: Double, private val height: Double) : Polygon(
    Vector2(),
    Vector2(-width * 0.5, -height * 0.5).length(),
    arrayOf(Vector2(-width * 0.5, -height * 0.5), Vector2(width * 0.5, -height * 0.5), Vector2(width * 0.5, height * 0.5), Vector2(-width * 0.5, height * 0.5)),
    arrayOf(Vector2(0.0, -1.0), Vector2(1.0, 0.0), Vector2(0.0, 1.0), Vector2(-1.0, 0.0)),
) {
    init {
        require(width > 0 && height > 0)
    }

    override fun mass(density: Double): Mass {
        val m = density * height * width
        return Mass(center, m, m * (height * height + width * width) / 12.0)
    }

    override fun bounds(transform: Transform, result: Bounds) {
        val x = DoubleArray(4) { transform.pointX(vertices[it]) }
        val y = DoubleArray(4) { transform.pointY(vertices[it]) }
        val lowest = if (y[0] > y[1]) { if (x[0] < x[1]) 1 else 2 } else { if (x[0] < x[1]) 0 else 3 }
        result.minY = y[lowest]
        result.maxX = x[(lowest + 1) % 4]
        result.maxY = y[(lowest + 2) % 4]
        result.minX = x[(lowest + 3) % 4]
    }
}

class Circle(override val radius: Double) : Shape() {
    init {
        require(radius > 0.0)
    }

    override val center = Vector2()
    override fun radiusFrom(point: Vector2) = radius + point.distance(center)

    override fun farthest(direction: Vector2, transform: Transform): Vector2 {
        val axis = direction.normalized()
        val at = transform.point(center)
        at.x += radius * axis.x
        at.y += radius * axis.y
        return at
    }

    override fun mass(density: Double): Mass {
        val squared = radius * radius
        val m = density * PI * squared
        return Mass(center, m, m * squared * 0.5)
    }

    override fun bounds(transform: Transform, result: Bounds) {
        val at = transform.point(center)
        result.minX = at.x - radius
        result.minY = at.y - radius
        result.maxX = at.x + radius
        result.maxY = at.y + radius
    }
}

object Geometry {
    fun createRectangle(width: Double, height: Double) = Rectangle(width, height)
    fun createCircle(radius: Double) = Circle(radius)
}
