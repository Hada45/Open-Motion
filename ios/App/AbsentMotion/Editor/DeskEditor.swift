import AmApp
import SwiftUI
import UniformTypeIdentifiers

private let railWidth: CGFloat = 56
private let meterWidth: CGFloat = 28
private let closedInspector: CGFloat = 44
private let lineWidth: CGFloat = 7
private let libraryRange: ClosedRange<CGFloat> = 212...440
private let inspectorRange: ClosedRange<CGFloat> = 384...560
private let previewWidth: CGFloat = 320
private let topHeight: CGFloat = 44

private struct DeskSection {
    let name: Int32
    let rail: Int32
    let icon: ImageVector
    var page: Int?
    var spot: String?
}

private let sections = [
    DeskSection(name: R.add_tab_media, rail: R.add_tab_media, icon: ChromeIcons.shared.MediaTab, page: 1, spot: "lib_tab_media"),
    DeskSection(name: R.add_tab_audio, rail: R.add_tab_audio, icon: ChromeIcons.shared.AudioTab, page: 2, spot: "lib_tab_audio"),
    DeskSection(name: R.add_tab_shape, rail: R.add_tab_shape, icon: ChromeIcons.shared.ShapeTab, page: 0),
    DeskSection(name: R.add_quick_text, rail: R.add_quick_text, icon: ChromeIcons.shared.TextTool, spot: "lib_tab_text"),
    DeskSection(name: R.add_tab_object_asset, rail: R.desk_objects, icon: ChromeIcons.shared.ObjectTab, page: 3),
    DeskSection(name: R.add_tab_template, rail: R.add_tab_template, icon: ChromeIcons.shared.TemplateTab, page: 4),
    DeskSection(name: R.desk_draw, rail: R.desk_draw, icon: ChromeIcons.shared.Freehand),
    DeskSection(name: R.add_tab_tools, rail: R.add_tab_tools, icon: HomeIcons.shared.ToolsTab, page: 5),
]

struct DeskEditor: View {
    static let space = "desk"
    let host: EditorHost
    let exit: () -> Void
    @AppStorage("deskLibraryWidth") private var libraryWidth = 300.0
    @AppStorage("deskInspectorWidth") private var inspectorWidth = 400.0
    @AppStorage("deskTimeline") private var fraction = 0.34
    @AppStorage("deskLibraryOpen") private var libraryOpen = true
    @AppStorage("deskInspectorOpen") private var inspectorOpen = true
    @State private var soloLibrary = false
    @State private var soloInspector = false
    @State private var spacious = true
    @State private var tab = 0
    @State private var stage = CGRect.zero
    private var state: EditorState { host.state }

