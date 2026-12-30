package app.absentmotion.desk

import androidx.compose.runtime.getValue
import app.absentmotion.globalState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.isAltPressed
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isMetaPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import app.absentmotion.R
import app.absentmotion.audio.soundUri
import app.absentmotion.editor.setRangeIn
import app.absentmotion.editor.copyFrame
import app.absentmotion.editor.setRangeOut
import app.absentmotion.editor.EditorPanel
import app.absentmotion.editor.EditorState
import app.absentmotion.editor.EffectClipboard
import app.absentmotion.editor.MultiSelect
import app.absentmotion.editor.canPasteStyle
import app.absentmotion.editor.addKeyframe
import app.absentmotion.editor.askUngroup
import app.absentmotion.editor.canClip
import app.absentmotion.editor.canUngroup
import app.absentmotion.editor.chosenLayers
import app.absentmotion.editor.copyKeyframes
import app.absentmotion.editor.copySelected
import app.absentmotion.editor.deleteChosen
import app.absentmotion.editor.deleteSelected
import app.absentmotion.editor.selectAll
import app.absentmotion.editor.duplicateChosen
import app.absentmotion.editor.duplicateSelected
import app.absentmotion.editor.flip
import app.absentmotion.editor.groupLayers
import app.absentmotion.editor.openEasing
import app.absentmotion.editor.openTransformTab
import app.absentmotion.editor.pasteEffectsOnChosen
import app.absentmotion.editor.pasteKeyframes
import app.absentmotion.editor.pasteLayer
import app.absentmotion.editor.pasteStyleOnChosen
import app.absentmotion.editor.canPaste
import app.absentmotion.editor.resetTransform
import app.absentmotion.editor.split
import app.absentmotion.editor.toggleClippingMask
import app.absentmotion.editor.toggleKeyframedFilter
import app.absentmotion.editor.toggleShyFilter
import app.absentmotion.editor.toggleCollapseTransform
import app.absentmotion.editor.trimStart
import app.absentmotion.editor.trimEnd
import app.absentmotion.editor.trimChosen
import app.absentmotion.editor.endChosenAtPlayhead
import app.absentmotion.editor.moveClipEdges
import app.absentmotion.editor.moveChosen
import app.absentmotion.editor.toggleBookmark
import app.absentmotion.editor.skipBack
import app.absentmotion.editor.skipForward
import app.absentmotion.i18n.AppText
import app.absentmotion.model.effects
import app.absentmotion.model.speedable
import app.absentmotion.ui.editor.DeskDrop
import app.absentmotion.ui.editor.DeskTimelineControls
import app.absentmotion.ui.editor.TimelineMath
import org.json.JSONArray
import org.json.JSONObject

data class MenuKey(val key: Key, val command: Boolean = true, val alt: Boolean = false, val shift: Boolean = false, val ctrl: Boolean = false)

val WheelUp = Key(0x7E57_0000_0001L)
val WheelDown = Key(0x7E57_0000_0002L)

val ModifierKeys = setOf(Key.ShiftLeft, Key.ShiftRight, Key.CtrlLeft, Key.CtrlRight, Key.AltLeft, Key.AltRight, Key.MetaLeft, Key.MetaRight, Key.CapsLock, Key.Function)

internal fun shortcutText(shortcut: MenuKey, mac: Boolean): String {
    val key = when (shortcut.key) {
        Key.Comma -> ","
        Key.Period -> "."
        Key.Equals -> "="
        Key.Minus -> "-"
        Key.Plus -> "+"
        Key.DirectionLeft -> "←"
        Key.DirectionRight -> "→"
        Key.DirectionUp -> "↑"
        Key.DirectionDown -> "↓"
        Key.Spacebar -> "Space"
        WheelUp -> AppText.get(R.string.desk_key_wheel_up)
        WheelDown -> AppText.get(R.string.desk_key_wheel_down)
        else -> ShortcutPlatform.keyName(shortcut.key)
    }
    return if (mac) (if (shortcut.ctrl) "⌃" else "") + (if (shortcut.alt) "⌥" else "") + (if (shortcut.shift) "⇧" else "") + (if (shortcut.command) "⌘" else "") + key
    else (if (shortcut.command) "Ctrl+" else "") + (if (shortcut.alt) "Alt+" else "") + (if (shortcut.shift) "Shift+" else "") + key
}

private fun cmd(key: Key, shift: Boolean = false, alt: Boolean = false) = MenuKey(key, command = true, alt = alt, shift = shift)
private fun plain(key: Key, shift: Boolean = false, alt: Boolean = false) = MenuKey(key, command = false, alt = alt, shift = shift)

