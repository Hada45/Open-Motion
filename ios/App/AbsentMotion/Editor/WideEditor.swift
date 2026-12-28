import AmApp
import SwiftUI

private let sideWidth: CGFloat = 340
private let railWidth: CGFloat = 64
private let leftWidth: CGFloat = 55

struct WideEditor: View {
    let host: EditorHost
    let exit: () -> Void

    var body: some View {
        GeometryReader { space in
            let height = space.size.height
            let dock: CGFloat? = height > space.size.width ? min(max((height - 88) * 0.3, 280), 360) : nil
            let timeline = dock.map { min(max(height - 88 - $0 - 420, 200), 320) } ?? min(max(height - 88 - 260, 140), 320)
            RailEditor(host: host, exit: exit, timeline: timeline, dock: dock, height: height)
        }
        .ignoresSafeArea(.keyboard)
        .background(Am.TopBar.ignoresSafeArea())
    }
}

private struct RailEditor: View {
    let host: EditorHost
    let exit: () -> Void
    let timeline: CGFloat
    let dock: CGFloat?
    let height: CGFloat
    @State private var browser = false
    @State private var keyboard: CGFloat = 0
    private var state: EditorState { host.state }
    private var typing: Bool { state.panel == .edittext && state.selected?.kind == "text" }
    private var layerSide: Bool { state.sourcePick != nil || typing || state.drawing is PointMode || MultiSelect.shared.active || (state.selectedId != nil && !state.addOpen) }

    var body: some View {
        let edge = dock == nil ? sideWidth + railWidth : railWidth
        ZStack(alignment: .topLeading) {
            HStack(spacing: 0) {
                LeftRail(state: state, exit: exit).frame(width: leftWidth).background(Am.TopBar.ignoresSafeArea()).tutorialGuard(any: true)
                Centre(host: host, exit: exit, timeline: timeline, dock: dock, height: height).padding(.bottom, dock ?? 0)
            }
            .padding(.trailing, edge)
            if layerSide { frame("side_panel", layerPart, PanelRail(state: state)) }
            else { AddPopup(state: state, library: host.library) { content, rail in AnyView(frame("add", content, rail)) } }
            if state.easingOpen {
                Color.black.opacity(0.22).padding(.trailing, edge).ignoresSafeArea().contentShape(Rectangle()).onTapGesture { state.easingOpen = false }.accessibilityHidden(true).transition(.opacity)
                EasingPanel(state: state).frame(width: 420, height: 256).clipShape(RoundedRectangle(cornerRadius: 22, style: .continuous))
                    .overlay { RoundedRectangle(cornerRadius: 22, style: .continuous).strokeBorder(Am.FieldHi) }.shadow(color: .black.opacity(0.4), radius: 20, y: 6)
                    .padding(.leading, leftWidth + 12).padding(.bottom, 16)
                    .transition(.scale(scale: 0.22, anchor: UnitPoint(x: 0, y: 0.78)).combined(with: .opacity))
                    .fill(.bottomLeading)
            }
        }
        .animation(.spring(response: 0.31, dampingFraction: 0.72), value: state.easingOpen)
        .environment(\.rail, true)
        .onChange(of: state.previewPanelOpen, initial: true) { _, open in if open { state.previewPanelOpen = false } }
        .onKeyboard { keyboard = max(0, $0 - 20) }
        .layer(typing && browser) { PhoneScreen(back: { browser = false }) { TextFontBrowser(state: state, library: state.engine.fonts ?? FontLibrary(context: Desk.shared.context)) { browser = false } } }
    }

    private var layerPart: some View {
        VStack(spacing: 0) {
            EditorTopBar(state: state, place: .layer, exit: exit).frame(height: 42).tutorialGuard(any: true)
            Group { if typing { TextEditor(state: state, embedded: true, browser: $browser) } else { LowerPanels(state: state, library: host.library, top: true) } }.fill(.top)
        }
    }

    private func frame(_ spot: String, _ content: some View, _ rail: some View) -> some View {
        ZStack(alignment: .trailing) {
            Group {
                if let dock { content.frame(height: dock).wide().background(Am.Panel.ignoresSafeArea(edges: .bottom)).tutorialSpot(spot).padding(.leading, leftWidth).padding(.bottom, keyboard).fill(.bottom) }
                else { content.frame(width: sideWidth).tall().background(Am.Panel.ignoresSafeArea()).tutorialSpot(spot).fill(.trailing) }
            }
            .padding(.trailing, railWidth)
            rail.frame(width: railWidth).tall().background(Am.Button.ignoresSafeArea()).tutorialSpot(spot == "add" ? spot : nil)
        }
    }
}

private struct LeftRail: View {
    let state: EditorState
    let exit: () -> Void
    @State private var menu = false
    @State private var at = CGRect.zero

