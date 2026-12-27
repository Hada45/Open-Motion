import AmApp
import SwiftUI

private let deleteRed = Color(argb: Int32(bitPattern: 0xFFD93A3A))

func effectName(_ effect: XmlNode, _ catalog: EffectCatalog?) -> String {
    let id = effect.get(attr: "id") ?? ""
    return catalog?.find(id: id)?.name ?? id.split(separator: ".").last.map(String.init) ?? ""
}

struct EffectsPanel: View {
    let state: EditorState
    @Environment(\.rail) private var rail

    var body: some View {
        Hosted(make: { EffectsHost(state: state) }, start: { $0.start() }, stop: { $0.stop() }) { host in
            EffectsBody(state: state, host: host, rail: rail)
        }
    }
}

private struct EffectsBody: View {
    let state: EditorState
    let host: EffectsHost
    let rail: Bool
    @State private var choosing = false
    @State private var menu = false
    @State private var moreAt = CGRect.zero

    var body: some View {
        if let layer = state.selectedLayer, let catalog = ClockKt.live(flow: state.engine.effects) as? EffectCatalog {
            if state.easingOpen && !rail { EasingPanel(state: state) } else { panel(layer, catalog) }
        } else { Color.clear }
    }

    @ViewBuilder private func panel(_ layer: Layer, _ catalog: EffectCatalog) -> some View {
        let list = EffectList(state: state, host: host, layer: layer, catalog: catalog, rail: rail)
        Group {
            if rail { list } else {
                HStack(spacing: 0) {
                    buttons(layer).frame(width: px(168)).tall()
                    list
                }
            }
        }
        .background(Am.Panel)
        .layer(choosing) {
            CopyEffectsDialog(names: layer.effects.map { effectName($0, catalog) }, dismiss: { choosing = false }) { ticked in
                EffectClipboard.shared.doCopy(all: layer.effects, ticked: Set(ticked.map { KotlinInt(int: Int32($0)) }))
                choosing = false
            }
        }
    }

    private func buttons(_ layer: Layer) -> some View {
        let target = state.keyTarget
        return VStack(spacing: 0) {
            FrameButton(icon: PanelIcons.shared.Back, name: R.topbar_back, enabled: true) { state.stepBack() }
            KeyframeButton(state: state, target: target)
            FrameButton(icon: PanelIcons.shared.Easing, name: R.a11y_easing, enabled: target != nil) {
                if let target { state.openEasing(layer: state.selected ?? layer, ref: target.ref, elsewhere: nil) } else { state.hintEasing(keys: 0, elsewhere: nil) }
            }
            FrameButton(icon: PanelIcons.shared.More, name: R.effects_more, enabled: layer.effects[safe: Int(state.effectIndex)] == nil) { menu = true }
                .onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { moreAt = $0 }
                .layer(menu) { Popup(at: moreAt) { menu = false } content: { items(layer) } }
        }
    }

    @ViewBuilder private func items(_ layer: Layer) -> some View {
        let clipboard = EffectClipboard.shared.effects
        PopupItem(tr(R.effects_remove_all), enabled: !layer.effects.isEmpty) {
            state.effectIndex = -1
            state.edit { $0.withoutEffects() }
            menu = false
        }
        PopupItem(tr(R.effects_copy_effects), enabled: !layer.effects.isEmpty) { choosing = true; menu = false }
        PopupItem(tr(clipboard.count == 1 ? R.effects_paste_effect : R.effects_paste_effects), enabled: !clipboard.isEmpty) { _ = state.pasteEffectsOnChosen(); menu = false }
    }
}

private struct FrameButton: View {
    let icon: ImageVector
    let name: Int32
    let enabled: Bool
    let action: () -> Void

    var body: some View { Press(tr(name), enabled: enabled, action: action) { Icon(icon, 24, Am.OnDark).fill() }.fill().tutorialGuard() }
}

