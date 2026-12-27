package app.absentmotion.ui.editor.effects

import app.absentmotion.ios.fromSwift
import android.content.Desk
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.drawscope.DrawScope
import app.absentmotion.R
import app.absentmotion.ai.AiAction
import app.absentmotion.ai.AiTools
import app.absentmotion.editor.EditorState
import app.absentmotion.editor.MultiSelect
import app.absentmotion.effects.EffectCatalog
import app.absentmotion.effects.EffectDefinition
import app.absentmotion.effects.PresetFavouriteStore
import app.absentmotion.audio.VoicePresets
import app.absentmotion.audio.audioEffects
import app.absentmotion.ios.IosPick
import app.absentmotion.ios.Logic
import app.absentmotion.ios.screenScope
import app.absentmotion.ui.editor.panels.Pad
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.Foundation.NSData
import platform.Foundation.create
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

class EffectBrowserHost(val state: EditorState, private val scope: CoroutineScope) {
    private val context = Desk.context
    val model = EffectBrowserModel(state, context)
    val importer = AddedEffectImport(context) { state.engine }
    val ai = AiTools(context, state, scope)
    val presetFavourites = PresetFavouriteStore.get(context)
    val packs = officialEffectPacks(context)
    val groups = officialPackGroups(packs)
    val covers = packCoverIds(packs)
    var wantRecommended by mutableStateOf(false)
    var recommended by mutableStateOf(emptyList<EffectDefinition>())
        private set
    private var creatorsFor: EffectCatalog? = null
    private var creatorsValue = emptyMap<String, List<EffectDefinition>>()
    private val logic = Logic {
        val catalog by state.engine.effects.collectAsState()
        val list = if (wantRecommended) rememberRecommended(state, catalog, state.selectedLayer, model) else emptyList()
        if (list.isNotEmpty()) model.shownRecommended[0] = list.map { it.id }
        recommended = list
    }

    fun start() { logic.start() }
    fun stop() = logic.stop()

    fun runQuick() = ai.runQuick(state.selectedLayer)

    fun pickFiles() = pickAddedEffectFiles(importer)

    val client = app.absentmotion.library.CommunityClient(context.cacheDir)

    suspend fun liveSingle(single: app.absentmotion.library.CommunityItem): app.absentmotion.library.CommunityItem =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            runCatching { client.index().items.firstOrNull { it.official && it.kind == single.kind && it.name == single.name } }.getOrNull()
        }?.let { it.copy(cover = it.cover ?: single.cover) } ?: single

    @Throws(Exception::class)
    suspend fun livePacks(group: OfficialPackGroup): List<app.absentmotion.library.CommunityItem> =
        fromSwift(kotlinx.coroutines.Dispatchers.Default) {
            val items = runCatching { client.index().items }.getOrNull().orEmpty()
            group.packs.map { fallback ->
                items.firstOrNull { it.official && it.kind == fallback.kind && it.name == fallback.name }?.let { it.copy(cover = it.cover ?: fallback.cover) } ?: fallback
            }
        }

    fun creators(catalog: EffectCatalog): Map<String, List<EffectDefinition>> {
        if (creatorsFor !== catalog) {
            creatorsValue = creatorsOf(catalog.definitions, bundleSlugMap(groups, catalog.definitions))
            creatorsFor = catalog
        }
        return creatorsValue
    }

    fun creatorName(key: String, effects: List<EffectDefinition>): String =
        creatorTitle(key, effects, groups, packs, context.getString(R.string.added_effect_other_creators))

    fun categories(catalog: EffectCatalog, creators: Map<String, List<EffectDefinition>>, hasSound: Boolean): List<Pair<String, String>> =
        browserCategories(catalog, hasSound, creatorCategories(catalog, creators, ::creatorName), context.getString(R.string.effects_category_audio), context.getString(R.string.added_effect_category))

    fun merge(catalog: EffectCatalog, effects: List<EffectDefinition>) = PackMergePlan(catalog, effects, state.settings.packsInCategories)

    fun merge(plan: PackMergePlan, key: String?) {
        scope.launch { if (key == null) plan.togglePack(importer) else plan.toggleCategory(importer, key) }
    }

    fun showCreator(slugs: List<String>, show: Boolean) { scope.launch { slugs.forEach { importer.showCreatorCategory(it, show) } } }

    fun showInCategory(id: String, show: Boolean) { scope.launch { importer.showInCategory(id, show) } }

    fun pickCommunity(file: java.io.File, item: app.absentmotion.library.CommunityItem) { scope.launch { importer.pickCommunity(file, item) } }

    fun pickCommunityBundle(title: String, packs: List<Pair<app.absentmotion.library.CommunityItem, java.io.File>>) { scope.launch { importer.pickCommunityBundle(title, packs) } }
}

