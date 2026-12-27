package app.absentmotion.ios

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import app.absentmotion.desk.DeskShortcuts
import app.absentmotion.desk.DeskTyping
import app.absentmotion.desk.Shortcut
import app.absentmotion.editor.EditorState
import app.absentmotion.ui.adaptive.DeskLayout
import app.absentmotion.ui.editor.DrawingKeys

class KeyChord(val action: Shortcut, val title: String, val code: Long, val command: Boolean, val alt: Boolean, val shift: Boolean, val ctrl: Boolean)

object IosKeys {
    private var seen: Any? = null
    private var version = 0

    fun version(): Int {
        val now = DeskShortcuts.custom
        if (seen !== now) { seen = now; version++ }
        return version
    }

    fun chords(): List<KeyChord> = Shortcut.entries.filter { !it.global || it == Shortcut.NewProject || it == Shortcut.Settings }.flatMap { action ->
        DeskShortcuts.keys(action).mapIndexed { index, key -> KeyChord(action, if (index == 0) action.text else "", key.key.keyCode, key.command, key.alt, key.shift, key.ctrl) }
    }

    fun draw(state: EditorState, code: Long, down: Boolean, command: Boolean, alt: Boolean, shift: Boolean, ctrl: Boolean): Boolean {
        var taken = false
        if (DeskTyping.active == 0) Reads.together { taken = DrawingKeys.handle(state, KeyEvent(Key(code), if (down) KeyEventType.KeyDown else KeyEventType.KeyUp, ctrl, shift, alt, command)) }
        return taken
    }

    fun open(state: EditorState): Boolean = DeskTyping.active == 0 && !DeskShortcuts.blocked(state)

    fun run(state: EditorState, action: Shortcut, close: () -> Unit) = Reads.together { DeskShortcuts.run(state, action, close) }
}

object IosSideButtons {
    fun watch() {
        platform.Foundation.NSNotificationCenter.defaultCenter.addObserverForName(platform.GameController.GCMouseDidConnectNotification, null, platform.Foundation.NSOperationQueue.mainQueue) { note ->
            (note?.`object` as? platform.GameController.GCMouse)?.let(::hook)
        }
        platform.GameController.GCMouse.mice().filterIsInstance<platform.GameController.GCMouse>().forEach(::hook)
    }

    private fun hook(mouse: platform.GameController.GCMouse) {
        mouse.mouseInput?.auxiliaryButtons?.filterIsInstance<platform.GameController.GCControllerButtonInput>()?.take(2)?.forEachIndexed { index, button ->
            button.pressedChangedHandler = { _, _, pressed -> if (pressed) Main.post { app.absentmotion.ui.editor.DeskTimelineControls.slide?.invoke(index == 1) } }
        }
    }
}

object IosDesk {
    private var roomy = false

    fun watch() {
        for (name in listOf(
            platform.GameController.GCKeyboardDidConnectNotification, platform.GameController.GCKeyboardDidDisconnectNotification,
            platform.GameController.GCMouseDidConnectNotification, platform.GameController.GCMouseDidDisconnectNotification,
        )) platform.Foundation.NSNotificationCenter.defaultCenter.addObserverForName(name, null, platform.Foundation.NSOperationQueue.mainQueue) { Main.post { refresh() } }
        refresh()
    }

    fun resize(width: Double, height: Double) {
        roomy = width >= 820 && height >= 560
        refresh()
    }

    private fun refresh() = Reads.together {
        DeskLayout.keyboard = platform.GameController.GCKeyboard.coalescedKeyboard != null
        DeskLayout.mouse = platform.GameController.GCMouse.mice().isNotEmpty()
        DeskLayout.detected = roomy && (DeskLayout.keyboard || DeskLayout.mouse)
    }
}
