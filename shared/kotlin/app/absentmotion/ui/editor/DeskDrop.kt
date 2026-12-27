package app.absentmotion.ui.editor

import androidx.compose.runtime.getValue
import app.absentmotion.globalState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import app.absentmotion.ui.theme.Am
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key

class DropItem(val label: String, val add: () -> Unit)

fun DrawScope.dropOutline() {
    drawRect(Am.Accent.copy(alpha = 0.1f))
    drawRect(Am.Accent, style = Stroke(2.dp.toPx()))
}

object DeskDrop {
    var item by globalState { mutableStateOf<DropItem?>(null) }
    var at by globalState { mutableStateOf(Offset.Unspecified) }
    var outside by globalState { mutableStateOf(false) }
    var library = Rect.Zero
    var removeHovered: (() -> Unit)? = null
    var browserKey: ((androidx.compose.ui.input.key.KeyEvent) -> Boolean)? = null
    var panelKey: ((Boolean) -> Unit)? = null
    val keyNames = globalState { androidx.compose.runtime.mutableStateMapOf<String, String>() }
    var panelChord: (androidx.compose.ui.input.key.KeyEvent) -> Boolean? = { event ->
        val key = event.key
        if ((event.isCtrlPressed || event.isMetaPressed) && !event.isAltPressed && (key == Key.One || key == Key.Two)) key == Key.One else null
    }
    var frameAt: (Offset) -> Int? = { null }
    var slotAt: (Offset) -> Int? = { null }

    fun clear() {
        item = null
        DeskGhost.picture = null
        at = Offset.Unspecified
    }
}
