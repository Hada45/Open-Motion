package androidx.compose.foundation.gestures

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlin.math.abs
import kotlin.math.atan2

suspend fun PointerInputScope.awaitEachGesture(block: suspend AwaitPointerEventScope.() -> Unit) {
    val job = currentCoroutineContext()
    awaitPointerEventScope {
        while (job.isActive) {
            try {
                block()
                awaitAllPointersUp()
            } catch (e: CancellationException) {
                if (job.isActive) awaitAllPointersUp() else throw e
            }
        }
    }
}

private suspend fun AwaitPointerEventScope.awaitAllPointersUp() {
    if (currentEvent.changes.none { it.pressed }) return
    do { val event = awaitPointerEvent(PointerEventPass.Final) } while (event.changes.any { it.pressed })
}

suspend fun AwaitPointerEventScope.awaitFirstDown(requireUnconsumed: Boolean = true, pass: PointerEventPass = PointerEventPass.Main): PointerInputChange {
    while (true) {
        val event = awaitPointerEvent(pass)
        if (event.changes.all { if (requireUnconsumed) it.changedToDown() else it.changedToDownIgnoreConsumed() }) return event.changes[0]
    }
}

fun PointerEvent.calculateCentroid(useCurrent: Boolean = true): Offset {
    var sum = Offset.Zero
    var count = 0
    for (c in changes) if (c.pressed && c.previousPressed) { sum += if (useCurrent) c.position else c.previousPosition; count++ }
    return if (count == 0) Offset.Unspecified else sum / count.toFloat()
}

fun PointerEvent.calculateCentroidSize(useCurrent: Boolean = true): Float {
    val centre = calculateCentroid(useCurrent)
    if (centre.x.isNaN()) return 0f
    val near = changes.filter { it.pressed && it.previousPressed }
    return near.sumOf { ((if (useCurrent) it.position else it.previousPosition) - centre).getDistance().toDouble() }.toFloat() / near.size
}

fun PointerEvent.calculatePan(): Offset {
    val now = calculateCentroid(true)
    return if (now.x.isNaN()) Offset.Zero else now - calculateCentroid(false)
}

fun PointerEvent.calculateZoom(): Float {
    val now = calculateCentroidSize(true)
    val before = calculateCentroidSize(false)
    return if (now == 0f || before == 0f) 1f else now / before
}

fun PointerEvent.calculateRotation(): Float {
    val near = changes.filter { it.pressed && it.previousPressed }
    if (near.size < 2) return 0f
    val now = calculateCentroid(true)
    val before = calculateCentroid(false)
    var turn = 0f
    var weight = 0f
    fun angle(o: Offset) = if (o.x == 0f && o.y == 0f) 0f else -atan2(o.x, o.y) * 180f / kotlin.math.PI.toFloat()
    for (c in near) {
        val a = c.position - now
        val b = c.previousPosition - before
        var d = angle(a) - angle(b)
        val w = (a + b).getDistance() / 2f
        if (d > 180f) d -= 360f else if (d < -180f) d += 360f
        turn += d * w
        weight += w
    }
    return if (abs(weight) == 0f) 0f else turn / weight
}

suspend fun PointerInputScope.detectDragGestures(onDragStart: (Offset) -> Unit = {}, onDragEnd: () -> Unit = {}, onDragCancel: () -> Unit = {}, onDrag: (change: PointerInputChange, dragAmount: Offset) -> Unit) = awaitEachGesture {
    val down = awaitFirstDown(requireUnconsumed = false)
    var started = false
    while (true) {
        val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
        if (c.isConsumed) { if (started) onDragCancel(); return@awaitEachGesture }
        if (!c.pressed) break
        if (!started && (c.position - down.position).getDistance() > viewConfiguration.touchSlop) { started = true; onDragStart(down.position); onDrag(c, c.position - down.position); c.consume(); continue }
        if (started) { onDrag(c, c.position - c.previousPosition); c.consume() }
    }
    if (started) onDragEnd()
}

suspend fun PointerInputScope.detectTapGestures(onTap: (Offset) -> Unit) = awaitEachGesture {
    val down = awaitFirstDown()
    while (true) {
        val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
        if (c.isConsumed || (c.position - down.position).getDistance() > viewConfiguration.touchSlop) return@awaitEachGesture
        if (!c.pressed) { c.consume(); onTap(down.position); return@awaitEachGesture }
    }
}

suspend fun PointerInputScope.detectHorizontalDragGestures(onDragStart: (Offset) -> Unit = {}, onDragEnd: () -> Unit = {}, onDragCancel: () -> Unit = {}, onHorizontalDrag: (change: PointerInputChange, dragAmount: Float) -> Unit) = awaitEachGesture {
    val down = awaitFirstDown(requireUnconsumed = false)
    var started = false
    while (true) {
        val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
        if (c.isConsumed) { if (started) onDragCancel(); return@awaitEachGesture }
        if (!c.pressed) break
        if (!started && abs(c.position.x - down.position.x) > viewConfiguration.touchSlop) { started = true; onDragStart(c.position); onHorizontalDrag(c, c.position.x - down.position.x); c.consume(); continue }
        if (started) { onHorizontalDrag(c, c.position.x - c.previousPosition.x); c.consume() }
    }
    if (started) onDragEnd()
}

suspend fun AwaitPointerEventScope.drag(pointerId: PointerId, onDrag: (PointerInputChange) -> Unit): Boolean {
    var id = pointerId
    while (true) {
        val event = awaitPointerEvent()
        val change = event.changes.firstOrNull { it.id == id } ?: return false
        if (change.isConsumed) return false
        if (!change.pressed) id = event.changes.firstOrNull { it.pressed }?.id ?: return true
        else if (change.position != change.previousPosition) onDrag(change)
    }
}
