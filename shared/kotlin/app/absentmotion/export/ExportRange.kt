package app.absentmotion.export

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.absentmotion.model.Scene

object ExportMarks {
    private var marks by mutableStateOf<Map<List<Long>, Pair<Int?, Int?>>>(emptyMap())
    var group by mutableStateOf<List<Long>>(emptyList())
    var inMs: Int?
        get() = marks[group]?.first
        set(value) { marks = marks + (group to (value to outMs)) }
    var outMs: Int?
        get() = marks[group]?.second
        set(value) { marks = marks + (group to (inMs to value)) }

    fun clear() { marks = marks.filterKeys { it != group } }

    fun clearAll() {
        marks = emptyMap()
        group = emptyList()
    }
}

val ExportKind.rangeAllowed: Boolean get() = this == ExportKind.Video || this == ExportKind.Audio || this == ExportKind.Gif || this == ExportKind.Sequence

private const val FROM = "exportFrom"
private const val UNTIL = "exportUntil"

internal val Scene.exportFrom: Int get() = node[FROM]?.toIntOrNull()?.coerceIn(0, totalTime.coerceAtLeast(0)) ?: 0
internal val Scene.exportUntil: Int get() = node[UNTIL]?.toIntOrNull()?.coerceIn(exportFrom, totalTime.coerceAtLeast(exportFrom)) ?: totalTime
internal val Scene.exportMs: Int get() = exportUntil - exportFrom + 1

internal fun Scene.exportRange(startMs: Int, endMs: Int): Scene {
    val from = frameStart(frameAt(startMs.coerceIn(0, totalTime.coerceAtLeast(0))))
    val until = if (endMs >= totalTime) totalTime else maxOf(frameStart(frameAt(endMs - 1) + 1) - 1, from)
    if (endMs <= startMs || from == 0 && until == totalTime) return this
    return Scene(node.with(FROM, "$from").with(UNTIL, "$until"))
}
