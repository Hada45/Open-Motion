import AmApp
import SwiftUI

private let dimAlpha = 0.35
private let freehandPanelHeight: CGFloat = 252

struct DrawingEditor: View {
    let state: EditorState
    @State private var slide = false

    var body: some View {
        if let mode = state.drawing {
            Hosted(make: { DrawingHost(state: state, mode: mode) }, start: { $0.start() }, stop: { $0.stop() }) { host in
                DrawingLayout(state: state, mode: mode, host: host, slide: slide, close: { state.leaveDrawing() })
            }
            .id(ObjectIdentifier(mode))
            .onAppear { animate { slide = true } }
        }
    }
}

private struct DrawingLayout: View {
    let state: EditorState
    let mode: DrawingMode
    let host: DrawingHost
    let slide: Bool
    let close: () -> Void

    var body: some View {
        GeometryReader { space in
            let wide = space.size.width >= 700, low = wide && space.size.height < 480
            let brush = mode as? FreehandMode
            let big = brush != nil && state.settings.drawsBig(wide: wide, low: low)
            ZStack {
                VStack(spacing: 0) {
                    DrawingBar(state: state, mode: mode, host: host, big: big, onBig: { state.settings.toggleDrawsBig(wide: wide, low: low) }, back: close).frame(height: 42).enterFade()
                    HStack(spacing: 0) {
                        if let brush, big, wide {
                            VStack(spacing: 0) { ToolCells(mode: brush).frame(height: 48) ; Spacer(minLength: 0) }.padding(.top, 4).frame(width: 56).background(Am.Panel)
                        }
                        stage(brush, big: big, wide: wide)
                        if let brush, big, wide { BrushDock(state: state, mode: brush).frame(width: 300).background(Am.Panel) }
                    }
                    .frame(maxHeight: .infinity)
                    if !(brush != nil && brush!.target == .drawing) { DrawingTimeBar(state: state, mode: mode).frame(height: 40) }
                    if !big || !wide { panel(brush, big: big, wide: wide) }
                }
                .unread(brush?.brushesOpen == true)
                if let brush {
                    if brush.brushesOpen { BrushBrowser(state: state, mode: brush) { brush.brushesOpen = false }.transition(.move(edge: .trailing)).background(Am.PanelInset.ignoresSafeArea()) }
                }
                if let request = state.keypad { ValueKeypad(request: request) { state.keypad = nil }.transition(.opacity) }
            }
            .animation(.slide, value: (mode as? FreehandMode)?.brushesOpen)
            .background(Am.TopBar)
        }
    }

    private func stage(_ brush: FreehandMode?, big: Bool, wide: Bool) -> some View {
        ZStack {
            Preview(state: state)
            overlay(brush, slim: big && !wide)
            if let brush, brush.eyedropper {
                label(tr(R.draw_eyedropper_hint), 13, Am.OnDark).lineLimit(1).padding(.horizontal, 14).padding(.vertical, 6)
                    .background(Am.Panel.opacity(0.92), in: Capsule()).padding(.top, 10).fill(.top).allowsHitTesting(false)
            }
            if let brush, big, !wide {
                if !brush.popoverOpen {
                    SideSliders(mode: brush).frame(width: 38).frame(maxHeight: 400).padding(.leading, 6).fill(.leading)
                }
                if brush.popoverOpen {
                    BrushPopover(state: state, mode: brush).frame(maxWidth: 420).frame(height: 224).padding(8).fill(.bottom).transition(.opacity.combined(with: .scale(scale: 0.92, anchor: .bottom)))
                }
            }
        }
        .animation(.enter, value: (mode as? FreehandMode)?.popoverOpen)
        .frame(maxWidth: .infinity, maxHeight: .infinity).clipped()
    }

    @ViewBuilder private func overlay(_ brush: FreehandMode?, slim: Bool) -> some View {
        switch mode {
        case let freehand as FreehandMode: PadSurface(make: { FreehandPad(state: state, mode: freehand, slim: slim, density: $0) }) { $0.slim(on: slim) }
        case let track as TrackMode: PadSurface(make: { TrackPad(state: state, mode: track, density: $0) })
        case let face as FaceMode: PadSurface(make: { FacePad(state: state, mode: face, density: $0) })
        default: Color.clear.allowsHitTesting(false)
        }
    }

