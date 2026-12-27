import AmApp
import SwiftUI

private typealias Cut = KotlinPair<KotlinLong, KotlinLong>

struct MultiBar: View {
    let state: EditorState
    var spread = false
    @State private var transition: [Cut]?
    @State private var animation: Set<Int64>?
    @State private var stretch: Set<Int64>?
    @State private var more = false
    @State private var styleOpen = false
    @State private var moreAt = CGRect.zero

    var body: some View {
        let layers = state.chosenLayers, ids = layers.map(\.id)
        let cuts: [Cut] = ids.count == 2
            ? (state.scene.cutBetween(first: ids[0], second: ids[1]).map { [KotlinPair(first: KotlinLong(value: $0.first!.id), second: KotlinLong(value: $0.second!.id))] } ?? [])
            : state.scene.selectedCuts(ids: Set(ids.map { KotlinLong(value: $0) }))
        VStack(spacing: 0) {
            GeometryReader { space in
                let cell = min(40, (space.size.width - 12) / 8.7), height = space.size.height - 12
                HStack(spacing: 0) {
                    BarButton(PanelIcons.shared.More, tr(R.structure_more_actions), width: cell, height: height, enabled: !layers.isEmpty) { styleOpen = false; more = true }
                        .onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { moreAt = $0 }
                    FrameButtons(state: state, layers: layers, ids: ids, cell: cell, height: height)
                    Spacer(minLength: 0)
                    BarButton(ChromeIcons.shared.Transition, tr(R.transition_add_between), width: cell, height: height) {
                        if !cuts.isEmpty { state.playing = false; transition = cuts }
                        else { toast(tr(layers.count > 2 ? R.multi_no_cut : layers.count != 2 ? R.transition_needs_two : layers.contains { !$0.canAnimate } ? R.transition_needs_visual : R.transition_needs_order), long: true) }
                    }
                    .dimmed(cuts.isEmpty)
                    Spacer(minLength: 0)
                    BarButton(SelectionIcons.shared.Align[0], tr(R.structure_align_starts), width: cell * 0.9, height: height, enabled: layers.count > 1) { state.alignClipTimes(mode: 0) }.accessibilityHint(layers.count > 1 ? "" : tr(R.desk_needs_two_layers))
                    BarButton(SelectionIcons.shared.DistributeHorizontal, tr(R.structure_distribute_starts), width: cell * 0.9, height: height, enabled: layers.count > 2) { state.alignClipTimes(mode: 1) }.accessibilityHint(layers.count > 2 ? "" : tr(R.desk_needs_three_layers))
                    BarButton(SelectionIcons.shared.Align[2], tr(R.structure_align_ends), width: cell * 0.9, height: height, enabled: layers.count > 1) { state.alignClipTimes(mode: 2) }.accessibilityHint(layers.count > 1 ? "" : tr(R.desk_needs_two_layers))
                }
                .background(Am.PanelInset, in: RoundedRectangle(cornerRadius: 3, style: .continuous)).padding(6)
            }
            .frame(height: 48)
            if spread { ScrollView { VStack(spacing: 0) { rows(layers) }.background(Am.Button).rounded(8).padding(6) }.scrollBounceBehavior(.basedOnSize) }
        }
        .layer(more) { Popup(at: moreAt, width: 250) { styleOpen = false; more = false } content: { rows(layers) } }
        .layer(transition) { cuts in TransitionSheet(state: state, pairs: cuts) { transition = nil } }
        .layer(animation) { ids in AnimationSheet(state: state, ids: ids) { animation = nil } }
        .layer(stretch) { ids in StretchSheet(state: state, ids: ids) { stretch = nil } }
    }