private struct KeyframeButton: View {
    let state: EditorState
    let target: KeyTarget?

    var body: some View {
        let on = target.map { t in state.selected?.onKeyframe(ref: t.ref) ?? false } ?? false
        RecordingKeyframeButton(state: state, name: tr(on ? R.a11y_remove_keyframe : R.a11y_add_keyframe), icon: on ? PanelIcons.shared.KeyframeRemove : PanelIcons.shared.Keyframe, enabled: target != nil) { state.toggleKeyframe() }.fill()
    }
}

private struct EffectList: View {
    let state: EditorState
    let host: EffectsHost
    let layer: Layer
    let catalog: EffectCatalog
    let rail: Bool
    @State private var reorder: RowReorder

    init(state: EditorState, host: EffectsHost, layer: Layer, catalog: EffectCatalog, rail: Bool) {
        self.state = state
        self.host = host
        self.layer = layer
        self.catalog = catalog
        self.rail = rail
        _reorder = State(initialValue: RowReorder(pitch: rail ? 56 : 43.5))
    }

    var body: some View {
        let effects = layer.effects, marks = layer.aiMarks, index = Int(state.effectIndex), mode = host.view
        ScrollView(showsIndicators: false) {
            LazyVStack(spacing: 0) {
                ForEach(marks, id: \.kind) { AiMarkRow(state: state, mark: $0) }
                ForEach(Array(effects.enumerated()), id: \.offset) { i, effect in
                    EffectItem(state: state, host: host, reorder: reorder, layer: layer, index: i, count: effects.count, effect: effect, definition: catalog.find(id: effect.get(attr: "id") ?? ""), expanded: i == index, rail: rail, active: mode.active)
                }
                .id(reorder.generation)
                addButton
            }
            .coordinateSpace(name: "effects")
        }
        .background(Am.Panel).fill()
    }

    private var addButton: some View {
        Press(action: { state.playing = false; state.effectBrowserOpen = true }) {
            HStack(spacing: rail ? 8 : 6) {
                Icon(EffectIcons.shared.Add, rail ? 20 : 18, Am.OnDark)
                label(tr(R.add_effect), rail ? 15 : 14, Am.OnDark, rail ? .medium : .regular)
            }
            .wide().frame(height: rail ? 46 : 37).background(Am.Button).rounded(rail ? 8 : 5)
        }
        .padding(.horizontal, rail ? 10 : 6.5).padding(.vertical, rail ? 10 : 6.5).tutorialGuard()
    }
}

private struct EffectItem: View {
    let state: EditorState
    let host: EffectsHost
    let reorder: RowReorder
    let layer: Layer
    let index: Int
    let count: Int
    let effect: XmlNode
    let definition: EffectDefinition?
    let expanded: Bool
    let rail: Bool
    let active: EffectParam?
    @State private var offset: CGFloat = 0
    @State private var shrink: CGFloat = 0
    @State private var deleting = false
    @State private var height: CGFloat = 0
    @State private var passed = false
    @State private var way = 0
    @State private var help = false
    @Environment(\.layoutDirection) private var direction

    private var toStart: CGFloat { direction == .rightToLeft ? 1 : -1 }
    private var visible: Bool { effect.get(attr: "hidden") != "true" }
    private var corner: CGFloat { rail ? 8 : 5 }
    private var header: CGFloat { rail ? 48 : 37 }
    private var shape: RoundedRectangle { RoundedRectangle(cornerRadius: corner, style: .continuous) }