    @ViewBuilder private func panel(_ brush: FreehandMode?, big: Bool, wide: Bool) -> some View {
        let height: CGFloat = big ? 48 : brush != nil ? freehandPanelHeight : 200
        Group {
            switch mode {
            case let freehand as FreehandMode: if big { SlimBar(state: state, mode: freehand) } else { FreehandPanel(state: state, mode: freehand, wide: wide) }
            case let track as TrackMode: TrackPanel(state: state, mode: track, host: host)
            case let face as FaceMode: FacePanel(state: state, mode: face, host: host)
            default: Color.clear
            }
        }
        .frame(height: height).background(Am.Panel).contentShape(Rectangle())
        .offset(y: slide ? 0 : height)
    }
}

private extension FreehandMode {
    var popoverOpen: Bool { settingsOpen || colourOpen }
}

private func toolName(_ tool: DrawTool, masking: Bool) -> String {
    if masking && tool == .eraser { return tr(R.restore) }
    switch tool {
    case .pen: return tr(R.draw_tool_pen)
    case .brush: return tr(R.draw_tool_brush)
    case .fill: return tr(R.draw_tool_fill)
    default: return tr(R.draw_tool_eraser)
    }
}

func presetName(_ preset: BrushPreset) -> String {
    switch preset {
    case .classic: tr(R.draw_brush_classic)
    case .digitalpen: tr(R.draw_brush_digital_pen)
    case .hard: tr(R.draw_brush_hard)
    case .soft: tr(R.draw_brush_soft)
    case .airbrush: tr(R.draw_brush_airbrush)
    case .dippen: tr(R.draw_brush_dip_pen)
    case .felttip: tr(R.draw_brush_felt_tip)
    case .pencil: tr(R.draw_brush_pencil)
    default: tr(R.draw_brush_chalk)
    }
}

private func pressureName(_ pressure: Pressure) -> String {
    switch pressure {
    case .off: tr(R.draw_pressure_off)
    case .stylus: tr(R.draw_pressure_stylus)
    default: tr(R.draw_pressure_speed)
    }
}

struct DrawingTopButton: View {
    let icon: ImageVector
    let name: String
    var on = false
    var enabled = true
    var background: Color?
    let action: () -> Void

    var body: some View {
        Press(name, enabled: enabled, action: action) {
            ZStack {
                if on { RoundedRectangle(cornerRadius: 8, style: .continuous).fill(Am.Accent.opacity(0.18)).frame(width: 34, height: 34) }
                Icon(icon, 22, on ? Am.Accent : Am.OnDark)
            }
            .animation(.fast, value: on).frame(width: 44).tall()
        }
        .tutorialGuard().accessibilityAddTraits(on ? .isSelected : [])
    }
}

private struct DrawingBar: View {
    let state: EditorState
    let mode: DrawingMode
    let host: DrawingHost
    let big: Bool
    let onBig: () -> Void
    let back: () -> Void

    var body: some View {
        let busy = (mode as? TrackMode)?.running == true || (mode as? FaceMode)?.running == true
        HStack(spacing: 0) {
            DrawingTopButton(icon: ChromeIcons.shared.Back, name: tr(R.draw_back), action: back).frame(width: 40)
            label(title, 15, Am.OnDark).lineLimit(1).wide(.leading)
            if let brush = mode as? FreehandMode {
                DrawingTopButton(icon: ChromeIcons.shared.Fullscreen, name: tr(R.draw_big_canvas), on: big) {
                    brush.settingsOpen = false
                    brush.colourOpen = false
                    onBig()
                }
            }
            BarButton(ChromeIcons.shared.Undo, tr(R.draw_undo), width: 40, enabled: state.canUndo && !busy) { state.undo() }
            BarButton(ChromeIcons.shared.Redo, tr(R.draw_redo), width: 40, enabled: state.canRedo && !busy) { state.redo() }
        }
        .background(Am.Button)
    }

    private var title: String {
        switch mode {
        case is FaceMode: return host.faceTitle()
        case is TrackMode: return tr(R.draw_title_track_motion)
        case let brush as FreehandMode:
            return tr(brush.target == .paint ? R.layer_tool_draw_on_layer : brush.target == .mask ? R.mask_brush : R.add_quick_freehand_brush)
        default: return tr(R.draw_title_edit_points)
        }
    }
}

private struct DrawingTimeBar: View {
    let state: EditorState
    let mode: DrawingMode

