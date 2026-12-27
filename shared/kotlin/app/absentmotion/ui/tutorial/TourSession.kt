package app.absentmotion.ui.tutorial

import android.content.Context
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import app.absentmotion.R
import app.absentmotion.editor.EditorState
import app.absentmotion.library.AppSettings
import app.absentmotion.library.ProjectStore
import app.absentmotion.model.Scene
import app.absentmotion.platform.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal data class TourView(
    val number: Int,
    val count: Int,
    val step: TourStep,
    val note: Int?,
    val hint: Int?,
    val targets: List<String>,
    val allowed: List<String>,
    val denied: List<String>,
    val free: Boolean,
    val canDoIt: Boolean,
) {
    val last: Boolean get() = number == count

    companion object {
        fun of(tour: Tour) = TourView(tour.index + 1, tour.steps.size, tour.step, tour.note, tour.hint(), tour.targets(), tour.allowed(), tour.denied(), tour.free(), tour.canDoIt)
    }
}

internal class TourDriver(
    private val tour: Tour,
    private val editor: EditorState,
    private val hands: TourHands,
    private val settings: AppSettings,
    internal val scope: CoroutineScope,
    private val onFinished: () -> Unit,
) {
    var view by mutableStateOf(TourView.of(tour))
        private set
    var held by mutableStateOf(false)
        private set
    val watch = GripWatch { held = it }
    private var busy = false
    private val listener: (Boolean) -> Unit = { pickerClosed(it) }

    private var notes = 0L

    fun facts(): TourFacts = tourFacts(editor, true).let { facts ->
        notes = maxOf(notes, facts.undoMark)
        facts.copy(held = held || Tutorial.pointerHeld, undoMark = notes)
    }

    private fun settle() {
        view = TourView.of(tour)
        if (tour.finished) onFinished() else if (settings.tutorialStep != tour.step.id) settings.tutorialStep = tour.step.id
    }

    fun feed(facts: TourFacts = facts()) {
        if (busy || Tutorial.tour !== tour) return
        val actions = tour.observe(facts)
        settle()
        run(actions)
    }

    private fun run(actions: List<TourAction>) {
        if (actions.isEmpty()) return
        busy = true
        scope.launch {
            try {
                for (action in actions) hands.perform(action)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("AMTutorial", "cannot do $actions", e)
            } finally {
                busy = false
            }
            feed()
        }
    }

    fun next() {
        if (busy) return
        if (app.absentmotion.ui.adaptive.deskLayout) when (tour.step.id) {
            "easing" -> editor.easingOpen = false
            "effect" -> editor.effectBrowserOpen = false
            "motion", "shake" -> editor.tutorialAnimation = null
            "export" -> editor.exportOpen = false
        }
        tour.next()
        settle()
        feed()
    }

    fun doIt() {
        if (busy) return
        val actions = tour.doIt()
        settle()
        if (actions.isEmpty()) feed() else run(actions)
    }

    fun pickerClosed(picked: Boolean) {
        if (busy) return
        val actions = tour.pickerClosed(picked)
        settle()
        run(actions)
    }

    fun listen() { Tutorial.listener = listener }

    fun stop() {
        if (Tutorial.listener === listener) Tutorial.listener = null
        Tutorial.shut = null
        watch.interrupt()
        scope.cancel()
    }
}

internal class TourMarks(view: TourView, frame: Area?, desktop: Boolean) {
    val marked: List<Mark> = if (view.free) emptyList() else view.targets.flatMap { id -> Tutorial.bounds(id).map { Mark(id, areaOf(it)) } }
    val marks: List<Area> = marked.map { it.area }
    val allowed: List<Area> = if (view.free) emptyList() else view.allowed.flatMap(Tutorial::bounds).map(::areaOf)
    val denied: List<Area> = view.denied.flatMap(Tutorial::bounds).map(::areaOf)
    val blocked: List<Area> = if (view.free) emptyList() else frame?.let { GateMath.blocked(it, allowed, denied) }.orEmpty()
    val shut: List<Area>? = if (view.free) null else if (frame == null) listOf(Area(-1e9f, -1e9f, 1e9f, 1e9f)) else blocked
    val holes: List<Area> = (marks + allowed).distinct()
    val cardHole: Area? = (if (desktop) holes else marks).let { areas ->
        if (view.step.union) areas.reduceOrNull { a, b -> Area(minOf(a.left, b.left), minOf(a.top, b.top), maxOf(a.right, b.right), maxOf(a.bottom, b.bottom)) } else marks.firstOrNull()
    }
    val passBack: Boolean = view.free || view.allowed.any { it == "back" || it == "export_close" || it == "effect_browser_close" || it.startsWith("add_") }
    val dim: Boolean = !view.free && (holes.isNotEmpty() || view.step.centred || view.targets.isNotEmpty())
    val soft: Boolean = holes.isEmpty() && !view.step.centred
}

internal fun areaOf(r: Rect) = Area(r.left, r.top, r.right, r.bottom)

internal enum class TourStage { None, Run, Paused, Offer }

