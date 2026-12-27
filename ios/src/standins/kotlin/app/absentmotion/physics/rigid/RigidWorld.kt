package app.absentmotion.physics.rigid

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

private const val AngularDamping = 0.01
private const val LongestStep = 2.0
private const val LargestTurn = 0.5 * PI
private const val RestSpeedSquared = 0.01 * 0.01
private const val RestTurn = 2.0 * 0.017453292519943295
private const val RestTime = 0.5
private const val Margin = 0.2

enum class ContinuousDetectionMode { NONE, BULLETS_ONLY, ALL }

class CategoryFilter(private val category: Long, private val mask: Long) {
    fun allows(o: CategoryFilter) = (category and o.mask) > 0 && (o.category and mask) > 0
}

class BodyFixture internal constructor(val shape: Shape, internal val density: Double, internal val friction: Double, internal val restitution: Double) {
    internal var body: Body? = null
    var filter: CategoryFilter? = null
    internal fun allows(o: BodyFixture): Boolean { val a = filter; val b = o.filter; return a == null || b == null || a.allows(b) }
}

class Body {
    val transform = Transform()
    internal val before = Transform()
    internal val fixtures = ArrayList<BodyFixture>(1)
    private var reach = 0.0
    var mass = Mass.none()
        private set
    val linearVelocity = Vector2()
    var angularVelocity = 0.0
    private var restTime = 0.0
    internal val contacts = ArrayList<Contact>()
    internal var island = 0
    internal var stillIsland = 0
    internal var resting = false
        private set

    var isAtRestDetectionEnabled = true
        set(value) { field = value; if (!value) wake() }

    val worldCenter: Vector2 get() = transform.point(mass.center)

    fun addFixture(shape: Shape, density: Double, friction: Double, restitution: Double): BodyFixture {
        val fixture = BodyFixture(shape, density, friction, restitution)
        fixture.body = this
        fixtures.add(fixture)
        wake()
        return fixture
    }

    fun setMass(type: MassType) {
        mass = when (fixtures.size) {
            0 -> Mass.none()
            1 -> fixtures[0].let { it.shape.mass(it.density) }
            else -> fixtures.filter { it.density > 0 }.map { it.shape.mass(it.density) }.let { if (it.isEmpty()) Mass.none() else Mass.of(it) }
        }
        mass.change(type)
        var r = 0.0
        for (f in fixtures) r = max(r, f.shape.radiusFrom(mass.center))
        reach = r
        wake()
    }

    fun translate(x: Double, y: Double) = transform.translate(x, y)
    fun setLinearVelocity(x: Double, y: Double) = linearVelocity.set(x, y)

    internal val dynamic get() = mass.type != MassType.INFINITE
    internal val still get() = !dynamic && abs(linearVelocity.x) <= Tiny && abs(linearVelocity.y) <= Tiny && abs(angularVelocity) <= Tiny

    internal fun wake() {
        if (resting) {
            restTime = 0.0
            resting = false
        }
    }

    internal fun rest() {
        resting = true
        linearVelocity.zero()
        angularVelocity = 0.0
    }

    internal fun speedUp(gravity: Vector2, dt: Double) {
        if (!dynamic) return
        if (mass.inverseMass > Tiny) {
            linearVelocity.x += dt * mass.inverseMass * (gravity.x * mass.mass + 0.0)
            linearVelocity.y += dt * mass.inverseMass * (gravity.y * mass.mass + 0.0)
        }
        angularVelocity *= clamp(1.0 - dt * AngularDamping, 0.0, 1.0)
    }

    internal fun move(dt: Double) {
        if (still) return
        var dx = linearVelocity.x * dt
        var dy = linearVelocity.y * dt
        val squared = dx * dx + dy * dy
        if (squared > LongestStep * LongestStep) {
            val ratio = LongestStep / sqrt(squared)
            linearVelocity.multiply(ratio)
            dx *= ratio
            dy *= ratio
        }
        var turn = angularVelocity * dt
        if (turn > LargestTurn) {
            val ratio = LargestTurn / abs(turn)
            angularVelocity *= ratio
            turn *= ratio
        }
        transform.translate(dx, dy)
        val centre = worldCenter
        transform.rotate(turn, centre.x, centre.y)
    }

    internal fun timeAtRest(dt: Double): Double {
        if (!isAtRestDetectionEnabled) restTime = 0.0
        else if (still) return -1.0
        else if (linearVelocity.lengthSquared() > RestSpeedSquared || abs(angularVelocity) > RestTurn) restTime = 0.0
        else restTime += dt
        return restTime
    }