    var body: some View {
        let layer = state.scene.layer(id: mode.layerId)
        let locked = (mode as? TrackMode).map { $0.running || $0.lostFrame != nil } == true || (mode as? FaceMode)?.running == true
        let first = layer.map { state.scene.firstShownFrame(start: $0.startTime) } ?? 0
        let last = layer.map { state.scene.lastShownFrame(end: $0.endTime) } ?? 0
        HStack(spacing: 0) {
            FrameStepButton(state: state, icon: DrawingIcons.shared.Prev, name: tr(R.draw_previous_frame), enabled: !locked && state.frame > first, step: -1, first: first, last: last)
            label(TimelineMath.shared.timecode(frame: state.frame, fps: state.scene.fps), 13, Am.OnDark).monospacedDigit().lineLimit(1).wide()
            FrameStepButton(state: state, icon: DrawingIcons.shared.Next, name: tr(R.draw_next_frame), enabled: !locked && state.frame < last, step: 1, first: first, last: last)
        }
        .background(Am.PanelInset)
    }
}

private struct FrameStepButton: View {
    let state: EditorState
    let icon: ImageVector
    let name: String
    let enabled: Bool
    let step: Int32
    let first: Int32
    let last: Int32
    @State private var holding: Task<Void, Never>?
    @GestureState private var pressed = false

    private func go(_ frame: Int32) -> Bool {
        guard first <= last else { return false }
        state.frame = min(max(frame, first), last)
        return frame >= first && frame <= last
    }

    var body: some View {
        Icon(icon, 24).frame(width: 48).tall().contentShape(Rectangle()).opacity(enabled ? 1 : dimAlpha)
            .gesture(DragGesture(minimumDistance: 0).updating($pressed) { _, now, _ in now = true })
            .onChange(of: pressed) { pressed ? begin() : end() }.onDisappear { end() }
            .accessibilityLabel(name).accessibilityAddTraits(.isButton).accessibilityAction { if enabled { _ = go(state.frame + step) } }
            .tutorialGuard()
    }

    private func begin() {
        guard enabled else { return }
        _ = go(state.frame + step)
        let from = state.frame
        let fps = Int64(state.scene.fps)
        holding = Task { @MainActor in
            try? await Task.sleep(for: .milliseconds(350))
            let start = ContinuousClock.now
            while !Task.isCancelled {
                try? await Task.sleep(for: .milliseconds(8))
                let passed = start.duration(to: .now).components
                let frames = (passed.seconds * 1_000_000_000 + passed.attoseconds / 1_000_000_000) * fps / 1_000_000_000
                if !go(from + step * Int32(frames + 1)) { break }
            }
        }
    }

    private func end() {
        holding?.cancel()
        holding = nil
    }
}

private struct ToolCells: View {
    let mode: FreehandMode

    var body: some View {
        let masking = mode.target == .mask
        ForEach([(DrawTool.pen, DrawingIcons.shared.Pen), (.brush, DrawingIcons.shared.Brush), (.fill, DrawingIcons.shared.Fill), (.eraser, DrawingIcons.shared.Eraser)], id: \.0) { tool, icon in
            Press(toolName(tool, masking: masking), action: { mode.pick(tool: tool); mode.settingsOpen = false }) {
                Icon(icon, 26, mode.tool == tool ? Am.Accent : Am.OnDark).animation(.fast, value: mode.tool).fill()
            }
            .accessibilityAddTraits(mode.tool == tool ? .isSelected : [])
        }
    }
}

private struct SlimBar: View {
    let state: EditorState
    let mode: FreehandMode
    @State private var layersAt = CGRect.zero

    var body: some View {
        let layer = state.scene.layer(id: mode.layerId)
        let masking = mode.target == .mask
        HStack(spacing: 0) {
            ToolCells(mode: mode)
            Am.PreviewBg.frame(width: 1, height: 22)
            DrawingTopButton(icon: DrawingIcons.shared.Layers, name: tr(R.desk_layers), on: mode.layersOpen) { mode.layersOpen.toggle() }.fill()
                .onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { layersAt = $0 }
            DrawingTopButton(icon: SelectionIcons.shared.Mask, name: tr(R.mask_brush), on: masking, enabled: layer?.maskable == true) { state.toggleMaskBrush() }.fill()
            if masking {
                DrawingTopButton(icon: DrawingIcons.shared.CutOut, name: tr(R.mask_cut_to_layer), on: mode.colourOpen) { mode.settingsOpen = false; mode.colourOpen.toggle() }.fill()
            } else {
                DrawingTopButton(icon: PanelIcons.shared.Eyedropper, name: tr(R.a11y_eyedropper), on: mode.eyedropper) { mode.eyedropper.toggle() }.fill()
                Press(tr(R.color), action: { mode.settingsOpen = false; mode.colourOpen.toggle() }) { ColourSwatch(mode.color, 26, round: true).fill() }
            }
            DrawingTopButton(icon: DrawingIcons.shared.Tune, name: tr(R.draw_brush_settings), on: mode.settingsOpen) { mode.colourOpen = false; mode.settingsOpen.toggle() }.fill()
        }
        .padding(.horizontal, 2)
        .layer(mode.layersOpen) { LayersPopup(state: state, mode: mode, at: layersAt) }
    }
}

