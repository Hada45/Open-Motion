package app.absentmotion.effects

import app.absentmotion.model.Keyframe
import app.absentmotion.model.XmlNode
import app.absentmotion.model.withKeyframes
import app.absentmotion.model.formatFloats
import app.absentmotion.model.valueAt
import org.json.JSONArray
import org.json.JSONObject
import java.util.Base64
import java.util.Locale

data class EffectParam(
    val id: String,
    val label: String,
    val kind: String,
    val default: String,
    val min: Float = -Float.MAX_VALUE,
    val max: Float = Float.MAX_VALUE,
    val step: Float = 0.01f,
    val percent: Boolean = false,
    val options: List<String> = emptyList(),
    val pixels: Boolean = false,
    val unit: String = "",
    val layerTime: Boolean = false,
    val after: String? = null,
    val legacyDefault: String? = null,
    val showWhen: Map<String, Set<Int>>? = null,
    val palette: Boolean = false,
    val slow: Int = 1,
    val section: String? = null,
    val header: Boolean = false,
    val slider: Pair<Float, Float>? = null,
    val drag: Float = 0f,
    val orWhen: Map<String, Set<Int>>? = null,
) {
    val type: String get() = when (kind) { "point" -> "vec2"; "wheel" -> "vec3"; "color" -> "color"; "switch" -> "bool"; "text" -> "string"; else -> "float" }
    val missingDefault: String get() = legacyDefault ?: default
    val rulerStep: Float get() = when {
        drag > 0f -> drag
        kind == "angle" -> maxOf(step, 1f)
        else -> step / slow
    }

    fun format(value: Any?): String = format(id, kind, value)

    companion object {
        val Kinds = setOf("float", "angle", "point", "wheel", "color", "switch", "choice", "text")

        fun format(id: String, kind: String, d: Any?): String = when (kind) {
            "point" -> (d as JSONArray).let { formatFloats(floatArrayOf(it.getDouble(0).toFloat(), it.getDouble(1).toFloat())) }
            "wheel" -> (d as JSONArray).let { a -> formatFloats(floatArrayOf(a.getDouble(0).toFloat().mod(360f), a.getDouble(1).toFloat().coerceIn(0f, 1f), a.getDouble(2).toFloat().coerceIn(-1f, 1f))) }
            "color" -> (d as String).lowercase(Locale.US).let { if (it.length == 7) "#ff" + it.drop(1) else it }
                .also { require(Regex("#[0-9a-f]{8}").matches(it)) { "$id: colour $d" } }
            "switch" -> (d == true || (d as? Number)?.toInt() == 1).toString()
            "text" -> d as String
            else -> formatFloats(floatArrayOf((d as Number).toFloat()))
        }

        fun parse(json: JSONObject): EffectParam {
            val id = json.getString("id")
            val kind = json.getString("type")
            require(kind in Kinds) { "$id: unknown type $kind" }
            val palette = json.optBoolean("palette")
            require(!palette || kind == "text") { "$id: palette needs type text" }
            val d = json.opt("default")
            val default = format(id, kind, d)
            val legacyDefault = if (json.has("legacyDefault")) format(id, kind, json.get("legacyDefault")) else null
            fun rule(name: String) = json.optJSONObject(name)?.let { o ->
                o.keys().asSequence().associateWith { key -> o.getJSONArray(key).let { a -> List(a.length()) { a.getInt(it) }.toSet() } }.takeIf { it.isNotEmpty() }
            }
            val showWhen = rule("when")
            val section = json.optString("section").takeIf { it.isNotBlank() }
            val header = json.optBoolean("header") && kind == "switch" && section != null
            if (kind == "choice") {
                val options = json.getJSONArray("options").let { a -> List(a.length()) { a.getString(it) } }
                require(options.isNotEmpty() && (d as Number).toInt() in options.indices) { "$id: choice $d" }
                return EffectParam(id, json.optString("label", id), kind, default, 0f, options.size - 1f, 1f, options = options, legacyDefault = legacyDefault, showWhen = showWhen, section = section)
            }
            val min = json.optDouble("min", -Float.MAX_VALUE.toDouble()).toFloat()
            val max = json.optDouble("max", Float.MAX_VALUE.toDouble()).toFloat()
            val s = json.opt("slider")
            val slider = (if (s is JSONArray) s.optDouble(0, Double.NaN).toFloat() to s.optDouble(1, Double.NaN).toFloat() else if (s == true) min to max else null)
                ?.takeIf { (lo, hi) -> (kind == "float" || kind == "angle") && lo > -Float.MAX_VALUE / 2 && hi < Float.MAX_VALUE / 2 && lo < hi }
            return EffectParam(id, json.optString("label", id), kind, default, min, max,
                json.optDouble("step", 0.01).toFloat(), percent = json.optBoolean("percent"), pixels = json.optBoolean("pixels"), unit = json.optString("unit"),
                layerTime = json.optBoolean("layerTime"), after = json.optString("after").takeIf { it.isNotEmpty() }, legacyDefault = legacyDefault,
                showWhen = showWhen, palette = palette, slow = json.optInt("slow", 1).coerceIn(1, 20), section = section, header = header, slider = slider,
                drag = json.optDouble("drag", 0.0).toFloat().takeIf { it.isFinite() && it > 0f } ?: 0f, orWhen = rule("orWhen"))
        }
    }
}

