import AmApp
import SwiftUI

struct EditorScreen: View {
    let state: EditorState
    let exit: () -> Void
    @Environment(\.wide) private var wide
    @Environment(\.scenePhase) private var phase

    var body: some View { Hosted(make: { EditorHost(state: state) }, start: { $0.start() }, stop: { $0.stop() }) { editor($0) } }

    private func editor(_ host: EditorHost) -> some View {
        ZStack {
            Am.TopBar.ignoresSafeArea()
            if !typing && !drawing { if desk { DeskEditor(host: host, exit: exit) } else if wide { WideEditor(host: host, exit: leave) } else { PhoneEditor(host: host, exit: leave) } }
            EditorDialogs(state: state)
            if desk && state.sourcePick != nil { SourcePickBar(state: state).clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous)).frame(maxWidth: 560).padding(16).fill(.bottom) }
            if typing { TextEditor(state: state).background(Am.TopBar.ignoresSafeArea()).transition(.identity).zIndex(1) }
            if drawing { DrawingEditor(state: state).background(Am.TopBar.ignoresSafeArea()).transition(.identity).zIndex(1) }
            ScreenFade(screen: typing ? 1 : drawing ? 2 : 0).ignoresSafeArea().allowsHitTesting(false).accessibilityHidden(true).zIndex(2)
        }
        .onChange(of: phase) { _, now in if now == .background { host.pause() } }
        .onChange(of: state.playing) { _, on in UIApplication.shared.isIdleTimerDisabled = on }
        .onDisappear { UIApplication.shared.isIdleTimerDisabled = false }
        .modifier(EditorDrop(host: host))
        .modifier(EditorScreens(state: state, library: host.library))
        .environment(\.library, host.library)
        .environment(\.editorScope, host.scope)
        .environment(\.layoutDirection, .leftToRight)
    }

    private var desk: Bool { DeskLayoutKt.deskLayout }
    private var typing: Bool { !wide && !desk && state.panel == .edittext && state.selected?.kind == "text" }
    private var drawing: Bool { state.drawing.map { !($0 is PointMode) } ?? false }

    private func leave() {
        if state.previewPanelOpen { animate { state.previewPanelOpen = false } } else if !state.stepBack() { exit() }
    }
}

struct PhoneEditor: View {
    let host: EditorHost
    let exit: () -> Void
    @Environment(\.tablet) private var tablet
    @State private var naming = false
    @State private var named = false
    @State private var keyboard: CGFloat = 0
    private var state: EditorState { host.state }

    static func wanted(_ tablet: Bool) -> CGFloat { tablet ? max(280, Room.size.height * 2 / 5) : 280 }
    static func beside(_ size: CGSize) -> Bool { size.width >= 560 && size.height < 480 && size.width > size.height }
    static func lower(_ height: CGFloat, _ tablet: Bool) -> CGFloat { min(wanted(tablet), max(height - 88 - 120, 140)) }

    private func lowerHeight(_ height: CGFloat, _ bottom: CGFloat) -> CGFloat {
        let usual = Self.lower(height, tablet)
        if naming || named { return max(usual, keyboard - bottom) }
        return keyboard > 0 && height <= Room.size.height - keyboard ? min(usual, state.addOpen ? 244 : min(max(height - 88 - 200, 110), LowerPanels.height)) : usual
    }