    internal fun sweep(result: Bounds) {
        if (fixtures.isEmpty()) return result.zero()
        val from = before.point(mass.center)
        val to = transform.point(mass.center)
        if (before.c != transform.c || before.s != transform.s || angularVelocity != 0.0 || fixtures.size > 1) {
            result.span(from, to)
            result.grow(reach * 2)
            return
        }
        fixtures[0].shape.bounds(before, result)
        if (before.x == transform.x && before.y == transform.y) return
        val dx = to.x - from.x
        val dy = to.y - from.y
        val moved = Bounds().set(result)
        moved.minX += dx
        moved.minY += dy
        moved.maxX += dx
        moved.maxY += dy
        result.union(result, moved)
    }
}

private class Node<T>(val item: T?) {
    var left: Node<T>? = null
    var right: Node<T>? = null
    var parent: Node<T>? = null
    var height = 0
    val bounds = Bounds()

    fun refresh() {
        val l = left!!
        val r = right!!
        height = 1 + max(l.height, r.height)
        bounds.union(l.bounds, r.bounds)
    }
}

private class BoundsTree<T : Any>(private val body: (T) -> Body, private val measure: (T, Bounds) -> Unit) {
    private var root: Node<T>? = null
    private val leaves = LinkedHashMap<T, Node<T>>()
    private val updated = LinkedHashMap<T, Node<T>>()
    private val now = Bounds()
    private val trial = Bounds()

    operator fun contains(item: T) = item in leaves
    fun isUpdated(item: T) = item in updated
    fun bounds(item: T) = leaves.getValue(item).bounds
    fun overlap(a: T, b: T) = bounds(a).overlaps(bounds(b))
    fun clearUpdates() = updated.clear()

    fun add(item: T) {
        val node = Node(item)
        measure(item, node.bounds)
        node.bounds.grow(Margin)
        leaves[item] = node
        insert(node)
        updated[item] = node
    }

    fun remove(item: T) {
        val node = leaves.remove(item) ?: return
        updated.remove(item)
        remove(node)
    }

    fun update() {
        for ((item, node) in leaves) {
            measure(item, now)
            val inside = node.bounds.contains(now)
            now.grow(Margin)
            if (inside && node.bounds.perimeter() / now.perimeter() <= 2.0) continue
            remove(node)
            node.bounds.set(now)
            insert(node)
            updated[item] = node
        }
    }

    fun pairs(found: (T, T) -> Unit) {
        val tested = HashSet<T>()
        for ((item, leaf) in updated) {
            var test = root ?: return
            while (true) {
                if (test.bounds.overlaps(leaf.bounds)) {
                    val left = test.left
                    if (left != null) {
                        test = left
                        continue
                    }
                    val other = test.item!!
                    if (body(other) !== body(item) && other !in tested) found(item, other)
                }
                test = after(test) ?: break
            }
            tested.add(item)
        }
    }

    private fun after(node: Node<T>): Node<T>? {
        var n = node
        while (true) {
            val parent = n.parent ?: return null
            if (n === parent.left) return parent.right
            n = parent
        }
    }

    private fun insert(item: Node<T>) {
        var node = root
        if (node == null) {
            root = item
            return
        }
        while (node!!.left != null) {
            val left = node.left!!
            val right = node.right!!
            val whole = trial.union(node.bounds, item.bounds).perimeter()
            val cost = 2 * whole
            val down = 2 * (whole - node.bounds.perimeter())
            val costLeft = growth(left, item) + down
            val costRight = growth(right, item) + down
            if (cost < costLeft && cost < costRight) break
            node = if (costLeft < costRight) left else right
        }
        val parent = node.parent
        val joined = Node<T>(null)
        joined.parent = parent
        joined.bounds.union(node.bounds, item.bounds)
        joined.height = node.height + 1
        if (parent == null) root = joined else if (parent.left === node) parent.left = joined else parent.right = joined
        joined.left = node
        joined.right = item
        node.parent = joined
        item.parent = joined
        settle(joined)
    }

    private fun growth(node: Node<T>, item: Node<T>): Double {
        val union = trial.union(node.bounds, item.bounds).perimeter()
        return if (node.left == null) union else union - node.bounds.perimeter()
    }

    private fun settle(from: Node<T>) {
        var n: Node<T>? = from
        while (n != null) {
            n = balance(n)
            n.refresh()
            n = n.parent
        }
    }

    private fun remove(node: Node<T>) {
        if (root == null) return
        if (node === root) {
            root = null
            return
        }
        val parent = node.parent!!
        val grandparent = parent.parent
        val other = (if (parent.left === node) parent.right else parent.left)!!
        other.parent = grandparent
        if (grandparent == null) {
            root = other
            return
        }
        if (grandparent.left === parent) grandparent.left = other else grandparent.right = other
        settle(grandparent)
    }

