package app.absentmotion.physics.rigid

import kotlin.math.abs
import kotlin.math.cbrt
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

private val Origin = Vector2()
private val Close = sqrt(Tiny)
private val Touching = cbrt(Tiny)
private const val Rounds = 30
private const val DepthRounds = 100
internal const val AllowedOverlap = 0.005
private const val LargestCorrection = 0.2
private const val Baumgarte = 0.2
private const val WarmDistanceSquared = 1.0e-2 * 1.0e-2

internal class Penetration {
    val normal = Vector2()
    var depth = 0.0
    fun clear() { normal.zero(); depth = 0.0 }
}

internal class Separation {
    val normal = Vector2()
    var distance = 0.0
    fun clear() { normal.zero(); distance = 0.0 }
}

internal class Impact {
    var time = 0.0
    val normal = Vector2()
    var distance = 0.0
}

class PointId(private val reference: Int, private val incident: Int, private val vertex: Int, private val flipped: Boolean) {
    fun sameAs(o: PointId) = this === o || (reference == o.reference && incident == o.incident && vertex == o.vertex && flipped == o.flipped)

    companion object {
        val Distance = PointId(Int.MIN_VALUE, 0, 0, false)
    }
}

class ManifoldPoint(internal val id: PointId, val point: Vector2, internal val depth: Double)

class Manifold {
    val points = ArrayList<ManifoldPoint>(2)
    val normal = Vector2()
    internal fun clear() { points.clear(); normal.zero() }
}

private class Difference(val a: Shape, val ta: Transform, val b: Shape, val tb: Transform) {
    fun support(direction: Vector2): Vector2 {
        val p1 = a.farthest(direction, ta)
        direction.negate()
        val p2 = b.farthest(direction, tb)
        direction.negate()
        return p1.subtract(p2)
    }

    fun supports(direction: Vector2): SupportPoint {
        val p1 = a.farthest(direction, ta)
        direction.negate()
        val p2 = b.farthest(direction, tb)
        direction.negate()
        return SupportPoint(p1, p2)
    }
}

private class SupportPoint(val p1: Vector2, val p2: Vector2) {
    val point = p1.difference(p2)
}

internal fun overlap(a: Shape, ta: Transform, b: Shape, tb: Transform, out: Penetration): Boolean {
    if (a is Circle && b is Circle) {
        val v = tb.point(b.center).subtract(ta.point(a.center))
        val reach = a.radius + b.radius
        if (v.lengthSquared() >= reach * reach) return false
        out.depth = reach - v.normalize()
        out.normal.set(v)
        return true
    }
    val simplex = ArrayList<Vector2>(3)
    val difference = Difference(a, ta, b, tb)
    if (!encloses(difference, simplex, tb.point(b.center).subtract(ta.point(a.center)))) return false
    penetration(simplex, difference, out)
    return true
}

private fun encloses(difference: Difference, simplex: ArrayList<Vector2>, d: Vector2): Boolean {
    if (d.isZero()) d.set(1.0, 0.0)
    simplex.add(difference.support(d))
    if (simplex[0].dot(d) <= 0.0) return false
    d.negate()
    repeat(Rounds) {
        val p = difference.support(d)
        simplex.add(p)
        if (p.dot(d) <= 0.0) return false
        if (holdsOrigin(simplex, d)) return true
    }
    return false
}

private fun holdsOrigin(simplex: ArrayList<Vector2>, direction: Vector2): Boolean {
    val a = simplex[simplex.size - 1]
    val ao = a.negative()
    if (simplex.size == 3) {
        val ab = a.to(simplex[1])
        val ac = a.to(simplex[0])
        val dot = ab.x * ac.y - ac.x * ab.y
        val acSide = Vector2(-ac.y * dot, ac.x * dot)
        if (acSide.dot(ao) >= 0.0) {
            simplex.removeAt(1)
            direction.set(acSide)
        } else {
            val abSide = Vector2(ab.y * dot, -ab.x * dot)
            if (abSide.dot(ao) < 0.0) return true
            simplex.removeAt(0)
            direction.set(abSide)
        }
    } else {
        val ab = a.to(simplex[0])
        direction.set(tripleProduct(ab, ao, ab))
        if (direction.lengthSquared() <= Tiny) direction.set(ab.left())
    }
    return false
}