    var body: some View {
        GeometryReader { space in
            let size = space.size
            let beside = Self.beside(size)
            let wanted = beside && !tablet ? max(280, size.height) : Self.wanted(tablet)
            let lower = beside ? size.height : lowerHeight(size.height, space.safeAreaInsets.bottom)
            let layout = beside ? AnyLayout(HStackLayout(spacing: 0)) : AnyLayout(VStackLayout(spacing: 0))
            layout {
                VStack(spacing: 0) {
                    EditorTopBar(state: state, exit: exit).frame(height: 42).tutorialGuard(any: true)
                        .onPreferenceChange(NamingKey.self) { [$naming] on in $naming.wrappedValue = on }
                    EditorStage(state: state).tutorialSpot("preview")
                    PlayBar(state: state).frame(height: 46).tutorialGuard(any: true)
                        .overlay(alignment: .bottom) { LevelMeter(host: host).frame(height: 2.1).allowsHitTesting(false) }
                        .tutorialSpot("playbar")
                }
                ScrollView(showsIndicators: false) {
                    ZStack {
                        Timeline(state: state, covered: LowerPanels.filled(state) ? LowerPanels.height : 0).unread(state.addOpen)
                        LowerPanels(state: state, library: host.library)
                    }
                    .frame(height: wanted).environment(\.isScrollEnabled, true)
                }
                .defaultScrollAnchor(.bottom).scrollDisabled(lower >= wanted)
                .frame(maxWidth: .infinity).frame(height: lower)
                .background {
                    ZStack(alignment: .bottom) {
                        TimelineBack(settings: state.settings)
                        if LowerPanels.filled(state) { Am.Panel.frame(height: beside ? (state.addOpen ? 244 : LowerPanels.height) + space.safeAreaInsets.bottom : 60).transition(.opacity) }
                    }
                    .animation(.enter, value: LowerPanels.filled(state)).ignoresSafeArea(edges: [.bottom, .trailing])
                }
                .tutorialSpot("timeline")
            }
        }
        .ignoresSafeArea(.keyboard, edges: naming || named ? .all : [])
        .onKeyboard { keyboard = $0 }
        .task(id: naming) {
            if !naming { try? await Task.sleep(for: .milliseconds(500)) }
            if !Task.isCancelled { named = naming }
        }
        .background(Am.TopBar.ignoresSafeArea())
    }
}

struct EditorStage: View {
    let state: EditorState
    var reserve: CGFloat = 0
    var bare = false

    var body: some View {
        ZStack {
            Preview(state: state, reserve: reserve)
            if let points = state.drawing as? PointMode { PointOverlay(state: state, mode: points) }
        }
        .overlay(alignment: .bottomTrailing) { if !bare { AnimateButton(state: state).padding(.trailing, state.previewPanelOpen ? 55 : 0) } }
        .overlay(alignment: .bottomLeading) { if state.settings.transitionInPreview && !bare { TransitionButton(state: state).padding(12).tutorialSpot("transition") } }
        .overlay(alignment: .bottom) { HistoryNotes(state: state) }
        .overlay(alignment: .trailing) { if state.previewPanelOpen { PreviewModePanel(state: state).tutorialGuard(any: true).transition(.move(edge: .trailing).combined(with: .opacity)) } }
        .animation(.enter, value: state.previewPanelOpen)
        .clipped().background(Am.PreviewBg)
    }
}

struct TimelineBack: View {
    let settings: AppSettings
    var body: some View { Am.TimelineBg }
}

struct LowerPanels: View {
    let state: EditorState
    let library: AddLibrary
    var top = false
    var transitionHere = true
    static let height: CGFloat = 200
    private static let lists: [EditorPanel] = [.camera, .light, .model, .pose, .textures, .adjusttext, .edge]
    @Environment(\.rail) private var rail

    static func filled(_ state: EditorState) -> Bool {
        guard state.sourcePick == nil else { return false }
        return state.drawing is PointMode || state.addOpen || !MultiSelect.shared.active && state.selectedId != nil
    }

    private enum Kind: Hashable { case pick, points, add, multi, button, volume, tools, panel(EditorPanel) }

    private var kind: Kind {
        if state.sourcePick != nil { return .pick }
        if state.drawing is PointMode { return .points }
        if state.addOpen { return .add }
        if MultiSelect.shared.active { return .multi }
        if state.selectedId == nil { return .button }
        if state.panel == .tools { return state.volumeOpen ? .volume : .tools }
        return .panel(state.panel)
    }

    var body: some View {
        let kind = kind
        ZStack(alignment: top ? .top : .bottom) {
            Color.clear.allowsHitTesting(false)
            shown(kind).frame(maxWidth: .infinity, alignment: kind == .button ? .trailing : .center).tutorialGuard(any: true)
                .id(kind).transition(.opacity.combined(with: .offset(y: 8)))
            if let request = state.keypad { ValueKeypad(request: request) { state.keypad = nil }.id(ObjectIdentifier(request)).transition(.opacity) }
        }
        .animation(.enter, value: kind)
        .animation(.fast, value: state.keypad == nil)
    }

