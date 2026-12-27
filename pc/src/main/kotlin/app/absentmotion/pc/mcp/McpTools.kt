package app.absentmotion.pc.mcp

import android.net.Uri
import app.absentmotion.R
import app.absentmotion.audio.audioDeclaration
import app.absentmotion.desk.DeskFiles
import app.absentmotion.editor.audioLayer
import app.absentmotion.editor.imageLayer
import app.absentmotion.editor.keepCopy
import app.absentmotion.editor.rebased
import app.absentmotion.editor.unparentChildrenOf
import app.absentmotion.editor.videoLayer
import app.absentmotion.editor.withSplits
import app.absentmotion.effects.EffectCatalog
import app.absentmotion.effects.EffectDefinition
import app.absentmotion.effects.EffectParam
import app.absentmotion.export.Codec
import app.absentmotion.export.Container
import app.absentmotion.export.ExportKind
import app.absentmotion.export.Exporter
import app.absentmotion.export.MediaStoreExport
import app.absentmotion.export.VideoFrameRates
import app.absentmotion.export.VideoResolutions
import app.absentmotion.export.defaultSettings
import app.absentmotion.i18n.AppText
import app.absentmotion.library.AppSettings
import app.absentmotion.library.ProjectId
import app.absentmotion.media.imageDeclaration
import app.absentmotion.media.videoDeclaration
import app.absentmotion.model.Easing
import app.absentmotion.model.EasingCatalog
import app.absentmotion.model.Layer
import app.absentmotion.model.MediaDeclaration
import app.absentmotion.model.PropRef
import app.absentmotion.model.Scene
import app.absentmotion.model.ShapeCatalog
import app.absentmotion.model.XmlNode
import app.absentmotion.model.addEffect
import app.absentmotion.model.content
import app.absentmotion.model.copyLayers
import app.absentmotion.model.effectProperty
import app.absentmotion.model.effects
import app.absentmotion.model.formatColor
import app.absentmotion.model.formatFloats
import app.absentmotion.model.isKeyframed
import app.absentmotion.model.keyframes
import app.absentmotion.model.moveEffect
import app.absentmotion.model.parseColor
import app.absentmotion.model.pinnedPath
import app.absentmotion.model.removeEffect
import app.absentmotion.model.takesEffects
import app.absentmotion.model.trimmedTo
import app.absentmotion.model.withContent
import app.absentmotion.model.withEffect
import app.absentmotion.model.withEffectProperty
import app.absentmotion.model.withoutKeyframes
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Base64
import kotlin.math.roundToInt

private fun field(type: Any, text: String) = JSONObject().put("type", (type as? List<*>)?.let { JSONArray(it) } ?: type).put("description", text)
private fun str(text: String, options: List<String>? = null, max: Int = 4000) = field("string", text).put("maxLength", max).also { if (options != null) it.put("enum", JSONArray(options)) }
private fun int(text: String, min: Long, max: Long) = field("integer", text).put("minimum", min).put("maximum", max)
private fun num(text: String, min: Double = -1e6, max: Double = 1e6) = field("number", text).put("minimum", min).put("maximum", max)
private fun flag(text: String) = field("boolean", text)
private fun pair(text: String) = field("array", text).put("items", JSONObject().put("type", "number").put("minimum", -1e6).put("maximum", 1e6)).put("minItems", 2).put("maxItems", 2)
private fun colour(text: String) = str("$text Written as #rrggbb or #aarrggbb.", max = 9).put("pattern", "#?([0-9a-fA-F]{6}|[0-9a-fA-F]{8})")
private fun project() = str("The project id from list_projects.", max = 64).put("pattern", ProjectId.pattern)
private fun layerId() = int("The layer id from get_project.", 1, Long.MAX_VALUE / 2)
private fun ms(text: String) = int(text, 0, 86_400_000)
private fun schema(required: List<String>, vararg props: Pair<String, JSONObject>) = JSONObject().put("type", "object")
    .put("properties", JSONObject().also { o -> props.forEach { o.put(it.first, it.second) } }).put("required", JSONArray(required)).put("additionalProperties", false)

private fun JSONObject.string(key: String): String? = if (has(key)) getString(key) else null
private fun JSONObject.int(key: String): Int? = if (has(key)) getInt(key) else null
private fun JSONObject.double(key: String): Double? = if (has(key)) getDouble(key) else null
private fun JSONObject.pairAt(key: String): Pair<Float, Float>? = optJSONArray(key)?.let { it.getDouble(0).toFloat() to it.getDouble(1).toFloat() }
private fun text(value: Any) = JSONArray().put(JSONObject().put("type", "text").put("text", value.toString()))
private fun round(v: Float) = Math.round(v * 10000.0) / 10000.0
private fun argb(text: String): Int = text.removePrefix("#").let { if (it.length == 6) "ff$it" else it }.let { parseColor(it) } ?: throw ToolError("That colour is not valid.")

class McpTools(private val p: McpProjects) {
    private val catalog by lazy { EffectCatalog.read(p.context) }
    private val settings by lazy { AppSettings(p.context) }
    private val named = Regex("[A-Za-z0-9 _.-]{1,80}")