    var body: some View {
        GeometryReader { space in
            let width = space.size.width, height = space.size.height - topHeight
            let fixed = railWidth + meterWidth + 2 * lineWidth + previewWidth
            let both = width - fixed >= libraryRange.lowerBound + inspectorRange.lowerBound
            let tour = TourLive.shared.on
            let library = both ? libraryOpen : soloLibrary && (!tour || ["picture", "text", "sound"].contains(state.settings.tutorialStep))
            let inspector = tour ? both || !library : both ? inspectorOpen : soloInspector
            let room = max(width - fixed - (inspector ? 0 : closedInspector), 0)
            let inspectorNow = inspector ? max(min(inspectorWidth, library ? room - libraryRange.lowerBound : room), min(inspectorRange.lowerBound, room)) : 0
            let libraryNow = library ? max(min(libraryWidth, room - inspectorNow), min(libraryRange.lowerBound, room - inspectorNow)) : 0
            let most = max(height * 0.6, 180), timeline = min(max(height * fraction, 180), most)
            VStack(spacing: 0) {
                DeskTopBar(state: state, exit: exit).frame(height: topHeight).tutorialGuard(any: true)
                HStack(spacing: 0) {
                    DeskRail(tab: tab, open: library) { index in
                        let next = !(library && tab == index)
                        tab = index
                        show(library: next)
                    }
                    .frame(width: railWidth)
                    MasterMeter(state: state, docked: true).frame(width: meterWidth).tall(.top).background(Am.Panel)
                    if library {
                        DeskLibrary(state: state, library: host.library, section: sections[tab]) { show(library: false) }.frame(width: libraryNow)
                        DeskDivider(value: libraryNow, range: libraryRange.lowerBound...max(min(libraryRange.upperBound, room - inspectorNow), libraryRange.lowerBound), grows: 1) { libraryWidth = $0 }
                    } else { DeskDivider() }
                    VStack(spacing: 0) {
                        EditorStage(state: state, bare: true).tutorialSpot("preview").onGeometryChange(for: CGRect.self) { $0.frame(in: .named(Self.space)) } action: { stage = $0 }
                        DeskTransport(state: state).frame(height: 40).tutorialGuard(any: true).tutorialSpot("playbar")
                    }
                    if inspector {
                        DeskDivider(value: inspectorNow, range: inspectorRange.lowerBound...max(min(inspectorRange.upperBound, room - libraryNow), inspectorRange.lowerBound), grows: -1) { inspectorWidth = $0 }
                        DeskInspector(state: state, library: host.library) { show(inspector: false) }.frame(width: inspectorNow)
                    } else {
                        DeskDivider()
                        Press(tr(R.desk_inspector), action: { show(inspector: true) }) { Icon(PanelIcons.shared.RgbSliders, 24, Am.OnDark).padding(.top, 12).fill(.top) }
                            .frame(width: closedInspector).background(Am.Panel)
                    }
                }
                .frame(maxHeight: .infinity)
                DeskDivider(value: timeline, range: 180...most, grows: -1, across: true) { fraction = $0 / height }
                Timeline(state: state).frame(height: timeline).background { TimelineBack(settings: state.settings).ignoresSafeArea(edges: .bottom) }.tutorialSpot("timeline")
            }
            .coordinateSpace(.named(Self.space))
            .onDrop(of: [.absentMotionLayer], delegate: DeskDropTarget(state: state, library: host.library, stage: stage))
            .onChange(of: both, initial: true) { _, now in spacious = now }
        }
        .ignoresSafeArea(.keyboard)
        .background(Am.TopBar.ignoresSafeArea())
        .onChange(of: "\(state.selectedId?.int64Value ?? 0) \(MultiSelect.shared.active) \(state.drawing is PointMode)") {
            if state.selectedId != nil || MultiSelect.shared.active || state.drawing is PointMode { soloInspector = true; soloLibrary = false }
        }
        .onChange(of: state.revealCount) { show(inspector: true) }
        .onChange(of: state.addOpen, initial: true) { _, on in if on { state.addOpen = false } }
        .onAppear { DeskDrop.shared.panelKey = { library in if library.boolValue { show(library: !(spacious ? libraryOpen : soloLibrary)) } else { show(inspector: !(spacious ? inspectorOpen : soloInspector)) } } }
        .onDisappear { DeskDrop.shared.panelKey = nil }
    }

    private func show(library: Bool) {
        if spacious { libraryOpen = library } else { soloLibrary = library; if library { soloInspector = false } }
    }

    private func show(inspector: Bool) {
        if spacious { inspectorOpen = inspector } else { soloInspector = inspector; if inspector { soloLibrary = false } }
    }
}

private struct DeskDivider: View {
    var value: CGFloat = 0
    var range: ClosedRange<CGFloat>?
    var grows: CGFloat = 1
    var across = false
    var set: (CGFloat) -> Void = { _ in }
    @State private var start: CGFloat?
    @State private var held: ClosedRange<CGFloat>?
    @State private var hovered = false