    @ViewBuilder private func shown(_ kind: Kind) -> some View {
        switch kind {
        case .pick: SourcePickBar(state: state)
        case .points:
            Group {
                if state.easingOpen && !rail { PhoneFit { EasingPanel(state: state) } } else if let mode = state.drawing as? PointMode { PointPanel(state: state, mode: mode) }
            }
            .frame(height: Self.height).background(Am.Panel).tutorialSpot("panel")
        case .add: AddPopup(state: state, library: library).tutorialSpot("add_panel")
        case .multi: MultiBar(state: state, spread: DeskLayoutKt.deskLayout)
        case .button:
            VStack(alignment: .trailing, spacing: 0) {
                if transitionHere && !state.settings.transitionInPreview { TransitionButton(state: state, fromEnd: true).tutorialSpot("transition").padding(.bottom, -15) }
                AddButton(state: state).tutorialSpot("add")
            }
            .accessibilityElement(children: .contain)
        case .volume: PhoneFit { VolumePanel(state: state) }.frame(height: Self.height).background(Am.Panel).tutorialSpot("panel")
        case .tools: LayerTools(state: state, side: top).frame(height: top ? nil : Self.height).background(Am.Panel).tutorialSpot("tools")
        case .panel(let panel):
            Group { if rail && [.effects, .bordershadow, .blending].contains(panel) { LayerPanel(state: state) } else { PhoneFit { LayerPanel(state: state) } } }
                .frame(height: tall(panel) ? nil : Self.height).background(Am.Panel).tutorialSpot("panel")
        }
    }

    private func tall(_ panel: EditorPanel) -> Bool {
        if panel == .spritecontroller { return !state.easingOpen || rail }
        return top && (rail || !state.easingOpen) && ([.blending, .effects, .movetransform].contains(panel) || rail && (panel == .bordershadow || Self.lists.contains(panel)))
    }
}

struct PhoneFit<Inside: View>: View {
    @ViewBuilder let inside: () -> Inside

    var body: some View {
        GeometryReader { space in
            let fit = min(space.size.width / 360, 1)
            inside().frame(width: space.size.width / fit, height: space.size.height / fit, alignment: .top).scaleEffect(fit, anchor: .topLeading).frame(width: space.size.width, height: space.size.height, alignment: .topLeading)
        }
    }
}

struct AddButton: View {
    let state: EditorState

    var body: some View {
        Press(tr(R.add_layer), action: { animate { state.addOpen = true } }) {
            Icon(ChromeIcons.shared.Plus, 24, Am.Accent).box(47).glass(Circle(), interactive: true).overlay { Circle().strokeBorder(Am.Accent, lineWidth: 1.8) }.box(73)
        }
        .tutorialGuard()
    }
}

struct AnimateButton: View {
    let state: EditorState
    var small = false
    @State private var open: Set<Int64>?

    var body: some View {
        let shown = state.selected?.canAnimate == true && state.panel == .tools && !state.addOpen && !state.volumeOpen && !MultiSelect.shared.active
        ZStack {
            if shown {
                Press(tr(R.a11y_animate), action: { if let id = state.selectedId?.int64Value { state.playing = false; if small && Tutorial.shared.running && state.projectId == state.settings.tutorialProject { state.tutorialAnimation = KotlinLong(value: id) } else { open = [id] } } }) {
                    Icon(PanelIcons.shared.Animate, small ? 18 : 24, Am.Accent).box(small ? 30 : 48).darkGlass(Circle(), interactive: true).overlay { Circle().strokeBorder(Am.Accent, lineWidth: 1.8) }
                }
                .tutorialSpot("animate").tutorialGuard().padding(small ? 0 : 12).transition(.scale(scale: 0.6).combined(with: .opacity))
            }
        }
        .animation(.enter, value: shown)
        .layer(open) { ids in AnimationSheet(state: state, ids: ids) { open = nil } }
        .layer(small ? state.tutorialAnimation : nil) { id in
            let close = { state.tutorialAnimation = nil }
            AnimationSheet(state: state, ids: [id.int64Value], onPick: close, close: close)
        }
    }
}