private class SimplexEdge(val p1: Vector2, val p2: Vector2, winding: Int) {
    val normal = Vector2(p2.x - p1.x, p2.y - p1.y).also {
        if (winding < 0) it.right() else it.left()
        it.normalize()
    }
    val distance = abs(p1.x * normal.x + p1.y * normal.y)
    fun compare(o: SimplexEdge) = if (distance < o.distance) -1 else if (distance > o.distance) 1 else 0
}

private class EdgeQueue {
    private val heap = ArrayList<SimplexEdge>()
    fun first() = heap[0]

    fun add(edge: SimplexEdge) {
        heap.add(edge)
        var k = heap.size - 1
        while (k > 0) {
            val parent = (k - 1) ushr 1
            if (edge.compare(heap[parent]) >= 0) break
            heap[k] = heap[parent]
            k = parent
        }
        heap[k] = edge
    }

    fun poll(): SimplexEdge {
        val result = heap[0]
        val last = heap.removeAt(heap.size - 1)
        val n = heap.size
        if (n > 0) {
            var k = 0
            while (k < n ushr 1) {
                var child = 2 * k + 1
                if (child + 1 < n && heap[child].compare(heap[child + 1]) > 0) child++
                if (last.compare(heap[child]) <= 0) break
                heap[k] = heap[child]
                k = child
            }
            heap[k] = last
        }
        return result
    }
}

private fun penetration(simplex: List<Vector2>, difference: Difference, out: Penetration) {
    val size = simplex.size
    var winding = 0
    for (i in 0 until size) {
        val turn = simplex[i].cross(simplex[if (i + 1 == size) 0 else i + 1])
        winding = if (turn > 0) 1 else if (turn < 0) -1 else continue
        break
    }
    val queue = EdgeQueue()
    for (i in 0 until size) queue.add(SimplexEdge(simplex[i], simplex[if (i + 1 == size) 0 else i + 1], winding))
    var round = 0
    while (true) {
        val edge = queue.first()
        val point = difference.support(edge.normal)
        val reach = point.dot(edge.normal)
        round++
        if (reach - edge.distance < Close || round == DepthRounds) {
            out.normal.set(edge.normal)
            out.depth = reach
            return
        }
        val old = queue.poll()
        queue.add(SimplexEdge(old.p1, point, winding))
        queue.add(SimplexEdge(point, old.p2, winding))
    }
}

private fun gap(a: Shape, ta: Transform, b: Shape, tb: Transform, out: Separation): Boolean {
    if (a is Circle && b is Circle) {
        val v = ta.point(a.center).to(tb.point(b.center))
        val reach = a.radius + b.radius
        if (v.lengthSquared() < reach * reach) return false
        out.distance = v.normalize() - reach
        out.normal.set(v)
        return true
    }
    val difference = Difference(a, ta, b, tb)
    var d = ta.point(a.center).to(tb.point(b.center))
    if (d.isZero()) return false
    var first = difference.supports(d)
    d.negate()
    var second = difference.supports(d)
    d = closestOnSegment(Origin, second.point, first.point)
    repeat(Rounds) {
        d.negate()
        if (d.lengthSquared() <= Tiny) return false
        val c = difference.supports(d)
        val sa = first.point.cross(second.point)
        if (sa * second.point.cross(c.point) > 0 && sa * c.point.cross(first.point) > 0) return false
        if (c.point.dot(d) - first.point.dot(d) < Close) {
            closest(first, second, out)
            return true
        }
        val p1 = closestOnSegment(Origin, first.point, c.point)
        val p2 = closestOnSegment(Origin, c.point, second.point)
        val m1 = p1.lengthSquared()
        val m2 = p2.lengthSquared()
        if (m1 <= Tiny) {
            closest(first, c, out)
            return true
        } else if (m2 <= Tiny) {
            closest(c, second, out)
            return true
        }
        if (m1 < m2) {
            second = c
            d = p1
        } else {
            first = c
            d = p2
        }
    }
    closest(first, second, out)
    return true
}

private fun closest(a: SupportPoint, b: SupportPoint, out: Separation) {
    val p1 = Vector2()
    val p2 = Vector2()
    val line = a.point.to(b.point)
    val along = if (line.isZero()) -1.0 else -line.dot(a.point) / line.dot(line)
    if (along > 1) {
        p1.set(b.p1)
        p2.set(b.p2)
    } else if (along < 0) {
        p1.set(a.p1)
        p2.set(a.p2)
    } else {
        p1.set(a.p1.x + along * (b.p1.x - a.p1.x), a.p1.y + along * (b.p1.y - a.p1.y))
        p2.set(a.p2.x + along * (b.p2.x - a.p2.x), a.p2.y + along * (b.p2.y - a.p2.y))
    }
    val n = p1.to(p2)
    out.distance = n.normalize()
    out.normal.set(n)
}

