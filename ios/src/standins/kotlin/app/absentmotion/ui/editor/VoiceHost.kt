package app.absentmotion.ui.editor

import android.content.Desk
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.absentmotion.R
import app.absentmotion.audio.audioDeclaration
import app.absentmotion.editor.EditorState
import app.absentmotion.editor.addAudio
import app.absentmotion.model.MediaDeclaration
import app.absentmotion.platform.Speech
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.Locale

class VoiceHost(private val state: EditorState, private val scope: CoroutineScope, private val close: () -> Unit) {
    private val context = Desk.context
    private val speech = Speech(context)
    var voices by mutableStateOf<List<SpeechVoice>?>(null)
        private set
    var text by mutableStateOf(lastText)
    private var voiceId by mutableStateOf(lastVoice)
    var speed by mutableIntStateOf(lastSpeed)
    var pitch by mutableIntStateOf(lastPitch)
    var message by mutableStateOf("")
        private set
    private var job by mutableStateOf<Job?>(null)

    val busy: Boolean get() = job != null
    val maxChars: Int get() = Speech.MAX_CHARS
    val noVoices: Int get() = speech.noVoices
    val all: List<SpeechVoice> get() = voices.orEmpty()
    val languages: List<String> get() = all.map { it.language }.distinct().sortedBy { if (it == Locale.getDefault().displayName) "" else it }
    val voice: SpeechVoice? get() = all.firstOrNull { it.id == voiceId } ?: all.firstOrNull { it.language == Locale.getDefault().displayName } ?: all.firstOrNull()
    val inLanguage: List<SpeechVoice> get() = all.filter { it.language == voice?.language }

    fun start() {
        scope.launch { voices = runCatching { speech.voices() }.getOrDefault(emptyList()) }
    }

    fun stop() {
        lastText = text
        speech.close()
    }

    fun pickLanguage(i: Int) { voiceId = all.first { it.language == languages[i] }.id }

    fun pickVoice(i: Int) { voiceId = inLanguage[i].id }

    fun preview() {
        voice?.let { if (text.isNotBlank()) speech.preview(text.trim(), it, speed / 100f, pitch / 100f) }
    }

    fun act() { job?.cancel() ?: add() }

    private fun add() {
        val chosen = voice ?: return
        if (text.isBlank()) { message = context.getString(R.string.voice_type_something); return }
        message = ""
        lastText = text; lastVoice = chosen.id; lastSpeed = speed; lastPitch = pitch
        job = scope.launch {
            try {
                val uri = speech.toFile(text.trim(), chosen, speed / 100f, pitch / 100f)
                val media = checkNotNull(audioDeclaration(context, uri)) { context.getString(R.string.voice_unreadable) }
                state.addAudio(MediaDeclaration(media.node.with("title", text.trim().take(40).trim())))
                close()
            }
            catch (_: CancellationException) { message = context.getString(R.string.voice_cancelled) }
            catch (e: Exception) { message = app.absentmotion.i18n.failureText(context.getString(R.string.voice_unable), e) }
            finally { job = null }
        }
    }

    fun dismiss() {
        job?.cancel()
        close()
    }

    private companion object {
        var lastText = ""
        var lastVoice: String? = null
        var lastSpeed = 100
        var lastPitch = 100
    }
}