    var body: some View {
        let lit = start != nil || hovered, line = lit ? Am.Accent : Am.Line, thick: CGFloat = lit ? 2 : 1
        Am.TopBar.overlay { line.frame(width: across ? nil : thick, height: across ? thick : nil) }
            .frame(width: across ? nil : lineWidth, height: across ? lineWidth : nil)
            .contentShape(Rectangle().inset(by: range == nil ? 0 : -6))
            .onHover { hovered = $0 && range != nil }
            .gesture(DragGesture(minimumDistance: 2, coordinateSpace: .named(DeskEditor.space)).onChanged { g in
                guard let range else { return }
                if start == nil { start = value; held = range }
                let limit = held ?? range
                set(min(max((start ?? value) + grows * (across ? g.translation.height : g.translation.width), limit.lowerBound), limit.upperBound))
            }.onEnded { _ in start = nil; held = nil })
            .zIndex(1).accessibilityHidden(true)
    }
}

private struct DeskTopBar: View {
    let state: EditorState
    let exit: () -> Void
    @State private var settings = false
    @Environment(\.deskMenu) private var menu

    var body: some View {
        let scene = state.scene
        HStack(spacing: 0) {
            BarButton(ChromeIcons.shared.Exit, tr(R.topbar_exit_to_project_list), height: topHeight) { Focus.drop(); exit() }
            if let menu { DeskMenuButton(menu: menu, ink: Am.OnDark, width: 40, height: topHeight).tutorialGuard() }
            HStack(spacing: 12) {
                if state.inGroup { GroupCrumbs(state: state, size: 14) { act in Focus.drop(); act() } } else { label(state.project.title, 14, Am.OnDark, .medium).lineLimit(1).accessibilityAddTraits(.isHeader) }
                label("\(scene.width) \u{00D7} \(scene.height) \u{00B7} \(scene.fps) fps", 12, Am.OnDarkDim).lineLimit(1).fixedSize()
            }
            .padding(.leading, 8).wide(.leading)
            ToolBadges()
            BarButton(ChromeIcons.shared.Undo, tr(R.play_undo), height: topHeight, enabled: state.canUndo) { state.undo() }.tutorialSpot("undo")
            BarButton(ChromeIcons.shared.Redo, tr(R.play_redo), height: topHeight, enabled: state.canRedo) { state.redo() }.tutorialSpot("redo")
            BarButton(ChromeIcons.shared.Gear, tr(R.topbar_project_settings), height: topHeight) { Focus.drop(); settings = true }.tutorialSpot("gear")
            Press(action: { Focus.drop(); state.playing = false; state.exportOpen = true }) {
                label(tr(state.inGroup ? R.export_group : R.desk_export), 13, Am.OnAccent, .medium).lineLimit(1).padding(.horizontal, 16).frame(height: 32).background(Am.Accent).rounded(8)
            }
            .fixedSize().padding(.leading, 8).padding(.trailing, 6).tutorialSpot("export").tutorialGuard()
        }
        .background(Am.TopBar.ignoresSafeArea(edges: .top))
        .layer(settings) { ProjectSettingsPopup(state: state) { settings = false } }
    }
}

private struct DeskRail: View {
    let tab: Int
    let open: Bool
    let select: (Int) -> Void

    var body: some View {
        ScrollView(showsIndicators: false) {
            VStack(spacing: 0) {
                ForEach(sections.indices, id: \.self) { i in
                    let section = sections[i], active = open && tab == i
                    Press(tr(section.name), scale: 0.96, action: { select(i) }) {
                        VStack(spacing: 3) {
                            Icon(section.icon, 22, active ? Am.Accent : Am.OnDark)
                            label(tr(section.rail), 12, active ? Am.Accent : Am.OnDarkDim).lineLimit(1).minimumScaleFactor(0.7).padding(.horizontal, 2)
                        }
                        .frame(width: railWidth, height: 54).background(active ? Am.Accent.opacity(0.16) : .clear).rounded(8)
                    }
                    .accessibilityAddTraits(active ? .isSelected : []).tutorialSpot(section.spot).tutorialGuard()
                }
            }
            .padding(.vertical, 4)
        }
        .scrollBounceBehavior(.basedOnSize).background(Am.Panel).tutorialSpot("lib_rail")
    }
}

private struct DeskLibrary: View {
    let state: EditorState
    let library: AddLibrary
    let section: DeskSection
    let close: () -> Void