internal fun impactTime(a: Shape, ta: Transform, stepA: Vector2, turnA: Double, b: Shape, tb: Transform, stepB: Vector2, turnB: Double, latest: Double, out: Impact): Boolean {
    val separation = Separation()
    if (!gap(a, ta, b, tb, separation)) return false
    var distance = separation.distance
    if (distance < Touching) return false
    val movedA = Transform()
    val movedB = Transform()
    val relative = stepA.difference(stepB)
    val turning = a.radius * abs(turnA) + b.radius * abs(turnB)
    if (relative.length() + turning == 0.0) return false
    var time = 0.0
    var before = time
    var rounds = 0
    while (distance > Touching && rounds < Rounds) {
        val closing = relative.dot(separation.normal) + turning
        if (closing <= Tiny) return false
        time += distance / closing
        if (time < 0.0 || time > latest) return false
        if (time <= before) break
        before = time
        rounds++
        ta.moved(stepA, turnA, time, movedA)
        tb.moved(stepB, turnB, time, movedB)
        separation.clear()
        if (!gap(a, movedA, b, movedB, separation)) break
        distance = separation.distance
    }
    out.time = time
    out.normal.set(separation.normal)
    out.distance = separation.distance
    return true
}

internal fun findManifold(penetration: Penetration, a: Shape, ta: Transform, b: Shape, tb: Transform, out: Manifold): Boolean {
    val n = penetration.normal
    if (a !is Polygon) {
        out.points.add(ManifoldPoint(PointId.Distance, a.farthest(n, ta), penetration.depth))
        out.normal.set(-n.x, -n.y)
        return true
    }
    var reference = a.farthestEdge(n, ta)
    val opposite = n.negative()
    if (b !is Polygon) {
        out.points.add(ManifoldPoint(PointId.Distance, b.farthest(opposite, tb), penetration.depth))
        out.normal.set(opposite)
        return true
    }
    var incident = b.farthestEdge(opposite, tb)
    var flipped = false
    if (abs(reference.edge.dot(n)) > abs(incident.edge.dot(n))) {
        val t = reference
        reference = incident
        incident = t
        flipped = true
    }
    val along = reference.edge
    along.normalize()
    val first = clip(incident.from, incident.to, along.negative(), -along.dot(reference.from.point))
    if (first.size < 2) return false
    val second = clip(first[0], first[1], along, along.dot(reference.to.point))
    if (second.size < 2) return false
    val front = Vector2(-along.y, along.x)
    val offset = front.dot(reference.top.point)
    out.normal.set(if (flipped) -front.x else front.x, if (flipped) -front.y else front.y)
    for (p in second) {
        val depth = front.dot(p.point) - offset
        if (depth >= 0.0) out.points.add(ManifoldPoint(PointId(reference.index, incident.index, p.index, flipped), p.point.copy(), depth))
    }
    return out.points.size > 0
}

private fun clip(a: PointFeature, b: PointFeature, n: Vector2, offset: Double): List<PointFeature> {
    val kept = ArrayList<PointFeature>(3)
    val d1 = n.dot(a.point) - offset
    val d2 = n.dot(b.point) - offset
    if (d1 <= 0.0) kept.add(a)
    if (d2 <= 0.0) kept.add(b)
    if (d1 * d2 < 0.0) kept.add(PointFeature(a.point.to(b.point).multiply(d1 / (d1 - d2)).add(a.point), if (d1 > 0.0) a.index else b.index))
    return kept
}

internal class ContactPoint(val id: PointId, val p: Vector2, val depth: Double, val p1: Vector2, val p2: Vector2) {
    var r1 = Origin
    var r2 = Origin
    var normalPush = 0.0
    var sidePush = 0.0
    var positionPush = 0.0
    var normalMass = 0.0
    var sideMass = 0.0
    var bounce = 0.0
}

