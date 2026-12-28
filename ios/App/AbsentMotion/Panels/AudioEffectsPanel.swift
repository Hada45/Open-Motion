import AmApp
import SwiftUI

private let rowHeight: CGFloat = 37
private let sliderHeight: CGFloat = 40

struct AudioEffectsPanel: View {
    let state: EditorState
    let onBack: () -> Void
    @State private var editing: Int
    @State private var layerId: Int64 = 0
    @Namespace private var cards

    init(state: EditorState, onBack: @escaping () -> Void) {
        self.state = state
        self.onBack = onBack
        _editing = State(initialValue: Int(state.audioFxFocus?.int32Value ?? -1))
    }

    var body: some View {
        if let id = state.selectedId?.int64Value, let layer = state.scene.layer(id: id) { content(layer) } else { Color.clear }
    }

    private func content(_ layer: Layer) -> some View {
        let effects = layer.audioEffects, shown = effects[safe: editing]
        return HStack(spacing: 0) {
            buttons(effects).frame(width: px(168)).tall()
            ZStack {
                if let shown, editing >= 0 { EffectDetail(state: state, index: editing, fx: shown, cards: cards) { swap(-1) }.transition(.opacity) }
                else { EffectList(state: state, layer: layer, effects: effects, cards: cards) { swap($0) }.transition(.opacity) }
            }
            .fill().clipped()
        }
        .background(Am.Panel)
        .onAppear { state.keyTarget = nil }
        .onChange(of: state.audioFxFocus, initial: true) { _, now in if let now { editing = Int(now.int32Value); state.audioFxFocus = nil } }
        .onChange(of: shown == nil) { _, none in if none && editing >= 0 { editing = -1 } }
        .onChange(of: layer.id) { editing = -1 }
    }

    private func swap(_ to: Int) { withAnimation(.easeInOut(duration: 0.28)) { editing = to } }

    private func buttons(_ effects: [AudioFx]) -> some View {
        let any = effects.contains { !$0.bypass }
        return VStack(spacing: 0) {
            FrameButton(icon: PanelIcons.shared.Back, text: tr(R.topbar_back)) { if editing >= 0 { swap(-1) } else { onBack() } }
            FrameButton(icon: any ? EffectIcons.shared.Eye : EffectIcons.shared.EyeOff, text: tr(any ? R.audiofx_bypass : R.audiofx_turn_on), enabled: !effects.isEmpty) {
                state.edit { layer in layer.withAudioEffects(effects: layer.audioEffects.map { $0.withBypass(value: any) }) }
            }
            FrameButton(icon: ChromeIcons.shared.Trash, text: tr(R.delete_all), enabled: !effects.isEmpty) {
                editing = -1
                state.edit { $0.withAudioEffects(effects: []) }
            }
        }
    }
}

private struct FrameButton: View {
    let icon: ImageVector
    let text: String
    var enabled = true
    let action: () -> Void

    var body: some View { Press(text, enabled: enabled, action: action) { Icon(icon, 24, Am.OnDark).fill() }.fill() }
}

private struct EffectList: View {
    let state: EditorState
    let layer: Layer
    let effects: [AudioFx]
    let cards: Namespace.ID
    let open: (Int) -> Void
    @State private var reorder = RowReorder(pitch: 43.5)

    var body: some View {
        let marks = layer.aiMarks, room = effects.reduce(0) { $0 + Int($1.kind?.units ?? 0) } < Int(AudioFxKt.MAX_AUDIO_FX)
        ScrollView(showsIndicators: false) {
            LazyVStack(spacing: 0) {
                presets
                ForEach(marks, id: \.kind) { AiMarkRow(state: state, mark: $0) }
                ForEach(Array(effects.enumerated()), id: \.offset) { i, fx in row(i, fx) }.id(reorder.generation)
                addRow(room)
            }
            .coordinateSpace(name: "audiofx")
        }
    }

