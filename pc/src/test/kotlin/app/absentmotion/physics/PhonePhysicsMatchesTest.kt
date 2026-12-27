package app.absentmotion.physics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random
import app.absentmotion.physics.ported.TextPhysicsSimulation as Ported

class PhonePhysicsMatchesTest {
    private fun ring(count: Int, x: Double, y: Double) = List(count) { i -> (i * 2 * PI / count).let { PVertex(cos(it) * x, sin(it) * y) } }

    private fun glyphs(random: Random, count: Int): List<TextGlyphBox> {
        var x = -count * 25.0
        return List(count) { i ->
            val width = 10.0 + random.nextInt(60)
            val top = -60.0 + random.nextInt(50) + (i / 12) * 80
            TextGlyphBox(i, x, top, x + width, top + 20.0 + random.nextInt(60)).also { x = if (i % 12 == 11) -count * 25.0 else x + width + random.nextInt(8) }
        }
    }

    private fun body(random: Random, id: Long): PhysicsBody {
        val shape = PhysicsShape.entries[random.nextInt(3)]
        val width = 60.0 + random.nextInt(400)
        val height = 40.0 + random.nextInt(260)
        val mesh = if (shape == PhysicsShape.Mesh) PhysicsMesh(listOf(ring(3 + random.nextInt(6), width / 2, height / 2), ring(4, width / 5, height).map { PVertex(it.x + width / 2, it.y) })) else null
        return PhysicsBody(id, shape, width, height, 200.0 + random.nextInt(700), 500.0 + random.nextInt(900), random.nextInt(360).toDouble(), 0, 6000, fixed = true, mesh = mesh)
    }

    private fun moving(random: Random, body: PhysicsBody): ((Double) -> PhysicsPose)? {
        if (random.nextInt(3) == 0) return null
        val reach = random.nextInt(300).toDouble()
        val turn = random.nextInt(400) - 200.0
        return { ms -> PhysicsPose(body.x + sin(ms / 300) * reach, body.y + cos(ms / 500) * reach * 0.4, body.angle + ms / 1000 * turn) }
    }

    private fun compare(seed: Int): Int {
        val random = Random(seed)
        val letters = glyphs(random, 1 + random.nextInt(if (seed % 10 == 0) 60 else 20))
        val start = Affine2D.fromPlace(540.0, 200.0 + random.nextInt(300), 0.0, 0.0, 0.6 + random.nextDouble(), 0.6 + random.nextDouble(), if (seed % 3 == 0) random.nextInt(360).toDouble() else 0.0)
        val params = TextPhysicsParams(
            startMs = random.nextInt(400).toDouble(),
            gravity = listOf(2.0, 9.8, 30.0, 80.0)[random.nextInt(4)],
            gravityAngleDeg = if (seed % 4 == 0) random.nextInt(360).toDouble() else 90.0,
            solidUntilImpact = random.nextBoolean(),
            shatterForce = random.nextDouble() * 12,
            bounce = random.nextDouble(),
            spin = random.nextDouble() * 6,
            friction = random.nextDouble() * 1.5,
            fadeAfterImpact = random.nextInt(4) == 0,
            seed = seed,
            fixedStepSec = if (seed % 5 == 0) 1.0 / 60 else 1.0 / 120,
        )
        val collider = when (seed % 4) {
            0 -> TextPhysicsCollider.ScreenEdges(1080.0, 1920.0)
            1 -> TextPhysicsCollider.Floor(700.0 + random.nextInt(900))
            else -> body(random, 1).let { TextPhysicsCollider.BodyShape(it, moving(random, it)) }
        }
        val extras = List(random.nextInt(4)) { i ->
            body(random, 2L + i).let { TextPhysicsExtraCollider(it, moving(random, it), if (random.nextBoolean()) random.nextInt(1500).toDouble() else Double.NEGATIVE_INFINITY, if (random.nextBoolean()) 1500.0 + random.nextInt(1500) else Double.POSITIVE_INFINITY) }
        }
        val original = TextPhysicsSimulation(letters, start, params, collider, extras)
        val ported = Ported(letters, start, params, collider, extras)
        var hits = 0
        for (ms in 0..4500 step 50) {
            val a = original.sample(ms.toDouble())
            val b = ported.sample(ms.toDouble())
            assertEquals("seed $seed at $ms", a?.toList(), b?.toList())
            if (a != null && a.indices.any { it % 4 == 2 && a[it] != 0f }) hits++
        }
        return hits
    }

    @Test fun thePhonePhysicsGivesTheSameNumbersAsTheLibrary() {
        val turned = (1..400).count { compare(it) > 0 }
        assertTrue("letters turned in $turned of 400", turned > 300)
    }
}