    val all: List<Tool> by lazy {
        listOf(
            Tool("list_projects", "List the projects in AbsentMotion.", schema(emptyList()), true, false) { _, _ -> list() },
            Tool("get_project", "Show a project's settings and its layers, bottom layer first.", schema(listOf("project"), "project" to project()), true, false) { a, _ -> summary(a.getString("project")) },
            Tool("create_project", "Make a new empty project.", schema(listOf("title"),
                "title" to str("The project name.", max = 120), "width" to int("Width in pixels.", 16, 8192), "height" to int("Height in pixels.", 16, 8192),
                "fps" to int("Frames per second.", 1, 120), "duration" to num("Starting length in seconds.", 0.0, 3600.0), "background" to colour("The background colour.")), false, false) { a, _ -> create(a) },
            Tool("get_layer", "Show everything about one layer: its properties, keyframes and effects.", schema(listOf("project", "layer"), "project" to project(), "layer" to layerId()), true, false) { a, _ -> describe(a) },
            Tool("add_layer", "Add a layer. Pictures, videos and sounds are copied from the file path into the project.", schema(listOf("project", "kind"),
                "project" to project(), "kind" to str("What to add.", listOf("text", "shape", "image", "video", "audio", "null")),
                "name" to str("The layer name.", max = 120), "text" to str("The words, for a text layer.", max = 20000), "shape" to str("A shape name from the app, for example Circle, Rectangle, Star or Heart.", max = 60),
                "path" to str("The full path of the file, for image, video and audio.", max = 1000), "start" to ms("Start in milliseconds. Default 0."),
                "end" to ms("End in milliseconds. Not used for video and audio."), "position" to pair("Centre as x and y in project pixels."),
                "size" to pair("Width and height in pixels, for shapes and pictures."), "color" to colour("The fill colour."), "font_size" to num("Text size in pixels.", 1.0, 5000.0),
                "count" to int("How many copies to add, up to 500. Not for image, video and audio.", 1, 500)), false, false) { a, _ -> add(a) },
            Tool("set_layer", "Change a layer. Properties with keyframes must be changed with set_keyframe.", schema(listOf("project", "layer"),
                "project" to project(), "layer" to layerId(), "name" to str("The layer name.", max = 120), "start" to ms("Start in milliseconds."), "end" to ms("End in milliseconds."),
                "position" to pair("Centre as x and y in project pixels."), "scale" to field(listOf("number", "array"), "Scale, 1 is 100 percent. One number or x and y.").put("minimum", -1000).put("maximum", 1000).put("items", JSONObject().put("type", "number").put("minimum", -1000).put("maximum", 1000)).put("minItems", 1).put("maxItems", 2),
                "rotation" to num("Rotation in degrees."), "opacity" to num("Opacity from 0 to 1.", 0.0, 1.0), "text" to str("The words, for a text layer.", max = 20000), "color" to colour("The fill colour."),
                "hidden" to flag("Hide or show the layer."), "parent" to int("The layer id of the parent, or 0 for none.", 0, Long.MAX_VALUE / 2), "order" to int("Place in the stack. 0 is the bottom.", 0, 100_000)), false, false) { a, _ -> change(a) },
            Tool("delete_layer", "Delete a layer. Its children keep their place on screen. Use undo to bring it back.", schema(listOf("project", "layer"), "project" to project(), "layer" to layerId()), false, true) { a, _ -> delete(a) },
            Tool("duplicate_layer", "Copy a layer and put the copy above it.", schema(listOf("project", "layer"), "project" to project(), "layer" to layerId()), false, false) { a, _ -> duplicate(a) },
            Tool("split_layer", "Cut a layer in two at a time.", schema(listOf("project", "layer", "time"), "project" to project(), "layer" to layerId(), "time" to ms("The cut in milliseconds.")), false, false) { a, _ -> split(a) },
            Tool("set_keyframe", "Set a value at a time and make it a keyframe. Properties are position, scale, rotation, opacity, color, or effect:<effect number>:<setting> such as effect:0:radius.", schema(listOf("project", "layer", "property", "time", "value"),
                "project" to project(), "layer" to layerId(), "property" to str("The property.", max = 100), "time" to ms("The time in milliseconds."),
                "value" to field(listOf("number", "string", "boolean", "array"), "The value. Numbers, [x, y], a colour text, true or false, depending on the property.").put("items", JSONObject().put("type", "number").put("minimum", -1e9).put("maximum", 1e9)).put("minItems", 1).put("maxItems", 3),
                "easing" to str("How the move into this keyframe runs.", listOf("linear", "ease_in", "ease_out", "ease_in_out", "bounce", "elastic", "step"))), false, false) { a, _ -> keyframe(a) },
            Tool("delete_keyframes", "Remove the keyframes of one property, or of every property of the layer. The value at the layer start stays.", schema(listOf("project", "layer"),
                "project" to project(), "layer" to layerId(), "property" to str("The property, as in set_keyframe. Leave out to remove all.", max = 100)), false, true) { a, _ -> unkey(a) },
            Tool("list_effects", "Find effects by words or by category.", schema(emptyList(),
                "search" to str("Words that describe the look, for example glow or old film.", max = 100), "category" to str("An effect category.", EffectCatalog.Categories.keys.toList()),
                "limit" to int("How many to show. Default 30.", 1, 100)), true, false) { a, _ -> findEffects(a) },
            Tool("describe_effect", "Show an effect's settings with their ranges and default values.", schema(listOf("effect"), "effect" to str("The effect id from list_effects.", max = 100)), true, false) { a, _ -> effectInfo(a) },
            Tool("add_effect", "Put an effect on a layer.", schema(listOf("project", "layer", "effect"), "project" to project(), "layer" to layerId(), "effect" to str("The effect id.", max = 100),
                "values" to field("object", "Setting values by setting id, as in describe_effect.").put("additionalProperties", true)), false, false) { a, _ -> attachEffect(a) },
            Tool("set_effect", "Change an effect's values, its place in the effect list, or hide it.", schema(listOf("project", "layer", "index"), "project" to project(), "layer" to layerId(),
                "index" to int("The effect number on the layer, starting at 0.", 0, 10_000), "values" to field("object", "Setting values by setting id.").put("additionalProperties", true),
                "order" to int("The new effect number.", 0, 10_000), "hidden" to flag("Hide or show the effect.")), false, false) { a, _ -> setEffect(a) },
            Tool("remove_effect", "Take an effect off a layer.", schema(listOf("project", "layer", "index"), "project" to project(), "layer" to layerId(), "index" to int("The effect number on the layer, starting at 0.", 0, 10_000)), false, true) { a, _ -> detachEffect(a) },
            Tool("render_frame", "Draw one frame with the real engine and return it as a picture.", schema(listOf("project", "time"), "project" to project(), "time" to ms("The time in milliseconds."),
                "max_side" to int("The longest side in pixels. Default 960.", 16, 1280)), true, false) { a, _ -> render(a) },
            Tool("undo", "Undo the last change this server made to a project. Up to 50 steps are kept while the server runs.", schema(listOf("project"), "project" to project()), false, true) { a, _ -> undo(a) },
            Tool("add_marker", "Add a marker to the timeline.", schema(listOf("project", "time"), "project" to project(), "time" to ms("The time in milliseconds."), "beat" to flag("Make it a beat marker.")), false, false) { a, _ -> marker(a) },
            Tool("export_video", "Export the project as a video into the AbsentMotion export folder and return the path.", schema(listOf("project"), "project" to project(),
                "name" to str("The file name without the ending.", max = 80), "resolution" to int("Short side in pixels, one of ${VideoResolutions.joinToString { "${it.shortSide}" }}.", 100, 4320),
                "fps" to int("Frames per second, one of ${VideoFrameRates.joinToString()}.", 1, 120), "format" to str("The file type.", listOf("mp4", "mov", "webm"))), false, false, slow = true) { a, c -> export(a, c) },
        )
    }