internal class Contact(val fixture1: BodyFixture, val fixture2: BodyFixture) {
    val body1 = fixture1.body!!
    val body2 = fixture2.body!!
    var points = ArrayList<ContactPoint>(2)
    val normal = Vector2()
    val side = Vector2()
    var active = 0
    var island = 0
    private val friction = sqrt(fixture1.friction * fixture2.friction)
    private val restitution = max(fixture1.restitution, fixture2.restitution)
    private var k00 = 0.0
    private var k01 = 0.0
    private var k11 = 0.0
    private var i00 = 0.0
    private var i01 = 0.0
    private var i11 = 0.0

    fun other(body: Body) = if (body1 === body) body2 else body1

    fun update(manifold: Manifold) {
        normal.set(manifold.normal)
        side.set(normal.y, -normal.x)
        val fresh = ArrayList<ContactPoint>(manifold.points.size)
        for (p in manifold.points) {
            val now = ContactPoint(p.id, p.point, p.depth, body1.transform.localPoint(p.point), body2.transform.localPoint(p.point))
            fresh.add(now)
            for (j in points.indices.reversed()) {
                val old = points[j]
                if ((now.id === PointId.Distance && now.p.distanceSquared(old.p) <= WarmDistanceSquared) || now.id.sameAs(old.id)) {
                    now.normalPush = old.normalPush
                    now.sidePush = old.sidePush
                    points.removeAt(j)
                    break
                }
            }
        }
        points = fresh
        active = fresh.size
    }

    private fun massAlong(r1: Vector2, r2: Vector2, n: Vector2): Double {
        val a = r1.cross(n)
        val b = r2.cross(n)
        return body1.mass.inverseMass + body2.mass.inverseMass + body1.mass.inverseInertia * a * a + body2.mass.inverseInertia * b * b
    }

    private fun push(p: ContactPoint, j: Vector2) {
        val m1 = body1.mass
        val m2 = body2.mass
        body1.linearVelocity.add(j.x * m1.inverseMass, j.y * m1.inverseMass)
        body1.angularVelocity += m1.inverseInertia * p.r1.cross(j)
        body2.linearVelocity.subtract(j.x * m2.inverseMass, j.y * m2.inverseMass)
        body2.angularVelocity -= m2.inverseInertia * p.r2.cross(j)
    }

    private fun speed(p: ContactPoint): Vector2 =
        p.r1.cross(body1.angularVelocity).add(body1.linearVelocity).subtract(p.r2.cross(body2.angularVelocity).add(body2.linearVelocity))

    fun prepare() {
        val c1 = body1.transform.point(body1.mass.center)
        val c2 = body2.transform.point(body2.mass.center)
        for (p in points) {
            p.r1 = c1.to(p.p)
            p.r2 = c2.to(p.p)
            p.normalMass = 1.0 / massAlong(p.r1, p.r2, normal)
            p.sideMass = 1.0 / massAlong(p.r1, p.r2, side)
            p.bounce = 0.0
            val closing = normal.dot(speed(p))
            if (closing < -1.0) p.bounce += -restitution * closing
        }
        if (points.size != 2) return
        val m1 = body1.mass
        val m2 = body2.mass
        val first = points[0]
        val second = points[1]
        val a1 = first.r1.cross(normal)
        val b1 = first.r2.cross(normal)
        val a2 = second.r1.cross(normal)
        val b2 = second.r2.cross(normal)
        val k0 = m1.inverseMass + m2.inverseMass + m1.inverseInertia * a1 * a1 + m2.inverseInertia * b1 * b1
        val k1 = m1.inverseMass + m2.inverseMass + m1.inverseInertia * a1 * a2 + m2.inverseInertia * b1 * b2
        val k2 = m1.inverseMass + m2.inverseMass + m1.inverseInertia * a2 * a2 + m2.inverseInertia * b2 * b2
        val determinant = k0 * k2 - k1 * k1
        if (k0 * k0 < 1000.0 * determinant) {
            k00 = k0
            k01 = k1
            k11 = k2
            val inverse = if (abs(determinant) > Tiny) 1.0 / determinant else 0.0
            i00 = inverse * k2
            i01 = -inverse * k1
            i11 = inverse * k0
        } else {
            active = 1
            if (first.depth < second.depth) {
                points[0] = second
                points[1] = first
            }
        }
    }

    fun warm(ratio: Double) {
        for (j in 0 until active) {
            val p = points[j]
            p.normalPush *= ratio
            p.sidePush *= ratio
            push(p, Vector2(normal.x * p.normalPush + side.x * p.sidePush, normal.y * p.normalPush + side.y * p.sidePush))
        }
    }