internal class TourFlow(
    private val store: ProjectStore,
    private val settings: AppSettings,
    private val context: Context,
    private val scope: CoroutineScope,
    private val editor: () -> EditorState?,
    private val onOpen: (String) -> Unit,
    private val onCloseEditor: () -> Unit,
    private val onChanged: () -> Unit,
) {
    var switchTo by mutableStateOf<TourRequest?>(null)
        private set
    var afterClose by mutableStateOf<TourRequest?>(null)
        private set
    var exitAsk by mutableStateOf(false)
        private set
    var deleteAsk by mutableStateOf<String?>(null)
        private set
    var deleting by mutableStateOf<String?>(null)
        private set
    var replaced by mutableStateOf<EditorState?>(null)
        private set
    private val turn = Mutex()

    fun stage(editor: EditorState?, homeFree: Boolean): TourStage {
        val tour = Tutorial.tour
        return when {
            tour != null && editor != null && editor.projectId == settings.tutorialProject -> TourStage.Run
            tour != null && editor == null && homeFree -> TourStage.Paused
            tour == null && editor == null && homeFree && !Tutorial.offerDismissed && settings.tutorialAsk == Tutorial.ASK -> TourStage.Offer
            else -> TourStage.None
        }
    }

    private suspend fun begin(resume: Boolean, course: String) {
        val saved = settings.tutorialProject?.takeIf { resume && withContext(Dispatchers.IO) { store.exists(it) } }
        val stale = editor()?.takeIf { !resume && it.projectId == settings.tutorialProject }
        if (!resume) settings.tutorialProject?.takeIf { it != editor()?.projectId }?.let { old ->
            withContext(Dispatchers.IO) { runCatching { store.delete(old, context.getExternalFilesDir(null)?.resolve("ai")) } }
        }
        val id = saved ?: try {
            withContext(Dispatchers.IO) { store.create(Scene.create(app.absentmotion.i18n.AppText.get(R.string.tutorial_project_name), SIDE, SIDE, FPS, BLACK)) }
        } catch (e: java.io.IOException) {
            Log.w("AMTutorial", "cannot create the practice project", e)
            Toast.makeText(context, app.absentmotion.i18n.AppText.get(R.string.home_create_project_failed), Toast.LENGTH_LONG).show()
            return
        }
        settings.tutorialProject = id
        settings.tutorialAsk = Tutorial.NEVER
        Tutorial.offerDismissed = true
        val chosen = if (resume) settings.tutorialCourse ?: course else course
        settings.tutorialCourse = chosen
        Tutorial.tour = Tour(TourSteps.of(chosen), startAt = if (saved != null) settings.tutorialStep else null).also { settings.tutorialStep = it.step.id }
        if (editor()?.projectId != id) onOpen(id)
        if (stale != null) replaced = stale
    }

    suspend fun answer() {
        turn.withLock {
            val request = Tutorial.request ?: return@withLock
            Tutorial.request = null
            val open = editor()
            if (open != null && open.projectId != settings.tutorialProject) switchTo = request else begin(request.resume, request.course)
            Tutorial.request = null
        }
    }

    fun settleClose(editorOpen: Boolean) {
        val request = afterClose ?: return
        if (editorOpen) return
        afterClose = null
        scope.launch { begin(request.resume, request.course) }
    }

    suspend fun settleReplaced(openId: String?) {
        val old = replaced ?: return
        if (openId == old.projectId) return
        replaced = null
        old.saver.flush()
        withContext(app.absentmotion.library.DiskThread.dispatcher) { runCatching { store.delete(old.projectId, context.getExternalFilesDir(null)?.resolve("ai")) }.onFailure { Log.w("AMTutorial", "cannot delete the practice project", it) } }
        onChanged()
    }

    suspend fun settleDeleting(editorOpen: Boolean) {
        val id = deleting ?: return
        if (editorOpen) return
        withContext(Dispatchers.IO) { runCatching { store.delete(id, context.getExternalFilesDir(null)?.resolve("ai")) }.onFailure { Log.w("AMTutorial", "cannot delete the practice project", it) } }
        if (settings.tutorialProject == id) settings.tutorialProject = null
        deleting = null
        onChanged()
    }

    fun finish() {
        Tutorial.tour = null
        settings.tutorialStep = null
        deleteAsk = settings.tutorialProject
    }

    fun askExit() { exitAsk = true }

    fun leave() { exitAsk = false; finish() }

    fun stay() { exitAsk = false }

    fun switchYes() {
        val request = switchTo ?: return
        switchTo = null
        afterClose = request
        onCloseEditor()
    }

    fun switchNo() { switchTo = null }

    fun deleteYes() {
        val id = deleteAsk ?: return
        deleteAsk = null
        deleting = id
        if (editor()?.projectId == id) onCloseEditor()
    }

    fun deleteKeep() {
        val id = deleteAsk ?: return
        deleteAsk = null
        if (settings.tutorialProject == id) settings.tutorialProject = null
    }

    fun offerStart() = Tutorial.start(resume = false)

    fun offerLater() { Tutorial.offerDismissed = true }

    fun offerNever() {
        settings.tutorialAsk = Tutorial.NEVER
        Tutorial.offerDismissed = true
    }

    fun continueTour() = Tutorial.start(resume = true)

    private companion object {
        const val SIDE = 1080
        const val FPS = 30
        const val BLACK = 0xFF000000.toInt()
    }
}