enum class Shortcut(val group: Int, val label: Int, val defaults: List<MenuKey>, val repeats: Boolean = false, val global: Boolean = false) {
    NewProject(R.string.desk_menu_file, R.string.desk_menu_new_project, listOf(cmd(Key.N)), global = true),
    Settings(R.string.desk_menu_file, R.string.settings, listOf(cmd(Key.Comma)), global = true),
    Save(R.string.desk_menu_file, R.string.tools_save, listOf(cmd(Key.S))),
    Export(R.string.desk_menu_file, R.string.desk_export, listOf(cmd(Key.E))),
    CloseProject(R.string.desk_menu_file, R.string.desk_menu_close_project, listOf(cmd(Key.W))),
    Quit(R.string.desk_menu_file, R.string.desk_export_quit, listOf(cmd(Key.Q)), global = true),
    Undo(R.string.history_edit, R.string.draw_undo, listOf(cmd(Key.Z)), repeats = true),
    Redo(R.string.history_edit, R.string.draw_redo, listOf(cmd(Key.Z, shift = true), cmd(Key.Y)), repeats = true),
    Cut(R.string.history_edit, R.string.desk_menu_cut_layer, listOf(cmd(Key.X))),
    Copy(R.string.history_edit, R.string.desk_menu_copy_layer, listOf(cmd(Key.C))),
    Paste(R.string.history_edit, R.string.desk_menu_paste_layer, listOf(cmd(Key.V))),
    Duplicate(R.string.history_edit, R.string.home_duplicate, listOf(cmd(Key.D))),
    Split(R.string.history_edit, R.string.timeline_split, listOf(cmd(Key.B), cmd(Key.D, shift = true))),
    TrimStart(R.string.history_edit, R.string.a11y_trim_start, listOf(plain(Key.Q))),
    TrimEnd(R.string.history_edit, R.string.a11y_trim_end, listOf(plain(Key.W))),
    Delete(R.string.history_edit, R.string.delete, listOf(plain(Key.Delete), plain(Key.Backspace), plain(Key.Delete, shift = true), plain(Key.Backspace, shift = true))),
    SelectAll(R.string.history_edit, R.string.menu_select_all_layers, listOf(cmd(Key.A))),
    CopyKeyframes(R.string.history_edit, R.string.desk_key_copy_keyframes, listOf(cmd(Key.C, shift = true))),
    PasteKeyframes(R.string.history_edit, R.string.desk_key_paste_keyframes, listOf(cmd(Key.V, shift = true))),
    AddKeyframe(R.string.history_edit, R.string.a11y_add_keyframe, listOf(plain(Key.K, alt = true))),
    AddBookmark(R.string.history_edit, R.string.timeline_add_bookmark, listOf(plain(Key.M))),
    NudgeEarlier(R.string.history_edit, R.string.desk_key_nudge_earlier, listOf(plain(Key.Comma)), repeats = true),
    NudgeLater(R.string.history_edit, R.string.desk_key_nudge_later, listOf(plain(Key.Period)), repeats = true),
    NudgeEarlier10(R.string.history_edit, R.string.desk_key_nudge_earlier_10, listOf(plain(Key.Comma, shift = true)), repeats = true),
    NudgeLater10(R.string.history_edit, R.string.desk_key_nudge_later_10, listOf(plain(Key.Period, shift = true)), repeats = true),
    QuickEffects(R.string.history_edit, R.string.quick_effects_title, listOf(plain(Key.Spacebar, shift = true))),
    ToggleBookmark(R.string.history_edit, R.string.desk_key_toggle_bookmark, emptyList()),
    ToggleHide(R.string.history_edit, R.string.desk_key_toggle_hide, emptyList()),
    ToggleLock(R.string.history_edit, R.string.desk_key_toggle_lock, emptyList()),
    FlipHorizontal(R.string.history_edit, R.string.menu_flip_horizontally, emptyList()),
    FlipVertical(R.string.history_edit, R.string.menu_flip_vertically, emptyList()),
    ResetTransform(R.string.history_edit, R.string.menu_reset_transform, emptyList()),
    ToggleClippingMask(R.string.history_edit, R.string.menu_create_clipping_mask, emptyList()),
    GroupLayers(R.string.history_edit, R.string.desk_key_group_layers, listOf(cmd(Key.G))),
    UngroupLayer(R.string.history_edit, R.string.layer_tool_ungroup, listOf(cmd(Key.G, shift = true))),
    MoveLeft(R.string.history_edit, R.string.desk_key_move_left, listOf(cmd(Key.DirectionLeft)), repeats = true),
    MoveRight(R.string.history_edit, R.string.desk_key_move_right, listOf(cmd(Key.DirectionRight)), repeats = true),
    MoveUp(R.string.history_edit, R.string.desk_key_move_up, listOf(cmd(Key.DirectionUp)), repeats = true),
    MoveDown(R.string.history_edit, R.string.desk_key_move_down, listOf(cmd(Key.DirectionDown)), repeats = true),
    MoveLeft10(R.string.history_edit, R.string.desk_key_move_left_10, listOf(cmd(Key.DirectionLeft, shift = true)), repeats = true),
    MoveRight10(R.string.history_edit, R.string.desk_key_move_right_10, listOf(cmd(Key.DirectionRight, shift = true)), repeats = true),
    MoveUp10(R.string.history_edit, R.string.desk_key_move_up_10, listOf(cmd(Key.DirectionUp, shift = true)), repeats = true),
    MoveDown10(R.string.history_edit, R.string.desk_key_move_down_10, listOf(cmd(Key.DirectionDown, shift = true)), repeats = true),
    CopyEffects(R.string.history_edit, R.string.effects_copy_effects, emptyList()),
    PasteEffects(R.string.history_edit, R.string.effects_paste_effects, emptyList()),
    PasteStyle(R.string.history_edit, R.string.menu_paste_style, listOf(cmd(Key.V, alt = true))),
    SplitIntoLayers(R.string.history_edit, R.string.split_layers_title, emptyList()),
    BeatMarkers(R.string.history_edit, R.string.beat_markers_title, emptyList()),
    BeatLink(R.string.history_edit, R.string.beat_link, emptyList()),
    PlayPause(R.string.desk_menu_playback, R.string.play_play, listOf(plain(Key.Spacebar))),
    PreviousFrame(R.string.desk_menu_playback, R.string.desk_previous_frame, listOf(plain(Key.DirectionLeft)), repeats = true),
    NextFrame(R.string.desk_menu_playback, R.string.desk_next_frame, listOf(plain(Key.DirectionRight)), repeats = true),
    Back10(R.string.desk_menu_playback, R.string.desk_key_back_10, listOf(plain(Key.DirectionLeft, shift = true)), repeats = true),
    Forward10(R.string.desk_menu_playback, R.string.desk_key_forward_10, listOf(plain(Key.DirectionRight, shift = true)), repeats = true),
    GoStart(R.string.desk_menu_playback, R.string.desk_menu_go_start, listOf(plain(Key.MoveHome), cmd(Key.MoveHome)), repeats = true),
    GoEnd(R.string.desk_menu_playback, R.string.desk_menu_go_end, listOf(plain(Key.MoveEnd), cmd(Key.MoveEnd)), repeats = true),
    SkipBack(R.string.desk_menu_playback, R.string.play_skip_back, listOf(plain(Key.DirectionUp)), repeats = true),
    SkipForward(R.string.desk_menu_playback, R.string.play_skip_forward, listOf(plain(Key.DirectionDown)), repeats = true),
    PreviousKeyframe(R.string.desk_menu_playback, R.string.desk_key_previous_keyframe, listOf(plain(Key.J)), repeats = true),
    NextKeyframe(R.string.desk_menu_playback, R.string.desk_key_next_keyframe, listOf(plain(Key.K)), repeats = true),
    PreviousBookmark(R.string.desk_menu_playback, R.string.desk_menu_previous_bookmark, listOf(plain(Key.DirectionLeft, alt = true), plain(Key.DirectionLeft, shift = true, alt = true)), repeats = true),
    NextBookmark(R.string.desk_menu_playback, R.string.desk_menu_next_bookmark, listOf(plain(Key.DirectionRight, alt = true), plain(Key.DirectionRight, shift = true, alt = true)), repeats = true),
    ToggleLoop(R.string.desk_menu_playback, R.string.desk_loop, emptyList()),
    TimelineZoomIn(R.string.desk_menu_view, R.string.desk_key_timeline_zoom_in, listOf(plain(Key.Equals), plain(Key.Equals, shift = true), plain(Key.Plus), plain(Key.NumPadAdd)), repeats = true),
    TimelineZoomOut(R.string.desk_menu_view, R.string.desk_key_timeline_zoom_out, listOf(plain(Key.Minus), plain(Key.Minus, shift = true), plain(Key.NumPadSubtract)), repeats = true),
    TimelineFit(R.string.desk_menu_view, R.string.desk_key_timeline_fit, listOf(plain(Key.Z, shift = true))),
    TransformTool(R.string.desk_menu_view, R.string.edit_panel_transform, listOf(plain(Key.T))),
    RotateTool(R.string.desk_menu_view, R.string.a11y_tab_rotate, listOf(plain(Key.R))),
    SizeTool(R.string.desk_menu_view, R.string.panel_size, listOf(plain(Key.S))),
    TiltTool(R.string.desk_menu_view, R.string.a11y_tab_tilt, listOf(plain(Key.L))),
    SkewTool(R.string.desk_menu_view, R.string.a11y_tab_skew, listOf(plain(Key.G))),
    PivotTool(R.string.desk_menu_view, R.string.a11y_tab_pivot, listOf(plain(Key.P))),
    Library(R.string.desk_menu_view, R.string.desk_library, listOf(cmd(Key.One))),
    Inspector(R.string.desk_menu_view, R.string.desk_inspector, listOf(cmd(Key.Two))),
    EffectsPanel(R.string.desk_menu_view, R.string.edit_panel_effects, emptyList()),
    EffectBrowser(R.string.desk_menu_view, R.string.effectbrowser_title, emptyList()),
    ColorFillPanel(R.string.desk_menu_view, R.string.edit_panel_fill_color, emptyList()),
    BorderShadowPanel(R.string.desk_menu_view, R.string.edit_panel_frame_shadow, emptyList()),
    BlendingPanel(R.string.desk_menu_view, R.string.edit_panel_opacity_blend, emptyList()),
    SpeedPanel(R.string.desk_menu_view, R.string.edit_panel_time_remapping, emptyList()),
    VolumePanel(R.string.desk_menu_view, R.string.volume_volume, emptyList()),
    GraphEditor(R.string.desk_menu_view, R.string.desk_key_graph_editor, emptyList()),
    Presets(R.string.desk_menu_view, R.string.presets, emptyList()),
    ToggleGrid(R.string.desk_menu_view, R.string.desk_key_toggle_grid, emptyList()),
    ShowKeyframed(R.string.desk_menu_view, R.string.timeline_filter_keyframed, listOf(plain(Key.U))),
    ToggleShy(R.string.desk_menu_view, R.string.timeline_hide_shy, listOf(plain(Key.H, shift = true))),
    ToggleCollapseTransform(R.string.history_edit, R.string.menu_collapse_transform, emptyList()),
    CanvasZoomIn(R.string.desk_menu_view, R.string.desk_key_canvas_zoom_in, emptyList(), repeats = true),
    CanvasZoomOut(R.string.desk_menu_view, R.string.desk_key_canvas_zoom_out, emptyList(), repeats = true),
    CanvasReset(R.string.desk_menu_view, R.string.desk_key_canvas_reset, emptyList()),
    ZoomIn(R.string.desk_menu_view, R.string.desk_menu_zoom_in, listOf(cmd(Key.Equals), cmd(Key.Equals, shift = true), cmd(Key.Plus), cmd(Key.NumPadAdd)), repeats = true, global = true),
    ZoomOut(R.string.desk_menu_view, R.string.desk_menu_zoom_out, listOf(cmd(Key.Minus), cmd(Key.Minus, shift = true), cmd(Key.NumPadSubtract)), repeats = true, global = true),
    ActualSize(R.string.desk_menu_view, R.string.desk_menu_actual_size, listOf(cmd(Key.Zero), cmd(Key.NumPad0)), global = true),
    CopyFrame(R.string.history_edit, R.string.desk_copy_frame, listOf(cmd(Key.C, alt = true))),
    SetRangeIn(R.string.history_edit, R.string.range_set_in, listOf(plain(Key.I))),
    SetRangeOut(R.string.history_edit, R.string.range_set_out, listOf(plain(Key.O)));

