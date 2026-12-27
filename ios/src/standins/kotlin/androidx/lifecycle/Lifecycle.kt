package androidx.lifecycle

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collectLatest

interface LifecycleOwner { val lifecycle: Lifecycle }

fun interface LifecycleEventObserver { fun onStateChanged(source: LifecycleOwner, event: Lifecycle.Event) }

class Lifecycle {
    enum class State { DESTROYED, INITIALIZED, CREATED, STARTED, RESUMED; fun isAtLeast(state: State) = this >= state }
    enum class Event { ON_CREATE, ON_START, ON_RESUME, ON_PAUSE, ON_STOP, ON_DESTROY, ON_ANY }

    var currentState by mutableStateOf(State.RESUMED)
        private set
    private val observers = ArrayList<LifecycleEventObserver>()

    fun addObserver(observer: LifecycleEventObserver) {
        observers += observer
        for (event in arriving(currentState)) observer.onStateChanged(AppLifecycle, event)
    }

    fun removeObserver(observer: LifecycleEventObserver) { observers -= observer }

    fun move(state: State) {
        val from = currentState
        if (from == state) return
        currentState = state
        val events = if (state > from) arriving(state) - arriving(from).toSet() else buildList {
            if (from == State.RESUMED) add(Event.ON_PAUSE)
            if (from >= State.STARTED && state < State.STARTED) add(Event.ON_STOP)
        }
        for (event in events) for (observer in observers.toList()) observer.onStateChanged(AppLifecycle, event)
    }

    private fun arriving(state: State) = listOf(State.CREATED to Event.ON_CREATE, State.STARTED to Event.ON_START, State.RESUMED to Event.ON_RESUME).filter { state >= it.first }.map { it.second }
}

object AppLifecycle : LifecycleOwner { override val lifecycle = Lifecycle() }

suspend fun Lifecycle.repeatOnLifecycle(state: Lifecycle.State, block: suspend CoroutineScope.() -> Unit) =
    snapshotFlow { currentState.isAtLeast(state) }.collectLatest { if (it) coroutineScope(block) }