    var body: some View {
        VStack(spacing: 0) {
            HStack(spacing: 0) {
                label(tr(section.name), 14, Am.OnDark, .medium).lineLimit(1).padding(.leading, 12).wide(.leading).accessibilityAddTraits(.isHeader)
                BarButton(ChromeIcons.shared.Close, tr(R.action_close), action: close)
            }
            .frame(height: 44)
            .overlay { if section.page == 1 { MediaPickBar(state: state, library: library) } }
            Group {
                if let page = section.page { AddPage(state: state, library: library, tab: page, tall: true) }
                else if section.rail == R.desk_draw { draw }
                else { text }
            }
            .id(section.name).fill(.top).tutorialGuard(any: true)
        }
        .background(Am.Panel)
    }

    private var text: some View {
        LazyVGrid(columns: [GridItem(.adaptive(minimum: 80), spacing: 0)], spacing: 0) {
            ToolCell(icon: ChromeIcons.shared.TextTool, text: tr(R.add_quick_text)) { state.addText() }.deskDrag(tr(R.add_quick_text)) { state.addText() }.tutorialSpot("lib_text")
            ToolCell(icon: ChromeIcons.shared.Captions, text: tr(R.add_quick_captions)) { state.captionsOpen = true }
        }
    }

    private var draw: some View {
        VStack(spacing: 8) {
            way(ChromeIcons.shared.Freehand, R.add_quick_freehand_brush, R.desk_draw_freehand_hint) { state.startFreehand() }
            way(ChromeIcons.shared.VectorDrawing, R.add_quick_pen_tool, R.desk_draw_pen_hint) { state.startVectorDrawing() }
        }
        .padding(.horizontal, 12).padding(.top, 4)
    }

    private func way(_ icon: ImageVector, _ name: Int32, _ hint: Int32, _ start: @escaping () -> Void) -> some View {
        Press(scale: 0.97, action: start) {
            HStack(spacing: 12) {
                Icon(icon, 24, Am.OnDark)
                VStack(alignment: .leading, spacing: 2) {
                    label(tr(name), 14, Am.OnDark, .medium)
                    label(tr(hint), 12, Am.OnDarkDim)
                }
                .multilineTextAlignment(.leading).wide(.leading)
            }
            .padding(12).background(Am.Button).rounded(6)
        }
        .accessibilityLabel(tr(name)).accessibilityHint(tr(hint))
    }
}

private struct DeskTransport: View {
    let state: EditorState
    @State private var muted = false
    @State private var copying = false
    @State private var copyAt = CGRect.zero

