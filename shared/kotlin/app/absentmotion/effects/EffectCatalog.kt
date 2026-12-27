package app.absentmotion.effects

import android.graphics.ImageDecoder
import android.graphics.drawable.Drawable
import app.absentmotion.R
import app.absentmotion.i18n.currentLanguage
import app.absentmotion.platform.Context
import app.absentmotion.ui.editor.matchesSearch
import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream

val EffectCategories: List<Pair<String, String>> = EffectCatalog.Categories.toList() + (if (app.absentmotion.platform.PlatformFeatures.ai) listOf("ai" to "AI") else emptyList())

data class EffectCatalog(
    val definitions: List<EffectDefinition> = emptyList(),
    val message: String? = null,
    private val open: ((String) -> InputStream)? = null,
    val newest: Set<String> = emptySet(),
    val categoryNames: Map<String, String> = emptyMap(),
    private val addedPictures: Map<String, java.io.File> = emptyMap(),
    private val shownAddedEffects: Set<String> = emptySet(),
    internal val shownAddedCreators: Set<String> = emptySet(),
    internal val mergedPacks: Set<String> = emptySet(),
) {
    private val byId by lazy(LazyThreadSafetyMode.PUBLICATION) { definitions.associateBy { it.id } }

    fun find(id: String): EffectDefinition? = byId[id]

    fun isNew(effect: EffectDefinition): Boolean = effect.since in newest

    internal val tiles: List<EffectDefinition> by lazy(LazyThreadSafetyMode.PUBLICATION) { definitions + definitions.flatMap { it.shortcutTiles() } }

    fun listed(category: String? = null): List<EffectDefinition> = tiles.filter {
        when {
            category == null -> true
            category == AddedEffectCategory -> it.isAdded
            it.isAdded -> category == it.category && isShownInCategory(it)
            else -> it.category == category || category in it.alsoIn || (category == "new" && isNew(it))
        }
    }

    internal fun isShownInCategory(effect: EffectDefinition) = effect.category != null && effect.id in shownAddedEffects

    internal fun isPackMerged(effect: EffectDefinition) = effect.addedCreator in mergedPacks || mergedKey(effect.addedCreator, effect.category) in mergedPacks

    internal fun isMerged(effect: EffectDefinition, all: Boolean) =
        effect.isAdded && effect.category in Categories && (all || isPackMerged(effect) || isShownInCategory(effect))

    internal fun packSections(category: String, packs: Map<String, List<EffectDefinition>>, name: (String) -> String, all: Boolean): List<Pair<String, List<EffectDefinition>>> =
        packs.mapNotNull { (key, effects) -> effects.filter { it.category == category && isMerged(it, all) }.takeIf { it.isNotEmpty() }?.let { key to it } }
            .sortedWith(compareBy({ name(it.first).lowercase() }, { it.first }))

    internal fun mergePacks(store: AddedEffectStore, entries: Collection<String>, merge: Boolean): EffectCatalog =
        savePlacement(store, shownAddedEffects, shownAddedCreators, if (merge) mergedPacks + entries else mergedPacks - entries.toSet())

    internal fun placeAddedEffect(store: AddedEffectStore, id: String, show: Boolean): EffectCatalog {
        if (show && find(id)?.let { it.isAdded && it.category in Categories } != true) return this
        return savePlacement(store, if (show) shownAddedEffects + id else shownAddedEffects - id, shownAddedCreators, mergedPacks)
    }

    internal fun placeAddedCreator(store: AddedEffectStore, slug: String, show: Boolean): EffectCatalog {
        if (show && definitions.none { it.isAdded && it.addedCreator == slug }) return this
        return savePlacement(store, shownAddedEffects, if (show) shownAddedCreators + slug else shownAddedCreators - slug, mergedPacks)
    }

    internal fun clearAddedPlacement(store: AddedEffectStore, effect: EffectDefinition): EffectCatalog {
        val left = definitions.any { it.isAdded && it.addedCreator == effect.addedCreator }
        val creators = if (left) shownAddedCreators else shownAddedCreators - effect.addedCreator
        val packs = if (left) mergedPacks else mergedPacks.filterNot { it == effect.addedCreator || it.startsWith(mergedKey(effect.addedCreator, "")) }.toSet()
        return savePlacement(store, shownAddedEffects - effect.id, creators, packs)
    }

    private fun savePlacement(store: AddedEffectStore, effects: Set<String>, creators: Set<String>, packs: Set<String>): EffectCatalog {
        if (effects == shownAddedEffects && creators == shownAddedCreators && packs == mergedPacks) return this
        store.savePlacement(effects, creators, packs)
        return copy(shownAddedEffects = effects, shownAddedCreators = creators, mergedPacks = packs)
    }

    fun search(query: String): List<EffectDefinition> {
        val (named, rest) = tiles.partition { e -> matchesSearch(query, e.name) || e.aliases.any { matchesSearch(query, it) } }
        val byName = named.map { e -> Triple(e, (e.aliases + e.name).minOf { searchRank(query, it) }, e.name.lowercase()) }
            .sortedWith(compareBy({ it.second }, { it.third })).map { it.first }
        val exact = byName + rest.filter { matchesSearch(query, it.name, it.description, *it.aliases.toTypedArray()) }.sortedBy { it.name.lowercase() }
        return if (query.isBlank() || byName.isNotEmpty()) exact else (exact + describedBy(query)).distinct()
    }

    val categories: List<Pair<String, String>> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        (EffectCategories.take(Categories.size) + (if (definitions.any(::isNew)) listOf("new" to "New") else emptyList()) + EffectCategories.drop(Categories.size))
            .map { (k, v) -> k to (categoryNames[k] ?: v) }
    }

    internal fun withAdded(store: AddedEffectStore): EffectCatalog {
        val pictures = mutableMapOf<String, java.io.File>()
        val added = store.definitions().map { effect ->
            fun path(file: java.io.File, extension: String) = file.takeIf { it.isFile }?.let {
                "added/${effect.key}/${java.util.UUID.randomUUID()}.$extension".also { path -> pictures[path] = it }
            }
            effect.copy(addedPicture = path(store.picture(effect.key), "webp"), addedHero = path(store.hero(effect.key), "hero.webp"))
        }
        return copy(definitions = definitions.filterNot { it.isAdded } + added, addedPictures = pictures,
            shownAddedEffects = store.shownEffects, shownAddedCreators = store.shownCreators, mergedPacks = store.mergedPacks)
    }

    fun bytes(path: String?): ByteArray? = path?.let { p -> runCatching { (addedPictures[p]?.inputStream() ?: open?.invoke(p))?.use { it.readBytes() } }.getOrNull() }

    fun drawable(path: String?): Drawable? = bytes(path)?.let { bytes ->
        runCatching {
            if (android.os.Build.VERSION.SDK_INT >= 28) ImageDecoder.decodeDrawable(ImageDecoder.createSource(java.nio.ByteBuffer.wrap(bytes)))
            else android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.let { android.graphics.drawable.BitmapDrawable(null, it) }
        }.getOrNull()
    }

    fun givePictures(take: (String, ByteArray) -> Unit) = definitions.flatMap { it.pictureFiles }.distinct().forEach { name -> bytes(name)?.let { take(name, it) } }

    fun loadInto(load: (String) -> String): EffectCatalog {
        val status = definitions.associate { it.id to load(it.runtimeXml()).substringBefore('\n') }
        return copy(definitions = definitions.map { it.copy(status = status.getValue(it.id)) })
    }

    fun withStatus(status: (EffectDefinition) -> String): EffectCatalog =
        copy(definitions = definitions.map { it.copy(status = status(it).substringBefore('\n')) })

    fun withRuntimeStatusFrom(previous: EffectCatalog): EffectCatalog {
        if (message != null && previous.definitions.isNotEmpty()) return previous
        val status = previous.definitions.associate { it.id to it.status }
        return copy(definitions = definitions.filterNot { it.isAdded }.map { it.copy(status = status[it.id] ?: it.status) } +
            previous.definitions.filter { it.isAdded }, addedPictures = previous.addedPictures,
            shownAddedEffects = previous.shownAddedEffects, shownAddedCreators = previous.shownAddedCreators, mergedPacks = previous.mergedPacks)
    }

    companion object {
        internal fun mergedKey(slug: String, category: String?) = "$slug|$category"

        val Categories = linkedMapOf("color" to "Color & Light", "drawing" to "Drawing & Edge", "blur" to "Blur", "distort" to "Distortion/Warp",
            "procedural" to "Procedural", "3d" to "3D", "move" to "Move/Transform", "repeat" to "Repeat", "key" to "Matte/Mask/Key",
            "opacity" to "Opacity/Visibility", "text" to "Text", "other" to "Other")

        private var ownEffects: Pair<String, EffectCatalog>? = null

        private fun own(context: Context, tag: String): EffectCatalog = synchronized(this) {
            ownEffects?.takeIf { it.first == tag }?.second ?: run {
                app.absentmotion.i18n.LanguagePacks.prepare(context, tag)
                parse(tag) { app.absentmotion.i18n.LanguagePacks.open(context, tag, "effects/$it") }.also { if (it.message == null) ownEffects = tag to it }
            }
        }

        fun read(context: Context): EffectCatalog =
            own(context.applicationContext, currentLanguage(context).tag)
                .let { if (it.message != null) it.copy(message = context.getString(R.string.effects_not_loaded)) else it }
                .withAdded(AddedEffectStore(context))

        fun parse(language: String = "en", open: (String) -> InputStream): EffectCatalog = runCatching {
            fun text(path: String) = open(path).bufferedReader().use { it.readText() }
            val keys = JSONArray(text("index.json"))
            val definitions = List(keys.length()) { keys.getString(it) }.mapNotNull { key ->
                if (!app.absentmotion.platform.PlatformFeatures.physics && key == "textphysics") return@mapNotNull null
                runCatching { EffectDefinition.parse(JSONObject(text("$key.json")), ownImages = true) }.getOrNull()
            }
            val releases = runCatching { JSONArray(text("releases.json")).let { a -> List(a.length()) { a.getString(it) } } }.getOrDefault(emptyList())
            val catalog = EffectCatalog(definitions, open = open, newest = (definitions.mapNotNull { it.since } + definitions.flatMap { it.shortcuts }.mapNotNull { it.since }).let { since -> newestLine(releases + since, since) })
            if (language == "en") catalog else runCatching { catalog.translated(JSONObject(text("i18n/$language.json"))) }.getOrDefault(catalog)
        }.getOrElse { EffectCatalog(message = "The effects could not be loaded") }
    }
}