    private fun balance(a: Node<T>): Node<T> {
        if (a.left == null || a.height < 2) return a
        val b = a.left!!
        val c = a.right!!
        val lean = c.height - b.height
        if (lean > 1) {
            val f = c.left!!
            val g = c.right!!
            lift(c, a)
            val taller = f.height > g.height
            c.right = if (taller) f else g
            val shorter = if (taller) g else f
            a.right = shorter
            shorter.parent = a
            a.refresh()
            c.refresh()
            return c
        }
        if (lean < -1) {
            val d = b.left!!
            val e = b.right!!
            lift(b, a)
            val taller = d.height > e.height
            b.right = if (taller) d else e
            val shorter = if (taller) e else d
            a.left = shorter
            shorter.parent = a
            a.refresh()
            b.refresh()
            return b
        }
        return a
    }

    private fun lift(up: Node<T>, a: Node<T>) {
        up.left = a
        up.parent = a.parent
        a.parent = up
        val parent = up.parent
        if (parent == null) root = up else if (parent.left === a) parent.left = up else parent.right = up
    }
}

private class Pair2<T : Any>(val a: T, val b: T) {
    override fun hashCode() = a.hashCode() + b.hashCode()
    override fun equals(other: Any?) = other is Pair2<*> && ((a === other.a && b === other.b) || (a === other.b && b === other.a))
}

class ManifoldCollisionData internal constructor(internal val fixture1: BodyFixture, internal val fixture2: BodyFixture) {
    val body1: Body = fixture1.body!!
    val body2: Body = fixture2.body!!
    val manifold = Manifold()
    internal val penetration = Penetration()
    internal val contact = Contact(fixture1, fixture2)
}

abstract class CollisionListenerAdapter {
    open fun collision(data: ManifoldCollisionData): Boolean = true
}

class Settings {
    var continuousDetectionMode = ContinuousDetectionMode.ALL
    var velocityConstraintSolverIterations = 6
    var positionConstraintSolverIterations = 2
}

class World {
    val settings = Settings()
    private val gravity = Vector2(0.0, -9.8)
    private val bodies = LinkedHashSet<Body>()
    private val listeners = ArrayList<CollisionListenerAdapter>()
    private val near = BoundsTree<BodyFixture>({ it.body!! }) { fixture, out -> fixture.shape.bounds(fixture.body!!.transform, out) }
    private val swept = BoundsTree<Body>({ it }) { body, out -> body.sweep(out) }
    private val nearPairs = LinkedHashMap<Pair2<BodyFixture>, ManifoldCollisionData>()
    private val sweptPairs = LinkedHashSet<Pair2<Body>>()
    private var lastStep = 1.0 / 60.0
    private var detected = false
    private var mark = 0

    fun setGravity(x: Double, y: Double) = gravity.set(x, y)
    fun addCollisionListener(listener: CollisionListenerAdapter) { listeners.add(listener) }

    fun addBody(body: Body) {
        require(bodies.add(body))
        body.before.set(body.transform)
        for (f in body.fixtures) near.add(f)
        swept.add(body)
    }

    fun removeBody(body: Body) {
        if (!bodies.remove(body)) return
        body.wake()
        for (f in body.fixtures) near.remove(f)
        swept.remove(body)
        for (c in body.contacts) {
            val other = c.other(body)
            other.contacts.remove(c)
            other.wake()
            nearPairs.remove(Pair2(c.fixture1, c.fixture2))
        }
        body.contacts.clear()
    }

    fun step(steps: Int, dt: Double) {
        if (dt <= 0.0) return
        repeat(steps) {
            val ratio = 1.0 / lastStep * dt
            lastStep = dt
            step(dt, ratio)
        }
    }

    private fun step(dt: Double, ratio: Double) {
        if (!detected) detect()
        detected = true
        for (b in bodies) b.before.set(b.transform)
        solve(dt, 1.0 / ratio)
        if (settings.continuousDetectionMode != ContinuousDetectionMode.NONE) {
            swept.update()
            stopTunnelling(dt)
            swept.clearUpdates()
        }
        detect()
    }

    private fun detect() {
        near.update()
        near.pairs { a, b ->
            val pair = Pair2(a, b)
            if (pair !in nearPairs) nearPairs[pair] = ManifoldCollisionData(a, b)
        }
        for (b in bodies) b.contacts.clear()
        val all = nearPairs.values.iterator()
        while (all.hasNext()) {
            val data = all.next()
            data.penetration.clear()
            data.manifold.clear()
            val a = data.fixture1
            val b = data.fixture2
            val apart = a !in near || b !in near || ((near.isUpdated(a) || near.isUpdated(b)) && !near.overlap(a, b))
            if (apart) all.remove()
            val touching = !apart && touches(data)
            if (!touching && data.contact.points.isEmpty()) continue
            data.contact.update(data.manifold)
            if (touching) {
                data.body1.contacts.add(data.contact)
                data.body2.contacts.add(data.contact)
            }
        }
        near.clearUpdates()
    }