    var body: some View {
        let layer = state.selected
        VStack(spacing: 0) {
            BarButton(ChromeIcons.shared.Exit, tr(R.topbar_exit_to_project_list), width: leftWidth, action: exit).frame(height: 42)
            PreviewModePanel(state: state).fill()
            line
            BarButton(ChromeIcons.shared.Undo, tr(R.play_undo), width: leftWidth, enabled: state.canUndo) { state.undo() }.frame(height: 38).tutorialSpot("undo")
            BarButton(ChromeIcons.shared.Redo, tr(R.play_redo), width: leftWidth, enabled: state.canRedo) { state.redo() }.frame(height: 38).tutorialSpot("redo")
            line
            KeyControls(state: state)
            if state.panel == .effects, let layer { EffectsMore(state: state, layer: layer, wide: true).frame(height: 40) }
            else {
                BarButton(PanelIcons.shared.More, tr(R.effects_more), width: leftWidth, enabled: layer != nil) { menu = true }.frame(height: 40)
                    .onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { at = $0 }
                    .layer(menu && layer != nil) { LayerMenu(state: state, at: at.besideRail) { menu = false } }
            }
        }
        .onChange(of: state.selectedId) { menu = false }
    }

    private var line: some View { Am.PanelInset.frame(height: 1) }
}

private extension CGRect {
    var besideRail: CGRect { CGRect(x: maxX + 8, y: maxY + 4, width: 0, height: 0) }
}

struct EffectsMore: View {
    let state: EditorState
    let layer: Layer
    let wide: Bool
    @State private var menu = false
    @State private var choosing = false
    @State private var at = CGRect.zero

    var body: some View {
        BarButton(wide ? PanelIcons.shared.More : ChromeIcons.shared.More, tr(R.effects_more), width: wide ? leftWidth : 40) { menu = true }
            .onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { at = $0 }
            .layer(menu) {
                Popup(at: wide ? at.besideRail : at) { menu = false } content: {
                    let clipboard = EffectClipboard.shared.effects
                    PopupItem(tr(R.effects_copy_effects), enabled: !layer.effects.isEmpty) { choosing = true; menu = false }
                    PopupItem(tr(clipboard.count == 1 ? R.effects_paste_effect : R.effects_paste_effects), enabled: !clipboard.isEmpty) { _ = state.pasteEffectsOnChosen(); menu = false }
                }
            }
            .layer(choosing) {
                let catalog = ClockKt.live(flow: state.engine.effects) as? EffectCatalog
                CopyEffectsDialog(names: layer.effects.map { effectName($0, catalog) }, dismiss: { choosing = false }) { ticked in
                    EffectClipboard.shared.doCopy(all: layer.effects, ticked: Set(ticked.map { KotlinInt(int: Int32($0)) }))
                    choosing = false
                }
            }
    }
}

struct KeyControls: View {
    let state: EditorState

    var body: some View {
        let layer = state.keyLayer, target = state.keyTarget, usable = layer != nil && target != nil
        let on = target.map { layer?.onKeyframe(ref: $0.ref) == true } ?? false
        RecordingKeyframeButton(state: state, name: tr(on ? R.a11y_remove_keyframe : R.a11y_add_keyframe), icon: on ? PanelIcons.shared.KeyframeRemove : PanelIcons.shared.Keyframe, tint: on ? Am.Accent : Am.OnDark, enabled: usable) { state.toggleKeyframe() }
            .frame(height: 40).tutorialSpot("keyframe")
        BarButton(PanelIcons.shared.Easing, tr(R.a11y_easing), width: leftWidth, enabled: usable || state.easingOpen, tint: state.easingOpen ? Am.Accent : Am.OnDark) {
            if state.easingOpen { state.easingOpen = false }
            else if let layer, let target { state.openEasing(layer: layer, ref: target.ref, elsewhere: nil) }
            else { state.hintEasing(keys: 0, elsewhere: nil) }
        }
        .frame(height: 40).tutorialSpot("easing")
    }
}

private struct Centre: View {
    let host: EditorHost
    let exit: () -> Void
    let timeline: CGFloat
    let dock: CGFloat?
    let height: CGFloat
    @State private var chosen: CGFloat?
    @State private var start: CGFloat?
    private var state: EditorState { host.state }

    var body: some View {
        let most = max(height - (dock ?? 0) - 160, 136), shown = min(max(chosen ?? timeline, 136), most)
        VStack(spacing: 0) {
            EditorTopBar(state: state, place: .project, exit: exit).frame(height: 42).tutorialGuard(any: true)
            EditorStage(state: state).overlay { if dock == nil { MasterMeter(state: state) } }.tutorialSpot("preview")
            bar(shown, most).frame(height: 46).background(Am.TimelineBg)
                .overlay(alignment: .bottom) { LevelMeter(host: host).frame(height: 2.1).allowsHitTesting(false) }
            Timeline(state: state).frame(height: shown).background { TimelineBack(settings: state.settings).ignoresSafeArea(edges: dock == nil ? .bottom : []) }.tutorialSpot("timeline")
        }
        .onChange(of: dock == nil) { chosen = nil }
    }