fun EffectCatalog.translated(json: JSONObject): EffectCatalog {
    val effects = json.optJSONObject("effects") ?: JSONObject()
    val names = json.optJSONObject("categories")
    return copy(
        categoryNames = names?.keys()?.asSequence()?.associateWith { names.getString(it) }.orEmpty(),
        definitions = definitions.map { d -> effects.optJSONObject(d.key)?.let(d::translated) ?: d },
    )
}

private fun EffectDefinition.translated(json: JSONObject): EffectDefinition {
    val params = json.optJSONObject("params") ?: JSONObject()
    val presetNames = json.optJSONObject("presets") ?: JSONObject()
    return copy(
        name = json.optString("name").ifBlank { name },
        description = json.optString("description").ifBlank { description },
        aliases = (json.optJSONArray("aliases")?.let { a -> List(a.length()) { a.optString(it) } }.orEmpty() + aliases + name).filter { it.isNotBlank() }.distinct(),
        params = this.params.map { p ->
            val t = params.optJSONObject(p.id) ?: return@map p
            val options = t.optJSONArray("options")?.let { a -> List(a.length()) { a.optString(it) } }
            p.copy(
                label = t.optString("label").ifBlank { p.label },
                options = if (options != null && options.size == p.options.size && options.none { it.isBlank() }) options else p.options,
            )
        },
        presets = presets.map { it.copy(name = presetNames.optString(it.slug).ifBlank { it.name }) },
        shortcuts = shortcuts.map { s ->
            json.optJSONObject("shortcuts")?.optJSONObject(s.key)?.let { t ->
                s.copy(name = t.optString("name").ifBlank { s.name }, description = t.optString("description").ifBlank { s.description })
            } ?: s
        },
    )
}

internal fun searchRank(query: String, name: String): Int {
    val q = query.trim().lowercase()
    val n = name.trim().lowercase()
    return when {
        q.isEmpty() -> 3
        n == q -> 0
        n.startsWith(q) -> 1
        n.split(' ', '-', '/', '(').any { it.startsWith(q) } -> 2
        else -> 3
    }
}

internal fun newestLine(versions: List<String>, within: List<String> = versions): Set<String> {
    fun line(version: String) = version.split('.').let { (it.getOrNull(0)?.toIntOrNull() ?: -1) to (it.getOrNull(1)?.toIntOrNull() ?: 0) }
    val top = within.map(::line).maxWithOrNull(compareBy({ it.first }, { it.second })) ?: return emptySet()
    return versions.filterTo(HashSet()) { line(it) == top }
}

internal fun usedEffectIds(root: app.absentmotion.model.XmlNode): Set<String> {
    val out = HashSet<String>()
    fun walk(node: app.absentmotion.model.XmlNode) {
        if (node.name == "effect" && node["hidden"] != "true") node["id"]?.let(out::add)
        for (child in node.children) walk(child)
    }
    walk(root)
    return out
}