    var body: some View {
        GeometryReader { space in
            let width = space.size.width, mute = muted || width >= 412, room = width - (mute ? 32 : 0)
            let steps = room >= 640, skips = room >= 440, loop = room >= 380, fit = room >= 400
            let centre = 32 * CGFloat(3 + (skips ? 2 : 0) + (loop ? 1 : 0)), tools = 32 * CGFloat((mute ? 5 : 4) + (steps ? 2 : 0)) + (fit ? 48 : 0)
            HStack(spacing: 0) {
                HStack(spacing: 0) {
                    label(TimelineMath.shared.timecode(frame: state.playheadFrame, fps: state.scene.fps), 13, Am.OnDark)
                    if room >= 520 { label(" / " + TimelineMath.shared.timecode(frame: state.scene.lastFrame + 1, fps: state.scene.fps), 13, Am.OnDarkDim) }
                }
                .monospacedDigit().lineLimit(1).fixedSize().wide(.leading)
                if skips { tool(ChromeIcons.shared.SkipBack, R.play_skip_back, long: { state.playing = false; state.skipToStart() }) { state.playing = false; state.skipBack() } }
                tool(DrawingIcons.shared.Prev, R.desk_previous_frame) { state.playing = false; state.stepTo(target: state.playheadFrame - 1) }
                PlayButton(state: state, loops: false).box(32).tutorialSpot("play")
                tool(DrawingIcons.shared.Next, R.desk_next_frame) { state.playing = false; state.stepTo(target: state.playheadFrame + 1) }
                if skips { tool(ChromeIcons.shared.SkipForward, R.play_skip_forward, long: { state.playing = false; state.skipToEnd() }) { state.playing = false; state.skipForward() } }
                if loop { tool(ChromeIcons.shared.PlayRepeat, R.desk_loop, on: state.settings.loopingPlay) { state.settings.loopingPlay.toggle() } }
                HStack(spacing: 0) {
                    AnimateButton(state: state, small: true).box(32)
                    TransitionButton(state: state, small: true).box(32).tutorialSpot("transition")
                    if steps { tool(ChromeIcons.shared.Minus, R.a11y_zoom_out) { state.zoomStep(up: false) } }
                    if fit { Press(tr(R.desk_fit), action: { state.resetCanvasView() }) { label("\(Int(state.canvasZoom * 100))%", 12, Am.OnDark).monospacedDigit().lineLimit(1).minimumScaleFactor(0.8).box(48, 32) } }
                    if steps { tool(ChromeIcons.shared.Plus, R.a11y_zoom_in) { state.zoomStep(up: true) } }
                    if mute { tool(muted ? PanelIcons.shared.AudioMuted : AudioIcons.shared.Speaker, R.desk_mute, on: muted, size: muted ? CGSize(width: 18, height: 18) : CGSize(width: 24, height: 24)) { muted.toggle() } }
                    tool(ChromeIcons.shared.CopyPaste, R.play_copy_paste) { copying = true }.onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { copyAt = $0 }
                    tool(state.previewPanelOpen ? ChromeIcons.shared.PreviewModeOpen : ChromeIcons.shared.PreviewMode, R.play_preview_mode, on: state.previewPanelOpen, size: CGSize(width: 20, height: 30)) { animate { state.previewPanelOpen.toggle() } }
                }
                .frame(maxWidth: (width - 16 - centre) / 2 >= tools ? .infinity : nil, alignment: .trailing)
            }
            .padding(.horizontal, 8).fill()
        }
        .background(Am.TimelineBg)
        .onChange(of: muted) { _, now in state.engine.audio?.muted = now }
        .onDisappear { state.engine.audio?.muted = false }
        .layer(copying) { CopyPasteMenu(state: state, at: copyAt) { copying = false } }
    }

    private func tool(_ icon: ImageVector, _ name: Int32, on: Bool = false, size: CGSize = CGSize(width: 24, height: 24), long: (() -> Void)? = nil, action: @escaping () -> Void) -> some View {
        BarButton(icon, tr(name), width: 32, height: 32, size: size, tint: on ? Am.Accent : Am.OnDark, long: long, action: action).accessibilityAddTraits(on ? .isSelected : [])
    }
}

private struct DeskInspector: View {
    let state: EditorState
    let library: AddLibrary
    let close: () -> Void
    @State private var browser = false

    var body: some View {
        let points = state.drawing is PointMode, multi = MultiSelect.shared.active, layer = state.selected
        let typing = state.panel == .edittext && layer?.kind == "text", plain = layer == nil && !points && !multi
        let inside = layer != nil && !multi && !points && (state.panel != .tools || state.volumeOpen)
        VStack(spacing: 0) {
            HStack(spacing: 0) {
                if plain { label(tr(R.desk_inspector), 14, Am.OnDark, .medium).lineLimit(1).padding(.leading, 12).wide(.leading).accessibilityAddTraits(.isHeader) }
                else { EditorTopBar(state: state, place: .layer, exit: {}) }
                if inside && !typing { KeyControls(state: state) }
                if !inside && !points && !multi { BarButton(ChromeIcons.shared.Close, tr(R.action_close), action: close) }
            }
            .frame(height: 44).background(inside ? Am.Button : plain ? Am.Panel : Am.TopBar)
            ZStack(alignment: .top) {
                if plain { DeskProjectPanel(state: state) }
                else if typing { TextEditor(state: state, embedded: true, browser: $browser) }
                else { LowerPanels(state: state, library: library, top: true).unread(state.easingOpen) }
                if state.easingOpen { EasingPanel(state: state).frame(maxHeight: 420).fill(.top).background(Am.Panel).transition(.opacity) }
            }
            .animation(.enter, value: state.easingOpen).environment(\.rail, true).fill(.top)
        }
        .background(Am.Panel).clipped().tutorialSpot("inspector")
        .layer(typing && browser) { PhoneScreen(back: { browser = false }) { TextFontBrowser(state: state, library: state.engine.fonts ?? FontLibrary(context: Desk.shared.context)) { browser = false } } }
    }
}