    private fun layer(scene: Scene, a: JSONObject): Layer = a.getLong("layer").let { id -> scene.layer(id) ?: throw ToolError("There is no layer with the id $id in this project.") }

    private fun kind(layer: Layer): String = when {
        layer.kind == "nullobj" -> "null"
        layer.kind == "embedScene" -> "group"
        layer.kind == "shape" && layer.node["fillVideo"] != null -> "video"
        layer.kind == "shape" && layer.node["fillImage"] != null && layer.node["s"] == ".rect" -> "image"
        else -> layer.kind
    }

    private fun friendly(name: String, raw: String, kind: String? = null): Any {
        val parts = raw.split(',').map { it.trim().toFloatOrNull() }
        return when {
            kind == "switch" -> raw == "true"
            kind == "choice" -> parts.firstOrNull()?.roundToInt() ?: raw
            kind == "text" || kind == "color" -> raw
            parts.isEmpty() || parts.any { it == null || !it.isFinite() } -> raw
            name == "rotation" -> round(-parts[0]!!)
            parts.size == 1 -> round(parts[0]!!)
            else -> JSONArray(parts.map { round(it!!) })
        }
    }

    private fun property(layer: Layer, node: XmlNode, name: String, kind: String? = null): JSONObject = JSONObject().also { o ->
        if (node.isKeyframed) o.put("keyframes", JSONArray(node.keyframes.map { k ->
            JSONObject().put("time", layer.timeOf(k.t)).put("value", friendly(name, k.v, kind)).also { j -> k.e?.let { j.put("easing", it) } }
        })) else o.put("value", friendly(name, node["value"].orEmpty(), kind))
    }

    private fun summary(id: String): JSONArray {
        val scene = p.scene(id)
        val layers = scene.layers
        return text(JSONObject().put("id", id).put("title", scene.title).put("width", scene.width).put("height", scene.height).put("fps", scene.fps)
            .put("duration", scene.totalTime).put("background", formatColor(scene.bgColor)).put("markers", JSONArray(scene.bookmarks))
            .put("layers", JSONArray(layers.take(5000).mapIndexed { i, l ->
                JSONObject().put("id", l.id).put("name", l.label.ifBlank { l.kind }).put("kind", kind(l)).put("order", i).put("start", l.startTime).put("end", l.endTime).put("hidden", l.hidden)
                    .put("parent", l.node["parent"]?.toLongOrNull() ?: 0).put("effects", JSONArray(l.effects.map { it["id"] }))
            })).put("truncated", layers.size > 5000))
    }

    private fun list(): JSONArray = text(JSONArray(p.store.list().take(2000).map {
        JSONObject().put("id", it.id).put("title", it.title).put("width", it.width).put("height", it.height).put("fps", it.fps).put("duration", it.durationMs).put("modified", it.modified).put("element", it.isElement)
    }))

