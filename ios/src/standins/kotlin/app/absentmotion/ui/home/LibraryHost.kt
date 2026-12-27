package app.absentmotion.ui.home

import app.absentmotion.ios.fromSwift
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.absentmotion.R
import app.absentmotion.ios.IosAppState
import app.absentmotion.ios.IosPick
import app.absentmotion.ios.picture
import app.absentmotion.ios.screenScope
import app.absentmotion.library.PresetStore
import app.absentmotion.library.SavedPreset
import app.absentmotion.library.SavedTemplate
import app.absentmotion.library.TemplateStore
import app.absentmotion.library.presetCardPicture
import app.absentmotion.media.mediaDeclaration
import app.absentmotion.model.MediaDeclaration
import app.absentmotion.model.Scene
import app.absentmotion.platform.Toast
import app.absentmotion.ui.editor.matchesSearch
import app.absentmotion.ui.export.PresetSharing
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import platform.UIKit.UIImage

class LibraryHost(private val app: IosAppState) {
    private val scope = screenScope()
    private val context = app.context
    private val templateStore = TemplateStore(context)
    private val presetStore = PresetStore(context)
    private val pictures = LinkedHashMap<String, UIImage>()
    private var loading = false

    var templates by mutableStateOf<List<SavedTemplate>?>(null)
        private set
    var presets by mutableStateOf<List<SavedPreset>?>(null)
        private set
    val revision: Int get() = PresetSharing.revision
    var preview: MediaDeclaration?
        get() = PresetPreview.media
        set(value) { PresetPreview.media = value }

    fun reload() {
        scope.launch {
            val (t, p) = withContext(Dispatchers.IO) { templateStore.list() to presetStore.list() }
            templates = t
            presets = p
        }
    }

    fun shownTemplates(query: String): List<SavedTemplate> = templates.orEmpty().filter { matchesSearch(query, it.title) }

    fun shownPresets(query: String): List<SavedPreset> = presets.orEmpty().filter { matchesSearch(query, it.title) }

    fun open(template: SavedTemplate) = app.openTemplate(template.id)

    fun project(scene: Scene) { app.scope?.launch { app.projectFromTemplate(scene) } }

    fun share(preset: SavedPreset) { PresetSharing.preset = preset }

    fun rename(id: String, name: String, template: Boolean) {
        scope.launch {
            val renamed = withContext(Dispatchers.IO) { runCatching { if (template) templateStore.rename(id, name) else presetStore.rename(id, name) }.isSuccess }
            if (!renamed) Toast.makeText(context, context.getString(R.string.template_rename_failed), Toast.LENGTH_SHORT).show()
            reload()
        }
    }

    fun delete(id: String?, template: Boolean) {
        scope.launch {
            withContext(Dispatchers.IO) { if (id == null) presetStore.deleteAll() else if (template) templateStore.delete(id) else presetStore.delete(id) }
            reload()
        }
    }

    fun ratio(scene: Scene): String? = aspectName(scene.width, scene.height)

    private suspend fun kept(key: String, make: suspend () -> UIImage?): UIImage? {
        pictures.remove(key)?.let { pictures[key] = it; return it }
        val made = withContext(Dispatchers.IO) { make() } ?: return null
        pictures[key] = made
        if (pictures.size > 64) pictures.remove(pictures.keys.first())
        return made
    }

    @Throws(Exception::class)
    suspend fun picture(template: SavedTemplate): UIImage? = fromSwift { kept("${template.id}-${template.modified}") { template.thumbnail?.let { decodeThumbnail(it)?.picture() } } }

    @Throws(Exception::class)
    suspend fun picture(preset: SavedPreset, on: MediaDeclaration?): UIImage? = fromSwift {
        kept("${preset.id}-${preset.title}-${preset.placeholder}-${on?.uri}") {
            try { decodeCommunityThumb(presetCardPicture(context, preset, app.engine, on))?.picture() } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
        }
    }

    fun backUp() { scope.launch { Toast.makeText(context, savePresets(context), Toast.LENGTH_LONG).show() } }

    fun load() = IosPick.files(listOf("*/*"), false) { uris ->
        val uri = uris.firstOrNull()
        if (uri != null && !loading) {
            loading = true
            scope.launch { try { loadPresetsReported(context, uri, ::reload) } finally { loading = false } }
        }
    }

    fun pickPreview() = IosPick.media(0, false) { uris ->
        val uri = uris.firstOrNull() ?: return@media
        scope.launch {
            val media = mediaDeclaration(context, uri)
            if (media != null) preview = media else Toast.makeText(context, context.getString(R.string.library_err_unsupported_type), Toast.LENGTH_SHORT).show()
        }
    }
}