    var body: some View {
        ZStack(alignment: .top) {
            if offset > 0 {
                ZStack(alignment: .trailing) {
                    deleteRed
                    Icon(ChromeIcons.shared.Trash, 22, .white).padding(.trailing, rail ? 14 : 12)
                }
                .frame(height: header)
            }
            card.offset(x: offset * toStart)
        }
        .rounded(offset > 0 ? corner : 0)
        .padding(.horizontal, rail ? 10 : 6.5).padding(.top, rail ? 8 : 6.5)
        .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { if shrink == 0 { height = $0 } }
        .frame(height: shrink > 0 ? height * (1 - shrink) : nil, alignment: .top).clipped()
        .reorderSlot(reorder, index)
        .sideDrag(!expanded, changed: swipe, ended: swiped)
        .layer(help) { HelpScreen(page: "effects/\(definition?.page ?? "").html") { help = false } }
    }

    private var card: some View {
        VStack(spacing: 0) {
            headerRow
            if expanded { content.transition(.opacity) }
        }
        .background(Am.Field).clipShape(shape)
    }

    private var headerRow: some View {
        HStack(spacing: 0) {
            HStack(spacing: 0) {
                Icon(expanded ? EffectIcons.shared.Expanded : EffectIcons.shared.Expand, rail ? 20 : 18, Am.OnDark).opacity(expanded ? 0.9 : rail ? 0.45 : 0.3)
                if effect.get(attr: "id")?.hasPrefix(AddedEffectsKt.AddedEffectPrefix) == true {
                    Icon(EffectIcons.shared.Added, 16, Am.OnDark).padding(.leading, 6).accessibilityLabel(tr(R.added_effect_badge))
                }
                label(name, rail ? 16 : 14, Am.OnDark, rail ? .medium : .regular).lineLimit(1).wide(.leading).padding(.leading, rail ? 8 : 6).padding(.trailing, 4)
            }
            .padding(.leading, rail ? 14 : 11).frame(maxHeight: .infinity).opacity(definition?.available == true ? 1 : 0.35)
            .spoken(name, on: expanded, action: toggle)
            if expanded { EffectHeaderActions(state: state, host: host, layer: layer, index: index, effect: effect, definition: definition, rail: rail, help: { help = true }) } else { collapsedActions }
        }
        .frame(height: header).background(expanded ? Am.CardHeader : Am.Field).contentShape(Rectangle())
        .onTapGesture(perform: toggle)
        .accessibilityElement(children: .contain)
    }

    private func toggle() { animate { state.effectIndex = expanded ? -1 : Int32(index) } }

    private var collapsedActions: some View {
        let width: CGFloat = rail ? 40 : 36
        return HStack(spacing: 0) {
            Press(tr(R.effects_visibility), scale: 1, action: { state.edit { $0.withEffect(index: Int32(index)) { $0.with(attr: "hidden", value: visible ? "true" : nil) } } }) {
                Icon(visible ? EffectIcons.shared.Eye : EffectIcons.shared.EyeOff, rail ? 22 : 24, Am.OnDark).box(width, header)
            }
            Icon(EffectIcons.shared.Grip, rail ? 22 : 20, Am.OnDark).box(width, header).contentShape(Rectangle()).accessibilityLabel(tr(R.effects_reorder))
                .onTapGesture { animate { state.effectIndex = Int32(index) } }
                .reorderGrip(reorder, index, count, space: "effects") { from, to in state.reorderEffect(layerId: layer.id, count: Int32(count), from: Int32(from), to: Int32(to)) }
        }
    }

    private var name: String { definition?.name ?? effect.get(attr: "id")?.split(separator: ".").last.map(String.init) ?? "" }

    @ViewBuilder private var content: some View {
        let mode = EffectsPanelKt.effectMode(instance: effect, definition: definition)
        VStack(spacing: 0) {
            if mode.rigged { BonesSection(state: state, host: host, layer: layer, index: index, effect: effect) }
            if let definition {
                EffectSettings(state: state, host: host, layer: layer, instance: effect, definition: definition, index: index, active: active)
            } else {
                label(effect.get(attr: "id") ?? "", rail ? 14 : 12, Am.OnDark).padding(12).wide(.leading).dimmed()
            }
            if mode.puppet { PuppetSection(state: state, host: host, layer: layer, index: index, effect: effect) }
            if mode.pathText { TextPathHint(state: state, layer: layer, effect: effect) }
        }
        .padding(.bottom, rail ? 6 : 0).tutorialGuard(any: true)
    }

