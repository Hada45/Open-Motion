import AmApp
import SwiftUI

struct ProxyRow: View {
    let uri: String
    let close: () -> Void

    var body: some View {
        Hosted(make: { ProxyHost(uri: uri) }, start: { $0.start() }, stop: { $0.stop() }) { host in
            MenuRow(tr(host.proxied ? R.menu_remove_proxy : R.menu_create_proxy), enabled: host.enabled) { host.toggle(); close() }
        }
    }
}

struct MenuRow: View {
    let text: String
    var enabled = true
    var icon: ImageVector?
    var sub: String?
    var trailing: ImageVector?
    var trailingName: String?
    var trailingAction: (() -> Void)?
    var divider = false
    var busy = false
    let action: () -> Void

    init(_ text: String, enabled: Bool = true, icon: ImageVector? = nil, sub: String? = nil, trailing: ImageVector? = nil, trailingName: String? = nil, trailingAction: (() -> Void)? = nil, divider: Bool = false, busy: Bool = false, action: @escaping () -> Void = {}) {
        self.text = text
        self.enabled = enabled
        self.icon = icon
        self.sub = sub
        self.trailing = trailing
        self.trailingName = trailingName
        self.trailingAction = trailingAction
        self.divider = divider
        self.busy = busy
        self.action = action
    }

    var body: some View {
        VStack(spacing: 0) {
            if divider { Am.MenuLine.frame(height: 1).padding(.horizontal, 12) }
            HStack(spacing: 0) {
                Press(text, enabled: enabled, scale: 1, tint: Am.OnDark.opacity(0.1), action: action) {
                    HStack(spacing: 12) {
                        if let icon { Icon(icon, 24) }
                        VStack(alignment: .leading, spacing: 0) {
                            label(text, 15, Am.OnDark).lineLimit(1)
                            if let sub { label(sub, 10, Am.OnDark).lineLimit(1) }
                        }
                        Spacer(minLength: 8)
                        if busy { Spinner(size: 18) }
                        if let trailing, trailingAction == nil { Icon(trailing, 24) }
                    }
                    .padding(.leading, 16).padding(.trailing, 14).frame(minHeight: 44).contentShape(Rectangle())
                }
                if let trailing, let trailingAction {
                    Press(trailingName, enabled: enabled, action: trailingAction) { Icon(trailing, 24).frame(width: 44, height: 44) }
                }
            }
        }
    }
}

struct LayerMenu: View {
    let state: EditorState
    let at: CGRect
    let close: () -> Void
    @State private var info = false

    var body: some View {
        let media = state.selectedLayer?.mediaFill
        if info, let media, let record = state.scene.media(uri: media.uri) {
            MediaInfoDialog(state: state, record: record, video: media.video) { info = false; close() }
        } else {
            Popup(at: at, width: 250, close: close) { rows }
        }
    }