    private fun create(a: JSONObject): JSONArray {
        val fps = a.int("fps") ?: 30
        var scene = Scene.create(a.getString("title").ifBlank { "Project" }, a.int("width") ?: 1080, a.int("height") ?: 1920, fps, a.string("background")?.let(::argb) ?: 0xFF000000.toInt())
        a.double("duration")?.let { scene = Scene(scene.node.with("totalTime", "${(it * 1000).roundToInt()}")) }
        val id = p.store.create(scene)
        return text(JSONObject().put("id", id))
    }

    private fun describe(a: JSONObject): JSONArray {
        val scene = p.scene(a.getString("project"))
        val l = layer(scene, a)
        val transform = JSONObject()
        l.node.child("transform")?.children?.forEach { transform.put(if (it.name == "location") "position" else it.name, property(l, it, it.name)) }
        val properties = JSONObject()
        l.node.children.filter { it.name == "property" }.forEach { properties.put(it["name"].orEmpty(), property(l, it, it["name"].orEmpty())) }
        l.node.child("fillColor")?.let { properties.put("color", property(l, it, "fillColor", "color")) }
        val o = JSONObject().put("id", l.id).put("name", l.label.ifBlank { l.kind }).put("kind", kind(l)).put("start", l.startTime).put("end", l.endTime).put("hidden", l.hidden)
            .put("parent", l.node["parent"]?.toLongOrNull() ?: 0).put("order", scene.layers.indexOfFirst { it.id == l.id }).put("transform", transform).put("properties", properties)
        if (l.kind == "text") o.put("text", l.content).put("font", l.node["font"]).put("font_size", l.node["size"]?.toFloatOrNull())
        l.node["s"]?.let { o.put("shape", it) }
        o.put("effects", JSONArray(l.effects.mapIndexed { i, e ->
            val definition = catalog.find(e["id"].orEmpty())
            val values = JSONObject()
            e.children.filter { it.name == "property" }.forEach { n -> values.put(n["name"].orEmpty(), property(l, n, n["name"].orEmpty(), definition?.params?.firstOrNull { it.id == n["name"] }?.kind)) }
            JSONObject().put("index", i).put("id", e["id"]).put("name", definition?.name ?: e["name"] ?: e["id"]).put("hidden", e["hidden"] == "true").put("values", values)
        }))
        return text(o)
    }

    private fun shapeNamed(name: String) = ShapeCatalog.all.firstOrNull { it.name.equals(name, true) }
        ?: throw ToolError("There is no shape called $name. Shapes: ${ShapeCatalog.all.joinToString { it.name }}.")

    private fun importMedia(id: String, kind: String, path: String): MediaDeclaration {
        p.assertClosed(id)
        val file = File(path).takeIf { it.isAbsolute }?.let { runCatching { it.canonicalFile }.getOrNull() } ?: throw ToolError("Give the full path of the file.")
        if (!file.isFile) throw ToolError("There is no file at that path.")
        val ext = file.extension.lowercase()
        val allowed = when (kind) { "image" -> setOf("png", "jpg", "jpeg", "webp", "bmp"); "video" -> DeskFiles.videoExtensions; else -> DeskFiles.soundExtensions }
        if (ext !in allowed) throw ToolError("A .$ext file cannot be added as $kind. Use one of: ${allowed.sorted().joinToString()}.")
        if (file.length() > (if (kind == "image") 256L shl 20 else 8L shl 30)) throw ToolError("That file is too big.")
        val uri = Uri.fromFile(file)
        val found = runBlocking { when (kind) { "image" -> imageDeclaration(p.context, uri); "video" -> videoDeclaration(p.context, uri); else -> audioDeclaration(p.context, uri) } }
            ?.takeIf { kind != "audio" || it.duration > 0 } ?: throw ToolError("AbsentMotion cannot read that file.")
        val kept = runBlocking { keepCopy(p.context, settings, p.store, id, found, null, always = true) }
        if (!p.store.inMediaFolder(kept.uri)) throw ToolError("The file could not be copied into the project.")
        return kept
    }

