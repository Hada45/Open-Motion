package app.absentmotion.editor

import app.absentmotion.platform.Context
import app.absentmotion.audio.AUDIO_FX_TAG
import app.absentmotion.audio.GainRef
import app.absentmotion.audio.MAX_GAIN
import app.absentmotion.audio.mutes
import app.absentmotion.model.Layer
import app.absentmotion.model.MediaDeclaration
import app.absentmotion.model.Scene
import app.absentmotion.model.XmlNode
import app.absentmotion.model.formatFloats
import app.absentmotion.model.remapped

internal suspend fun EditorState.addRecording(context: Context, media: MediaDeclaration, skipMs: Int = 0, at: Int = frame): Boolean {
    val kept = keepCopy(context, media, always = true)
    if (!store.inMediaFolder(kept.uri)) return false
    addAudio(kept, skipMs, at)
    return true
}

fun Scene.audioLayer(media: MediaDeclaration, frame: Int, skipMs: Int = 0): Layer? {
    if (media.duration <= 0) return null
    val duration = (media.duration / 1000).toInt()
    val skip = skipMs.takeIf { it in 1 until duration } ?: 0
    val attrs = linkedMapOf("id" to "${Layer.newId()}", "label" to media.title,
        "startTime" to "${frameStart(frame)}", "endTime" to "${endTimeFor(frame, duration - skip)}", "src" to media.uri)
    if (skip > 0) attrs["inTime"] = "$skip"
    attrs["outTime"] = "$duration"
    attrs["mediaFillMode"] = "fill"
    return Layer(XmlNode("audio", attrs))
}

fun EditorState.addAudio(media: MediaDeclaration, skipMs: Int = 0, at: Int = landingFrame(sound = true)) {
    val layer = scene.audioLayer(media, at, skipMs) ?: return
    edit { it.add(layer, listOf(media)) }
    selectedId = layer.id; panel = EditorPanel.Tools; addOpen = false
}

fun Layer.extractedAudio(id: Long): Layer? {
    val fill = mediaFill?.takeIf { it.video && !remapped } ?: return null
    val attrs = linkedMapOf("id" to "$id")
    for (key in listOf("label", "startTime", "endTime")) node[key]?.let { attrs[key] = it }
    attrs["src"] = fill.uri
    for (key in listOf("inTime", "outTime", "loop", "loopIn", "speed", "keepPitch", "pitchMethod")) node[key]?.let { attrs[key] = it }
    attrs["mediaFillMode"] = "fill"
    return Layer(XmlNode("audio", attrs, node.children.filter { it.name == "speedMap" || it.name == "gain" && !it.mutes || it.name == AUDIO_FX_TAG }))
}

private fun Scene.muted(id: Long): Scene = update(id) { it.copy(node = it.node.withChild("gain", XmlNode("gain", mapOf("value" to formatFloats(floatArrayOf(0f)))))) }

fun EditorState.extractAudio(id: Long? = selected?.id) {
    val video = id?.let(scene::layer) ?: return
    val audio = video.extractedAudio(Layer.newId()) ?: return
    edit { it.add(audio).muted(video.id) }
    panel = EditorPanel.Tools
}

internal fun Scene.withExtracted(video: Layer, sounds: List<Pair<String, MediaDeclaration?>>): Scene {
    if (video.extractedAudio(0) == null) return this
    return sounds.asReversed().fold(this) { scene, (name, media) ->
        val node = video.extractedAudio(Layer.newId())!!.node.with("label", name)
        scene.add(Layer(if (media == null) node else node.with("src", media.uri)), listOfNotNull(media))
    }.muted(video.id)
}

fun EditorState.setGain(value: Float, key: Any? = null) =
    editSelected(key) { it.withValue(GainRef, formatFloats(floatArrayOf(value.coerceIn(0f, MAX_GAIN)))) }
