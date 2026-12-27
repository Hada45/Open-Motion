import AmApp
import SwiftUI

struct TimelineMenus: ViewModifier {
    let host: TimelineHost
    let spot: (Offset?) -> CGRect
    @State private var stretch: Set<Int64>?
    @State private var style: CGRect?

    func body(content: Content) -> some View {
        content
            .layer(host.view.menuAt) { (at: Offset) in menu(at) }
            .layer(host.view.renameId) { (id: KotlinLong) in rename(id.int64Value) }
            .layer(stretch) { (ids: Set<Int64>) in StretchSheet(state: host.state, ids: ids) { stretch = nil } }
            .layer(style) { (at: CGRect) in options(at) }
    }

    private func menu(_ at: Offset) -> some View {
        Popup(at: spot(at), width: 250, close: close) {
            if let id = host.view.menuId?.int64Value { clip(id, at) } else { empty }
        }
    }

    private func rename(_ id: Int64) -> some View {
        NamePrompt(title: tr(R.rename), start: host.state.scene.layer(id: id)?.label ?? "", editor: true, close: { host.view.renameId = nil }) { typed in
            let name = typed.trimmingCharacters(in: .whitespaces)
            if !name.isEmpty { host.state.renameLayer(id: id, label: name) }
            host.view.renameId = nil
        }
    }

    @ViewBuilder private func options(_ at: CGRect) -> some View {
        if let snapshot = StyleClipboard.shared.snapshot {
            let chosen = StyleClipboard.shared.selection as? Set<StylePart> ?? []
            Popup(at: at, width: 250, close: { style = nil }) {
                PasteStylePanel(snapshot: snapshot, selected: chosen, onToggle: { StyleClipboard.shared.toggle(part: $0) }, onBack: nil, onCancel: { style = nil }) {
                    style = nil
                    pasteStyle(StyleClipboard.shared.activeSelection())
                }
            }
        }
    }

    private func close() { host.view.menuAt = nil }

    private func row(_ name: Int32, on: Bool = true, divider: Bool = false, _ action: @escaping () -> Void) -> some View {
        MenuRow(tr(name), enabled: on, divider: divider) { close(); action() }
    }

    private func pasteStyle(_ parts: Set<StylePart>) {
        StructureUiKt.styleToast(context: Desk.shared.context, pasted: host.state.pasteStyleOnChosen(parts: parts), onto: true)
    }

    @ViewBuilder private func clip(_ id: Int64, _ at: Offset) -> some View {
        let many = MultiSelect.shared.active
        edits(at)
        if many && MultiSelect.shared.ids.count > 1 { several }
        if !many, let layer = host.state.scene.layer(id: id) { single(layer, id) }
        order(id, many)
        if !many { sounds(id) }
    }

    @ViewBuilder private func edits(_ at: Offset) -> some View {
        let state = host.state, key = host.view.menuOnKey
        if key {
            row(R.desk_key_copy_keyframes) { state.doCopyKeyframes() }
            row(R.desk_key_paste_keyframes) { state.pasteKeyframes() }
        }
        row(R.timeline_cut, divider: key) { state.doCopySelected(); state.deleteChosen() }
        row(R.crash_copy) { state.doCopySelected() }
        row(R.downloader_paste, on: state.canPaste) { state.pasteLayer() }
        MenuRow(tr(R.menu_paste_style), enabled: state.canPasteStyle, trailing: ChromeIcons.shared.ChevronRight, trailingName: tr(R.style_options), trailingAction: { close(); style = spot(at) }) {
            close()
            pasteStyle(StyleClipboard.shared.activeSelection())
        }
        row(R.home_duplicate) { state.duplicateChosen() }
        row(R.timeline_split) { state.split() }
        row(R.delete) { state.deleteChosen() }
    }

    @ViewBuilder private var several: some View {
        let state = host.state
        row(R.structure_group) { host.group() }
        row(R.multi_stretch_timing, on: state.chosenLayers.contains { $0.endTime > $0.startTime }) {
            state.playing = false
            stretch = Set(state.chosenLayers.map(\.id))
        }
    }

    @ViewBuilder private func single(_ layer: Layer, _ id: Int64) -> some View {
        if layer.isEditableGroup { row(R.layer_tool_edit_group) { host.state.enterGroup(id: id) } }
        if layer.isPlainGroup { row(R.layer_tool_ungroup, on: layer.canUngroup) { host.state.askUngroup() } }
    }

    @ViewBuilder private func order(_ id: Int64, _ many: Bool) -> some View {
        row(host.state.scene.layer(id: id)?.hidden == true ? R.a11y_show_layer : R.a11y_hide_layer) { host.state.toggleHidden(id: id) }
        row(R.rename, on: !many) { host.view.renameId = KotlinLong(value: id) }
        row(R.timeline_bring_forward) { host.raise(id: id, by: 1) }
        row(R.timeline_send_backward) { host.raise(id: id, by: -1) }
    }

    @ViewBuilder private func sounds(_ id: Int64) -> some View {
        let state = host.state
        if let video = state.scene.layer(id: id)?.mediaFill, video.video { ProxyRow(uri: video.uri, close: close) }
        if state.scene.layer(id: id)?.soundUri != nil {
            row(R.beat_markers_title) { state.playing = false; state.beatMarkersOpen = true }
            row(R.beat_link) { state.playing = false; state.beatLinkOpen = true }
            row(R.midi_markers_title) { state.playing = false; state.midiMarkersOpen = true }
        }
        row(state.soloActive(id: id) ? R.layer_solo_off : R.layer_solo) { state.toggleSolo(id: id) }
    }

    @ViewBuilder private var empty: some View {
        let state = host.state, marks = ExportMarks.shared
        row(R.downloader_paste, on: state.canPaste) { state.pasteLayer() }
        row(R.timeline_add_bookmark) {
            if !state.scene.bookmarks.contains(where: { state.scene.frameAt(timeMs: $0.int32Value) == state.frame }) { state.toggleBookmark() }
        }
        row(R.menu_remove_all_bookmarks, on: !state.scene.bookmarks.isEmpty) { state.removeAllBookmarks() }
        row(R.menu_select_all_layers) { state.selectAll() }
        row(R.menu_remove_empty_gaps, on: state.hasEmptyGaps) { state.removeEmptyGaps() }
        row(R.range_set_in) { state.setRangeIn() }
        row(R.range_set_out) { state.setRangeOut() }
        row(R.range_clear, on: marks.inMs != nil || marks.outMs != nil) { state.clearRange() }
    }
}