    @ViewBuilder private func rows(_ layers: [Layer]) -> some View {
        let context = Desk.shared.context
        let closeMore = { styleOpen = false; more = false }
        if styleOpen, let snapshot = StyleClipboard.shared.snapshot {
            PasteStylePanel(snapshot: snapshot, selected: StyleClipboard.shared.selection as? Set<StylePart> ?? [], onToggle: { StyleClipboard.shared.toggle(part: $0) }, onBack: { styleOpen = false }, onCancel: closeMore) {
                let parts = StyleClipboard.shared.activeSelection()
                closeMore()
                StructureUiKt.styleToast(context: context, pasted: state.pasteStyleOnChosen(parts: parts), onto: true)
            }
        } else {
            let copied = EffectClipboard.shared.effects, muted = state.chosenMuted, style = state.canPasteStyle
            MenuRow(tr(R.effects_add_to_all)) {
                closeMore()
                state.playing = false
                state.effectCategory = nil
                state.effectTargets = Set(layers.map { KotlinLong(value: $0.id) })
                state.effectBrowserOpen = true
            }
            MenuRow(tr(R.effects_paste_all), enabled: !copied.isEmpty, sub: copied.isEmpty ? tr(R.effects_none_copied) : trn(P.effects_count, Int32(copied.count))) {
                closeMore()
                StructureUiKt.pasteEffectsOnSelection(state: state, context: context)
            }
            MenuRow(tr(R.multi_animation)) {
                closeMore()
                state.playing = false
                if layers.contains(where: { $0.canAnimate }) { animation = Set(layers.map(\.id)) } else { toast(trn(P.multi_applied_count, 0, "0")) }
            }
            MenuRow(tr(R.multi_presets)) { closeMore(); state.playing = false; state.presetsOpen = true }
            MenuRow(tr(R.menu_paste_style), enabled: style, icon: ChromeIcons.shared.PasteStyle, sub: spread && !style ? tr(R.desk_style_not_copied) : nil, trailing: ChromeIcons.shared.ChevronRight, trailingName: tr(R.style_options), trailingAction: style ? { styleOpen = true } : nil) {
                closeMore()
                StructureUiKt.styleToast(context: context, pasted: state.pasteStyleOnChosen(parts: StyleClipboard.shared.activeSelection()), onto: true)
            }
            MenuRow(tr(R.structure_remove_audio_all), enabled: layers.contains { $0.mediaFill?.video == true }, sub: spread && !layers.contains { $0.mediaFill?.video == true } ? tr(R.desk_no_video_sound) : nil) {
                closeMore()
                let n = state.removeAudioOfChosen()
                toast(trn(P.structure_audio_removed, n, "\(n)"))
            }
            MenuRow(tr(muted ? R.structure_unmute_all : R.structure_mute_all), enabled: state.chosenHasSound) { closeMore(); _ = state.muteChosen(mute: !muted) }
            MenuRow(tr(R.multi_stretch_timing), enabled: layers.contains { $0.endTime > $0.startTime }) {
                closeMore()
                state.playing = false
                stretch = Set(layers.map(\.id))
            }
        }
    }
}

private struct FrameButtons: View {
    let state: EditorState
    let layers: [Layer]
    let ids: [Int64]
    let cell: CGFloat
    let height: CGFloat

    var body: some View {
        let end = !layers.isEmpty && state.timeMs >= layers.map(\.endTime).max()!
        let frame = state.frame, scene = state.scene
        let trims = layers.contains { scene.trimStartAt(layer: $0, frame: frame) != nil }
        let splits = layers.contains { scene.canSplitAt(layer: $0, frame: frame) }
        let shifts = scene.endShifts(ids: ids.map { KotlinLong(value: $0) }, frame: frame, sampleMs: state.sampleMs).map(\.int32Value)
        let grows = shifts.contains { $0 > 0 }, ends = shifts.contains { $0 != 0 }
        BarButton(end ? ChromeIcons.shared.SkipForward : ChromeIcons.shared.SkipBack, tr(end ? R.structure_move_ends : R.structure_move_starts), width: cell, height: height, enabled: !layers.isEmpty) { state.moveClipEdges(end: end, extend: false) }
        BarButton(PanelIcons.shared.TrimLeft, tr(R.a11y_trim_start), width: cell, height: height, enabled: trims) { state.trimChosen(start: true) }
        BarButton(PanelIcons.shared.Split, tr(R.timeline_split), width: cell, height: height, enabled: splits) { state.split() }
        BarButton(PanelIcons.shared.TrimRight, tr(grows ? R.a11y_extend_end : R.a11y_trim_end), width: cell, height: height, enabled: ends) { state.endChosenAtPlayhead() }
    }
}

struct MultiTopBar: View {
    let state: EditorState
    @State private var alignment = false
    @State private var groupMenu = false
    @State private var parentMenu = false
    @State private var groupAt = CGRect.zero
    @State private var parentAt = CGRect.zero

    private let names = [R.structure_align_left, R.structure_align_centre, R.structure_align_right, R.structure_align_top, R.structure_align_middle, R.structure_align_bottom]