    private var presets: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 6) {
                ForEach(Array(AudioFxKt.AudioPresets.enumerated()), id: \.offset) { _, preset in
                    let active = preset.effects == effects
                    Press(tr(preset.name), scale: 1, action: { state.edit { $0.withAudioEffects(effects: preset.effects) } }) {
                        label(tr(preset.name), 13, Am.OnDark).lineLimit(1).padding(.horizontal, 12).frame(maxHeight: .infinity).background(active ? Am.Accent : Am.Button).rounded(5)
                    }
                    .accessibilityAddTraits(active ? .isSelected : [])
                }
            }
            .padding(.horizontal, 6.5)
        }
        .frame(height: rowHeight).padding(.top, 6.5)
    }

    private func row(_ i: Int, _ fx: AudioFx) -> some View {
        let known = fx.kind != nil, count = effects.count, bypassed = fx.bypass
        return HStack(spacing: 0) {
            Press(known ? tr(fx.kind?.label ?? 0) : tr(R.audiofx_unknown_effect), enabled: known, scale: 1, action: { open(i) }) {
                HStack(spacing: 0) {
                    Icon(EffectIcons.shared.Expand, 18, Am.OnDark).opacity(0.3)
                    label(fx.kind.map { tr($0.label) } ?? tr(R.audiofx_unknown_effect), 14, Am.OnDark).lineLimit(1).wide(.leading).padding(.leading, 6)
                }
                .padding(.leading, 11).frame(maxHeight: .infinity).dimmed(!(known && !bypassed))
            }
            .frame(maxWidth: .infinity)
            Press(tr(bypassed ? R.audiofx_turn_on : R.audiofx_bypass), scale: 1, action: { state.edit { $0.updateAudioEffect(index: Int32(i)) { $0.withBypass(value: !$0.bypass) } } }) {
                Icon(bypassed ? EffectIcons.shared.EyeOff : EffectIcons.shared.Eye, 22, Am.OnDark).box(36, rowHeight)
            }
            Icon(EffectIcons.shared.Grip, 20, Am.OnDark).box(36, rowHeight).contentShape(Rectangle()).accessibilityLabel(tr(R.audiofx_reorder))
                .onTapGesture { if known { open(i) } }
                .reorderGrip(reorder, i, count, space: "audiofx") { from, to in
                    if let id = state.selectedId?.int64Value { state.edit(key: nil, pivot: nil) { $0.update(id: id, timeMs: KotlinInt(int: state.sampleMs), drawn: false) { $0.moveAudioEffect(from: Int32(from), to: Int32(to)) } } }
                }
        }
        .frame(height: rowHeight).background(Am.Field).rounded(5).matchedGeometryEffect(id: "\(i):\(fx.kind?.name ?? "")", in: cards)
        .reorderSlot(reorder, i).padding(.horizontal, 6.5).padding(.top, 6.5)
    }

    private func addRow(_ room: Bool) -> some View {
        Press(enabled: room, scale: 0.93, action: { state.playing = false; state.audioFxFocus = -1; state.effectCategory = "audio"; state.effectBrowserOpen = true }) {
            HStack(spacing: 6) {
                Icon(EffectIcons.shared.Add, 18, Am.OnDark)
                label(tr(R.add_audio_effect), 14, Am.OnDark)
            }
            .wide().frame(height: rowHeight).background(Am.Button).rounded(5)
        }
        .accessibilityLabel(tr(R.add_audio_effect)).padding(6.5)
    }
}

private struct EffectDetail: View {
    let state: EditorState
    let index: Int
    let fx: AudioFx
    let cards: Namespace.ID
    let close: () -> Void

    var body: some View {
        if let kind = fx.kind {
            VStack(spacing: 0) {
                header(kind)
                ScrollView(showsIndicators: false) { VStack(spacing: 0) { rows(kind) } }
            }
            .background(Am.Field).rounded(5).matchedGeometryEffect(id: "\(index):\(kind.name)", in: cards).padding(6.5)
        }
    }