    private fun add(a: JSONObject): JSONArray {
        val id = a.getString("project")
        val kind = a.getString("kind")
        val before = p.scene(id)
        p.assertClosed(id)
        val count = a.int("count") ?: 1
        if (count > 1 && kind in setOf("image", "video", "audio")) throw ToolError("count is only for text, shape and null layers.")
        if (before.layers.size + count > MAX_LAYERS) throw ToolError("A project can hold $MAX_LAYERS layers.")
        if ((kind == "video" || kind == "audio") && a.has("end")) throw ToolError("end is not used for video and audio. Use set_layer afterwards.")
        val start = a.int("start") ?: 0
        val frame = before.frameAt(start)
        val end = a.int("end") ?: before.totalTime.takeIf { it > start } ?: before.endTimeFor(frame, settings.defaultLayerDuration * 1000)
        if (end <= start) throw ToolError("end must be after start.")
        val centre = a.pairAt("position") ?: (before.width / 2f to before.height / 2f)
        val size = a.pairAt("size")
        val fillColor = a.string("color")?.let(::argb)
        val media = if (kind in setOf("image", "video", "audio")) importMedia(id, kind, a.string("path") ?: throw ToolError("path is needed for $kind layers.")) else null
        fun label(i: Int, base: String) = a.string("name")?.let { if (count > 1) "$it ${i + 1}" else it } ?: if (count > 1) "$base ${i + 1}" else base
        fun timed(layer: Layer) = layer.copy(node = layer.node.with("startTime", "${before.frameStart(frame)}").with("endTime", "$end"))
        val layers = (0 until count).map { i ->
            when (kind) {
                "text" -> Layer(XmlNode("text", linkedMapOf("id" to "${Layer.newId()}", "label" to label(i, "Text"), "startTime" to "$start", "endTime" to "$end", "fillType" to "color", "mediaFillMode" to "fill",
                    "size" to formatFloats(floatArrayOf(a.double("font_size")?.toFloat() ?: 72f)), "font" to "googlefonts?name=Roboto&weight=400", "wrapWidth" to "${(before.width * 0.9).toInt()}", "align" to "center", "textMetrics" to "pixel")))
                    .withTransform("location", centre.first, centre.second, 0f).withFill("color", fillColor ?: 0xFFFFFFFF.toInt()).withContent(a.string("text").orEmpty())
                "shape" -> {
                    ShapeCatalog.load(p.context)
                    val def = shapeNamed(a.string("shape") ?: "Rectangle")
                    val fill = formatColor(fillColor ?: 0xFFFFFFFF.toInt())
                    val attrs = linkedMapOf("id" to "${Layer.newId()}", "label" to label(i, def.name), "startTime" to "$start", "endTime" to "$end", "fillType" to def.fillType, "mediaFillMode" to "fill")
                    if (def.id.isNotEmpty()) attrs["s"] = def.id
                    if (def.outline.isNotEmpty()) attrs["outlineShape"] = def.outline
                    val shape = Layer(XmlNode("shape", attrs, listOf(XmlNode("fillColor", mapOf("value" to fill))) + def.children.map { if (it.name == "path-stroke") it.withChild("color", XmlNode("color", mapOf("value" to fill))) else it }))
                        .withTransform("location", centre.first, centre.second, 0f)
                    if (size != null && def.children.any { it.name == "property" && it["name"] == "size" }) shape.withProp("size", "vec2", size.first / 2f, size.second / 2f) else shape
                }
                "null" -> Layer(XmlNode("nullobj", linkedMapOf("id" to "${Layer.newId()}", "label" to label(i, "Null"), "startTime" to "$start", "endTime" to "$end"))).withTransform("location", centre.first, centre.second, 0f)
                else -> {
                    val made = when (kind) { "image" -> before.imageLayer(media!!, frame, 1); "video" -> before.videoLayer(media!!, frame); else -> before.audioLayer(media!!, frame) } ?: throw ToolError("AbsentMotion cannot use that file.")
                    var m = if (kind == "image") timed(made) else made
                    if (kind != "audio") a.pairAt("position")?.let { m = m.withTransform("location", it.first, it.second, 0f) }
                    if (kind != "audio" && size != null) m = m.withProp("size", "vec2", size.first / 2f, size.second / 2f)
                    a.string("name")?.let { m = m.withLabel(it) }
                    m
                }
            }
        }
        val added = ArrayList<Long>()
        p.edit(id) { scene ->
            val known = scene.layers.map { it.id }.toSet()
            layers.fold(scene) { s, l -> s.add(l, listOfNotNull(media)) }.also { s -> added += s.layers.map { it.id }.filter { it !in known } }
        }
        return text(JSONObject().put("layers", JSONArray(added)))
    }

    private fun still(layer: Layer, ref: PropRef, what: String) {
        if (layer.element(ref)?.isKeyframed == true) throw ToolError("The $what of this layer has keyframes. Use set_keyframe, or delete_keyframes first.")
    }

    private fun change(a: JSONObject): JSONArray {
        val id = a.getString("project")
        val layerId = a.getLong("layer")
        p.edit(id) { scene ->
            val l0 = layer(scene, a)
            var s = scene
            s = s.update(layerId) { cur ->
                var l = cur
                if (a.has("name")) l = l.withLabel(a.getString("name"))
                if (a.has("hidden")) l = l.withHidden(a.getBoolean("hidden"))
                if (a.has("start") || a.has("end")) {
                    val start = a.int("start") ?: l.startTime
                    val end = a.int("end") ?: if (a.has("start")) l.endTime + (start - l.startTime) else l.endTime
                    if (end < start) throw ToolError("end must not be before start.")
                    l = if (!a.has("end")) s.movedClip(l, start) else l.trimmedTo(start, end)
                }
                a.pairAt("position")?.let { still(l, PropRef.Location, "position"); l = l.withTransform("location", it.first, it.second, l.location.getOrElse(2) { 0f }) }
                a.opt("scale")?.let { v ->
                    still(l, PropRef.Scale, "scale")
                    val x = if (v is JSONArray) v.getDouble(0).toFloat() else (v as Number).toFloat()
                    l = l.withTransform("scale", x, if (v is JSONArray && v.length() > 1) v.getDouble(1).toFloat() else x)
                }
                a.double("rotation")?.let { still(l, PropRef.Rotation, "rotation"); l = l.withRotation(it.toFloat()) }
                a.double("opacity")?.let { still(l, PropRef.Opacity, "opacity"); l = l.withTransform("opacity", it.toFloat()) }
                a.string("text")?.let { if (l.kind != "text") throw ToolError("Only text layers have text."); l = l.withContent(it) }
                a.string("color")?.let {
                    if (l.kind != "text" && l.kind != "shape") throw ToolError("This layer has no fill colour.")
                    still(l, PropRef.FillColor, "colour")
                    l = l.withFill("color", argb(it))
                }
                l
            }
            if (a.has("parent")) {
                val parent = a.getLong("parent").takeIf { it > 0 }
                var walk: Long? = parent
                var guard = 0
                while (walk != null && guard++ < 64) {
                    if (walk == layerId) throw ToolError("A layer cannot be its own parent.")
                    walk = (s.layer(walk) ?: throw ToolError("There is no layer with the id $walk.")).node["parent"]?.toLongOrNull()
                }
                s.layer(layerId)?.let { cur -> s.rebased(cur, parent)?.let { moved -> s = s.update(layerId) { moved } } }
            }
            if (a.has("order")) s = s.reorder(layerId, a.getInt("order"))
            if (l0.node == s.layer(layerId)?.node && s.layers.map { it.id } == scene.layers.map { it.id }) scene else s
        }
        return text(JSONObject().put("ok", true))
    }