    private func swipe(_ drag: SideDrag) {
        guard !expanded, reorder.held < 0, !deleting else { return }
        if way == 0 {
            guard !EffectSwipe.shared.fromEdge(x: Float(drag.start.x), width: Float(width), edge: EffectSwipe.shared.EDGE_DP) else { way = 2; return }
            guard drag.by.width != 0 else { return }
            way = (drag.by.width < 0) == (toStart < 0) ? 1 : 2
        }
        guard way == 1 else { return }
        let was = passed
        offset = max(0, drag.by.width * toStart)
        passed = offset >= width * CGFloat(EffectSwipe.shared.DELETE_SHARE)
        if passed && !was { Haptic.tick() }
    }

    private func swiped(_ drag: SideDrag) {
        defer { way = 0; passed = false }
        guard way == 1, !deleting else { return }
        if EffectSwipe.shared.commits(travel: Float(offset), width: Float(width), velocity: Float(drag.velocity * toStart), share: EffectSwipe.shared.DELETE_SHARE, fling: EffectSwipe.shared.FLING_DP) { remove() } else { withAnimation(.spring) { offset = 0 } }
    }

    private var width: CGFloat { Room.size.width }

    private func remove() {
        deleting = true
        let target = effect, from = layer.id, at = index
        withAnimation(.easeIn(duration: 0.15)) { offset = width }
        Task { @MainActor in
            try? await Task.sleep(for: .milliseconds(150))
            withAnimation(.easeOut(duration: 0.15)) { shrink = 1 }
            try? await Task.sleep(for: .milliseconds(150))
            host.remove(node: target, from: from, index: Int32(at))
            offset = 0
            shrink = 0
            deleting = false
        }
    }
}

private struct EffectHeaderActions: View {
    let state: EditorState
    let host: EffectsHost
    let layer: Layer
    let index: Int
    let effect: XmlNode
    let definition: EffectDefinition?
    let rail: Bool
    let help: () -> Void
    @State private var menu = false
    @State private var presets = false
    @State private var menuAt = CGRect.zero
    @State private var presetsAt = CGRect.zero

    var body: some View {
        let width: CGFloat = rail ? 36 : 34
        HStack(spacing: 0) {
            if let definition, !definition.presets.isEmpty { presetButton(definition) }
            if definition != nil {
                Press(tr(R.effect_help), scale: 1, action: help) { Icon(ExportIcons.shared.Help, 22, Am.OnDark).box(width, rail ? 48 : 37) }
            }
            Press(tr(R.effects_more), scale: 1, action: { menu = true }) { Icon(EffectIcons.shared.MoreVert, 24, Am.OnDark).box(width, rail ? 48 : 37) }
                .onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { menuAt = $0 }
                .layer(menu) { Popup(at: menuAt) { menu = false } content: { items } }
            Press(tr(R.delete), scale: 1, action: { state.edit { $0.removeEffect(index: Int32(index)) }; state.effectIndex = -1 }) { Icon(ChromeIcons.shared.Trash, 22, Am.OnDark).box(width, rail ? 48 : 37) }
        }
        .padding(.trailing, rail ? 6 : 4)
    }

    private func presetButton(_ definition: EffectDefinition) -> some View {
        Press(tr(R.presets), scale: 1, action: { presets = true }) {
            label(tr(R.presets), 13, Am.OnDark).lineLimit(1).minimumScaleFactor(9 / 13).padding(.horizontal, 9).padding(.vertical, rail ? 5 : 4)
                .frame(maxWidth: 104).background(Color(white: 0, opacity: 0.2)).rounded(rail ? 8 : 5)
        }
        .onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { presetsAt = $0 }
        .layer(presets) { Popup(at: presetsAt, width: 280, close: { presets = false }) { PresetRows(state: state, host: host, index: index, definition: definition) { presets = false } } }
    }