    val text: String get() = if (this == PlayPause) AppText.get(R.string.play_play) + " / " + AppText.get(R.string.play_pause) else AppText.get(label)
}

object DeskShortcuts {
    private const val PREF = "shortcuts"
    private val prefs get() = ShortcutPlatform.prefs

    var custom by globalState { mutableStateOf(decode(prefs?.getString(PREF, null))) }
        private set

    var viewer: ((KeyEvent) -> Boolean)? = null

    val shown: List<Shortcut> get() = Shortcut.entries.filter { it != Shortcut.Quit || !ShortcutPlatform.mac }

    fun reload() { custom = decode(prefs?.getString(PREF, null)); publish() }

    fun keys(action: Shortcut): List<MenuKey> = custom[action] ?: action.defaults

    fun chord(event: KeyEvent): MenuKey = MenuKey(event.key, command = ShortcutPlatform.isCommand(event), alt = event.isAltPressed, shift = event.isShiftPressed, ctrl = ShortcutPlatform.mac && event.isCtrlPressed)

    fun blocked(state: EditorState): Boolean =
        app.absentmotion.ui.home.DeskModals.open > 0 || state.exportOpen || state.effectBrowserOpen || state.quickEffectsOpen || state.historyOpen || state.presetsOpen || state.cameraOpen ||
            state.tutorialAnimation != null || state.toolOpen != 0 || state.userTool != null || state.pointsAsk != null ||
            (state.drawing != null && state.drawing !is app.absentmotion.editor.PointMode) || state.fullColor != null || state.keypad != null || state.easingHint || state.ungroupAsk ||
            state.splitLayer != null || state.smoothSlowmoLayer != null || state.cutoutFix != null || state.beatMarkersOpen || state.beatLinkOpen || state.reframeOpen || state.soundTrackPick != null ||
            app.absentmotion.ui.home.EmbedRequest.templateId != null