private struct DeskProjectPanel: View {
    let state: EditorState

    var body: some View {
        let layers = state.scene.layers.reversed() as [Layer]
        Hosted(make: { LayerPicturesHost(state: state) }, start: { $0.start() }, stop: { $0.stop() }) { pictures in
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 0) {
                    if !state.inGroup {
                        HStack(spacing: 8) {
                            label(tr(R.desk_name), 13, Am.OnDarkDim)
                            NameField(state: state, value: state.scene.title) { state.rename(title: $0) }.frame(height: 42)
                        }
                    }
                    ProjectSettingsRows(state: state).padding(.horizontal, -24).padding(.top, 8)
                    label(tr(R.desk_layers), 14, Am.OnDark, .medium).padding(.top, 16).padding(.bottom, 4).accessibilityAddTraits(.isHeader)
                    ForEach(layers, id: \.id) { row($0, pictures) }
                }
                .padding(.horizontal, 12).padding(.bottom, 12)
            }
            .scrollDismissesKeyboard(.immediately)
            .onChange(of: layers.map(\.id), initial: true) { pictures.wanted = layers }
        }
    }

    private func row(_ layer: Layer, _ pictures: LayerPicturesHost) -> some View {
        HStack(spacing: 0) {
            Press(scale: 1, tint: Am.OnDark.opacity(0.1), action: { state.switchLayer(id: layer.id) }) {
                HStack(spacing: 10) {
                    LayerThumbnail(pictures: pictures, layer: layer).box(24)
                    label(layer.shown, 13, layer.hidden ? Am.OnDarkDim : Am.OnDark).lineLimit(1).wide(.leading)
                }
                .padding(.leading, 8).frame(height: 40).contentShape(Rectangle())
            }
            BarButton(layer.hidden ? TimelineIcons.shared.EyeOff : TimelineIcons.shared.Eye, tr(layer.hidden ? R.a11y_show_layer : R.a11y_hide_layer), width: 40, height: 40, size: CGSize(width: 18, height: 18)) { state.toggleHidden(id: layer.id) }
        }
    }
}

extension UTType {
    static let absentMotionLayer = UTType(exportedAs: "app.absentmotion.layer")
}

extension View {
    @ViewBuilder func deskDrag(_ name: String, _ add: @escaping () -> Void) -> some View {
        if DeskLayoutKt.deskLayout {
            onDrag {
                DeskLanding.shared.start(label: name, add: add)
                let item = NSItemProvider()
                item.registerDataRepresentation(forTypeIdentifier: UTType.absentMotionLayer.identifier, visibility: .ownProcess) { done in done(Data(), nil); return nil }
                return item
            }
        } else { self }
    }
}

private struct DeskDropTarget: DropDelegate {
    let state: EditorState
    let library: AddLibrary
    let stage: CGRect

    func validateDrop(info: DropInfo) -> Bool { DeskDrop.shared.item != nil && !state.lookOnly }

    func dropUpdated(info: DropInfo) -> DropProposal? {
        let scale = UIScreen.main.scale
        let timed = DeskLanding.shared.move(x: Float(info.location.x * scale), y: Float(info.location.y * scale))
        return DropProposal(operation: timed || stage.contains(info.location) ? .copy : .cancel)
    }

    func dropExited(info: DropInfo) { DeskLanding.shared.leave() }

    func performDrop(info: DropInfo) -> Bool {
        DeskLanding.shared.drop(state: state, stage: stage.contains(info.location))
        MediaPerms.shared.clear(library: library)
        return true
    }
}
