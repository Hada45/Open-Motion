package androidx.compose.ui.input.pointer

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.Continuation
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.createCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class PointerId(val value: Long)
enum class PointerType { Unknown, Touch, Mouse, Stylus, Eraser }
enum class PointerEventType { Unknown, Press, Release, Move, Enter, Exit, Scroll }
enum class PointerEventPass { Initial, Main, Final }
data class PointerButtons(val packed: Int)
data class PointerKeyboardModifiers(val packed: Int)

val PointerButtons.isPrimaryPressed: Boolean get() = packed and 1 != 0
val PointerButtons.isSecondaryPressed: Boolean get() = packed and 2 != 0
val PointerButtons.isTertiaryPressed: Boolean get() = packed and 4 != 0
val PointerButtons.isBackPressed: Boolean get() = packed and 8 != 0
val PointerButtons.isForwardPressed: Boolean get() = packed and 16 != 0
val PointerKeyboardModifiers.isShiftPressed: Boolean get() = packed and 1 != 0
val PointerKeyboardModifiers.isCtrlPressed: Boolean get() = packed and 2 != 0
val PointerKeyboardModifiers.isAltPressed: Boolean get() = packed and 4 != 0
val PointerKeyboardModifiers.isMetaPressed: Boolean get() = packed and 8 != 0

class HistoricalChange(val uptimeMillis: Long, val position: Offset)

class PointerInputChange(
    val id: PointerId, val uptimeMillis: Long, val position: Offset, val pressed: Boolean,
    val previousUptimeMillis: Long, val previousPosition: Offset, val previousPressed: Boolean,
    val type: PointerType = PointerType.Touch, val scrollDelta: Offset = Offset.Zero, val pressure: Float = 1f,
    val historical: List<HistoricalChange> = emptyList(),
) {
    var isConsumed = false
        private set
    fun consume() { isConsumed = true }
}

class PointerEvent(val changes: List<PointerInputChange>, val type: PointerEventType, val buttons: PointerButtons, val keyboardModifiers: PointerKeyboardModifiers)

fun PointerInputChange.changedToDown() = !isConsumed && !previousPressed && pressed
fun PointerInputChange.changedToDownIgnoreConsumed() = !previousPressed && pressed
fun PointerInputChange.changedToUp() = !isConsumed && previousPressed && !pressed
fun PointerInputChange.changedToUpIgnoreConsumed() = previousPressed && !pressed
fun PointerInputChange.positionChange(): Offset = if (isConsumed) Offset.Zero else position - previousPosition
fun PointerInputChange.positionChanged() = !isConsumed && position != previousPosition
fun PointerInputChange.positionChangedIgnoreConsumed() = position != previousPosition

class PointerEventTimeoutCancellationException(time: Long) : kotlinx.coroutines.CancellationException("Timed out waiting for $time ms")

class ViewConfiguration(density: Float) {
    val longPressTimeoutMillis = 400L
    val doubleTapTimeoutMillis = 300L
    val doubleTapMinTimeMillis = 40L
    val touchSlop = 8f * density
}

interface PointerInputScope : Density {
    val size: IntSize
    val viewConfiguration: ViewConfiguration
    suspend fun <R> awaitPointerEventScope(block: suspend AwaitPointerEventScope.() -> R): R
}

interface AwaitPointerEventScope : Density {
    val size: IntSize
    val viewConfiguration: ViewConfiguration
    val currentEvent: PointerEvent
    suspend fun awaitPointerEvent(pass: PointerEventPass = PointerEventPass.Main): PointerEvent
    suspend fun <T> withTimeout(timeMillis: Long, block: suspend AwaitPointerEventScope.() -> T): T
    suspend fun <T> withTimeoutOrNull(timeMillis: Long, block: suspend AwaitPointerEventScope.() -> T): T?
}

class PointerSource(override val density: Float, private val scope: CoroutineScope) : PointerInputScope {
    override var size by mutableStateOf(IntSize.Zero)
    override val viewConfiguration = ViewConfiguration(density)
    private val handlers = ArrayList<Handler<*>>()
    private var latest = PointerEvent(emptyList(), PointerEventType.Unknown, PointerButtons(0), PointerKeyboardModifiers(0))
    private val held = LinkedHashMap<Long, PointerInputChange>()

    fun listen(gestures: suspend PointerInputScope.() -> Unit) = scope.launch { gestures() }