    var body: some View {
        let ids = MultiSelect.shared.ids as? Set<KotlinLong> ?? [], tint = Am.OnAccent, some = !ids.isEmpty
        HStack(spacing: 0) {
            button(SelectionIcons.shared.Cancel, tr(R.structure_cancel_selection), 40) { MultiSelect.shared.clear() }
            if !alignment {
                label(trn(P.structure_layers_selected, Int32(ids.count), "\(ids.count)"), 14, tint).lineLimit(1).minimumScaleFactor(10.0 / 14).wide(.leading)
                Press(tr(R.structure_group), enabled: some, action: { Task { try? await state.groupLayersCentred(ids: ids as NSSet as! Set<KotlinLong>, blend: nil) } }) {
                    label(tr(R.structure_group), 14, tint, .semibold).lineLimit(1).minimumScaleFactor(10.0 / 14).padding(.horizontal, 4).frame(width: 80).frame(maxHeight: .infinity)
                }
                button(PanelIcons.shared.More, tr(R.structure_group_options), 40, enabled: ids.count > 1) { groupMenu = true }
                    .onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { groupAt = $0 }
                Press(tr(R.structure_link_parent), enabled: some, action: { parentMenu = true }) {
                    Drawing { $0.drawLayerParent(back: AmApp.Am.shared.Accent, ink: AmApp.Am.shared.OnAccent, dot: AmApp.Am.shared.OnAccent) }.box(40, 42)
                }
                .onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { parentAt = $0 }
                button(ChromeIcons.shared.Trash, tr(R.structure_delete_selected), 40, enabled: some) { state.deleteChosen() }
                button(SelectionIcons.shared.Next, tr(R.structure_alignment_options), 40) { alignment = true }
            } else {
                button(SelectionIcons.shared.Previous, tr(R.structure_group_options), nil) { alignment = false }
                ForEach(0..<6, id: \.self) { edge in
                    button(SelectionIcons.shared.Align[edge], tr(names[edge]), nil, enabled: some) { Task { try? await state.alignSelection(edge: Int32(edge)) } }
                }
                button(SelectionIcons.shared.DistributeVertical, tr(R.structure_distribute_vertical), nil, enabled: ids.count > 2) { Task { try? await state.distributeSelection(horizontal: false) } }
                button(SelectionIcons.shared.DistributeHorizontal, tr(R.structure_distribute_horizontal), nil, enabled: ids.count > 2) { Task { try? await state.distributeSelection(horizontal: true) } }
            }
        }
        .frame(maxHeight: .infinity)
        .background(Am.Accent.ignoresSafeArea(edges: [.top, .horizontal]))
        .layer(groupMenu) {
            Popup(at: groupAt, width: 250) { groupMenu = false } content: {
                MenuRow(tr(R.structure_group_mask), icon: SelectionIcons.shared.Mask) { groupMenu = false; Task { try? await state.groupLayersCentred(ids: ids, blend: "mask") } }
                MenuRow(tr(R.structure_group_exclude), icon: SelectionIcons.shared.Exclude) { groupMenu = false; Task { try? await state.groupLayersCentred(ids: ids, blend: "exclude") } }
                MenuRow(tr(R.structure_group_frames), icon: HomeIcons.shared.FrameRate) { groupMenu = false; Task { try? await state.groupAsFrames(ids: ids) } }
            }
        }
        .layer(parentMenu) { MultiParentMenu(state: state, at: parentAt) { parentMenu = false } }
    }

    private func button(_ icon: ImageVector, _ name: String, _ width: CGFloat?, enabled: Bool = true, action: @escaping () -> Void) -> some View {
        Press(name, enabled: enabled, action: action) { Icon(icon, 24, Am.OnAccent).frame(maxWidth: width == nil ? .infinity : nil).frame(width: width).frame(maxHeight: .infinity) }
    }
}

private struct ChoiceList: View {
    let state: EditorState
    let at: CGRect
    let items: [(text: String, layer: Layer?)]
    let close: () -> Void
    let pick: (Int) -> Void

    var body: some View {
        Hosted(make: { LayerPicturesHost(state: state) }, start: { $0.wanted = items.compactMap(\.layer); $0.start() }, stop: { $0.stop() }) { pictures in
            Popup(at: at, width: 220, close: close) {
                ForEach(items.indices, id: \.self) { i in
                    Press(items[i].text, scale: 1, tint: Am.OnDark.opacity(0.1), action: { pick(i); close() }) {
                        HStack(spacing: 10) {
                            if i > 0 { LayerThumbnail(pictures: pictures, layer: items[i].layer).frame(width: 28, height: 28) }
                            label(items[i].text, 15, Am.OnDark).lineLimit(2).multilineTextAlignment(.leading)
                            Spacer(minLength: 0)
                        }
                        .padding(.horizontal, 14).padding(.vertical, 6).frame(minHeight: 40).contentShape(Rectangle())
                    }
                }
            }
        }
    }
}

struct LayerThumbnail: View {
    let pictures: LayerPicturesHost
    let layer: Layer?

    var body: some View {
        if let layer {
            if let icon = pictures.icon(layer: layer) { Icon(icon, 24, Am.OnDark.opacity(0.8)) }
            else if let image = pictures.picture(layer: layer)?.picture() { Image(uiImage: image).resizable().scaledToFit() }
        }
    }
}