struct TransitionButton: View {
    let state: EditorState
    var compact = false
    var small = false
    var fromEnd = false
    @State private var open: [KotlinPair<KotlinLong, KotlinLong>]?
    @GestureState private var drag: CGFloat = 0

    var body: some View {
        let hidden = state.playing || state.transitionButtonDismissed || state.selectedId != nil || state.addOpen || MultiSelect.shared.active
        let cut = hidden ? nil : state.scene.cutAt(timeMs: state.timeMs)
        ZStack {
            if let cut, let a = cut.first as? Layer, let b = cut.second as? Layer {
                Press(tr(R.transition_title), action: { open = [KotlinPair(first: KotlinLong(value: a.id), second: KotlinLong(value: b.id))] }) {
                    Icon(ChromeIcons.shared.Transition, small ? 16 : compact ? 18 : 22).box(small ? 30 : compact ? 38 : 47).darkGlass(Circle(), interactive: true).overlay { Circle().strokeBorder(Am.OnDark, lineWidth: 1.8) }.box(small ? 32 : compact ? 46 : 73)
                }
                .offset(x: fromEnd ? max(drag, 0) : min(drag, 0))
                .simultaneousGesture(DragGesture(minimumDistance: 8).updating($drag) { g, now, _ in now = g.translation.width }.onEnded { g in
                    if (fromEnd ? g.translation.width : -g.translation.width) >= 24 { state.transitionButtonDismissed = true }
                })
                .accessibilityAction(named: tr(R.transition_hide)) { state.transitionButtonDismissed = true }
                .tutorialGuard().transition(.opacity)
            }
        }
        .animation(.enter, value: cut == nil)
        .layer(open) { pairs in TransitionSheet(state: state, pairs: pairs) { open = nil } }
    }
}

private struct EditorDialogs: View {
    let state: EditorState

    var body: some View {
        Color.clear.allowsHitTesting(false)
            .layer(state.easingHint) {
                AppDialog(cancel: { state.easingHint = false }, title: { Text(verbatim: tr(state.easingBetween ? R.easing_between_title : R.add_keyframes_first)) }, content: {
                    Text(verbatim: state.easingElsewhere.map { tr(R.easing_keys_elsewhere, tr($0.int32Value)) } ?? tr(state.easingBetween ? R.easing_between_text : R.easing_needs_at_least_two_keyframes))
                }, buttons: { DialogPill(tr(R.ok)) { state.easingHint = false } })
            }
            .layer(state.ungroupAsk) {
                AppDialog(cancel: { state.ungroupAsk = false }, title: { EmptyView() }, content: { Text(verbatim: tr(state.scene.ungroupQuestion(id: state.selectedId))) }, buttons: {
                    DialogPill(tr(R.cancel), primary: false, editor: true) { state.ungroupAsk = false }
                    DialogPill(tr(R.layer_tool_ungroup)) { state.ungroupAsk = false; state.ungroupSelected() }
                })
            }
            .layer(state.pointsAsk) { go in
                AppDialog(cancel: { state.pointsAsk = nil }, title: { EmptyView() }, content: { Text(verbatim: tr(R.shape_points_lose_animation)) }, buttons: {
                    DialogPill(tr(R.cancel), primary: false, editor: true) { state.pointsAsk = nil }
                    DialogPill(tr(R.action_continue)) { state.pointsAsk = nil; go() }
                })
            }
    }
}

struct Slide<Inside: View>: View {
    let open: Bool
    var covered = false
    var card = false
    @ViewBuilder let inside: () -> Inside

    var body: some View {
        ZStack {
            if open {
                inside().background { if !card { Am.HomeBg.ignoresSafeArea() } }.modalPage(!covered).unread(covered).modifier(Arrive(card: card)).transition(.asymmetric(insertion: .identity, removal: card ? .opacity : .move(edge: .trailing)))
            }
        }
        .animation(card ? .enter : open ? .slide : .timingCurve(0.4, 0, 1, 1, duration: 0.26), value: open)
    }
}

private struct Arrive: ViewModifier {
    let card: Bool
    @State private var here = false
    @Environment(\.layoutDirection) private var direction