fun pickAddedEffectFiles(importer: AddedEffectImport) {
    IosPick.files(listOf("*/*"), true) { uris -> screenScope().launch { importer.pick(uris) } }
}

class QuickEffectsHost(val state: EditorState) {
    private val context = Desk.context
    val model = EffectBrowserModel(state, context)
    private var key: List<Any?>? = null
    private var memo = emptyList<QuickEntry>()

    val multi: Boolean get() = MultiSelect.active && MultiSelect.ids.isNotEmpty()

    fun results(catalog: EffectCatalog, query: String): List<QuickEntry> {
        val layer = if (multi) null else state.selectedLayer
        val next = listOf(catalog, query, model.recent, model.favourites, multi, layer, layer?.audioEffects)
        if (next != key) {
            val names = catalog.categories.toMap()
            val texts = QuickTexts(
                audio = AudioOrder.associateWith { context.getString(it.label) } + VoiceOrder.filterNot { it == app.absentmotion.audio.FxKind.Voice }.associateWith { context.getString(it.label) },
                voice = VoicePresets.associateWith { context.getString(it.name) },
                ai = AiAction.entries.filter { it.offered }.associateWith { context.getString(it.title) },
                audioCategory = context.getString(R.string.effects_category_audio),
                voiceCategory = context.getString(R.string.layer_tool_voice_filters),
                addedCategory = context.getString(R.string.added_effect_category),
                aiCategory = names["ai"] ?: context.getString(R.string.ai),
                otherCategory = names["other"] ?: context.getString(R.string.sounds_unknown_folder),
            )
            memo = quickResults(catalog, query, model, multi, layer, texts)
            key = next
        }
        return memo
    }

    fun apply(entry: QuickEntry, close: () -> Unit): Boolean = applyQuick(entry, state, model, multi, context, close)
}

class ComparePad(density: Float) : Pad(density) {
    val compare = CompareState()

    init { pointer.listen { compareGestures(compare) } }

    override fun draw(scope: DrawScope) = scope.drawCompareHandle(compare.fraction)
}

@OptIn(ExperimentalForeignApi::class)
fun dataOf(bytes: ByteArray?): NSData? =
    bytes?.takeIf { it.isNotEmpty() }?.let { found -> found.usePinned { NSData.create(bytes = it.addressOf(0), length = found.size.toULong()) } }

fun app.absentmotion.effects.AddedEffectPreview.pictureData(): NSData? = dataOf(picture)

fun effectPictureData(catalog: EffectCatalog, path: String?): NSData? = dataOf(catalog.bytes(path))

fun effectMovieFile(path: String?): String? = path?.let { java.io.File(android.content.AssetManager.root(), "effects/$it") }?.takeIf { it.isFile }?.path

fun effectSettingNames(effect: EffectDefinition): List<String> = effect.settingNames()

fun similarEffects(catalog: EffectCatalog, effect: EffectDefinition): List<EffectDefinition> = catalog.similar(effect)

fun effectPackLogo(name: String): NSData? = dataOf(runCatching { Desk.context.assets.open("effect-packs/$name.png").use { it.readBytes() } }.getOrNull())