    private func header(_ kind: FxKind) -> some View {
        HStack(spacing: 0) {
            Press(tr(kind.label), scale: 1, action: close) {
                HStack(spacing: 0) {
                    Icon(EffectIcons.shared.Expanded, 18, Am.OnDark).opacity(0.9).padding(.leading, 8)
                    label(tr(kind.label), 14, Am.OnDark).lineLimit(1).wide(.leading).padding(.leading, 6)
                }
                .frame(maxHeight: .infinity)
            }
            .frame(maxWidth: .infinity)
            Press(tr(R.audiofx_reset), scale: 1, action: { state.edit { $0.updateAudioEffect(index: Int32(index)) { $0.reset() } } }) { Icon(ChromeIcons.shared.Undo, 22, Am.OnDark).box(36) }
            Press(tr(R.delete), scale: 1, action: {
                close()
                state.edit { layer in layer.withAudioEffects(effects: layer.audioEffects.enumerated().filter { $0.offset != index }.map(\.element)) }
            }) { Icon(ChromeIcons.shared.Trash, 22, Am.OnDark).box(36) }
        }
        .padding(.leading, 3).padding(.trailing, 4).frame(height: rowHeight)
    }

    @ViewBuilder private func rows(_ kind: FxKind) -> some View {
        ParamSlider(state: state, text: tr(R.audiofx_mix), value: fx.mix, low: 0, high: 1, log: false, shown: percent(fx.mix), scale: 100, unit: "%", keyOn: nil, onKey: nil) { v in
            state.edit("audiofx-\(index)-mix") { $0.updateAudioEffect(index: Int32(index)) { $0.withMix(value: v) } }
        }
        ForEach(kind.params, id: \.key) { param in ParamRow(state: state, index: index, fx: fx, param: param) }
    }
}

private struct ParamRow: View {
    let state: EditorState
    let index: Int
    let fx: AudioFx
    let param: FxParam

    private func set(_ v: Float, _ key: String?) {
        let ref = AudioFxKt.audioFxRef(index: Int32(index), param: param)
        state.edit(key) { l in
            if l.audioEffects[safe: index]?.keyed(param: param) != nil { return l.withValue(ref: ref, value: AudioFxKt.audioFxNumber(value: min(max(v, param.min), param.max))) }
            return l.updateAudioEffect(index: Int32(index)) { $0.with(param: param, value: v) }
        }
    }

    var body: some View {
        let now = state.selected, shown = fx.at(param: param, t: now?.t ?? 0)
        if !param.choices.isEmpty { choice(shown) } else {
            let ref = AudioFxKt.audioFxRef(index: Int32(index), param: param)
            let keyOn = fx.keyed(param: param) != nil ? now?.onKeyframe(ref: ref) == true : nil
            ParamSlider(state: state, text: tr(param.label), value: shown, low: param.min, high: param.max, log: param.log, shown: display(param, shown), scale: param.unit == "%" ? 100 : 1, unit: param.unit, keyOn: keyOn, onKey: {
                state.keyTarget = KeyTarget(ref: ref, default: AudioFxKt.audioFxNumber(value: shown), type: "float")
                state.toggleKeyframe()
                state.keyTarget = nil
            }) { set($0, "audiofx-\(index)-\(param.key)") }
        }
    }

    private func choice(_ value: Float) -> some View {
        HStack(spacing: 0) {
            label(tr(param.label), 12, Am.OnDark).lineLimit(1).frame(width: 78, alignment: .leading)
            HStack(spacing: 0) {
                ForEach(Array(param.choices.enumerated()), id: \.offset) { i, name in
                    let v = param.min + (param.max - param.min) * Float(i) / Float(param.choices.count - 1)
                    Press(tr(name.int32Value), scale: 1, action: { set(v, nil) }) {
                        label(tr(name.int32Value), 12, Am.OnDark).lineLimit(1).minimumScaleFactor(0.65).padding(.horizontal, 2).fill().background(v == value ? Am.Accent : Am.PanelInset).rounded(4)
                    }
                    .accessibilityAddTraits(v == value ? .isSelected : [])
                }
            }
            .frame(height: 30).background(Am.PanelInset).rounded(4)
        }
        .padding(.leading, 12).padding(.trailing, 6).frame(height: sliderHeight)
    }
}