    func body(content: Content) -> some View {
        content.geometryGroup().visualEffect { [here, card, way = direction == .rightToLeft ? -1.0 : 1] view, space in
            view.opacity(here || !card ? 1 : 0).offset(x: here || card ? 0 : space.size.width * way)
        }
        .onAppear { DispatchQueue.main.async { withAnimation(card ? .enter : .slide) { here = true } } }
    }
}

private struct EditorScreens: ViewModifier {
    let state: EditorState
    let library: AddLibrary
    @Environment(\.tablet) private var tablet
    @Environment(\.wide) private var wide

    func body(content: Content) -> some View {
        content
            .unread(state.effectBrowserOpen || state.presetsOpen || state.mediaBrowserOpen || state.toolOpen != 0 || state.userTool != nil)
            .overlay { Slide(open: state.effectBrowserOpen, covered: state.splitLayer != nil || state.smoothSlowmoLayer != nil, card: tablet || wide || DeskLayoutKt.deskLayout) { EffectBrowser(state: state) } }
            .overlay { Slide(open: state.presetsOpen) { PresetScreen(state: state) } }
            .overlay { Slide(open: state.mediaBrowserOpen) { MediaBrowser(state: state, library: library) } }
            .overlay { Slide(open: state.toolOpen != 0 || state.userTool != nil, card: tablet) { EditorTools(state: state) } }
            .overlay { EditorHosts(state: state) }
            .overlay { Slide(open: state.cutoutFix != nil) { if let id = state.cutoutFix { CutoutFixHost(state: state, id: id.int64Value) } } }
            .layer(state.quickEffectsOpen) { QuickEffectsPalette(state: state) { state.quickEffectsOpen = false } }
            .layer(state.beatMarkersOpen ? state.selectedLayer : nil) { layer in if layer.soundUri != nil { BeatMarkerSheet(state: state, layer: layer) { state.beatMarkersOpen = false } } }
            .layer(state.beatLinkOpen ? state.selectedLayer : nil) { layer in if layer.soundUri != nil { BeatLinkSheet(state: state, layer: layer) { state.beatLinkOpen = false } } }
            .layer(state.reframeOpen ? state.selectedLayer : nil) { layer in ReframeSheet(state: state, layer: layer) { state.reframeOpen = false } }
            .layer(state.midiMarkersOpen) { MidiMarkersDialog(state: state) { state.midiMarkersOpen = false } }
            .layer(state.soundTrackPick) { pick in SoundTracksDialog(pick: pick) }
            .layer(state.fullColor) { color in FullColorPicker(state: state.captionsOpen ? nil : state, settings: state.settings, color: color) { state.endGesture(); state.fullColor = nil } }
            .layer(state.cameraOpen) { EditorCamera(state: state) }
            .layer(state.captionsOpen) { CaptionsSheet(state: state) { state.captionsOpen = false } }
            .layer(state.recordOpen) { RecordSheet(state: state) { state.recordOpen = false } }
            .layer(state.enhanceCompare) { images in EnhanceCompareSheet(images: images) { state.enhanceCompare = nil } }
    }
}

private struct EditorHosts: View {
    let state: EditorState

    var body: some View {
        ZStack(alignment: .top) {
            Color.clear.allowsHitTesting(false)
            if let id = state.splitLayer { SplitLayersHost(state: state, id: id.int64Value) }
            if let id = state.smoothSlowmoLayer { SmoothSlowmoHost(state: state, id: id.int64Value) }
            if state.userPanel != nil { UserToolPanel(state: state) }
            if !state.lookOnly { StylePasteHost(state: state) }
            MissingMediaCheck(state: state)
            LiveEditorLink(state: state)
        }
    }
}

private struct LibraryKey: EnvironmentKey { static let defaultValue: AddLibrary? = nil }
private struct ScopeKey: EnvironmentKey { static let defaultValue: Kotlinx_coroutines_coreCoroutineScope? = nil }

extension EnvironmentValues {
    var library: AddLibrary? { get { self[LibraryKey.self] } set { self[LibraryKey.self] = newValue } }
    var editorScope: Kotlinx_coroutines_coreCoroutineScope? { get { self[ScopeKey.self] } set { self[ScopeKey.self] = newValue } }
}