    @ViewBuilder private var rows: some View {
        let layer = state.selectedLayer, multi = MultiSelect.shared.active
        let media = layer?.mediaFill, video = media.flatMap { $0.video ? $0 : nil }
        let record = media.flatMap { state.scene.media(uri: $0.uri) }
        if layer?.link == nil && !multi { MenuRow(tr(R.menu_save_to_my_assets)) { saveElement() } }
        if layer?.kind != "audio" {
            MenuRow(tr(R.menu_flip_horizontally)) { state.flip(horizontal: true); close() }
            MenuRow(tr(R.menu_flip_vertically)) { state.flip(horizontal: false); close() }
            if media != nil && !multi { MenuRow(tr(R.layer_tool_crop)) { close(); state.openCrop() } }
            MenuRow(tr(R.menu_fit_to_canvas)) { area("fit") }
            MenuRow(tr(R.menu_fill_the_canvas)) { area("fill") }
            MenuRow(tr(R.menu_stretch_to_canvas)) { area("stretch") }
            if state.canIgnoreCamera && !multi {
                MenuRow(tr(layer?.node.get(attr: "ignoreCamera") == "true" ? R.menu_follow_camera : R.menu_ignore_camera)) { state.toggleIgnoreCamera(); close() }
            }
            let group = layer?.isPlainGroup == true && !multi
            MenuRow(tr(layer?.node.get(attr: "clippingMask") == "true" ? R.menu_release_clipping_mask : R.menu_create_clipping_mask), enabled: state.canClip, divider: !group) { state.toggleClippingMask(); close() }
            if group { MenuRow(tr(R.layer_tool_ungroup), enabled: layer?.canUngroup == true, divider: true) { close(); state.askUngroup() } }
            MenuRow(tr(R.menu_convert_to_outline), enabled: layer.map { $0.kind == "text" || ($0.kind == "shape" && (!$0.shape.isEmpty || $0.outlineShape != nil)) } == true) { outline() }
        }
        if let video {
            MenuRow(tr(R.menu_extract_audio), enabled: layer?.remapped != true) { extract() }
            if !multi { MenuRow(tr(R.draw_title_track_motion)) { close(); state.startTracking() } }
            if !multi { ProxyRow(uri: video.uri, close: close) }
        }
        if layer?.soundUri != nil && !multi {
            MenuRow(tr(R.menu_mark_beats)) { state.playing = false; state.beatMarkersOpen = true; close() }
            MenuRow(tr(R.beat_link)) { state.playing = false; state.beatLinkOpen = true; close() }
        }
        if !state.scene.bookmarks.isEmpty && !multi { MenuRow(tr(R.menu_remove_all_bookmarks)) { state.removeAllBookmarks(); close() } }
        if record != nil { MenuRow(tr(R.media_info)) { info = true } }
        LabelColours(state: state, close: close)
        if !multi && state.hasEmptyGaps { MenuRow(tr(R.menu_remove_empty_gaps)) { _ = state.removeEmptyGaps(); close() } }
        MenuRow(tr(R.range_set_in)) { state.setRangeIn(); close() }
        MenuRow(tr(R.range_set_out)) { state.setRangeOut(); close() }
        if ExportMarks.shared.inMs != nil || ExportMarks.shared.outMs != nil { MenuRow(tr(R.range_clear)) { state.clearRange(); close() } }
        if video != nil && !multi { MenuRow(tr(R.reframe_title)) { state.playing = false; state.reframeOpen = true; close() } }
        if layer?.soundUri != nil && !multi { MenuRow(tr(R.midi_markers_title)) { state.playing = false; state.midiMarkersOpen = true; close() } }
        if !state.chosenLayers.isEmpty && state.chosenLayers.allSatisfy({ state.sampleMs > $0.endTime }) { MenuRow(tr(R.menu_extend_end_to_playhead)) { state.moveClipEdges(end: true, extend: true); close() } }
    }

    private func saveElement() {
        let context = Desk.shared.context
        Task {
            try? await ElementUiKt.saveToMyElementsNotified(state: state, context: context, store: ProjectStore(context: context))
            close()
        }
    }

    private func extract() {
        Task { try? await state.askExtractAudio(context: Desk.shared.context) }
        close()
    }

    private func area(_ mode: String) { Task { try? await state.compositionArea(mode: mode); close() } }
    private func outline() { Task { try? await state.convertToOutline(); close() } }
}

private struct LabelColours: View {
    let state: EditorState
    let close: () -> Void

    var body: some View {
        let chosen = state.selectedLayer?.labelColour
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 0) {
                ForEach(Array(([nil] + LabelColour.entries.map { Optional($0) }).enumerated()), id: \.offset) { _, colour in
                    let name = colour.map { ColorFillPanelKt.colourText(argb: $0.start, separator: " ") } ?? tr(R.none)
                    Press(name, scale: 1, action: { state.edit { $0.withLabelColour(colour: colour) }; close() }) {
                        LabelSwatch(colour: colour, chosen: colour == chosen).frame(width: 34, height: 40)
                    }
                    .accessibilityAddTraits(colour == chosen ? .isSelected : [])
                }
            }
            .padding(.leading, 10)
        }
        .frame(height: 40).overlay(alignment: .top) { Am.MenuLine.frame(height: 1).padding(.horizontal, 12) }
    }
}

private struct LabelSwatch: View {
    let colour: LabelColour?
    let chosen: Bool