private struct LayersPopup: View {
    let state: EditorState
    let mode: FreehandMode
    let at: CGRect

    var body: some View {
        let layers = state.scene.layers
        Popup(at: at, width: 280, close: { mode.layersOpen = false }) {
            ForEach(Array(stride(from: layers.count - 1, through: 0, by: -1)), id: \.self) { index in
                let layer = layers[index]
                let current = layer.id == mode.layerId, usable = layer.maskable
                HStack(spacing: 0) {
                    Press(layer.label, enabled: usable && !current, dim: 1, action: { mode.layersOpen = false; state.drawOnLayer(id: layer.id) }) {
                        label(layer.label, 15, current ? Am.Accent : Am.OnDark).lineLimit(1).truncationMode(.tail).opacity(usable ? 1 : dimAlpha).padding(.leading, 14).wide(.leading).frame(height: 40)
                    }.accessibilityAddTraits(current ? .isSelected : [])
                    BarButton(HomeIcons.shared.ChevronUp, tr(R.timeline_bring_forward), width: 40, height: 40, enabled: index < layers.count - 1, size: CGSize(width: 20, height: 20)) { state.edit(key: nil, pivot: nil) { $0.reorder(id: layer.id, index: Int32(index + 1)) } }
                    BarButton(HomeIcons.shared.ChevronDown, tr(R.timeline_send_backward), width: 40, height: 40, enabled: index > 0, size: CGSize(width: 20, height: 20)) { state.edit(key: nil, pivot: nil) { $0.reorder(id: layer.id, index: Int32(index - 1)) } }
                }
            }
        }
    }
}

private struct DrawingTopRow: View {
    let state: EditorState
    let mode: FreehandMode
    @State private var layersAt = CGRect.zero

    var body: some View {
        let layer = state.scene.layer(id: mode.layerId)
        let masking = mode.target == .mask
        HStack(spacing: 0) {
            DrawingTopButton(icon: ChromeIcons.shared.Undo, name: tr(R.draw_undo), enabled: state.canUndo) { state.undo() }
            DrawingTopButton(icon: ChromeIcons.shared.Redo, name: tr(R.draw_redo), enabled: state.canRedo) { state.redo() }
            Am.PreviewBg.frame(width: 1, height: 22).padding(.horizontal, 4)
            DrawingTopButton(icon: PanelIcons.shared.Eyedropper, name: tr(R.a11y_eyedropper), on: mode.eyedropper, enabled: !masking) { mode.eyedropper.toggle() }
            DrawingTopButton(icon: DrawingIcons.shared.Layers, name: tr(R.desk_layers), on: mode.layersOpen) { mode.layersOpen.toggle() }
                .onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { layersAt = $0 }
            DrawingTopButton(icon: SelectionIcons.shared.Mask, name: tr(R.mask_brush), on: masking, enabled: layer?.maskable == true) { state.toggleMaskBrush() }
            DrawingTopButton(icon: DrawingIcons.shared.CutOut, name: tr(R.mask_cut_to_layer), enabled: layer?.hasBrushMask == true) { state.cutBrushMask(id: mode.layerId) }
            Spacer(minLength: 0)
        }
        .layer(mode.layersOpen) { LayersPopup(state: state, mode: mode, at: layersAt) }
    }
}

private struct SizeRow: View {
    let mode: FreehandMode
    let state: EditorState

    var body: some View {
        let widths = BrushWidthList.values
        let index = widths.lastIndex { Float($0) <= mode.width } ?? 0
        HStack(spacing: 0) {
            Icon(DrawingIcons.shared.SizeDot, 22).padding(.leading, 8)
            ThinSlider(Float(index), range: 0...Float(widths.count - 1), tint: Am.Accent, track: Am.FieldHi, thumb: Am.OnDark) { v in mode.resize(width: Float(widths[min(max(Int(v.rounded()), 0), widths.count - 1)])) }.accessibilityLabel(tr(R.panel_size)).accessibilityValue("\(Int(mode.width.rounded()))").padding(.horizontal, 6)
            label("\(Int(mode.width.rounded()))", 12, Am.Accent).lineLimit(1).frame(width: 35, height: 22).background(Am.Field, in: RoundedRectangle(cornerRadius: 4)).padding(.trailing, 8)
        }
        .frame(height: 40)
    }
}