    @ViewBuilder private var items: some View {
        let from = EffectClipboard.shared.effects.count == 1 ? EffectClipboard.shared.effects.first.flatMap { $0.get(attr: "id") == effect.get(attr: "id") ? $0 : nil } : nil
        PopupItem(tr(R.effects_effect_info), enabled: definition != nil) {
            if let definition { state.effectDetail = definition.id; state.playing = false; state.effectBrowserOpen = true }
            menu = false
        }
        PopupItem(tr(R.effects_reset_defaults), enabled: definition != nil) {
            if let definition { let fresh = definition.instance().children; state.edit { $0.withEffect(index: Int32(index)) { $0.doCopy(name: $0.name, attrs: $0.attrs, children: fresh, text: $0.text) } } }
            menu = false
        }
        PopupItem(tr(R.effects_duplicate)) { state.edit { $0.duplicateEffect(index: Int32(index)) }; menu = false }
        PopupItem(tr(R.effects_copy_effect)) { EffectClipboard.shared.doCopyOne(effect: effect); menu = false }
        PopupItem(tr(R.effects_paste_values), enabled: from != nil) {
            if let from { state.edit { $0.withEffect(index: Int32(index)) { $0.doCopy(name: $0.name, attrs: $0.attrs, children: from.children, text: $0.text) } } }
            menu = false
        }
    }
}

private struct PresetRows: View {
    let state: EditorState
    let host: EffectsHost
    let index: Int
    let definition: EffectDefinition
    let done: () -> Void
    @State private var favourites = PresetFavouriteStore.shared.get(context: Desk.shared.context)
    @State private var version = 0

    var body: some View {
        ForEach(Array(definition.presets.enumerated()), id: \.offset) { _, preset in
            HStack(spacing: 0) {
                Press(preset.name, scale: 1, tint: Am.OnDark.opacity(0.1), action: {
                    state.edit { layer in layer.withEffect(index: Int32(index)) { $0.doCopy(name: $0.name, attrs: $0.attrs, children: definition.instance(preset: preset, lengthMs: Int32(layer.endTime - layer.startTime), pages: layer.bookPages).children, text: $0.text) } }
                    done()
                }) {
                    HStack(spacing: 12) {
                        PanelEffectThumb(host: host, path: definition.thumbnail(preset: preset)).frame(width: 40, height: 40).rounded(5)
                        label(preset.name, 15, Am.OnDark).lineLimit(1).wide(.leading)
                    }
                    .padding(.leading, 8).frame(height: 52)
                }
                let on = favourites.contains(effect: definition, preset: preset)
                Press(tr(R.effectbrowser_favorite_preset), scale: 1, action: { favourites.toggle(effect: definition, preset: preset); version += 1 }) {
                    Icon(on ? PanelIcons.shared.StarFilled : PanelIcons.shared.Star, 24, on ? Am.Favorite : Am.OnDark).box(48)
                }
                .accessibilityAddTraits(on ? .isSelected : [])
            }
            .id(version)
        }
    }
}

private struct PanelEffectThumb: View {
    let host: EffectsHost
    let path: String
    @State private var image: UIImage?

    var body: some View {
        ZStack {
            Am.PanelInset
            if let image { Image(uiImage: image).resizable().scaledToFit() }
        }
        .task(id: path) { image = try? await host.thumbnail(path: path) }
    }
}

struct CopyEffectsDialog: View {
    let names: [String]
    let dismiss: () -> Void
    let copy: (Set<Int>) -> Void
    @State private var ticked: Set<Int>

    init(names: [String], dismiss: @escaping () -> Void, copy: @escaping (Set<Int>) -> Void) {
        self.names = names
        self.dismiss = dismiss
        self.copy = copy
        _ticked = State(initialValue: Set(names.indices))
    }