struct ParentMenu: View {
    let state: EditorState
    let at: CGRect
    let close: () -> Void

    var body: some View {
        if let layer = state.selected {
            let others = state.scene.layers.filter { $0.id != layer.id }.reversed() as [Layer]
            let current = layer.node.get(attr: "parent").flatMap { Int64($0) }
            ChoiceList(state: state, at: at, items: [(tr(R.structure_no_parent), nil)] + others.map { (($0.id == current ? "> " : "") + $0.shown, $0) }, close: close) { i in
                state.setParent(parentId: i == 0 ? nil : KotlinLong(value: others[i - 1].id))
            }
        }
    }
}

struct MultiParentMenu: View {
    let state: EditorState
    let at: CGRect
    let close: () -> Void

    var body: some View {
        let ids = MultiSelect.shared.ids as? Set<KotlinLong> ?? []
        let others = state.scene.layers.filter { !ids.contains(KotlinLong(value: $0.id)) }.reversed() as [Layer]
        ChoiceList(state: state, at: at, items: [(tr(R.structure_no_parent), nil)] + others.map { ($0.shown, $0) }, close: close) { i in
            let skipped = state.setParentOfChosen(parentId: i == 0 ? nil : KotlinLong(value: others[i - 1].id))
            if skipped > 0 { toast(tr(R.structure_link_parent_skipped), long: true) }
        }
    }
}

struct ObjectPage: View {
    let state: EditorState
    @State private var picking = false
    @State private var speaking = false

    var body: some View {
        Hosted(make: { ObjectImportHost(state: state) }, stop: { $0.stop() }) { host in
            ZStack {
                if picking { ElementPicker(state: state).transition(.opacity) }
                else { ObjectTiles(state: state, host: host, pick: { picking = true }, speak: { speaking = true }).transition(.opacity) }
            }
            .fill().animation(.enter, value: picking)
            .layer(speaking) { VoiceSheet(state: state) { speaking = false } }
            .layer(host.asking != nil) {
                AppDialog(cancel: { host.keep() }, title: { Text(verbatim: tr(R.model_detail_ask_title)) }, content: { Text(verbatim: host.askBody) }, buttons: {
                    DialogPill(host.keepLabel, primary: false, editor: true) { host.keep() }
                    DialogPill(host.allowLabel) { host.allow() }
                })
            }
        }
    }
}

private struct ObjectTiles: View {
    let state: EditorState
    let host: ObjectImportHost
    let pick: () -> Void
    let speak: () -> Void

    var body: some View {
        GeometryReader { space in
            let side = min(70, (space.size.width - 44) / 4)
            VStack(alignment: .leading, spacing: 8) {
                HStack(spacing: 8) {
                    tile(tr(R.camera), PanelIcons.shared.Camera, side, enabled: !state.inGroup, drags: true) { state.addCamera() }
                    tile(tr(R.light_layer), PanelIcons.shared.Brightness, side, drags: true) { state.addLight() }
                    tile(tr(R.structure_null), ChromeIcons.shared.NullObject, side, drags: true) { state.addNull(); PanelPartsKt.nullTip(context: Desk.shared.context) }
                    tile(tr(R.structure_empty_group), SelectionIcons.shared.Group, side, drags: true) { state.addEmptyGroup() }
                }
                HStack(spacing: 8) {
                    tile(tr(R.structure_asset_project), ChromeIcons.shared.AssetProject, side, action: pick)
                    tile(tr(R.structure_import_svg), ChromeIcons.shared.ImportSvg, side, enabled: !host.reading) { host.svg() }
                    tile(tr(R.structure_3d_model), ChromeIcons.shared.Model3d, side, enabled: !host.reading) { host.model() }
                    tile(tr(R.text_to_speech), ChromeIcons.shared.Captions, side, action: speak)
                }
            }
            .padding(10).fill(.topLeading)
        }
    }

    private func tile(_ name: String, _ icon: ImageVector, _ side: CGFloat, enabled: Bool = true, drags: Bool = false, action: @escaping () -> Void) -> some View {
        Press(name, enabled: enabled, scale: 0.95, action: action) {
            ZStack {
                Icon(icon, 24).padding(.top, 14).fill(.top)
                label(name, 11, Am.OnDark).lineLimit(2).multilineTextAlignment(.center).padding(.horizontal, 3).padding(.bottom, 4).frame(height: 40).fill(.bottom)
            }
            .frame(width: side, height: 80).background(Am.Button, in: RoundedRectangle(cornerRadius: 4, style: .continuous))
        }
        .when(enabled && drags) { $0.deskDrag(name, action) }
    }
}