enum BrushWidthList {
    static var values: [Int] { let list = DrawingModeKt.BrushWidths; return (0..<Int(list.size)).map { Int(list.get(index: Int32($0))) } }
}

struct PercentRow: View {
    let name: String
    let value: Float
    let change: (Float) -> Void

    var body: some View {
        HStack(spacing: 0) {
            label(name, 12, Am.Caption).lineLimit(1).minimumScaleFactor(0.66).frame(width: 72, alignment: .leading).padding(.trailing, 4)
            ThinSlider(value, tint: Am.Accent, track: Am.FieldHi, thumb: Am.OnDark) { change((($0 * 100).rounded()) / 100) }.accessibilityLabel(name).padding(.horizontal, 6)
            label("\(Int((value * 100).rounded()))%", 12, Am.Accent).lineLimit(1).frame(width: 40, height: 22).background(Am.Field, in: RoundedRectangle(cornerRadius: 4))
        }
        .frame(height: 34)
    }
}

struct ChoiceRow<T: Equatable>: View {
    let name: String
    let options: [(String, T)]
    let chosen: T
    var enabled = true
    let pick: (T) -> Void

    var body: some View {
        HStack(spacing: 0) {
            label(name, 12, Am.Caption).lineLimit(1).minimumScaleFactor(0.66).frame(width: 72, alignment: .leading).padding(.trailing, 4)
            HStack(spacing: 0) {
                ForEach(options.indices, id: \.self) { i in
                    let on = options[i].1 == chosen
                    Button { if enabled && !on { Haptic.tick(); pick(options[i].1) } } label: {
                        label(options[i].0, 12, on ? Am.Accent : Am.OnDark).lineLimit(1).minimumScaleFactor(0.66).padding(.horizontal, 2).fill()
                            .background(on ? Am.FieldHi : .clear, in: RoundedRectangle(cornerRadius: 5)).padding(2).contentShape(Rectangle())
                    }
                    .buttonStyle(.plain).accessibilityAddTraits(on ? .isSelected : [])
                }
            }
            .fill().background(Am.PanelInset, in: RoundedRectangle(cornerRadius: 6))
        }
        .frame(height: 34).opacity(enabled ? 1 : dimAlpha).disabled(!enabled)
    }
}

private extension BrushLook {
    func tuned(spacing: Float? = nil, flow: Float? = nil, grain: Float? = nil) -> BrushLook {
        doCopy(brush: brush, minSize: minSize, curve: curve, spacing: spacing ?? self.spacing, flow: flow ?? self.flow, fade: fade, grain: grain ?? self.grain, grainSize: grainSize, tip: tip, texture: texture)
    }
}

private struct BrushLookRows: View {
    let mode: FreehandMode
    @State private var open = false
    @State private var advanced = false
    @State private var at = CGRect.zero

    var body: some View {
        VStack(spacing: 3) {
            HStack(spacing: 0) {
                label(tr(R.draw_brush_type), 12, Am.Caption).lineLimit(1).minimumScaleFactor(0.66).frame(width: 72, alignment: .leading).padding(.trailing, 4)
                Press(tr(R.draw_brush_type), action: { open = true }) {
                    HStack(spacing: 0) {
                        label(current, 12, Am.Accent).lineLimit(1).truncationMode(.tail).wide(.leading).padding(.trailing, 18)
                        Icon(ChromeIcons.shared.ChevronDown, 16)
                    }
                    .padding(.horizontal, 10).fill().background(Am.PanelInset, in: RoundedRectangle(cornerRadius: 6))
                }
                .onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { at = $0 }
            }
            .frame(height: 34)
            if let look = mode.look, !mode.smart {
                Press(tr(R.shape_param_advanced), action: { advanced.toggle() }) {
                    HStack(spacing: 0) {
                        label(tr(R.shape_param_advanced), 12, Am.Caption).lineLimit(1).wide(.leading)
                        Icon(advanced ? ChromeIcons.shared.ChevronDown : ChromeIcons.shared.ChevronRight, 16).padding(.trailing, 10)
                    }
                    .frame(height: 34)
                }
                if advanced {
                    PercentRow(name: tr(R.shape_param_spacing), value: min(look.spacing, 1)) { mode.look = look.tuned(spacing: $0) }
                    PercentRow(name: tr(R.draw_flow), value: look.flow) { mode.look = look.tuned(flow: max($0, 0.01)) }
                    PercentRow(name: tr(R.draw_grain), value: look.grain) { mode.look = look.tuned(grain: $0) }
                }
            }
        }
        .layer(open) {
            Popup(at: at, width: 240, close: { open = false }) {
                ForEach(BrushPreset.entries, id: \.name) { preset in PopupItem(presetName(preset)) { mode.choose(preset: preset); open = false } }
                if mode.target == .mask { PopupItem(tr(R.draw_brush_smart)) { mode.smart = true; open = false } }
                Am.Line.frame(height: 1).padding(.vertical, 4)
                PopupItem(tr(R.draw_more_brushes)) { open = false; mode.brushesOpen = true }
            }
        }
    }

