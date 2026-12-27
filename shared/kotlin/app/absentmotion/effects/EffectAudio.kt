package app.absentmotion.effects

import android.widget.Toast
import app.absentmotion.R
import app.absentmotion.audio.AudioEnvelope
import app.absentmotion.engine.NativeEngine
import app.absentmotion.export.ExportError
import app.absentmotion.i18n.txt
import app.absentmotion.model.Scene
import app.absentmotion.model.XmlNode
import app.absentmotion.model.effectProperty
import app.absentmotion.platform.Context
import app.absentmotion.platform.Log
import kotlinx.coroutines.*

private val audioInputs = listOf("audioLevel", "audioBass", "audioMid", "audioTreble", "audioSpectrum")

internal val EffectDefinition.readsAudio: Boolean get() = key == "audioreact" || audioInputs.any { name ->
    (sksl?.contains(name) == true || passes.any { it.sksl?.contains(name) == true }) && params.none { it.id == name }
}

internal fun Scene.audioSources(ids: Set<String>): Set<Long> {
    if (ids.isEmpty()) return emptySet()
    val sources = mutableSetOf<Long>()
    fun visit(node: XmlNode) {
        if (node["hidden"] == "true") return
        if (node.name == "effect" && node["id"] in ids) {
            val source = node.effectProperty("audioSource")?.takeIf { it["type"] == "string" }
            sources += source?.get("value")?.toLongOrNull() ?: 0L
            require(sources.size <= 128)
        }
        for (child in node.children) visit(child)
    }
    visit(node)
    return sources
}

internal class EffectAudio(private val context: Context?, private val scope: CoroutineScope, private val changed: () -> Unit) {
    @Volatile private var ids = emptySet<String>()
    @Volatile private var preview = emptyMap<Long, AudioEnvelope.Track>()
    @Volatile private var job: Job? = null
    private var installed = emptyMap<Long, AudioEnvelope.Track>()
    private var engine: NativeEngine? = null
    private var failed = false

    fun catalog(catalog: EffectCatalog, scene: Scene?) {
        ids = catalog.definitions.filter { it.readsAudio }.mapTo(HashSet()) { it.id }
        update(scene)
    }

    fun update(scene: Scene?) {
        val app = context ?: return
        job?.cancel()
        job = scope.launch {
            val next = try {
                val tracks = if (scene == null) emptyMap() else AudioEnvelope.tracks(app, scene, scene.audioSources(ids), preview)
                failed = false
                tracks
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("AMAudio", "Audio analysis failed", e)
                if (!failed) withContext(Dispatchers.Main) {
                    Toast.makeText(app, app.getString(R.string.effect_audio_failed), Toast.LENGTH_LONG).show()
                }
                failed = true
                emptyMap()
            }
            ensureActive()
            if (preview != next) {
                preview = next
                changed()
            }
        }
    }

    suspend fun await() { job?.join() }

    suspend fun capture(scene: Scene): Map<Long, AudioEnvelope.Track> {
        val app = context ?: return emptyMap()
        return try {
            withContext(Dispatchers.Default) { AudioEnvelope.tracks(app, scene, scene.audioSources(ids), preview) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw ExportError(txt(R.string.effect_audio_failed), e)
        }
    }

    fun install(native: NativeEngine, tracks: Map<Long, AudioEnvelope.Track> = preview) {
        if (engine === native && installed === tracks) return
        if (engine === native && installed.isNotEmpty()) native.setAudio(0, ByteArray(0))
        for ((source, track) in tracks) native.setAudio(source, track.bytes)
        installed = tracks
        engine = native
    }

    fun restore(native: NativeEngine) = install(native, installed)
}
