package app.absentmotion.engine

import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update

internal class PictureLoads {
    private val changes = MutableStateFlow(0L)

    @Synchronized fun installedAll(images: Set<String>) = shown.containsAll(images)

    suspend fun awaitIcons(images: Set<String>, loading: Job) {
        if (installedAll(images) || loading.isCompleted) return
        val completion = loading.invokeOnCompletion { changes.update { it + 1 } }
        try {
            changes.first { loading.isCompleted || installedAll(images) }
        } finally {
            completion.dispose()
        }
    }

    private val shown = HashSet<String>()
    private var missing: Set<String> = emptySet()

    @Synchronized fun ready(images: Set<String>): Boolean = images.all { it in shown || it in missing }

    fun installed(uri: String): Boolean {
        val replaced = synchronized(this) { !shown.add(uri) || uri in missing }
        changes.update { it + 1 }
        return replaced
    }

    @Synchronized fun removed(uri: String) { shown -= uri }

    @Synchronized fun settled(wanted: Collection<String>) { missing = wanted.filterTo(HashSet()) { it !in shown } }
}