    private var current: String {
        if mode.smart { return tr(R.draw_brush_smart) }
        return mode.custom?.name ?? presetName(mode.preset)
    }
}

private struct BrushSettings: View {
    let state: EditorState
    let mode: FreehandMode

    var body: some View {
        let settings = mode.settings
        let layer = state.scene.layer(id: mode.layerId)
        let onOff = [(tr(R.audio_choice_on), true), (tr(R.audio_choice_off), false)]
        ScrollView {
            VStack(spacing: 3) {
                if mode.tool == .eraser {
                    ChoiceRow(name: tr(R.draw_erase), options: [(tr(R.draw_erase_pixels), false), (tr(R.draw_erase_strokes), true)], chosen: mode.wholeStrokes) { mode.wholeStrokes = $0 }
                    if mode.target == .mask && !mode.wholeStrokes { ChoiceRow(name: tr(R.draw_brush_smart), options: onOff, chosen: mode.smart) { mode.smart = $0 } }
                } else {
                    PercentRow(name: tr(R.draw_opacity), value: Float(UInt32(bitPattern: mode.color) >> 24) / 255) { mode.opacity(alpha: $0) }
                }
                PercentRow(name: tr(R.draw_hardness), value: settings.hardness) { settings.hardness = $0 }
                PercentRow(name: tr(R.draw_smoothing), value: settings.smoothing) { settings.smoothing = $0 }
                if mode.tool == .pen || mode.tool == .brush {
                    ChoiceRow(name: tr(R.draw_pressure), options: Pressure.entries.map { (pressureName($0), $0) }, chosen: mode.pressure) { mode.pressure = $0 }
                }
                if mode.tool == .brush { BrushLookRows(mode: mode) }
                if mode.target == .paint {
                    ChoiceRow(name: tr(R.draw_past_edges), options: onOff, chosen: layer?.paintSpills == true, enabled: layer != nil) { on in
                        state.edit(key: nil, pivot: nil) { $0.update(id: mode.layerId, timeMs: nil, drawn: false) { $0.withPaintSpill(on: on) } }
                    }
                }
            }
            .padding(.horizontal, 8).padding(.top, 2)
        }
    }
}

private struct MaskControls: View {
    let state: EditorState
    let mode: FreehandMode

    var body: some View {
        let layer = state.scene.layer(id: mode.layerId)
        VStack(spacing: 8) {
            ChoiceRow(name: tr(R.mask_brush), options: [(tr(R.audio_choice_on), true), (tr(R.audio_choice_off), false)], chosen: layer?.brushMaskOn != false, enabled: layer != nil) { _ in state.switchBrushMask(id: mode.layerId) }
            DialogPill(tr(R.mask_cut_to_layer), primary: false, enabled: layer?.hasBrushMask == true, editor: true) { state.cutBrushMask(id: mode.layerId) }
            Spacer(minLength: 0)
        }
        .padding(.horizontal, 8).padding(.top, 2)
    }
}

private struct FreehandPanel: View {
    let state: EditorState
    let mode: FreehandMode
    let wide: Bool