    fun solveSpeed() {
        if (active == 0) return
        for (k in 0 until active) {
            val p = points[k]
            val wanted = p.sideMass * -(side.dot(speed(p)))
            val most = friction * p.normalPush
            val before = p.sidePush
            p.sidePush = max(-most, min(before + wanted, most))
            val change = p.sidePush - before
            push(p, Vector2(side.x * change, side.y * change))
        }
        if (active == 1) {
            val p = points[0]
            val wanted = -p.normalMass * (normal.dot(speed(p)) - p.bounce)
            val before = p.normalPush
            p.normalPush = max(before + wanted, 0.0)
            val change = p.normalPush - before
            push(p, Vector2(normal.x * change, normal.y * change))
            return
        }
        val first = points[0]
        val second = points[1]
        val ax = first.normalPush
        val ay = second.normalPush
        val bx = normal.dot(speed(first)) - first.bounce - (k00 * ax + k01 * ay)
        val by = normal.dot(speed(second)) - second.bounce - (k01 * ax + k11 * ay)
        val x = -(i00 * bx + i01 * by)
        val y = -(i01 * bx + i11 * by)
        if (x >= 0.0 && y >= 0.0) return push(first, second, x - ax, y - ay, x, y)
        val onlyFirst = -first.normalMass * bx
        if (onlyFirst >= 0.0 && k01 * onlyFirst + by >= 0.0) return push(first, second, onlyFirst - ax, 0.0 - ay, onlyFirst, 0.0)
        val onlySecond = -second.normalMass * by
        if (onlySecond >= 0.0 && k01 * onlySecond + bx >= 0.0) return push(first, second, 0.0 - ax, onlySecond - ay, 0.0, onlySecond)
        if (bx >= 0.0 && by >= 0.0) push(first, second, 0.0 - ax, 0.0 - ay, 0.0, 0.0)
    }

    private fun push(first: ContactPoint, second: ContactPoint, change1: Double, change2: Double, push1: Double, push2: Double) {
        val m1 = body1.mass
        val m2 = body2.mass
        val j1 = normal.product(change1)
        val j2 = normal.product(change2)
        val x = j1.x + j2.x
        val y = j1.y + j2.y
        body1.linearVelocity.add(x * m1.inverseMass, y * m1.inverseMass)
        body1.angularVelocity += m1.inverseInertia * (first.r1.cross(j1) + second.r1.cross(j2))
        body2.linearVelocity.subtract(x * m2.inverseMass, y * m2.inverseMass)
        body2.angularVelocity -= m2.inverseInertia * (first.r2.cross(j1) + second.r2.cross(j2))
        first.normalPush = push1
        second.normalPush = push2
    }

    fun solvePosition(deepest: Double): Double {
        var least = deepest
        val t1 = body1.transform
        val t2 = body2.transform
        val m1 = body1.mass
        val m2 = body2.mass
        for (k in 0 until active) {
            val p = points[k]
            val c1 = t1.point(m1.center)
            val c2 = t2.point(m2.center)
            val r1 = t1.direction(p.p1.difference(m1.center))
            val r2 = t2.direction(p.p2.difference(m2.center))
            val depth = c1.sum(r1).subtract(c2.sum(r2)).dot(normal) - p.depth
            least = min(least, depth)
            val wanted = Baumgarte * clamp(depth + AllowedOverlap, -LargestCorrection, 0.0)
            val mass = massAlong(r1, r2, normal)
            val change = if (mass > Tiny) -wanted / mass else 0.0
            val before = p.positionPush
            p.positionPush = max(before + change, 0.0)
            val j = normal.product(p.positionPush - before)
            t1.translate(j.product(m1.inverseMass))
            t1.rotate(m1.inverseInertia * r1.cross(j), c1.x, c1.y)
            t2.translate(j.product(-m2.inverseMass))
            t2.rotate(-m2.inverseInertia * r2.cross(j), c2.x, c2.y)
        }
        return least
    }
}

internal fun separate(body: Body, other: Body, impact: Impact) {
    val share1 = body.mass.mass * body.mass.inverseMass
    val share2 = other.mass.mass * other.mass.inverseMass
    val wanted = clamp(impact.distance + AllowedOverlap, 0.0, LargestCorrection)
    val total = share1 + share2
    val j = impact.normal.product(if (total > 0.0) wanted / total else 0.0)
    body.transform.translate(j.product(share1))
    other.transform.translate(j.product(-share2))
}