    private func bar(_ shown: CGFloat, _ most: CGFloat) -> some View {
        GeometryReader { space in
            ZStack {
                TimeTools(state: state, room: (space.size.width - 360) / 2).fill(.leading)
                PlayBar(state: state, transportOnly: true).frame(maxWidth: 360).tutorialGuard(any: true).tutorialSpot("playbar")
                if !state.settings.transitionInPreview { TransitionButton(state: state, compact: true).tutorialSpot("transition").padding(.trailing, 44).fill(.trailing) }
                VStack(spacing: 3) { ForEach(0..<2, id: \.self) { _ in Capsule().fill(Am.OnDarkDim.opacity(0.7)).frame(width: 18, height: 2) } }
                    .frame(width: 40).tall().contentShape(Rectangle())
                    .gesture(DragGesture(minimumDistance: 4, coordinateSpace: .global).onChanged { g in
                        if start == nil { start = shown }
                        chosen = min(max((start ?? shown) - g.translation.height, 136), most)
                    }.onEnded { _ in start = nil })
                    .hoverEffect(.highlight).accessibilityElement(children: .ignore).accessibilityHidden(true).fill(.trailing)
            }
        }
    }
}

private struct TimeTools: View {
    let state: EditorState
    let room: CGFloat

    var body: some View {
        if room >= 90 {
            HStack(spacing: 0) {
                label(TimelineMath.shared.timecode(frame: state.scene.lastFrame + 1, fps: state.scene.fps), 13, Am.OnDarkDim).monospacedDigit().lineLimit(1).frame(width: 78, alignment: .leading).padding(.leading, 12)
                if let layer = state.selectedLayer, !MultiSelect.shared.active, state.drawing == nil, room >= 216 { CutTools(state: state, layer: layer) }
            }
        }
    }
}

private struct CutTools: View {
    let state: EditorState
    let layer: Layer

    var body: some View {
        let scene = state.scene, frame = state.frame
        BarButton(PanelIcons.shared.TrimLeft, tr(R.a11y_trim_start), width: 42, enabled: scene.trimStartAt(layer: layer, frame: frame) != nil) { state.trimStart() }
        BarButton(PanelIcons.shared.Split, tr(R.timeline_split), width: 42, enabled: scene.canSplitAt(layer: layer, frame: frame)) { state.split() }
        BarButton(PanelIcons.shared.TrimRight, tr(R.a11y_trim_end), width: 42, enabled: scene.trimEndAt(layer: layer, frame: frame) != nil) { state.trimEnd() }
    }
}

struct MasterMeter: View {
    let state: EditorState
    var docked = false

    var body: some View {
        Hosted(make: { MasterMeterHost(state: state) }, start: { $0.start() }, stop: { $0.stop() }) { host in
            if host.on && docked { column(host).padding(.vertical, 8).frame(maxHeight: 440) }
            else if host.on {
                GeometryReader { space in
                    let top: CGFloat = state.spaceView == nil ? 72 : 96
                    column(host).padding(.vertical, 6).frame(width: 18, height: min(max(space.size.height - top - 12, 80), 240)).background(.black.opacity(0.45), in: RoundedRectangle(cornerRadius: 6, style: .continuous))
                    .offset(x: CGFloat(host.left(width: Float(space.size.width), height: Float(space.size.height), reserve: 0)), y: top)
                }
            }
        }
        .allowsHitTesting(false).accessibilityElement(children: .ignore).accessibilityLabel(tr(R.meter_master))
    }

    private func column(_ host: MasterMeterHost) -> some View {
        VStack(spacing: 0) {
            HStack(spacing: 2) { bar(host, right: false); bar(host, right: true) }
            HStack(spacing: 2) { letter(R.meter_left_short); letter(R.meter_right_short) }.padding(.top, 3)
            Reading(host: host).padding(.top, 4)
            label("dB", 8, Am.OnDarkDim)
        }
    }

    private func bar(_ host: MasterMeterHost, right: Bool) -> some View { Drawing { host.draw(scope: $0, right: right) }.frame(width: 4).tall() }
    private func letter(_ name: Int32) -> some View { label(tr(name), 8, Am.OnDarkDim).fixedSize().frame(width: 4) }

    private struct Reading: View {
        let host: MasterMeterHost
        var body: some View { label(host.reading, 9, Am.OnDark).monospacedDigit().fixedSize() }
    }
}

struct PanelRail: View {
    let state: EditorState

    var body: some View {
        let layer = state.selected
        ScrollView(showsIndicators: false) {
            VStack(spacing: 0) {
                if layer != nil && !MultiSelect.shared.active && state.drawing == nil {
                    item(ChromeIcons.shared.More, R.topbar_layer_menu, .tools)
                }
                ForEach(LayerToolsKt.railPanels(state: state, layer: layer), id: \.second) { pair in
                    if let tool = pair.first, let panel = pair.second { item(tool.icon, tool.label, panel) }
                }
            }
            .padding(.top, 4)
        }
    }

    private func item(_ icon: ImageVector, _ name: Int32, _ panel: EditorPanel) -> some View {
        TabButton(tab: RailTab(name: name, icon: icon), active: state.panel == panel, rail: true) {
            if panel == .effects { state.effectIndex = -1 }
            animate { state.volumeOpen = false; state.panel = panel }
        }
        .frame(height: 58)
    }
}