    private fun delete(a: JSONObject): JSONArray {
        val layerId = a.getLong("layer")
        p.edit(a.getString("project")) { scene -> layer(scene, a); scene.unparentChildrenOf(setOf(layerId)).remove(layerId) }
        return text(JSONObject().put("ok", true))
    }

    private fun duplicate(a: JSONObject): JSONArray {
        var made = 0L
        p.edit(a.getString("project")) { scene ->
            val l = layer(scene, a)
            val copy = copyLayers(listOf(scene.pinnedPath(l)), preserveOutsideParents = true, newId = scene.freeLayerIds()).single().withLabel(AppText.get(R.string.edit_layer_copy_name, l.label))
            made = copy.id
            scene.addAbove(copy, l.id)
        }
        return text(JSONObject().put("layer", made))
    }

    private fun split(a: JSONObject): JSONArray {
        var made = 0L
        p.edit(a.getString("project")) { scene ->
            val l = layer(scene, a)
            val time = a.getInt("time")
            val known = scene.layers.map { it.id }.toSet()
            val next = scene.withSplits(listOf(l.id), scene.frameAt(time), time) ?: throw ToolError("The layer cannot be cut there. The time must be inside the layer, after its first frame.")
            made = next.layers.map { it.id }.firstOrNull { it !in known } ?: 0L
            next
        }
        return text(JSONObject().put("layer", made))
    }

    private fun propertyRef(name: String): PropRef = when (name) {
        "position" -> PropRef.Location
        "scale" -> PropRef.Scale
        "rotation" -> PropRef.Rotation
        "opacity" -> PropRef.Opacity
        "color" -> PropRef.FillColor
        else -> Regex("effect:(\\d{1,5}):([A-Za-z0-9_.-]{1,60})").matchEntire(name)?.let { PropRef.effect(it.groupValues[1].toInt(), it.groupValues[2]) }
            ?: throw ToolError("Unknown property $name. Use position, scale, rotation, opacity, color or effect:<number>:<setting>.")
    }

    private fun keyValue(layer: Layer, ref: PropRef, value: Any): Pair<String, String> {
        fun numbers(count: Int): List<Float> {
            val list = (value as? JSONArray)?.let { v -> List(v.length()) { (v.get(it) as? Number)?.toFloat() ?: throw ToolError("The value must be numbers.") } } ?: listOf((value as? Number)?.toFloat() ?: throw ToolError("The value must be a number."))
            if (list.size != count && !(count == 2 && list.size == 1)) throw ToolError("The value needs $count number${if (count == 1) "" else "s"}.")
            return list
        }
        return when (ref.kind) {
            PropRef.Kind.Effect -> {
                val effect = layer.effects.getOrNull(ref.effectIndex) ?: throw ToolError("The layer has no effect number ${ref.effectIndex}.")
                val param = catalog.find(effect["id"].orEmpty())?.params?.firstOrNull { it.id == ref.name } ?: throw ToolError("This effect has no setting called ${ref.name}.")
                effect.effectProperty(ref.name)?.get("value").orEmpty() to convert(param, value)
            }
            else -> when (ref.name) {
                "location" -> "0,0,0" to numbers(2).let { n -> formatFloats(floatArrayOf(n[0], n.getOrElse(1) { n[0] }, layer.location.getOrElse(2) { 0f })) }
                "scale" -> "1,1" to numbers(2).let { n -> formatFloats(floatArrayOf(n[0], n.getOrElse(1) { n[0] })) }
                "rotation" -> "0" to formatFloats(floatArrayOf(-numbers(1)[0]))
                "opacity" -> "1" to formatFloats(floatArrayOf(numbers(1)[0].coerceIn(0f, 1f)))
                else -> "#ffffffff" to formatColor(argb(value as? String ?: throw ToolError("The value must be a colour like #ff8800.")))
            }
        }
    }

    private fun easing(name: String): Easing = when (name) {
        "ease_in" -> EasingCatalog.families[0][1].easing
        "ease_out" -> EasingCatalog.families[0][2].easing
        "ease_in_out" -> EasingCatalog.families[0][3].easing
        "bounce" -> EasingCatalog.families[1][0].easing
        "elastic" -> EasingCatalog.families[1][1].easing
        "step" -> EasingCatalog.families[2][0].easing
        else -> Easing.Linear
    }

