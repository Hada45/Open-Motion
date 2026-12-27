@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package app.absentmotion.ios

import androidx.compose.runtime.MonotonicFrameClock
import kotlinx.cinterop.ObjCAction
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import platform.Foundation.NSRunLoop
import platform.Foundation.NSRunLoopCommonModes
import platform.QuartzCore.CADisplayLink
import platform.darwin.NSObject
import kotlin.coroutines.resume

object ScreenClock : MonotonicFrameClock {
    private class Turn(val go: (Long) -> Unit)
    private val waiting = ArrayList<Turn>()
    private var link: CADisplayLink? = null
    private val target by lazy { Target() }

    private class Target : NSObject() {
        @ObjCAction fun tick(link: CADisplayLink) = Reads.together { ScreenClock.tick((link.targetTimestamp * 1e9).toLong()) }
    }

    private fun tick(nanos: Long) {
        val now = waiting.toList()
        waiting.clear()
        now.forEach { it.go(nanos) }
        if (waiting.isEmpty()) link?.paused = true
    }

    override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R = suspendCancellableCoroutine { c: CancellableContinuation<R> ->
        val turn = Turn { if (c.isActive) c.resumeWith(runCatching { onFrame(it) }) }
        waiting += turn
        val running = link ?: CADisplayLink.displayLinkWithTarget(target, platform.objc.sel_registerName("tick:")).also { it.addToRunLoop(NSRunLoop.mainRunLoop, NSRunLoopCommonModes); link = it }
        running.paused = false
        c.invokeOnCancellation { waiting -= turn }
    }
}

fun screenScope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + ScreenClock)

@OptIn(kotlin.experimental.ExperimentalNativeApi::class)
private val mirrors = ArrayList<Pair<kotlin.native.ref.WeakReference<kotlinx.coroutines.flow.StateFlow<*>>, androidx.compose.runtime.MutableState<Any?>>>()

@OptIn(kotlin.experimental.ExperimentalNativeApi::class, kotlinx.coroutines.DelicateCoroutinesApi::class)
fun live(flow: kotlinx.coroutines.flow.StateFlow<*>): Any? {
    mirrors.removeAll { it.first.get() == null }
    mirrors.firstOrNull { it.first.get() === flow }?.let { return it.second.value }
    val state = androidx.compose.runtime.mutableStateOf<Any?>(flow.value)
    mirrors += kotlin.native.ref.WeakReference(flow) to state
    kotlinx.coroutines.GlobalScope.launch(Dispatchers.Main.immediate) { flow.collect { state.value = it } }
    return state.value
}