    private fun touches(data: ManifoldCollisionData): Boolean {
        val a = data.fixture1
        val b = data.fixture2
        if (!a.allows(b) || (!data.body1.dynamic && !data.body2.dynamic)) return false
        val ta = data.body1.transform
        val tb = data.body2.transform
        if (!overlap(a.shape, ta, b.shape, tb, data.penetration) || data.penetration.depth == 0.0) return false
        if (!findManifold(data.penetration, a.shape, ta, b.shape, tb, data.manifold)) return false
        var allowed = true
        for (l in listeners) if (!l.collision(data)) allowed = false
        return allowed
    }

    private fun solve(dt: Double, warmth: Double) {
        val started = mark
        val waiting = ArrayList<Body>()
        val members = ArrayList<Body>()
        val contacts = ArrayList<Contact>()
        for (seed in bodies) {
            if (seed.island > started || seed.resting || seed.still) continue
            mark++
            members.clear()
            contacts.clear()
            waiting.add(seed)
            while (waiting.isNotEmpty()) {
                val body = waiting.removeAt(waiting.size - 1)
                if (body.island > started || body.stillIsland == mark) continue
                members.add(body)
                body.wake()
                if (body.still) {
                    body.stillIsland = mark
                    continue
                }
                body.island = mark
                for (c in body.contacts) {
                    if (c.island > started) continue
                    contacts.add(c)
                    c.island = mark
                    val other = c.other(body)
                    if (other.island <= started && other.stillIsland != mark) waiting.add(other)
                }
            }
            solve(members, contacts, dt, warmth)
        }
    }

    private fun solve(members: List<Body>, contacts: List<Contact>, dt: Double, warmth: Double) {
        for (b in members) b.speedUp(gravity, dt)
        for (c in contacts) c.prepare()
        for (c in contacts) c.warm(warmth)
        if (contacts.isNotEmpty()) repeat(settings.velocityConstraintSolverIterations) { for (c in contacts) c.solveSpeed() }
        for (b in members) b.move(dt)
        var settled = contacts.isEmpty()
        var round = 0
        while (!settled && round++ < settings.positionConstraintSolverIterations) {
            var deepest = 0.0
            for (c in contacts) deepest = c.solvePosition(deepest)
            settled = deepest >= -3.0 * AllowedOverlap
        }
        var shortest = Double.MAX_VALUE
        for (b in members) {
            val time = b.timeAtRest(dt)
            if (time >= 0) shortest = min(shortest, time)
        }
        if (shortest >= RestTime && settled) for (b in members) b.rest()
    }

    private fun stopTunnelling(dt: Double) {
        swept.pairs { a, b -> sweptPairs.add(Pair2(a, b)) }
        val threats = LinkedHashMap<Body, ArrayList<Body>>()
        val all = sweptPairs.iterator()
        while (all.hasNext()) {
            val pair = all.next()
            val a = pair.a
            val b = pair.b
            if (a !in swept || b !in swept || ((swept.isUpdated(a) || swept.isUpdated(b)) && !swept.overlap(a, b))) {
                all.remove()
                continue
            }
            if (a.dynamic == b.dynamic || (a.resting && b.resting)) continue
            if (a.contacts.any { it.other(a) === b }) continue
            if (a.dynamic) threats.getOrPut(a) { ArrayList() }.add(b) else threats.getOrPut(b) { ArrayList() }.add(a)
        }
        for ((body, others) in threats) stopTunnelling(body, others, dt)
    }

    private fun stopTunnelling(body: Body, others: List<Body>, dt: Double) {
        var latest = 1.0
        var nearest: Impact? = null
        var hit: Body? = null
        for (other in others) {
            val impact = Impact()
            val many = other.still && other.fixtures.size > 1
            val step1 = body.linearVelocity.product(dt)
            val step2 = other.linearVelocity.product(dt)
            for (g in other.fixtures) {
                if (many && !swept.bounds(body).overlaps(near.bounds(g))) continue
                for (f in body.fixtures) {
                    if (!f.allows(g)) continue
                    if (!impactTime(f.shape, body.before, step1, body.angularVelocity * dt, g.shape, other.before, step2, other.angularVelocity * dt, latest, impact)) continue
                    if (impact.time == 0.0) return
                    if (impact.time < latest) {
                        latest = impact.time
                        nearest = impact
                        hit = other
                    }
                }
            }
        }
        val impact = nearest ?: return
        body.before.between(body.transform, impact.time, body.transform)
        if (impact.distance > 0.0) separate(body, hit!!, impact)
    }
}