    private fun keyframe(a: JSONObject): JSONArray {
        val ref = propertyRef(a.getString("property"))
        val time = a.getInt("time")
        p.edit(a.getString("project")) { scene ->
            val l = layer(scene, a)
            if (time !in l.startTime..l.endTime) throw ToolError("The time must be inside the layer, between ${l.startTime} and ${l.endTime}.")
            val (fallback, value) = keyValue(l, ref, a.get("value"))
            scene.update(l.id, time) { cur ->
                var k = if (cur.element(ref)?.isKeyframed == true) cur else cur.withKeyframeToggled(ref, cur.element(ref)?.get("value") ?: fallback)
                k = k.withValue(ref, value)
                a.string("easing")?.let { k = k.withEasing(ref, easing(it)) }
                k
            }
        }
        return text(JSONObject().put("ok", true))
    }

    private fun unkey(a: JSONObject): JSONArray {
        var removed = 0
        p.edit(a.getString("project")) { scene ->
            val l = layer(scene, a)
            val refs = a.string("property")?.let { listOf(propertyRef(it)) } ?: buildList {
                l.node.child("transform")?.children?.forEach { add(PropRef(PropRef.Kind.Transform, it.name)) }
                l.node.children.filter { it.name == "property" }.forEach { add(PropRef.shape(it["name"].orEmpty())) }
                if (l.node.child("fillColor") != null) add(PropRef.FillColor)
                l.effects.forEachIndexed { i, e -> e.children.filter { it.name == "property" }.forEach { add(PropRef.effect(i, it["name"].orEmpty())) } }
            }
            scene.update(l.id) { cur -> refs.fold(cur) { acc, ref -> if (acc.element(ref)?.isKeyframed == true) { removed++; acc.withoutKeyframes(ref) } else acc } }
        }
        return text(JSONObject().put("removed", removed))
    }

    private fun findEffects(a: JSONObject): JSONArray {
        val search = a.string("search")
        val category = a.string("category")
        val found = (if (search != null) catalog.search(search) else catalog.listed(category)).filter { it.shortcut == null && (category == null || it.category == category) }.distinctBy { it.id }
        return text(JSONArray(found.take(a.int("limit") ?: 30).map {
            JSONObject().put("id", it.id).put("name", it.name).put("category", it.category).put("description", it.description.take(160))
        }))
    }

    private fun definition(id: String): EffectDefinition = catalog.find(id) ?: catalog.find("absent.$id") ?: throw ToolError("There is no effect with the id $id. Use list_effects to search.")

    private fun effectInfo(a: JSONObject): JSONArray {
        val d = definition(a.getString("effect"))
        return text(JSONObject().put("id", d.id).put("name", d.name).put("category", d.category).put("description", d.description)
            .put("settings", JSONArray(d.params.map { x ->
                JSONObject().put("id", x.id).put("label", x.label).put("kind", x.kind).put("default", friendly(x.id, x.default, x.kind)).also { o ->
                    if (x.kind == "float" || x.kind == "angle") { o.put("min", x.min.takeIf { it > -1e30f }).put("max", x.max.takeIf { it < 1e30f }) }
                    if (x.options.isNotEmpty()) o.put("options", JSONArray(x.options))
                    if (x.unit.isNotEmpty()) o.put("unit", x.unit)
                }
            })).put("presets", JSONArray(d.presets.map { it.name })))
    }