    private var wheelSum = 0f
    private var wheelLast: Shortcut? = null
    private var wheelAt = 0L

    fun wheel(state: EditorState, chord: MenuKey, turned: Float, close: () -> Unit): Boolean {
        if (DeskTyping.active > 0 || blocked(state)) return false
        val action = find(chord) { !it.global } ?: return false
        if (state.drawing is app.absentmotion.editor.PointMode && action !in pointModeKeys) return false
        val amount = kotlin.math.abs(turned)
        if (action != wheelLast) wheelSum = 0f
        wheelLast = action
        wheelSum += amount
        val now = System.nanoTime()
        if (wheelSum < 1f || (!action.repeats && now - wheelAt < 400_000_000L)) return true
        val times = if (action.repeats) wheelSum.toInt().coerceAtMost(5) else 1
        wheelSum -= wheelSum.toInt()
        wheelAt = now
        repeat(times) { run(state, action, close) }
        return true
    }

    val pointModeKeys = setOf(Shortcut.PlayPause, Shortcut.PreviousFrame, Shortcut.NextFrame, Shortcut.Back10, Shortcut.Forward10, Shortcut.GoStart, Shortcut.GoEnd,
        Shortcut.PreviousBookmark, Shortcut.NextBookmark, Shortcut.PreviousKeyframe, Shortcut.NextKeyframe, Shortcut.AddKeyframe, Shortcut.GraphEditor,
        Shortcut.TimelineFit, Shortcut.TimelineZoomIn, Shortcut.TimelineZoomOut, Shortcut.Undo, Shortcut.Redo)