    var body: some View {
        let inset: CGFloat = chosen ? 1.8 : 0
        ZStack {
            if chosen { RoundedRectangle(cornerRadius: 4, style: .continuous).fill(Am.OnDark) }
            if let colour {
                RoundedRectangle(cornerRadius: chosen ? 2.5 : 3, style: .continuous)
                    .fill(LinearGradient(colors: [Color(argb: colour.start), Color(argb: colour.end)], startPoint: .topLeading, endPoint: .bottomTrailing)).padding(inset)
            } else {
                RoundedRectangle(cornerRadius: 2.5, style: .continuous).fill(Am.Faint).padding(inset)
                Path { p in
                    p.move(to: CGPoint(x: 3.8, y: 3.8)); p.addLine(to: CGPoint(x: 20.2, y: 20.2))
                    p.move(to: CGPoint(x: 20.2, y: 3.8)); p.addLine(to: CGPoint(x: 3.8, y: 20.2))
                }
                .stroke(.white, style: StrokeStyle(lineWidth: 1.3, lineCap: .round))
            }
        }
        .frame(width: 24, height: 24)
    }
}

struct CopyPasteMenu: View {
    let state: EditorState
    var at = CGRect.zero
    let close: () -> Void
    @State private var styleOpen = false
    @State private var saved: SavedPreset?
    private let context = Desk.shared.context

    init(state: EditorState, at: CGRect = .zero, close: @escaping () -> Void) {
        self.state = state
        self.at = at
        self.close = close
    }

    var body: some View {
        if let saved {
            PresetSavedDialog(preset: saved, store: PresetStore(context: context), close: close)
        } else {
            Popup(at: CGRect(x: at.maxX - 250, y: at.minY, width: 250, height: 33), width: 250, close: close) { rows }
        }
    }

    @ViewBuilder private var rows: some View {
        let snapshot = StyleClipboard.shared.snapshot
        if styleOpen, let snapshot {
            PasteStylePanel(snapshot: snapshot, selected: StyleClipboard.shared.selection as? Set<StylePart> ?? [], onToggle: { StyleClipboard.shared.toggle(part: $0) }, onBack: { styleOpen = false }, onCancel: close) {
                let parts = StyleClipboard.shared.activeSelection()
                StructureUiKt.styleToast(context: context, pasted: state.pasteStyleOnChosen(parts: parts), onto: true)
                close()
            }
        } else {
            let layer = state.selectedLayer, count = Int32(state.chosenLayers.count), paste = max(1, state.pasteCount)
            MenuRow(tr(R.menu_select_all_layers), enabled: !state.scene.layers.isEmpty, icon: ChromeIcons.shared.SelectAll) { state.selectAll(); close() }
            MenuRow(trn(P.menu_duplicate_layers, max(count, 1)), enabled: count > 0, icon: ChromeIcons.shared.Duplicate) { state.duplicateChosen(); close() }
            MenuRow(tr(R.menu_save_preset), enabled: layer.map { PresetActionsKt.canSavePreset(layer: $0) } == true, icon: ChromeIcons.shared.SavePreset) {
                Task {
                    saved = try? await PresetScreenKt.savePresetReported(state: state, store: PresetStore(context: context), context: context)
                    if saved == nil { close() }
                }
            }
            MenuRow(trn(P.menu_copy_layers, max(count, 1)), enabled: count > 0, icon: ChromeIcons.shared.Copy, sub: tr(R.menu_with_its_style)) { state.doCopySelected(); close() }
            MenuRow(trn(P.menu_paste_layers, paste), enabled: state.canPaste, icon: ChromeIcons.shared.Paste) { state.pasteLayer(); close() }
            let canStyle = state.canPasteStyle
            MenuRow(tr(R.menu_paste_style), enabled: canStyle, icon: ChromeIcons.shared.PasteStyle, trailing: ChromeIcons.shared.ChevronRight, trailingName: tr(R.style_options), trailingAction: canStyle ? { styleOpen = true } : nil) {
                StructureUiKt.styleToast(context: context, pasted: state.pasteStyleOnChosen(parts: StyleClipboard.shared.activeSelection()), onto: true)
                close()
            }
            if state.scene.isElement || state.inGroup {
                MenuRow(tr(R.menu_set_intro_end), divider: true) { state.markIntroEnd(); close() }
                MenuRow(tr(R.menu_set_outro_start)) { state.markOutroStart(); close() }
            }
            let videos = state.project.videoUris().sorted()
            if !videos.isEmpty {
                MenuRow(tr(R.menu_create_all_proxies), divider: true) {
                    for uri in videos { VideoProxies.shared.create(context: context, uri: uri) }
                    close()
                }
            }
        }
    }
}