    private fun convert(param: EffectParam, value: Any): String {
        fun list(count: Int) = (value as? JSONArray)?.takeIf { it.length() == count }?.let { v -> List(count) { (v.get(it) as? Number)?.toFloat()?.takeIf { f -> f.isFinite() } ?: throw ToolError("${param.id} needs $count numbers.") } } ?: throw ToolError("${param.id} needs $count numbers.")
        return when (param.kind) {
            "point" -> list(2).let { formatFloats(floatArrayOf(it[0], it[1])) }
            "wheel" -> list(3).let { formatFloats(floatArrayOf(it[0].mod(360f), it[1].coerceIn(0f, 1f), it[2].coerceIn(-1f, 1f))) }
            "color" -> formatColor(argb(value as? String ?: throw ToolError("${param.id} needs a colour like #ff8800.")))
            "switch" -> (value as? Boolean ?: throw ToolError("${param.id} needs true or false.")).toString()
            "text" -> value as? String ?: throw ToolError("${param.id} needs text.")
            "choice" -> {
                val index = (value as? Number)?.toInt() ?: param.options.indexOfFirst { it.equals(value as? String, true) }
                if (index !in param.options.indices) throw ToolError("${param.id} must be one of: ${param.options.joinToString { "\"$it\"" }}.")
                formatFloats(floatArrayOf(index.toFloat()))
            }
            else -> formatFloats(floatArrayOf(((value as? Number)?.toFloat()?.takeIf { it.isFinite() } ?: throw ToolError("${param.id} needs a number.")).coerceIn(param.min, param.max)))
        }
    }

    private fun withValues(definition: EffectDefinition, node: XmlNode, values: JSONObject?): XmlNode = values?.keys()?.asSequence()?.toList().orEmpty().fold(node) { acc, key ->
        val param = definition.params.firstOrNull { it.id == key } ?: throw ToolError("${definition.name} has no setting called $key. Settings: ${definition.params.joinToString { it.id }}.")
        if (acc.effectProperty(key)?.isKeyframed == true) throw ToolError("$key has keyframes. Use set_keyframe, or delete_keyframes first.")
        acc.withEffectProperty(key, param.type, convert(param, values!!.get(key)), 0f, 0f..0f)
    }

    private fun attachEffect(a: JSONObject): JSONArray {
        val d = definition(a.getString("effect"))
        var index = 0
        p.edit(a.getString("project")) { scene ->
            val l = layer(scene, a)
            if (!l.takesEffects) throw ToolError("This kind of layer takes no effects.")
            val node = withValues(d, d.instance(), a.optJSONObject("values"))
            index = l.effects.size
            scene.update(l.id) { it.addEffect(node) }
        }
        return text(JSONObject().put("index", index))
    }

    private fun setEffect(a: JSONObject): JSONArray {
        val index = a.getInt("index")
        p.edit(a.getString("project")) { scene ->
            val l = layer(scene, a)
            val effect = l.effects.getOrNull(index) ?: throw ToolError("The layer has no effect number $index.")
            val d = definition(effect["id"].orEmpty())
            val order = a.int("order")
            if (order != null && order !in l.effects.indices) throw ToolError("order must be between 0 and ${l.effects.size - 1}.")
            scene.update(l.id) { cur ->
                var k = cur.withEffect(index) { n -> withValues(d, if (a.has("hidden")) n.with("hidden", a.getBoolean("hidden").toString()) else n, a.optJSONObject("values")) }
                if (order != null) k = k.moveEffect(index, order)
                k
            }
        }
        return text(JSONObject().put("ok", true))
    }

    private fun detachEffect(a: JSONObject): JSONArray {
        val index = a.getInt("index")
        p.edit(a.getString("project")) { scene ->
            val l = layer(scene, a)
            if (index !in l.effects.indices) throw ToolError("The layer has no effect number $index.")
            scene.update(l.id) { it.removeEffect(index) }
        }
        return text(JSONObject().put("ok", true))
    }

    private fun render(a: JSONObject): JSONArray {
        val scene = p.scene(a.getString("project"))
        val time = a.getInt("time")
        if (time > scene.totalTime) throw ToolError("The project is only ${scene.totalTime} ms long.")
        val side = (a.int("max_side") ?: 960).coerceAtMost(1280)
        val scale = minOf(1.0, side.toDouble() / maxOf(scene.width, scene.height, 1))
        val w = (scene.width * scale).roundToInt().coerceAtLeast(1)
        val h = (scene.height * scale).roundToInt().coerceAtLeast(1)
        val file = File.createTempFile("mcp-frame", ".png", p.context.cacheDir)
        try {
            if (!runBlocking { p.engine.stillPng(scene, time, w, h, file) }) throw ToolError("The frame could not be drawn.")
            return JSONArray().put(JSONObject().put("type", "image").put("data", Base64.getEncoder().encodeToString(file.readBytes())).put("mimeType", "image/png"))
                .put(JSONObject().put("type", "text").put("text", "Frame at $time ms, ${w}x$h."))
        } finally { file.delete() }
    }

    private fun undo(a: JSONObject): JSONArray = text(JSONObject().put("left", p.undo(a.getString("project"))))

    private fun marker(a: JSONObject): JSONArray {
        var added = false
        p.edit(a.getString("project")) { scene -> scene.withBookmarks(listOf(scene.frameStart(scene.frameAt(a.getInt("time")))), a.optBoolean("beat")).also { added = it.node !== scene.node } }
        return text(JSONObject().put("added", added))
    }

    private fun export(a: JSONObject, call: Call): JSONArray {
        val scene = p.scene(a.getString("project"))
        if (scene.totalTime <= 0) throw ToolError("The project is empty. Add a layer first.")
        val resolution = a.int("resolution")
        if (resolution != null && VideoResolutions.none { it.shortSide == resolution }) throw ToolError("resolution must be one of ${VideoResolutions.joinToString { "${it.shortSide}" }}.")
        val fps = a.int("fps")
        if (fps != null && fps !in VideoFrameRates) throw ToolError("fps must be one of ${VideoFrameRates.joinToString()}.")
        val name = (a.string("name") ?: scene.title.replace(Regex("[^A-Za-z0-9 _.-]"), "").trim()).ifBlank { "Project" }
        if (!named.matches(name)) throw ToolError("The name may only have letters, numbers, spaces and _ . - and at most 80 characters.")
        val (codec, container) = when (a.string("format")) { "mov" -> Codec.H264 to Container.Mov; "webm" -> Codec.Vp9 to Container.WebM; else -> Codec.H264 to Container.Mp4 }
        val base = defaultSettings(ExportKind.Video, scene)
        val settings = base.copy(shortSide = resolution ?: base.shortSide, fps = fps ?: base.fps, codec = codec, container = container)
        val result = try {
            runBlocking {
                val job = coroutineContext[Job]
                call.onCancel = { job?.cancel() }
                Exporter(p.context, p.engine, MediaStoreExport(p.context)).export(ExportKind.Video, scene, settings, 0, name) { call.report(it) }
            }
        } catch (e: app.absentmotion.export.ExportError) {
            throw ToolError("The export failed: ${e.message}")
        }
        return text(JSONObject().put("path", result.uris.firstOrNull()?.toFile()?.absolutePath ?: result.where))
    }

    private companion object {
        const val MAX_LAYERS = 20_000
    }
}