    fun bindable(event: KeyEvent): Boolean = ShortcutPlatform.bindable(event)

    fun find(chord: MenuKey, among: (Shortcut) -> Boolean = { true }): Shortcut? = Shortcut.entries.firstOrNull { among(it) && chord in keys(it) }

    fun conflict(action: Shortcut, chord: MenuKey): Shortcut? = find(chord) { it != action }

    fun conflict(action: Shortcut, chords: List<MenuKey>): Shortcut? = chords.firstNotNullOfOrNull { conflict(action, it) }

    fun assign(action: Shortcut, chords: List<MenuKey>) = save(taken(chords, action) + (action to chords))

    fun bind(action: Shortcut, chord: MenuKey) = assign(action, listOf(chord))

    fun reset(action: Shortcut) = assign(action, action.defaults)

    fun clear(action: Shortcut) = assign(action, emptyList())

    fun resetAll() = save(emptyMap())

    private fun taken(chords: List<MenuKey>, by: Shortcut): Map<Shortcut, List<MenuKey>> =
        custom + Shortcut.entries.filter { it != by && keys(it).any(chords::contains) }.associateWith { keys(it) - chords.toSet() }

    private fun save(next: Map<Shortcut, List<MenuKey>>) {
        custom = next.filter { (action, keys) -> keys != action.defaults }
        prefs?.edit()?.putString(PREF, if (custom.isEmpty()) null else encode(custom))?.apply()
        publish()
    }

    fun text(action: Shortcut): String = keys(action).firstOrNull()?.let { shortcutText(it, ShortcutPlatform.mac) } ?: ""

    fun defaultText(action: Shortcut): String = action.defaults.firstOrNull()?.let { shortcutText(it, ShortcutPlatform.mac) } ?: ""