    fun send(type: PointerEventType, id: Long, x: Float, y: Float, pressed: Boolean, atMs: Long, kind: PointerType, buttons: Int = 1, modifiers: Int = 0, scroll: Offset = Offset.Zero, pressure: Float = 1f) =
        send(type, listOf(Finger(id, x, y, pressed, pressure)), atMs, kind, buttons, modifiers, scroll)

    class Finger(val id: Long, val x: Float, val y: Float, val pressed: Boolean, val pressure: Float = 1f, val history: FloatArray = FloatArray(0))

    fun send(type: PointerEventType, fingers: List<Finger>, atMs: Long, kind: PointerType, buttons: Int = 1, modifiers: Int = 0, scroll: Offset = Offset.Zero): Boolean {
        val named = fingers.associateBy { it.id }
        val changes = (held.keys.filter { it !in named } + fingers.map { it.id }).map { id ->
            val last = held[id]
            val now = named[id]
            val at = if (now != null) Offset(now.x, now.y) else last!!.position
            PointerInputChange(PointerId(id), atMs, at, now?.pressed ?: last!!.pressed, last?.uptimeMillis ?: atMs, last?.position ?: at, last?.pressed ?: false, kind, scroll, now?.pressure ?: 1f,
                now?.history?.let { h -> List(h.size / 3) { HistoricalChange(h[it * 3 + 2].toLong(), Offset(h[it * 3], h[it * 3 + 1])) } } ?: emptyList())
        }.sortedBy { it.id.value }
        for (c in changes) if (c.pressed) held[c.id.value] = c else held.remove(c.id.value)
        return dispatch(PointerEvent(changes, type, PointerButtons(buttons), PointerKeyboardModifiers(modifiers)))
    }

    fun cancel(atMs: Long) {
        if (held.isEmpty()) return
        val changes = held.values.map { PointerInputChange(it.id, atMs, it.position, false, it.uptimeMillis, it.position, true, it.type).apply { consume() } }
        held.clear()
        dispatch(PointerEvent(changes, PointerEventType.Release, PointerButtons(0), PointerKeyboardModifiers(0)))
    }

    private fun dispatch(event: PointerEvent): Boolean {
        latest = event
        for (pass in PointerEventPass.entries) for (handler in handlers.toList()) handler.offer(event, pass)
        return event.changes.any { it.isConsumed }
    }

    override suspend fun <R> awaitPointerEventScope(block: suspend AwaitPointerEventScope.() -> R): R = suspendCancellableCoroutine { outside ->
        val handler = Handler(outside)
        handlers += handler
        block.createCoroutine(handler, handler).resume(Unit)
        outside.invokeOnCancellation { handler.cancel(it) }
    }

    private inner class Handler<R>(private val outside: Continuation<R>) : AwaitPointerEventScope, Continuation<R> {
        override val density get() = this@PointerSource.density
        override val size get() = this@PointerSource.size
        override val viewConfiguration get() = this@PointerSource.viewConfiguration
        override val currentEvent get() = latest
        override val context: CoroutineContext = outside.context
        private var awaiter: Continuation<PointerEvent>? = null
        private var awaited = PointerEventPass.Main

        fun offer(event: PointerEvent, pass: PointerEventPass) {
            if (pass != awaited) return
            awaiter?.let { awaiter = null; it.resume(event) }
        }

        fun cancel(cause: Throwable?) {
            handlers -= this
            awaiter?.let { awaiter = null; it.resumeWithException(cause ?: kotlinx.coroutines.CancellationException("gone")) }
        }

        override fun resumeWith(result: Result<R>) {
            handlers -= this
            outside.resumeWith(result)
        }

        override suspend fun awaitPointerEvent(pass: PointerEventPass): PointerEvent = kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn { c ->
            awaited = pass
            awaiter = c
            kotlin.coroutines.intrinsics.COROUTINE_SUSPENDED
        }

        override suspend fun <T> withTimeout(timeMillis: Long, block: suspend AwaitPointerEventScope.() -> T): T {
            fun late() { awaiter?.let { awaiter = null; it.resumeWithException(PointerEventTimeoutCancellationException(timeMillis)) } }
            val timer = scope.launch { delay(timeMillis.coerceAtLeast(1)); late() }
            try { return block() } finally { timer.cancel() }
        }

        override suspend fun <T> withTimeoutOrNull(timeMillis: Long, block: suspend AwaitPointerEventScope.() -> T): T? =
            try { withTimeout(timeMillis, block) } catch (_: PointerEventTimeoutCancellationException) { null }
    }
}