data class EffectPass(val target: String, val sksl: String?, val blur: String?, val downsample: Int, val condition: Pair<String, Float>?)

data class EffectShortcut(val key: String, val name: String, val description: String, val since: String? = null, val also: List<String> = emptyList())

data class EffectPreset(
    val name: String, val values: Map<String, String>, val keys: Map<String, List<Keyframe>>,
    val slug: String = name.lowercase(Locale.US).replace(Regex("[^a-z0-9]+"), "-").trim('-'),
)

internal val ModelEffects3d = setOf("absent.pagecurl", "absent.copies3d")

data class EffectDefinition(
    val id: String,
    val key: String,
    val name: String,
    val category: String?,
    val description: String,
    val params: List<EffectParam>,
    val sksl: String? = null,
    val native: Boolean = false,
    val status: String = "ok",
    val since: String? = null,
    val presets: List<EffectPreset> = emptyList(),
    val page: String = key,
    val shortcuts: List<EffectShortcut> = emptyList(),
    val shortcut: String? = null,
    val alsoIn: List<String> = emptyList(),
    val aliases: List<String> = emptyList(),
    val addedPicture: String? = null,
    val addedHero: String? = null,
    internal val addedAuthor: String = "",
    internal val addedCreator: String = "",
    internal val addedVersion: Long = 1L,
    internal val addedPack: String? = null,
    internal val addedModified: Long = 0L,
    internal val addedMoves: Boolean = false,
    val passes: List<EffectPass> = emptyList(),
    val images: Map<String, String> = emptyMap(),
    val repeat: String? = null,
    val condition: Pair<String, Float>? = null,
    val sides: String? = null,
) {
    val available: Boolean get() = status == "ok"
    val pictureFiles: List<String> get() = images.values.filter { it.endsWith(".png") }
    val isAdded: Boolean get() = id.startsWith(AddedEffectPrefix)
    val thumbnail: String get() = if (isAdded) addedPicture ?: "added/$key.webp" else "thumb/${shortcut ?: key}.webp"
    val hero: String get() = if (isAdded) addedHero ?: thumbnail else "thumb/${shortcut ?: key}.hero.avif"
    val loop: String? get() = if (isAdded) null else "thumb/${shortcut ?: key}.loop.mp4"

    fun shortcutTiles(): List<EffectDefinition> = shortcuts.map { s ->
        copy(name = s.name, description = s.description, since = s.since ?: since, shortcut = s.key, shortcuts = emptyList(), alsoIn = s.also, aliases = emptyList())
    }

    fun thumbnail(preset: EffectPreset): String = "thumb/$key.${preset.slug}.webp"

    fun instance(preset: EffectPreset?, lengthMs: Int, pages: Int = 1): XmlNode {
        val plain = instance()
        if (preset == null) return plain
        val seconds = lengthMs.coerceAtLeast(1) / 1000f
        return plain.copy(children = plain.children.map { node ->
            val keys = preset.keys[node["name"]]?.let { all -> if (key == "book3d" && pages > 1) all.takeWhile { (it.v.toFloatOrNull() ?: 0f) <= pages / 2 } else all }
            val value = preset.values[node["name"]]
            when {
                keys != null -> {
                    val fit = minOf(1f, seconds / keys.maxOf { it.t }.coerceAtLeast(1e-3f))
                    node.withKeyframes(keys.map { it.copy(t = (it.t * fit / seconds).coerceIn(0f, 1f)) })
                }
                value != null -> node.with("value", value)
                else -> node
            }
        })
    }

    fun instance(): XmlNode {
        val attrs = buildMap {
            put("id", id)
            put("hidden", "false")
            if (isAdded) {
                put("name", name)
                put("version", addedVersion.toString())
                addedPack?.let { put("pack", it) }
            }
        }
        return XmlNode("effect", attrs, params.map {
            XmlNode("property", mapOf("name" to it.id, "type" to it.type, "value" to it.default))
        })
    }

    fun bounded(param: EffectParam, seconds: Float, value: (EffectParam) -> Float): EffectParam {
        if (!param.layerTime && param.after == null) return param
        val floor = params.firstOrNull { it.id == param.after }?.let { p -> bounded(p, seconds, value).let { b -> value(p).coerceIn(b.min, b.max) } }
        val lo = maxOf(param.min, floor ?: param.min)
        return param.copy(min = lo, max = maxOf(lo, if (param.layerTime) minOf(param.max, seconds) else param.max))
    }

    fun shown(param: EffectParam, instance: XmlNode, t: Float): Boolean {
        fun fits(rule: Map<String, Set<Int>>) = rule.all { (id, values) ->
            val raw = instance.children.firstOrNull { it.name == "property" && it["name"] == id }?.valueAt(t) ?: params.firstOrNull { it.id == id }?.missingDefault
            val number = when (raw) { "true" -> 1f; "false" -> 0f; else -> raw?.toFloatOrNull() }
            number?.let { kotlin.math.round(it).toInt() } in values
        }
        return fits(param.showWhen ?: return true) || param.orWhen?.let(::fits) == true
    }

    fun runtimeXml(): String = XmlNode("effect", listOfNotNull("id" to id, sksl?.let { "sksl" to it }, sides?.let { "sides" to it }, repeat?.let { "repeat" to it },
        condition?.let { "when" to it.first }, condition?.let { "above" to it.second.toString() }).toMap(),
        params.map { XmlNode("param", mapOf("name" to it.id, "value" to it.missingDefault)) } +
            passes.map { p ->
                XmlNode("pass", listOfNotNull("target" to p.target, p.sksl?.let { "sksl" to it }, p.blur?.let { "blur" to it }, "downsample" to "${p.downsample}",
                    p.condition?.let { "when" to it.first }, p.condition?.let { "above" to it.second.toString() }).toMap())
            } +
            images.map { (name, png) -> XmlNode("image", mapOf("name" to name, (if (png.endsWith(".png")) "file" else "png") to png)) }).toXml()

    companion object {
        fun parse(json: JSONObject, ownImages: Boolean = false): EffectDefinition {
            val category = json.getString("category")
            require(category in EffectCatalog.Categories) { "${json.getString("id")}: unknown category $category" }
            return parse(json, category, ownImages)
        }

        internal fun parse(json: JSONObject, category: String?): EffectDefinition = parse(json, category, false)

        private fun parse(json: JSONObject, category: String?, ownImages: Boolean): EffectDefinition {
            val key = json.getString("id")
            val params = json.optJSONArray("params") ?: JSONArray()
            val native = json.optBoolean("native")
            val sksl = json.optString("sksl").takeIf { it.isNotBlank() }
            require(native || sksl != null) { "$key: no shader" }
            val parsed = List(params.length()) { EffectParam.parse(params.getJSONObject(it)) }
            parsed.forEachIndexed { i, p -> require(p.after == null || parsed.take(i).any { it.id == p.after }) { "$key.${p.id}: after ${p.after} is not an earlier parameter" } }
            val stages = stages(key, json, parsed, ownImages)
            val presets = json.optJSONArray("presets") ?: JSONArray()
            val shortcuts = json.optJSONArray("shortcuts") ?: JSONArray()
            val aliases = json.optJSONArray("aliases") ?: JSONArray()
            return EffectDefinition("absent.$key", key, json.optString("name", key), category, json.optString("description"),
                parsed, if (native) null else sksl, native, since = json.optString("since").takeIf { it.isNotBlank() },
                presets = List(presets.length()) { preset(key, parsed, presets.getJSONObject(it)) },
                page = json.optString("name", key).lowercase(Locale.US).replace(Regex("[^a-z0-9]"), ""),
                aliases = List(aliases.length()) { aliases.optString(it) }.filter { it.isNotBlank() },
                passes = stages.passes, images = stages.images, repeat = stages.repeat, condition = stages.condition, sides = json.optString("sides").takeIf { it.isNotBlank() },
                alsoIn = (json.optJSONArray("also") ?: JSONArray()).let { a -> List(a.length()) { a.getString(it) } }.onEach { require(it in EffectCatalog.Categories && it != category) { "$key: unknown also category $it" } },
                shortcuts = List(shortcuts.length()) { i ->
                    shortcuts.getJSONObject(i).let { s ->
                        val also = s.optJSONArray("also") ?: JSONArray()
                        EffectShortcut(s.getString("key"), s.getString("name"), s.optString("description"), s.optString("since").takeIf { it.isNotBlank() },
                            List(also.length()) { also.getString(it) }.onEach { require(it in EffectCatalog.Categories) { "$key shortcut: unknown category $it" } })
                    }
                })
        }

        private class Stages(val passes: List<EffectPass>, val images: Map<String, String>, val repeat: String?, val condition: Pair<String, Float>?)

        private fun stages(key: String, json: JSONObject, params: List<EffectParam>, ownImages: Boolean): Stages {
            val name = Regex("[A-Za-z][A-Za-z0-9_]{0,31}")
            val pngFile = Regex("[a-z0-9_-]+\\.png")
            val numbers = params.filter { it.kind == "float" || it.kind == "angle" || it.kind == "choice" || it.kind == "switch" }.map { it.id }.toSet()
            fun number(id: String) = id.also { require(it in numbers) { "$key: $it is not a number setting" } }
            fun condition(o: JSONObject?) = o?.let { number(it.getString("param")) to it.getDouble("above").toFloat() }
            val taken = mutableSetOf("image", "backdrop")
            val pictures = json.optJSONObject("images")?.let { o ->
                o.keys().asSequence().toList().associateWith { n ->
                    require(name.matches(n) && taken.add(n)) { "$key: image name $n" }
                    val source = o.getString(n)
                    if (ownImages && pngFile.matches(source)) source else source.also { require(Base64.getDecoder().decode(it).isNotEmpty()) }
                }
            }.orEmpty()
            require(pictures.size <= 8) { "$key: too many images" }
            val list = json.optJSONArray("passes") ?: JSONArray()
            require(list.length() <= 8) { "$key: too many passes" }
            val passes = List(list.length()) { i ->
                val p = list.getJSONObject(i)
                val target = p.getString("target").also { require(name.matches(it) && taken.add(it)) { "$key: pass target $it" } }
                val sksl = p.optString("sksl").takeIf { it.isNotBlank() }
                val raw = p.opt("blur")
                val blur = if (raw is Number) raw.toDouble().also { require(it.isFinite()) { "$key: pass $target blur" } }.toString() else (raw as? String)?.let(::number)
                require((sksl == null) != (blur == null) && (sksl?.toByteArray()?.size ?: 0) <= 64 * 1024) { "$key: pass $target needs one shader or blur" }
                EffectPass(target, sksl, blur, p.optInt("downsample", 1).coerceIn(1, 8), condition(p.optJSONObject("when")))
            }
            return Stages(passes, pictures, json.optString("repeat").takeIf { it.isNotBlank() }?.let(::number), condition(json.optJSONObject("when")))
        }

        private fun preset(key: String, params: List<EffectParam>, json: JSONObject): EffectPreset {
            val name = json.getString("name")
            val settings = json.getJSONObject("params")
            val values = linkedMapOf<String, String>()
            val keys = linkedMapOf<String, List<Keyframe>>()
            for (id in settings.keys()) {
                val param = params.firstOrNull { it.id == id } ?: error("$key preset $name: no parameter $id")
                val v = settings.get(id)
                val frames = (v as? JSONArray)?.takeIf { it.optJSONArray(0) != null }
                if (frames == null) values[id] = param.format(v)
                else keys[id] = List(frames.length()) { k ->
                    frames.getJSONArray(k).let { Keyframe(it.getDouble(0).toFloat(), param.format(it.get(1)), it.optString(2).takeIf(String::isNotBlank)) }
                }
            }
            return EffectPreset(name, values, keys)
        }
    }
}
