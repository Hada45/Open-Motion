package app.absentmotion.effects

import app.absentmotion.compat.EffectMigration
import app.absentmotion.export.frameTimeMs
import app.absentmotion.model.Layer
import app.absentmotion.model.Scene
import app.absentmotion.model.XmlNode
import app.absentmotion.model.exportFrame
import app.absentmotion.model.exportFrameMs
import app.absentmotion.model.layerTracks
import app.absentmotion.model.steppedMs
import app.absentmotion.model.videoTimeUs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class MoveEffectsTest {
    private val catalog = EffectCatalog.parse { File("../shared/assets/effects", it).inputStream() }

    private fun stepped(fps: XmlNode, hidden: Boolean = false) = Layer(XmlNode("shape", mapOf("id" to "3", "startTime" to "1000", "endTime" to "3000",
        "fillType" to "media", "fillVideo" to "file:///v.mp4", "inTime" to "0", "outTime" to "5000"),
        listOf(XmlNode("effect", mapOf("id" to "absent.timequant", "hidden" to "$hidden"), listOf(fps)))))

    private fun EffectParam.range() = Triple(min, max, default.toFloat())

    private fun fps(value: String) = XmlNode("property", mapOf("name" to "fps", "type" to "float", "value" to value))

    @Test fun theMoveCategoryHoldsTheMotionEffects() {
        val moves = catalog.listed("move").map { it.key }.toSet()
        assertEquals(setOf("autoshake", "quickshake", "randomdisplace", "randomjitter", "oscillate", "swing", "spin", "pulsesize",
            "stretchaxis", "offset", "rastertransform", "movealongpath", "scaleassist", "facetrack", "objecttrack", "stabilizer", "audioreact", "beatzoom", "beatshake", "beatrotate"), moves)
        assertEquals(setOf("quickshake", "stretchaxis", "offset", "rastertransform", "beatzoom", "beatshake", "beatrotate"), catalog.listed("move").filterNot { it.native && it.sksl == null }.map { it.key }.toSet())
        assertEquals("Move/Transform", EffectCatalog.Categories["move"])
    }

    @Test fun faceTrackingIsFoundAsFaceTrackingAndFaceMotion() {
        for (query in listOf("face tracking", "Face motion", "face")) assertEquals(query, "facetrack", catalog.search(query).first().key)
        val face = catalog.find("absent.facetrack")!!
        assertEquals("5.3.2", face.since)
        assertEquals(listOf(row("Zoom", "float", "1.000000", "0.1..10.0", "%"), row("Position", "point", "0.500000,0.500000", "0.0..1.0"), row("Smoothing", "float", "0.300000", "0.0..1.0", "%")), params("facetrack"))
    }

    private fun params(key: String) = catalog.find("absent.$key")!!.params.map { p ->
        listOf(p.label, p.kind, p.default, if (p.kind in setOf("float", "angle", "point")) "${p.min}..${p.max}" else p.options.joinToString("/"), p.unit + if (p.percent) "%" else "")
    }

    private fun row(label: String, kind: String, default: String, range: String = "", unit: String = "") = listOf(label, kind, default, range, unit)

    @Test fun theMoveEffectsUseAlightsParameters() {
        val wave = row("Wave", "choice", "0.000000", "Sine/Triangle")
        assertEquals(listOf(row("Magnitude", "float", "50.000000", "0.0..2000.0"), row("Frequency", "float", "2.000000", "0.0..16.0", "Hz"),
            row("Evolution", "float", "0.000000", "0.0..2000.0"), row("Seed", "float", "0.000000", "0.0..5.0"), row("Angle", "angle", "45.000000", "-3600.0..3600.0"),
            row("Slack", "float", "0.250000", "0.0..1.0", "%"), row("Z Shake", "float", "0.000000", "0.0..2000.0"),
            row("Pattern", "choice", "1.000000", "Classic/Standard"), row("Style", "choice", "0.000000", "Classic/Standard"), row("Style", "choice", "0.000000", "Classic/Standard")), params("autoshake"))
        assertEquals(listOf(row("Magnitude", "float", "50.000000", "0.0..2000.0"), row("Evolution", "float", "0.000000", "0.0..2000.0"),
            row("Seed", "float", "0.000000", "0.0..5.0"), row("Scatter", "float", "0.500000", "0.0..2.0", "%"),
            row("Speed", "float", "1.000000", "0.0..50.0"), row("Style", "choice", "1.000000", "Classic/Standard")), params("randomdisplace"))
        assertEquals(listOf(row("Angle", "angle", "45.000000", "-3600.0..3600.0"), row("Frequency", "float", "30.000000", "1.0..60.0"),
            row("Magnitude", "float", "25.000000", "1.0..2000.0"), row("Seed", "float", "0.000000", "0.0..1.0"), row("Slack", "float", "0.000000", "0.0..1.0", "%"),
            row("Z Jitter", "float", "0.000000", "0.0..2000.0")), params("randomjitter"))
        assertEquals(listOf(row("Direction", "choice", "0.000000", "Angle/Depth/Orbit"), row("Angle", "angle", "45.000000", "-3600.0..3600.0"),
            row("Frequency", "float", "2.000000", "0.0..16.0", "Hz"), row("Magnitude", "float", "25.000000", "0.0..4000.0"), wave,
            row("Phase", "float", "0.000000", "0.0..1000.0"), row("Style", "choice", "0.000000", "Classic/Standard"), row("Style", "choice", "0.000000", "Classic/Standard")), params("oscillate"))
        assertEquals(listOf(row("Frequency", "float", "2.000000", "0.1..16.0", "Hz"), row("Angle 1", "angle", "-30.000000", "-3600.0..3600.0"),
            row("Angle 2", "angle", "30.000000", "-3600.0..3600.0"), row("Phase", "float", "0.000000", "0.0..2.0"), wave,
            row("Style", "choice", "0.000000", "Classic/Standard")), params("swing"))
        assertEquals(listOf(row("RPM", "float", "60.000000", "-3600.0..3600.0"), row("Style", "choice", "0.000000", "Classic/Standard")), params("spin"))
        assertEquals(listOf(row("Frequency", "float", "2.000000", "0.0..16.0", "Hz"), row("Shrink", "float", "0.900000", "0.0..1.0"),
            row("Grow", "float", "1.100000", "1.0..2.0"), row("Starting Phase", "float", "0.000000", "0.0..2.0"), wave,
            row("Style", "choice", "0.000000", "Classic/Standard/Standard")), params("pulsesize"))
        assertEquals(listOf(row("Frequency", "float", "2.000000", "0.1..16.0", "Hz"), row("Strength", "float", "1.000000", "0.0..1.0", "%"),
            row("Starting Phase", "float", "0.000000", "0.0..2.0"), wave), params("pulseopacity"))
        assertEquals(listOf(row("Scale", "float", "1.000000", "0.01..50.0"), row("Angle", "angle", "0.000000", "-3600.0..3600.0"),
            row("Mask To Layer", "switch", "false"), row("Style", "choice", "0.000000", "Classic/Standard")), params("stretchaxis"))
        assertEquals(listOf(row("Offset", "point", "0.000000,0.000000", "-5000.0..5000.0"), row("Feather", "float", "0.000000", "0.0..1.0"),
            row("Mask To Layer", "switch", "false"), row("Style", "choice", "1.000000", "Classic/Standard")), params("offset"))
        assertEquals(listOf(row("Progress", "float", "0.000000", "0.0..1.0", "%"), row("Orientation", "angle", "0.000000", "-3600.0..3600.0"),
            row("Rotate Automatically", "switch", "true"), row("Inset/Outset", "float", "0.000000", "-500.0..500.0"),
            row("Offset", "point", "0.000000,0.000000", "-5000.0..5000.0"), row("Legacy Coordinates", "switch", "false"),
            row("Style", "choice", "1.000000", "Classic/Standard")), params("movealongpath"))
        assertEquals(listOf(row("Steps/sec", "float", "5.000000", "0.1..120.0"), row("Style", "choice", "1.000000", "Classic/Standard")), params("timequant"))
    }

    private fun older(effect: String, vararg values: Pair<String, String>) = XmlNode("effect", mapOf("id" to "absent.$effect", "hidden" to "false"),
        values.map { (name, value) -> XmlNode("property", mapOf("name" to name, "type" to "float", "value" to value)) })

    @Test fun projectsMadeWithTheFirstMoveEffectsStillLoad() {
        val migration = EffectMigration.parse(File("../shared/assets/effects/foreign.json").readText(), catalog)
        val made = listOf(
            older("autoshake", "magnitude" to "20", "rotation" to "3", "frequency" to "6", "seed" to "1"),
            older("randomdisplace", "magnitude" to "50", "speed" to "1", "seed" to "1"),
            older("randomjitter", "angle" to "10", "magnitude" to "25", "rate" to "8", "seed" to "1"),
            older("swing", "angle" to "15", "frequency" to "1", "wave" to "1", "phase" to "0.25"),
            older("spin", "speed" to "90", "direction" to "0"),
            older("pulsesize", "amount" to "0.2", "frequency" to "1", "wave" to "0", "phase" to "0.5"),
            older("stretchaxis", "angle" to "30", "amount" to "1.5"),
            older("oscillate", "angle" to "45", "frequency" to "2", "magnitude" to "25", "wave" to "0", "phase" to "0"),
            older("pulseopacity", "minimum" to "0.2", "frequency" to "1", "wave" to "1", "phase" to "0.25"),
        )
        val scene = Scene(XmlNode("scene", mapOf("width" to "100", "height" to "100", "fps" to "30", "totalTime" to "1000"),
            listOf(XmlNode("shape", mapOf("id" to "1", "startTime" to "0", "endTime" to "1000", "s" to ".rect"), made))))
        val result = migration.migrate(scene)
        val effects = result.scene.node.children.single().children
        fun values(i: Int) = effects[i].children.associate { it["name"]!! to it["value"]!!.toFloat() }
        assertEquals(mapOf("magnitude" to 20f, "frequency" to 6f, "seed" to 1f), values(0))
        assertEquals(mapOf("magnitude" to 50f, "speed" to 1f, "seed" to 1f), values(1))
        assertEquals(mapOf("angle" to 10f, "frequency" to 8f, "magnitude" to 25f, "seed" to 1f), values(2))
        assertEquals(mapOf("freq" to 2f, "angle1" to -15f, "angle2" to 15f, "phase" to 0.5f, "wave" to 1f), values(3))
        assertEquals(15f, values(4).getValue("rpm"), 1e-4f)
        assertEquals(mapOf("frequency" to 1f, "shrink" to 0.8f, "grow" to 1.2f, "phase" to 1f, "wave" to 0f), values(5).mapValues { Math.round(it.value * 1000) / 1000f })
        assertEquals(mapOf("scale" to 1.5f, "angle" to 30f), values(6))
        assertEquals(made[7], effects[7])
        assertEquals(mapOf("frequency" to 1f, "strength" to 0.8f, "phase" to 1f, "wave" to 1f), values(8).mapValues { Math.round(it.value * 1000) / 1000f })
        assertEquals(setOf("Auto-Shake: rotation"), result.dropped.toSet())
        assertTrue(result.converted.isEmpty())
        val again = migration.migrate(result.scene)
        assertEquals(result.scene.node, again.scene.node)
        assertTrue(again.dropped.isEmpty())
        val fresh = migration.migrate(Scene(XmlNode("scene", scene.node.attrs, listOf(XmlNode("shape", scene.node.children.single().attrs,
            catalog.listed("move").map { it.instance() })))))
        assertTrue(fresh.dropped.isEmpty())
        assertEquals(catalog.listed("move").map { it.instance() }, fresh.scene.node.children.single().children)
    }

    @Test fun savedSwingsKeepTheirSpeedWithAlightsFrequency() {
        val migration = EffectMigration.parse(File("../shared/assets/effects/foreign.json").readText(), catalog)
        val saved = older("swing", "frequency" to "2", "angle1" to "-20", "angle2" to "40", "phase" to "0.8", "wave" to "1")
        val scene = Scene(XmlNode("scene", mapOf("width" to "100", "height" to "100", "fps" to "30", "totalTime" to "1000"),
            listOf(XmlNode("shape", mapOf("id" to "1", "startTime" to "0", "endTime" to "1000", "s" to ".rect"), listOf(saved)))))
        val effect = migration.migrate(scene).scene.node.children.single().children.single()
        assertEquals(mapOf("freq" to 4f, "angle1" to -20f, "angle2" to 40f, "phase" to 0.8f, "wave" to 1f), effect.children.associate { it["name"]!! to it["value"]!!.toFloat() })
    }

    @Test fun aRandomDisplacementFromAlightStaysWhereAlightPutsIt() {
        val migration = EffectMigration.parse(File("../shared/assets/effects/foreign.json").readText(), catalog)
        val alight = XmlNode("effect", mapOf("id" to "com.alightcreative.effects.randomdisplace"), listOf("mag" to "80", "evolution" to "2", "seed" to "1", "scatter" to "0.5")
            .map { (name, value) -> XmlNode("property", mapOf("name" to name, "type" to "float", "value" to value)) })
        val scene = Scene(XmlNode("scene", mapOf("width" to "100", "height" to "100", "fps" to "30", "totalTime" to "1000"),
            listOf(XmlNode("shape", mapOf("id" to "1", "startTime" to "0", "endTime" to "1000", "s" to ".rect"), listOf(alight)))))
        val effect = migration.migrate(scene).scene.node.children.single().children.single()
        assertEquals("absent.randomdisplace", effect["id"])
        assertEquals(mapOf("magnitude" to 80f, "evolution" to 2f, "seed" to 1f, "scatter" to 0.5f, "speed" to 0f, "style" to 1f),
            effect.children.associate { it["name"]!! to it["value"]!!.toFloat() })
        assertEquals("1.000000", catalog.find("absent.randomdisplace")!!.instance().children.single { it["name"] == "speed" }["value"])
    }

    @Test fun oscillateMatchesTheGuide() {
        val oscillate = catalog.find("absent.oscillate")!!.params.associateBy { it.id }
        assertEquals(listOf("direction", "angle", "frequency", "magnitude", "wave", "phase", "style", "alight"), catalog.find("absent.oscillate")!!.params.map { it.id })
        assertEquals(Triple(-3600f, 3600f, 45f), oscillate.getValue("angle").range())
        assertEquals(Triple(0f, 16f, 2f), oscillate.getValue("frequency").range())
        assertEquals(Triple(0f, 4000f, 25f), oscillate.getValue("magnitude").range())
        assertEquals(listOf("Sine", "Triangle"), oscillate.getValue("wave").options)
        assertEquals(Triple(0f, 1000f, 0f), oscillate.getValue("phase").range())
        val echo = catalog.find("absent.echo")!!.params.associateBy { it.id }
        assertEquals(Triple(-60f, 60f, 0.5f), echo.getValue("seconds").range())
        assertEquals(Triple(0f, 20f, 1f), echo.getValue("count").range())
        assertEquals(listOf("Atop", "Behind"), echo.getValue("mode").options)
        assertEquals("1.000000", echo.getValue("mode").default)
    }

    @Test fun trueMotionBlurDefaultsToAHalfOpenShutterAndEightSamples() {
        val blur = catalog.find("absent.shutterblur")!!
        assertEquals(listOf("shutter", "samples"), blur.params.map { it.id })
        val params = blur.params.associateBy { it.id }
        assertEquals(Triple(0f, 360f, 180f), params.getValue("shutter").range())
        assertEquals(Triple(2f, 32f, 8f), params.getValue("samples").range())
        assertEquals(1f, params.getValue("samples").step)
    }

    @Test fun timeQuantizationStepsTheLayerTime() {
        val layer = stepped(fps("4"))
        assertEquals(listOf(1000.0, 1000.0, 1250.0, 1250.0, 1500.0, 2750.0), listOf(1000.0, 1249.0, 1250.0, 1499.9, 1500.0, 2999.0).map(layer::steppedMs))
        assertEquals(1700.0, stepped(fps("4"), hidden = true).steppedMs(1700.0), 0.0)
        assertEquals(1700.0, stepped(fps("0")).steppedMs(1700.0), 0.0)
        val keyed = XmlNode("property", mapOf("name" to "fps", "type" to "float"), listOf(
            XmlNode("kf", mapOf("t" to "0", "v" to "2")), XmlNode("kf", mapOf("t" to "0.5", "v" to "2")),
            XmlNode("kf", mapOf("t" to "0.5001", "v" to "10")), XmlNode("kf", mapOf("t" to "1", "v" to "10"))))
        assertEquals(1500.0, stepped(keyed).steppedMs(1900.0), 1e-9)
        assertEquals(2500.0, stepped(keyed).steppedMs(2550.0), 1e-9)
    }

    @Test fun standardTimeQuantizationShowsTheMiddleOfEachStepLikeAlight() {
        val style = XmlNode("property", mapOf("name" to "style", "type" to "float", "value" to "1"))
        fun standard(fps: String) = Layer(stepped(fps(fps)).node.let { n ->
            n.copy(children = n.children.map { e -> e.copy(children = e.children + style) })
        })
        val five = standard("5")
        assertEquals(listOf(1100.0, 1100.0, 1100.0, 1300.0, 1300.0, 2900.0), listOf(1000.0, 1033.0, 1200.0, 1233.0, 1400.0, 2999.0).map(five::steppedMs))
        val twelve = standard("12")
        assertEquals(1000.0 + 17.5 * 1000 / 12, twelve.steppedMs(2500.0), 1e-9)
        assertEquals(1000.0 + 0.5 * 1000 / 12, twelve.steppedMs(1000.0), 1e-9)
    }

    @Test fun timeQuantizationImportsKeyframesAndKeepsTheLegacyFallback() {
        val migration = EffectMigration.parse(File("../shared/assets/effects/foreign.json").readText(), catalog)
        val keyed = XmlNode("property", mapOf("name" to "stepsPerSecond", "type" to "float"), listOf(
            XmlNode("kf", mapOf("t" to "0", "v" to "5")), XmlNode("kf", mapOf("t" to "1", "v" to "10"))))
        val imported = XmlNode("effect", mapOf("id" to "com.alightcreative.effects.timequant"), listOf(keyed))
        val default = imported.copy(children = emptyList())
        val legacy = XmlNode("effect", mapOf("id" to "absent.timequant"))
        val shape = stepped(fps("8")).node.copy(children = listOf(imported, default, legacy))
        val scene = Scene(XmlNode("scene", mapOf("width" to "100", "height" to "100", "fps" to "30", "totalTime" to "3000"), listOf(shape)))
        val result = migration.migrate(scene)
        val effects = result.scene.node.children.single().children
        assertEquals("absent.timequant", effects[0]["id"])
        val converted = effects[0].children.first()
        assertEquals("fps", converted["name"])
        assertEquals(listOf("fps", "style"), effects[0].children.map { it["name"] })
        assertEquals(1f, effects[0].children[1]["value"]!!.toFloat(), 0f)
        assertEquals(keyed.children.map { it["t"] }, converted.children.map { it["t"] })
        assertEquals(listOf(5f, 10f), converted.children.map { it["v"]!!.toFloat() })
        assertEquals(5f, effects[1].children.first { it["name"] == "fps" }["value"]!!.toFloat(), 0f)
        assertEquals(legacy, effects[2])
        assertEquals(1375.0, Layer(shape.copy(children = listOf(effects[2]))).steppedMs(1399.0), 0.0)
        assertTrue(result.dropped.isEmpty())
        assertEquals(result.scene.node, migration.migrate(result.scene).scene.node)
    }

    @Test fun aSteppedVideoHoldsItsFrameForTheWholeStep() {
        val scene = Scene.parse("""<scene width="100" height="100" fps="30" totalTime="4000"/>""")
        val layer = stepped(fps("5"))
        val shown = (1000 until 1400 step 33).map { layer.videoTimeUs(it, scene) }
        assertEquals(setOf(shown[0]), shown.take(6).toSet())
        assertNotEquals(shown[0], shown.last())
        val plain = Layer(layer.node.copy(children = emptyList()))
        assertEquals(6, (1000 until 1200 step 33).map { plain.videoTimeUs(it, scene) }.toSet().size)
    }

    @Test fun aSixtyFpsClipAtFrameRateTwelveShowsTwelveFramesASecondInPreviewExportAndGroups() {
        fun runs(times: List<Long>) = times.zipWithNext().count { (a, b) -> a != b } + 1
        val sixty = Scene.parse("""<scene width="100" height="100" fps="60" totalTime="3000"/>""")
        val clip = Layer(stepped(fps("12")).node.with("startTime", "0").with("endTime", "2999"))
        val preview = (0 until 60).map { clip.videoTimeUs(sixty.frameStart(it), sixty) }
        assertEquals(12, runs(preview))
        assertEquals(List(12) { 5 }, preview.groupBy { it }.values.map { it.size })
        assertEquals(60, runs((0 until 60).map { Layer(clip.node.copy(children = emptyList())).videoTimeUs(sixty.frameStart(it), sixty) }))
        val thirty = Scene.parse("""<scene width="100" height="100" fps="30" totalTime="3000"/>""")
        val stamps = LongArray(300) { it * 1_000_000L / 60 }
        val exported = (0 until 60).map { clip.exportFrame(exportFrameMs(frameTimeMs(thirty, 60, it), 60), thirty, stamps, 60)!!.a }
        assertEquals(12, runs(exported))
        val nested = Scene.parse("""<scene width="100" height="100" fps="60" totalTime="3000"><embedScene id="1" startTime="0" endTime="2999">
            <effect id="absent.timequant"><property name="fps" value="12"/></effect><scene width="100" height="100" fps="60" totalTime="2999">
            <shape id="3" startTime="0" endTime="2999" fillType="media" fillVideo="file:///v.mp4" inTime="0" outTime="5000"/></scene></embedScene></scene>""")
        val track = nested.layerTracks().single()
        val inGroup = (0 until 60).map { track.layer.videoTimeUs(track.timeAt(sixty.frameStart(it).toDouble(), true)!!.ms.toInt(), track.scene) }
        assertEquals(12, runs(inGroup))
    }
}