    var body: some View {
        AppDialog(cancel: dismiss, fill: Am.Field, title: { label(tr(R.effects_copy_effects), 19, Am.OnDark, .semibold) }, content: {
            ScrollView(showsIndicators: false) {
                VStack(spacing: 0) { ForEach(Array(names.enumerated()), id: \.offset) { i, name in row(i, name) } }
            }
            .capped(280)
        }, buttons: {
            DialogPill(tr(R.cancel), primary: false, editor: true, action: dismiss)
            DialogPill(tr(R.effects_copy_confirm), enabled: !ticked.isEmpty) { copy(ticked) }
        })
    }

    private func row(_ i: Int, _ name: String) -> some View {
        let on = ticked.contains(i)
        return HStack(spacing: 8) {
            ZStack {
                RoundedRectangle(cornerRadius: 2, style: .continuous).fill(on ? Am.Accent : .clear)
                RoundedRectangle(cornerRadius: 2, style: .continuous).strokeBorder(on ? Am.Accent : Am.OnDark, lineWidth: 2)
                if on { Image(systemName: "checkmark").font(.system(size: 12, weight: .bold)).foregroundStyle(Am.OnAccent) }
            }
            .frame(width: 18, height: 18).padding(11)
            label(name, 15, Am.OnDark).lineLimit(1).wide(.leading)
        }
        .frame(height: 44).contentShape(Rectangle())
        .onTapGesture { if on { ticked.remove(i) } else { ticked.insert(i) } }
        .accessibilityElement(children: .combine).accessibilityAddTraits(.isButton).accessibilityAddTraits(on ? .isSelected : [])
    }
}

struct AiMarkRow: View {
    let state: EditorState
    let mark: AiMark

    var body: some View {
        if let kind = mark.kind {
            let name = mark.titleParts().map { tr($0.int32Value) }.joined(separator: " \u{B7} ")
            HStack(spacing: 0) {
                label(name, 14, Am.OnDark).lineLimit(1).wide(.leading).padding(.leading, 12)
                if kind == .enhance, mark.attribute == "fillImage", let before = mark.original, let after = mark.result {
                    Press(tr(R.ai_compare), scale: 1, action: {
                        state.enhanceCompare = CompareImages(before: before, after: after, beforeTurn: mark.media?.orientation ?? 0, afterTurn: state.scene.media(uri: after)?.orientation ?? 0)
                    }) { label(tr(R.ai_compare), 12, Am.Accent).lineLimit(1).padding(.horizontal, 6).frame(maxHeight: .infinity) }
                }
                if kind == .background || kind == .video, let id = state.selectedId?.int64Value, CutoutFixHostKt.canFixCutout(state: state, id: id) {
                    Press(tr(R.cutout_fix), scale: 1, action: { state.fixCutout(id: id) }) { label(tr(R.cutout_fix), 12, Am.Accent).lineLimit(1).padding(.horizontal, 6).frame(maxHeight: .infinity) }
                }
                if kind.ai && !mark.quick { label(tr(R.ai), 10, Am.OnAccent, .bold).lineLimit(1).padding(.horizontal, 5).padding(.vertical, 1).background(Am.Accent).rounded(3).padding(.horizontal, 6) }
                if mark.restorable {
                    Press(tr(R.ai_mark_restore), scale: 1, action: { if let id = state.selectedId?.int64Value { state.edit(key: nil, pivot: nil) { $0.withoutAiMark(id: id, kind: kind) } } }) {
                        Icon(ChromeIcons.shared.Trash, 22, Am.OnDark).box(36)
                    }
                } else { Color.clear.frame(width: 12) }
            }
            .frame(height: 37).background(Am.Field).rounded(5).padding(.horizontal, 6.5).padding(.top, 6.5)
        }
    }
}