    fun run(state: EditorState, action: Shortcut, close: () -> Unit): Boolean {
        val picked = MultiSelect.active || state.selectedId != null
        fun step(by: Int) { state.playing = false; state.stepTo(state.playheadFrame + by) }
        fun nudge(by: Int) {
            val layers = state.chosenLayers
            val firstLayer = layers.firstOrNull() ?: return
            val earliest = layers.minOf { state.scene.firstShownFrame(it.startTime) }
            val delta = by.coerceAtLeast(-earliest)
            val frame = state.scene.firstShownFrame(firstLayer.startTime) + delta
            if (delta != 0) state.edit { TimelineMath.movedClips(it, firstLayer, layers.drop(1), frame) }
        }
        fun delete() { if (MultiSelect.active) state.deleteChosen() else state.deleteSelected() }
        fun move(dx: Float, dy: Float): Boolean = state.moveChosen(dx, dy)
        when (action) {
            Shortcut.PlayPause -> state.togglePlayback()
            Shortcut.CopyFrame -> return state.copyFrame()
            Shortcut.PreviousFrame -> step(-1)
            Shortcut.NextFrame -> step(1)
            Shortcut.Back10 -> step(-10)
            Shortcut.Forward10 -> step(10)
            Shortcut.GoStart -> { state.playing = false; state.frame = 0 }
            Shortcut.GoEnd -> { state.playing = false; state.parkAtEnd() }
            Shortcut.SkipBack -> { state.playing = false; state.skipBack() }
            Shortcut.SkipForward -> { state.playing = false; state.skipForward() }
            Shortcut.PreviousBookmark -> DeskJump.previous(state)
            Shortcut.NextBookmark -> DeskJump.next(state)
            Shortcut.PreviousKeyframe -> DeskJump.previousKey(state)
            Shortcut.NextKeyframe -> DeskJump.nextKey(state)
            Shortcut.NudgeEarlier -> nudge(-1)
            Shortcut.NudgeLater -> nudge(1)
            Shortcut.NudgeEarlier10 -> nudge(-10)
            Shortcut.NudgeLater10 -> nudge(10)
            Shortcut.SelectAll -> state.selectAll()
            Shortcut.TimelineFit -> DeskTimelineControls.fit?.invoke() ?: return false
            Shortcut.TimelineZoomIn -> DeskTimelineControls.zoom?.invoke(1.25f) ?: return false
            Shortcut.TimelineZoomOut -> DeskTimelineControls.zoom?.invoke(0.8f) ?: return false
            Shortcut.Undo -> if (state.canUndo) state.undo()
            Shortcut.Redo -> if (state.canRedo) state.redo()
            Shortcut.Delete -> DeskDrop.removeHovered?.invoke() ?: if (picked) delete() else return false
            Shortcut.Duplicate -> if (picked) { if (MultiSelect.active) state.duplicateChosen() else state.duplicateSelected() } else return false
            Shortcut.Copy -> if (state.chosenLayers.isNotEmpty()) state.copySelected() else return false
            Shortcut.Cut -> if (state.chosenLayers.isNotEmpty()) { state.copySelected(); delete() } else return false
            Shortcut.Paste -> if (state.canPaste && app.absentmotion.platform.layerCopyOnClipboard(null)) state.pasteLayer() else app.absentmotion.ui.editor.MediaPicks.paste(state.projectId)
            Shortcut.Split -> if (picked) state.split() else return false
            Shortcut.TrimStart -> when {
                MultiSelect.active -> state.trimChosen(true)
                state.selected?.let { state.timeMs < it.startTime } == true -> state.moveClipEdges(false, true)
                state.selectedId != null -> state.trimStart()
                else -> return false
            }
            Shortcut.TrimEnd -> when {
                MultiSelect.active -> state.endChosenAtPlayhead()
                state.selected?.let { state.sampleMs > it.endTime } == true -> state.moveClipEdges(true, true)
                state.selectedId != null -> state.trimEnd()
                else -> return false
            }
            Shortcut.CopyKeyframes -> return state.copyKeyframes()
            Shortcut.PasteKeyframes -> return state.pasteKeyframes()
            Shortcut.AddKeyframe -> return state.addKeyframe()
            Shortcut.AddBookmark -> if (state.scene.bookmarks.none { state.scene.frameAt(it) == state.frame }) state.toggleBookmark()
            Shortcut.SetRangeIn -> state.setRangeIn()
            Shortcut.SetRangeOut -> state.setRangeOut()
            Shortcut.ToggleBookmark -> state.toggleBookmark()
            Shortcut.QuickEffects -> if (picked) { state.playing = false; state.quickEffectsOpen = true } else return false
            Shortcut.ToggleHide -> {
                val layers = state.chosenLayers
                if (layers.isEmpty()) return false
                val hide = layers.any { !it.hidden }
                state.edit { s -> layers.fold(s) { acc, layer -> acc.update(layer.id) { it.withHidden(hide) } } }
            }
            Shortcut.ToggleLock -> {
                val layers = state.chosenLayers
                if (layers.isEmpty()) return false
                val lock = if (layers.any { it.node["lock"] == null }) "all" else null
                state.edit { s -> layers.fold(s) { acc, layer -> acc.update(layer.id) { it.withLock(lock) } } }
            }
            Shortcut.FlipHorizontal -> {
                val layer = state.selectedLayer ?: return false
                if (layer.kind == "audio") return false
                state.flip(horizontal = true)
            }
            Shortcut.FlipVertical -> {
                val layer = state.selectedLayer ?: return false
                if (layer.kind == "audio") return false
                state.flip(horizontal = false)
            }
            Shortcut.ResetTransform -> {
                val layer = state.selectedLayer ?: return false
                if (layer.kind == "audio") return false
                state.resetTransform(listOf(0, 1, 2, 3, 4, 5))
            }
            Shortcut.ToggleClippingMask -> if (state.canClip) state.toggleClippingMask() else return false
            Shortcut.GroupLayers -> if (MultiSelect.active && MultiSelect.ids.size >= 2) state.groupLayers(MultiSelect.ids) else return false
            Shortcut.UngroupLayer -> if (state.selectedLayer?.canUngroup == true) state.askUngroup() else return false
            Shortcut.CopyEffects -> {
                val list = state.selectedLayer?.effects.orEmpty()
                if (list.isEmpty()) return false
                EffectClipboard.copy(list, list.indices.toSet())
            }
            Shortcut.PasteEffects -> if (picked && EffectClipboard.effects.isNotEmpty()) state.pasteEffectsOnChosen() else return false
            Shortcut.PasteStyle -> if (state.canPasteStyle) state.stylePasteFeedback = state.pasteStyleOnChosen() else return false
            Shortcut.SplitIntoLayers -> {
                val layer = state.selectedLayer?.takeIf { it.mediaFill?.video == false } ?: return false
                state.playing = false
                state.splitLayer = layer.id
            }
            Shortcut.BeatMarkers -> {
                if (state.selectedLayer?.soundUri == null) return false
                state.playing = false
                state.beatMarkersOpen = true
            }
            Shortcut.BeatLink -> {
                if (state.selectedLayer?.soundUri == null) return false
                state.playing = false
                state.beatLinkOpen = true
            }
            Shortcut.ToggleLoop -> state.settings.loopingPlay = !state.settings.loopingPlay
            Shortcut.TransformTool -> return state.openTransformTab(0)
            Shortcut.RotateTool -> return state.openTransformTab(1)
            Shortcut.SizeTool -> return state.openTransformTab(2)
            Shortcut.TiltTool -> return state.openTransformTab(3)
            Shortcut.SkewTool -> return state.openTransformTab(4)
            Shortcut.PivotTool -> return state.openTransformTab(5)
            Shortcut.EffectsPanel -> {
                if (state.selectedLayer == null) return false
                state.easingOpen = false
                state.valueCurveOpen = false
                state.volumeOpen = false
                state.effectIndex = -1
                state.panel = EditorPanel.Effects
                state.revealCount++
            }
            Shortcut.EffectBrowser -> {
                if (!picked) return false
                state.playing = false
                state.effectCategory = if (!MultiSelect.active && state.selectedLayer?.kind == "audio") "audio" else null
                state.effectTargets = if (MultiSelect.active) MultiSelect.ids else null
                state.effectBrowserOpen = true
            }
            Shortcut.ColorFillPanel -> {
                val layer = state.selectedLayer ?: return false
                if (layer.kind in setOf("audio", "camera", "model", "light", "nullobj")) return false
                state.easingOpen = false
                state.valueCurveOpen = false
                state.volumeOpen = false
                state.panel = EditorPanel.ColorFill
                state.revealCount++
            }
            Shortcut.BorderShadowPanel -> {
                val layer = state.selectedLayer ?: return false
                if (layer.kind in setOf("audio", "camera", "model", "light", "nullobj")) return false
                state.easingOpen = false
                state.valueCurveOpen = false
                state.volumeOpen = false
                state.panel = EditorPanel.BorderShadow
                state.revealCount++
            }
            Shortcut.BlendingPanel -> {
                val layer = state.selectedLayer ?: return false
                if (layer.kind in setOf("audio", "camera", "light", "nullobj")) return false
                state.easingOpen = false
                state.valueCurveOpen = false
                state.volumeOpen = false
                state.panel = EditorPanel.Blending
                state.revealCount++
            }
            Shortcut.SpeedPanel -> {
                if (state.selectedLayer?.speedable != true) return false
                state.easingOpen = false
                state.valueCurveOpen = false
                state.volumeOpen = false
                state.panel = EditorPanel.Speed
                state.revealCount++
            }
            Shortcut.VolumePanel -> {
                val layer = state.selectedLayer ?: return false
                if (layer.kind != "audio" && layer.mediaFill?.video != true) return false
                state.easingOpen = false
                state.valueCurveOpen = false
                state.panel = EditorPanel.Tools
                state.volumeOpen = true
                state.revealCount++
            }
            Shortcut.GraphEditor -> {
                if (state.easingOpen || state.valueCurveOpen) {
                    state.easingOpen = false
                    state.valueCurveOpen = false
                }
                else {
                    val layer = state.selected ?: return false
                    val ref = state.keyTarget?.ref ?: return false
                    state.openEasing(layer, ref)
                }
            }
            Shortcut.Presets -> {
                if (!picked) return false
                state.playing = false
                state.presetsOpen = true
            }
            Shortcut.ToggleGrid -> state.gridMode = !state.gridMode
            Shortcut.ShowKeyframed -> state.toggleKeyframedFilter()
            Shortcut.ToggleShy -> state.toggleShyFilter()
            Shortcut.ToggleCollapseTransform -> state.toggleCollapseTransform()
            Shortcut.CanvasZoomIn -> state.zoomStep(true)
            Shortcut.CanvasZoomOut -> state.zoomStep(false)
            Shortcut.CanvasReset -> state.resetCanvasView()
            Shortcut.Library, Shortcut.Inspector -> DeskDrop.panelKey?.invoke(action == Shortcut.Library) ?: return false
            Shortcut.MoveLeft -> return move(-1f, 0f)
            Shortcut.MoveRight -> return move(1f, 0f)
            Shortcut.MoveUp -> return move(0f, -1f)
            Shortcut.MoveDown -> return move(0f, 1f)
            Shortcut.MoveLeft10 -> return move(-10f, 0f)
            Shortcut.MoveRight10 -> return move(10f, 0f)
            Shortcut.MoveUp10 -> return move(0f, -10f)
            Shortcut.MoveDown10 -> return move(0f, 10f)
            Shortcut.Save -> { state.commitTyping(); state.endGesture(); state.hint(R.string.compress_saved) }
            Shortcut.Export -> { state.playing = false; state.exportOpen = true }
            Shortcut.CloseProject -> close()
            else -> return false
        }
        return true
    }

