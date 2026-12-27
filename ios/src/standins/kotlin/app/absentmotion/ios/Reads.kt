package app.absentmotion.ios

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.snapshots.SnapshotStateObserver

interface ReadCell {
    fun touched()
    fun changed()
}

object Reads {
    private val cells = HashMap<Any, ReadCell>()
    private val posted = java.util.concurrent.atomic.AtomicBoolean(false)
    private val derived = SnapshotStateObserver { run -> if (Main.isMain) run() else Main.post(run) }
    private var quiet = 0
    private var make: (() -> ReadCell)? = null

    fun run(cell: () -> ReadCell, main: () -> Unit) {
        make = cell
        Snapshot.registerGlobalWriteObserver {
            if (posted.compareAndSet(false, true)) Main.post { flush() }
        }
        Snapshot.registerApplyObserver { changed, _ -> if (Main.isMain) changed.forEach(::tell) else changed.toList().let { Main.post { it.forEach(::tell) } } }
        derived.start()
        Snapshot.observe(readObserver = ::read, block = main)
    }

    fun flush() {
        posted.set(false)
        Snapshot.sendApplyNotifications()
    }

    fun together(block: () -> Unit) {
        block()
        flush()
    }

    fun quietly(block: () -> Unit) {
        quiet++
        try { block() } finally { quiet-- }
    }

    fun forget() {
        val old = cells.values.toList()
        cells.clear()
        derived.clear()
        old.forEach { it.changed() }
    }

    private fun read(state: Any) {
        if (quiet > 0) return
        val cell = cells[state] ?: (make ?: return)().also {
            Snapshot.notifyObjectsInitialized()
            cells[state] = it
            if (state is State<*> && state !is MutableState<*>) quietly { derived.observeReads(state, ::tell) { state.value } }
        }
        cell.touched()
    }

    private fun tell(state: Any) {
        cells.remove(state)?.changed()
    }
}