    var body: some View {
        let masking = mode.target == .mask
        HStack(spacing: 0) {
            VStack(spacing: 0) {
                DrawingTopRow(state: state, mode: mode).frame(height: 44).padding(.leading, 2)
                SizeRow(mode: mode, state: state)
                if wide {
                    HStack(spacing: 0) {
                        if masking { MaskControls(state: state, mode: mode).wide() } else { DrawColorPicker(argb: mode.color) { mode.recolour(color: $0) }.padding(.leading, 8).padding(.bottom, 8).wide() }
                        Am.PreviewBg.frame(width: 1).padding(.horizontal, 8).padding(.bottom, 8)
                        BrushSettings(state: state, mode: mode).frame(width: 320)
                    }
                    .frame(maxHeight: .infinity)
                } else if mode.settingsOpen { BrushSettings(state: state, mode: mode).frame(maxHeight: .infinity) }
                else if masking { MaskControls(state: state, mode: mode).frame(maxHeight: .infinity) }
                else { DrawColorPicker(argb: mode.color) { mode.recolour(color: $0) }.padding(.leading, 8).padding(.trailing, 8).padding(.bottom, 8).frame(maxHeight: .infinity) }
            }
            .wide()
            Am.PreviewBg.frame(width: 1)
            VStack(spacing: 0) {
                ToolCells(mode: mode)
                if !wide {
                    Press(tr(R.draw_brush_settings), action: { mode.settingsOpen.toggle() }) { Icon(DrawingIcons.shared.Tune, 24, Am.OnDark).fill() }.accessibilityAddTraits(mode.settingsOpen ? .isSelected : [])
                }
            }
            .frame(width: 59)
        }
    }
}

private struct BrushDock: View {
    let state: EditorState
    let mode: FreehandMode

    var body: some View {
        VStack(spacing: 0) {
            DrawingTopRow(state: state, mode: mode).frame(height: 44)
            SizeRow(mode: mode, state: state)
            if mode.target == .mask { MaskControls(state: state, mode: mode) }
            else { DrawColorPicker(argb: mode.color) { mode.recolour(color: $0) }.frame(maxHeight: 240).padding(.horizontal, 8) }
            Am.PreviewBg.frame(height: 1).padding(8)
            BrushSettings(state: state, mode: mode).frame(maxHeight: .infinity)
        }
    }
}

private struct BrushPopover: View {
    let state: EditorState
    let mode: FreehandMode
    @State private var last = false

    var body: some View {
        Group {
            if mode.settingsOpen || (!mode.colourOpen && last) { BrushSettings(state: state, mode: mode) }
            else if mode.target == .mask { MaskControls(state: state, mode: mode) }
            else { DrawColorPicker(argb: mode.color) { mode.recolour(color: $0) }.padding(.horizontal, 8) }
        }
        .padding(.vertical, 8).background(Am.Panel, in: RoundedRectangle(cornerRadius: 12)).contentShape(Rectangle())
        .onAppear { last = mode.settingsOpen }
        .onChange(of: mode.settingsOpen) { _, open in if mode.popoverOpen { last = open } }
    }
}

private struct SideSliders: View {
    let mode: FreehandMode

    var body: some View {
        let widths = BrushWidthList.values
        let index = widths.lastIndex { Float($0) <= mode.width } ?? 0
        let alpha = Float(UInt32(bitPattern: mode.color) >> 24) / 255
        VStack(spacing: 2) {
            label("\(Int(mode.width.rounded()))", 12, Am.Accent).lineLimit(1).frame(height: 24)
            UprightSlider(name: tr(R.panel_size), value: Float(index) / Float(widths.count - 1)) { mode.resize(width: Float(widths[Int(($0 * Float(widths.count - 1)).rounded())])) }
            if mode.tool != .eraser {
                Am.Caption.opacity(0.5).frame(width: 18, height: 1).padding(.vertical, 5)
                UprightSlider(name: tr(R.draw_opacity), value: alpha) { mode.opacity(alpha: ($0 * 100).rounded() / 100) }
                label("\(Int((alpha * 100).rounded()))%", 12, Am.Accent).lineLimit(1).frame(height: 24)
            }
        }
        .padding(.vertical, 6).background(Am.Panel.opacity(0.8), in: RoundedRectangle(cornerRadius: 10)).contentShape(Rectangle())
    }
}

private struct UprightSlider: View {
    let name: String
    let value: Float
    let change: (Float) -> Void

    var body: some View {
        GeometryReader { space in
            let r: CGFloat = 8, x = space.size.width / 2
            let y = r + CGFloat(1 - min(max(value, 0), 1)) * (space.size.height - 2 * r)
            ZStack {
                Path { $0.move(to: CGPoint(x: x, y: r)); $0.addLine(to: CGPoint(x: x, y: space.size.height - r)) }.stroke(Am.FieldHi, style: StrokeStyle(lineWidth: 3, lineCap: .round))
                Path { $0.move(to: CGPoint(x: x, y: space.size.height - r)); $0.addLine(to: CGPoint(x: x, y: y)) }.stroke(Am.Accent, style: StrokeStyle(lineWidth: 3, lineCap: .round))
                Circle().fill(Am.OnDark).frame(width: 2 * r, height: 2 * r).position(x: x, y: y)
            }
            .contentShape(Rectangle())
            .gesture(DragGesture(minimumDistance: 0).onChanged { g in change(Float(min(max(1 - (g.location.y - r) / max(space.size.height - 2 * r, 1), 0), 1))) })
        }
        .accessibilityElement().accessibilityLabel(name).accessibilityValue("\(Int(value * 100))%")
        .accessibilityAdjustableAction { direction in change(min(max(value + (direction == .increment ? 0.05 : -0.05), 0), 1)) }
    }
}