    fun publish() {
        DeskDrop.keyNames.clear()
        Shortcut.entries.forEach { DeskDrop.keyNames[it.name] = text(it) }
        DeskDrop.panelChord = { event ->
            when (find(chord(event))) {
                Shortcut.Library -> true
                Shortcut.Inspector -> false
                else -> null
            }
        }
    }

    internal fun encode(map: Map<Shortcut, List<MenuKey>>): String = JSONObject().also { json ->
        map.forEach { (action, keys) ->
            json.put(action.name, JSONArray(keys.map { k -> "${k.key.keyCode}:" + (if (k.command) "c" else "") + (if (k.alt) "a" else "") + (if (k.shift) "s" else "") + (if (k.ctrl) "t" else "") }))
        }
    }.toString()

    internal fun decode(text: String?): Map<Shortcut, List<MenuKey>> = runCatching {
        val json = JSONObject(text ?: return emptyMap())
        val saved = LinkedHashMap<Shortcut, List<MenuKey>>()
        for (action in Shortcut.entries) {
            if (!json.has(action.name)) continue
            val list = json.optJSONArray(action.name) ?: continue
            saved[action] = (0 until list.length()).mapNotNull { i ->
                runCatching {
                    val raw = list.opt(i) as? String ?: return@mapNotNull null
                    val (code, mods) = raw.split(':').let { it[0] to it.getOrElse(1) { "" } }
                    code.toLongOrNull()?.let { MenuKey(Key(it), command = 'c' in mods, alt = 'a' in mods, shift = 's' in mods, ctrl = 't' in mods) }
                }.getOrNull()
            }
        }
        if (Shortcut.QuickEffects !in saved && saved[Shortcut.PlayPause] == listOf(plain(Key.Spacebar), plain(Key.Spacebar, shift = true))) saved[Shortcut.PlayPause] = listOf(plain(Key.Spacebar))
        val claimed = saved.values.flatten().toSet()
        saved + Shortcut.entries.filter { it !in saved && it.defaults.any(claimed::contains) }.associateWith { it.defaults - claimed }
    }.getOrDefault(emptyMap())
}

internal fun DeskShortcuts.wheelChord(event: PointerEvent): MenuKey? {
    val delta = event.changes.firstOrNull()?.scrollDelta ?: return null
    val amount = if (delta.y != 0f) delta.y else delta.x
    if (amount == 0f) return null
    val keys = event.keyboardModifiers
    val mac = ShortcutPlatform.mac
    return MenuKey(if (amount < 0f) WheelUp else WheelDown, command = if (mac) keys.isMetaPressed else keys.isCtrlPressed, alt = keys.isAltPressed, shift = keys.isShiftPressed, ctrl = mac && keys.isCtrlPressed)
}

internal fun DeskShortcuts.wheel(state: EditorState, event: PointerEvent, close: () -> Unit): Boolean {
    val delta = event.changes.first().scrollDelta
    return wheel(state, wheelChord(event) ?: return false, if (delta.y != 0f) delta.y else delta.x, close)
}