private struct ParamSlider: View {
    let state: EditorState
    let text: String
    let value: Float
    let low: Float
    let high: Float
    let log: Bool
    let shown: String
    let scale: Float
    let unit: String
    let keyOn: Bool?
    let onKey: (() -> Void)?
    let set: (Float) -> Void

    private func at(_ fraction: Float) -> Float { log ? low * pow(high / low, fraction) : low + (high - low) * fraction }

    var body: some View {
        let fraction = min(max(log ? Foundation.log(value / low) / Foundation.log(high / low) : (value - low) / (high - low), 0), 1)
        HStack(spacing: 0) {
            if let onKey {
                Press(tr(R.a11y_add_keyframe), scale: 1, action: onKey) { Icon(keyOn == true ? PanelIcons.shared.KeyframeRemove : PanelIcons.shared.Keyframe, 16, keyOn != nil ? Am.AccentLit : Am.OnDarkDim).box(32) }
            }
            label(text, 12, Am.OnDark).lineLimit(1).frame(width: onKey != nil ? 66 : 78, alignment: .leading)
            track(fraction)
            label(shown, 12, Am.OnDark).lineLimit(1).frame(width: 76, height: 30).background(Am.PanelInset).rounded(4).contentShape(Rectangle())
                .twoTaps { type() }.accessibilityLabel(text).accessibilityValue(shown)
        }
        .padding(.leading, onKey != nil ? 2 : 12).padding(.trailing, 6).frame(height: sliderHeight)
    }

    private func track(_ fraction: Float) -> some View {
        GeometryReader { space in
            let pad: CGFloat = 8, y = space.size.height / 2, x = pad + (space.size.width - 2 * pad) * CGFloat(fraction)
            Canvas { c, size in
                let line = Path { $0.move(to: CGPoint(x: pad, y: y)); $0.addLine(to: CGPoint(x: size.width - pad, y: y)) }
                c.stroke(line, with: .color(Am.Well), style: StrokeStyle(lineWidth: 2, lineCap: .round))
                c.stroke(Path { $0.move(to: CGPoint(x: pad, y: y)); $0.addLine(to: CGPoint(x: x, y: y)) }, with: .color(Am.AccentLit), style: StrokeStyle(lineWidth: 2, lineCap: .round))
                c.fill(Path(ellipseIn: CGRect(x: x - 6, y: y - 6, width: 12, height: 12)), with: .color(Am.AccentLit))
            }
            .contentShape(Rectangle())
            .sideDrag(changed: { drag in place(drag.at.x, space.size.width) }, ended: { _ in state.endGesture() })
            .onTapGesture { at in place(at.x, space.size.width); state.endGesture() }
        }
        .frame(maxWidth: .infinity).frame(maxHeight: .infinity).accessibilityLabel(text).accessibilityValue(shown)
        .accessibilityAdjustableAction { direction in
            let step = (high - low) / 20
            set(min(max(value + (direction == .increment ? step : -step), low), high))
            state.endGesture()
        }
    }

    private func place(_ x: CGFloat, _ width: CGFloat) { set(at(Float(min(max((x - 8) / max(width - 16, 1), 0), 1)))) }

    private func type() {
        state.type([field(text, value * scale, unit, min: low * scale, max: high * scale)]) { v in
            set(min(max(v[0] / scale, low), high))
            state.endGesture()
        }
    }
}

private func percent(_ v: Float) -> String { String(format: "%.0f%%", v * 100) }

private func display(_ param: FxParam, _ v: Float) -> String {
    switch param.unit {
    case "Hz": return v >= 1000 ? String(format: v >= 10_000 ? "%.1f kHz" : "%.2f kHz", v / 1000) : String(format: v < 20 ? "%.1f Hz" : "%.0f Hz", v)
    case "dB": return String(format: "%.1f dB", v)
    case "st": return String(format: "%+.1f st", v)
    case "ms": return String(format: v < 10 ? "%.1f ms" : "%.0f ms", v)
    case "%": return percent(v)
    case ":1": return String(format: "%.1f:1", v)
    default: return String(format: "%.2f", v)
    }
}