private struct DrawColorPicker: View {
    let argb: Int32
    let change: (Int32) -> Void
    @State private var hue: Float = 0
    @State private var sat: Float = 0
    @State private var bright: Float = 0
    @State private var opacity: Float = 1

    private func hsv(_ h: Float, _ s: Float, _ v: Float) -> Int32 { DroidColor.shared.HSVToColor(hsv: KotlinFloatArray([h, s, v])) }

    private func emit() { change(DroidColor.shared.HSVToColor(a: Int32((opacity * 255).rounded()), hsv: KotlinFloatArray([hue, sat, bright]))) }

    private func sync() {
        opacity = Float(UInt32(bitPattern: argb) >> 24) / 255
        if hsv(hue, sat, bright) != Int32(bitPattern: UInt32(bitPattern: argb) | 0xFF000000) {
            let out = KotlinFloatArray(size: 3)
            DroidColor.shared.colorToHSV(c: argb, hsv: out)
            hue = out[0]; sat = out[1]; bright = out[2]
        }
    }

    var body: some View {
        let hueColor = Color(argb: hsv(hue, 1, 1)), opaque = Color(argb: hsv(hue, sat, bright))
        HStack(spacing: 8) {
            square(hueColor, opaque)
            strip(width: 28) { size in
                LinearGradient(colors: (0..<7).map { Color(argb: hsv(Float(($0 * 60) % 360), 1, 1)) }, startPoint: .top, endPoint: .bottom)
            } at: { size in CGPoint(x: size.width / 2, y: CGFloat(hue / 359.9) * size.height) } fill: { hueColor } drag: { p, size in hue = Float(min(max(p.y / size.height, 0), 1)) * 359.9; emit() }
            strip(width: 28) { _ in LinearGradient(colors: [opaque, opaque.opacity(0)], startPoint: .top, endPoint: .bottom) } at: { size in CGPoint(x: size.width / 2, y: CGFloat(1 - opacity) * size.height) } fill: { opaque.opacity(Double(opacity)) } drag: { p, size in opacity = 1 - Float(min(max(p.y / size.height, 0), 1)); emit() }
                .background(Color(white: 0.69), in: RoundedRectangle(cornerRadius: 4))
        }
        .onAppear { sync() }
        .onChange(of: argb) { _, _ in sync() }
    }

    private func square(_ hueColor: Color, _ opaque: Color) -> some View {
        GeometryReader { space in
            ZStack {
                LinearGradient(colors: [.white, hueColor], startPoint: .leading, endPoint: .trailing)
                LinearGradient(colors: [.clear, .black], startPoint: .top, endPoint: .bottom)
                Knob(fill: opaque).position(x: CGFloat(sat) * space.size.width, y: CGFloat(1 - bright) * space.size.height)
            }
            .rounded(4).contentShape(Rectangle())
            .gesture(DragGesture(minimumDistance: 0).onChanged { g in
                sat = Float(min(max(g.location.x / space.size.width, 0), 1)); bright = 1 - Float(min(max(g.location.y / space.size.height, 0), 1)); emit()
            })
        }
        .accessibilityElement().accessibilityLabel(tr(R.color))
    }

    private func strip<Back: View, Fill: ShapeStyle>(width: CGFloat, @ViewBuilder back: @escaping (CGSize) -> Back, at: @escaping (CGSize) -> CGPoint, fill: @escaping () -> Fill, drag: @escaping (CGPoint, CGSize) -> Void) -> some View {
        GeometryReader { space in
            ZStack {
                back(space.size)
                Knob(fill: fill()).position(at(space.size))
            }
            .rounded(4).contentShape(Rectangle())
            .gesture(DragGesture(minimumDistance: 0).onChanged { drag($0.location, space.size) })
        }
        .frame(width: width)
    }
}

private struct Knob<Fill: ShapeStyle>: View {
    let fill: Fill
    var body: some View {
        ZStack {
            Circle().fill(.black).frame(width: 18, height: 18)
            Circle().fill(.white).frame(width: 16, height: 16)
            Circle().fill(fill).frame(width: 12, height: 12)
        }
    }
}
