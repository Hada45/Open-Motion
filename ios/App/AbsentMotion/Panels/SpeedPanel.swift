import AmApp
import SwiftUI

struct SpeedPanel: View {
    let state: EditorState
    let layer: Layer

    var body: some View {
        Hosted(make: { SpeedHost(state: state) }, stop: { $0.close() }) { host in SpeedBody(state: state, layer: layer, ai: host.ai) }
    }
}

private struct SpeedBody: View {
    let state: EditorState
    let layer: Layer
    let ai: AiTools
    @State private var tab = 0
    @State private var editing: [CurvePoint]?
    @State private var started: Int64?

    var body: some View {
        let video = layer.mediaFill?.video == true, locked = layer.remapped && video
        let target: KeyTarget? = layer.remapped ? KeyTarget(ref: VideoTimingKt.RemapRef, default: "0.000000", type: "")
            : layer.mediaTimed && tab == 0 && editing == nil ? KeyTarget(ref: VideoTimingKt.SpeedRef, default: "1", type: "") : nil
        ZStack {
            if !layer.mediaTimed { NormalSpeed(state: state, layer: layer, ai: ai) }
            else if let base = editing { SpeedCurveEditor(state: state, layer: layer, ai: ai, base: base) { editing = nil }.transition(.opacity) }
            else {
                VStack(spacing: 0) {
                    ZStack {
                        SpeedTabs(current: locked ? 2 : tab, count: video ? 3 : 2, locked: locked) { tab = $0 }
                        if locked {
                            SmoothButton(on: layer.aiMarks.contains { $0.kind == .smooth }, enabled: ai.running == nil) { ai.askSmooth() }.frame(maxWidth: .infinity, alignment: .trailing)
                        }
                    }
                    .padding(.top, 8)
                    ZStack {
                        switch locked ? 2 : tab {
                        case 1: CurvePresets(state: state, layer: layer) { editing = $0 }
                        case 2: RemapTime(state: state, layer: layer).id(layer.id)
                        default: NormalSpeed(state: state, layer: layer, ai: ai)
                        }
                    }
                    .id(locked ? 2 : tab).transition(.opacity).frame(maxWidth: .infinity, maxHeight: .infinity)
                }
                .transition(.opacity)
            }
        }
        .fill()
        .animation(.fast, value: editing == nil)
        .onAppear(perform: begin)
        .onChange(of: layer.id) { begin(); editing = nil }
        .onChange(of: target) { if state.keyTarget != target { state.keyTarget = target } }
        .onAppear { if state.keyTarget != target { state.keyTarget = target } }
        .aiDialogs(ai, state: state)
    }

    private func begin() {
        guard started != layer.id else { return }
        started = layer.id
        tab = layer.remapped && layer.mediaFill?.video == true ? 2 : layer.shapedByCurve ? 1 : 0
    }
}

private struct SmoothButton: View {
    let on: Bool
    let enabled: Bool
    let action: () -> Void

    var body: some View {
        Press(tr(R.smooth_clip), enabled: enabled, action: action) { Icon(HomeIcons.shared.Slowmo, 20, on ? Am.Accent : Am.OnDark).frame(width: 36, height: 28) }
            .padding(.trailing, 4)
    }
}

private struct SpeedTabs: View {
    let current: Int
    let count: Int
    let locked: Bool
    let choose: (Int) -> Void

    var body: some View {
        HStack(spacing: 0) {
            ForEach(0..<count, id: \.self) { option in
                let chosen = option == current, usable = !locked || option == 2
                Press(enabled: usable, action: { choose(option) }) {
                    label(tr([R.speed_normal, R.speed_curve, R.speed_remap][option]), 12.5, chosen ? Am.Accent : Am.OnDark).lineLimit(1).minimumScaleFactor(0.65).padding(.horizontal, 3)
                        .frame(width: 92, height: 28).background(chosen ? Am.PreviewBg : .clear).rounded(4)
                }
                .accessibilityAddTraits(chosen ? .isSelected : [])
            }
        }
        .frame(height: 28).background(Am.Field).rounded(4)
    }
}

struct SpeedChip: View {
    let text: String
    let enabled: Bool
    var active = false
    var inset: CGFloat = 10
    let action: () -> Void

    init(_ text: String, _ enabled: Bool, active: Bool = false, inset: CGFloat = 10, action: @escaping () -> Void) {
        self.text = text
        self.enabled = enabled
        self.active = active
        self.inset = inset
        self.action = action
    }

    var body: some View {
        Press(enabled: enabled, action: action) {
            label(text, 12, active ? Am.OnAccent : Am.OnDark).multilineTextAlignment(.center).lineLimit(2).minimumScaleFactor(0.55).padding(.horizontal, inset).fill().background(active ? Am.Accent : Am.Button).rounded(4)
        }
    }
}

struct SpeedValue: View {
    let speed: Float
    var type: (() -> Void)?

    var body: some View {
        HStack(spacing: 0) {
            Icon(SpeedPanelKt.paceIcon(speed: speed), 18, Am.OnDark)
            label(fixed(speed, 2) + "x", 13, Am.OnDark).monospacedDigit().lineLimit(1).wide(.trailing)
        }
        .padding(.horizontal, 8).tall().background(Am.Field).rounded(4).contentShape(Rectangle())
        .modifier(OptionalTwoTaps(type: type))
    }
}

private struct OptionalTwoTaps: ViewModifier {
    let type: (() -> Void)?

    func body(content: Content) -> some View {
        if let type { content.twoTaps(type: type) } else { content }
    }
}

private struct NormalSpeed: View {
    let state: EditorState
    let layer: Layer
    let ai: AiTools
    @State private var held: Layer?
    @State private var anchor: Int32 = 0
    @State private var sent: Float = 0

    var body: some View {
        let timed = layer.mediaTimed, speed = SpeedPanelKt.shownSpeed(layer: layer, sampleMs: state.sampleMs, fps: state.scene.fps)
        let inside = state.sampleMs > layer.startTime && state.sampleMs < layer.endTime, before = state.sampleMs < layer.startTime, past = state.sampleMs > layer.endTime
        let video = layer.mediaFill?.video == true && ai.running == nil
        let speedLabel = tr(R.a11y_speed), secondsLabel = tr(R.speed_seconds)
        VStack(spacing: timed ? 6 : 8) {
            if timed { RetimeButtons(state: state, usable: [before, inside, inside, past]).padding(.horizontal, 15).frame(minHeight: 28, maxHeight: 36) }
            HStack(spacing: 8) {
                EffectRuler(value: SpeedCurveKt.rulerPosition(speed: speed), step: 1, min: 1, max: Float(SpeedCurveKt.SpeedTicks.count),
                    start: { held = state.selected; anchor = state.sampleMs; sent = speed },
                    change: { at in
                        let next = SpeedCurveKt.positionSpeed(position: at)
                        if next != sent, let held { sent = next; state.setVideoSpeed(value: next, original: held, at: anchor) }
                    },
                    end: { state.endGesture() }, defaultValue: Float(SpeedCurveKt.rulerTick(speed: 1)), vibrate: state.settings.vibration, between: true)
                    .accessibilityLabel(speedLabel)
                SpeedValue(speed: speed) {
                    state.askNumber(label: speedLabel, value: speed, unit: "x", min: VideoTimingKt.SLOWEST_SPEED, max: VideoTimingKt.FASTEST_SPEED, confirm: false) { v in
                        if v.floatValue != speed, let now = state.selected { state.setVideoSpeed(value: SpeedCurveKt.steppedSpeed(value: v.floatValue), original: now, at: state.sampleMs); state.endGesture() }
                    }
                }
                .frame(width: 88, height: 40)
            }
            .padding(.horizontal, 15).frame(height: timed ? 42 : 48)
            StretchRow(state: state, layer: layer).padding(.horizontal, 15).frame(minHeight: 28, maxHeight: 34)
            if timed {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 6) {
                        SpeedChip(tr(R.speed_reverse), video, active: layer.reverseMark != nil) { state.playing = false; ai.apply(action: .reverse, confirmed: false, target: nil, struggles: false) }
                        SpeedChip(tr(R.speed_freeze_frame), inside) { state.askNumber(label: secondsLabel, value: 2, unit: "", min: 0.1, max: 30, confirm: true) { state.freezeFrame(seconds: $0.floatValue) } }
                        SpeedChip(tr(R.speed_keep_pitch), layer.soundUri != nil, active: layer.keepPitch) {
                            state.edit { $0.doCopy(node: $0.node.with(attr: "keepPitch", value: $0.keepPitch ? nil : "true"), t: $0.t, snap: $0.snap) }
                        }
                        SpeedChip(tr(R.smooth_clip), video, active: layer.aiMarks.contains { $0.kind == .smooth }) { ai.askSmooth() }
                        MethodChip(state: state, layer: layer)
                    }
                    .padding(.horizontal, 15)
                }
                .frame(minHeight: 28, maxHeight: 34)
            }
        }
        .padding(.vertical, 8).frame(maxHeight: .infinity, alignment: .top)
    }
}

private struct MethodChip: View {
    let state: EditorState
    let layer: Layer
    @State private var at = CGRect.zero
    @State private var menu: CGRect?

    var body: some View {
        let names = [R.draw_brush_classic, R.pitch_method_music, R.pitch_method_voice]
        let now = Int(layer.pitchMethod)
        SpeedChip("\(tr(R.smooth_method)): \(tr(names[now]))", layer.soundUri != nil && layer.keepPitch) { menu = at }
            .trackFrame($at)
            .layer(menu) { rect in
                Popup(at: rect, width: 200, close: { menu = nil }) {
                    ForEach(names.indices, id: \.self) { i in
                        PopupItem(tr(names[i]), checked: i == now) {
                            menu = nil
                            state.edit { $0.doCopy(node: $0.node.with(attr: "pitchMethod", value: AudioClipKt.pitchMethodValue(method: Int32(i))), t: $0.t, snap: $0.snap) }
                        }
                    }
                }
            }
    }
}

private struct RetimeButtons: View {
    let state: EditorState
    let usable: [Bool]

    var body: some View {
        let names = [R.a11y_extend_start, R.a11y_trim_start, R.a11y_trim_end, R.a11y_extend_end]
        let shown = (0..<4).filter { usable[$0] }.isEmpty ? Array(0..<4) : (0..<4).filter { usable[$0] }
        HStack(spacing: 1.5) {
            ForEach(shown, id: \.self) { i in
                let first = i == shown.first, last = i == shown.last
                Press(tr(names[i]), enabled: usable[i], action: { state.retimeVideo(start: i < 2) }) {
                    Drawing { $0.drawRetimeGlyph(index: Int32(i)) }.box(23).fill().background(Am.Button, in: UnevenRoundedRectangle(topLeadingRadius: first ? 4 : 0, bottomLeadingRadius: first ? 4 : 0, bottomTrailingRadius: last ? 4 : 0, topTrailingRadius: last ? 4 : 0))
                }
            }
        }
    }
}

private struct StretchRow: View {
    let state: EditorState
    let layer: Layer

    var body: some View {
        let inside = state.sampleMs > layer.startTime && state.sampleMs < layer.endTime, past = state.sampleMs > layer.endTime
        HStack(spacing: 1.5) {
            button(tr(R.a11y_shrink_end_to_playhead), inside, true)
            button(tr(R.a11y_stretch_end_to_playhead), past, false)
        }
    }

    private func button(_ name: String, _ enabled: Bool, _ inward: Bool) -> some View {
        Press(name, enabled: enabled, action: { state.stretchEndToPlayhead() }) { Drawing { $0.drawStretchGlyph(inward: inward) }.box(23).fill().background(Am.Button).rounded(4) }
    }
}

private struct RemapTime: View {
    let state: EditorState
    let layer: Layer
    @State private var picked = -1
    @State private var pad: RemapGraphPad?

    var body: some View {
        if !layer.remapped {
            VStack(spacing: 12) {
                label(tr(R.remap_about), 13, Am.OnDarkDim).multilineTextAlignment(.center).minimumScaleFactor(0.7)
                SpeedChip(tr(R.remap_turn_on), true) { state.turnOnRemap() }.fixedSize(horizontal: true, vertical: false).frame(height: 36)
            }
            .padding(.horizontal, 24).padding(.vertical, 12).frame(maxHeight: .infinity, alignment: .top)
        } else if let remap = layer.node.child(name: "timeRemap") {
            content(remap)
        }
    }

    private func content(_ remap: XmlNode) -> some View {
        let length = max(layer.endTime - layer.startTime, 0), local = min(max(state.sampleMs - layer.startTime, 0), length)
        let seconds = Float(layer.videoTiming.mediaMs(localMs: Double(local)) / 1000)
        let clip = Float(layer.mediaFill.flatMap { state.scene.media(uri: $0.uri)?.duration } ?? 0) / 1_000_000
        let longest = max(max(clip, 0), seconds), label = tr(R.remap_clip_time)
        let keys = remap.keyframes
        let top = max(longest, keys.map { (NumbersKt.finiteFloat($0.v)?.floatValue ?? 0) }.max() ?? 0, 0.1)
        let chosen = keys.indices.contains(picked) ? picked : nil
        let playhead: Float? = length > 0 && state.sampleMs >= layer.startTime && state.sampleMs <= layer.endTime ? Float(local) / Float(length) : nil
        return VStack(spacing: 6) {
            PadSurface(make: { RemapGraphPad(state: state, density: $0) }) { p in
                p.remap = remap
                p.keys = keys
                p.top = top
                p.length = Float(length) / 1000
                p.chosen = Int32(chosen ?? -1)
                p.playhead = playhead.map { KotlinFloat(value: $0) }
                p.onPick = { i, u in picked = i.map { Int($0.int32Value) } ?? -1; state.scrubTo(layer: layer, ms: layer.startTime + Int32((u.floatValue * Float(length)).rounded())) }
                p.onScrub = { u in state.scrubTo(layer: layer, ms: layer.startTime + Int32((u.floatValue * Float(length)).rounded())) }
                p.onMove = { state.setRemapKeys(keys: $0, key: "remap-graph") }
                p.onDrop = { state.endGesture() }
            }
            .clipped().background(Am.PreviewBg).rounded(4).padding(.horizontal, 15).frame(maxHeight: .infinity)
            .accessibilityElement().accessibilityLabel(tr(R.remap_graph)).accessibilityValue(fixed(seconds, 2) + "s")
            .accessibilityAction(named: Text(verbatim: tr(R.speed_curve_previous_point))) { point(keys, (chosen ?? 1) - 1, length) }
            .accessibilityAction(named: Text(verbatim: tr(R.speed_curve_next_point))) { point(keys, (chosen ?? -1) + 1, length) }
            HStack(spacing: 8) {
                EffectRuler(value: seconds, step: 1 / Float(state.scene.fps), min: 0, max: longest, start: {}, change: { v in state.setNumber(ref: VideoTimingKt.RemapRef, value: min(max(v, 0), longest), key: "remap") }, end: { state.endGesture() }, vibrate: state.settings.vibration).accessibilityLabel(label)
                label2(fixed(seconds, 2) + "s").frame(width: 88, height: 40).background(Am.Field).rounded(4).contentShape(Rectangle())
                    .twoTaps(type: { state.askNumber(label: label, value: seconds, unit: "s", min: 0, max: longest, confirm: false) { state.setNumber(ref: VideoTimingKt.RemapRef, value: $0.floatValue, key: nil); state.endGesture() } })
            }
            .padding(.horizontal, 15).frame(height: 40)
            HStack(spacing: 6) {
                if let chosen {
                    SpeedChip(tr(R.speed_curve_delete_point), chosen >= 1 && chosen < keys.count - 1, inset: 2) { picked = -1; state.setRemapKeys(keys: keys.enumerated().filter { $0.offset != chosen }.map(\.element), key: nil) }.frame(maxWidth: .infinity)
                } else {
                    SpeedChip(tr(R.speed_curve_add_point), playhead != nil && !keys.contains { abs($0.t - (playhead ?? 0)) < SpeedCurveKt.CURVE_GAP }, inset: 2) {
                        guard let playhead else { return }
                        let at = keys.firstIndex { $0.t > playhead } ?? keys.count
                        state.setRemapKeys(keys: Array(keys.prefix(at)) + [Keyframe(t: playhead, v: StylingKt.formatNumber(v: seconds), e: keys[safe: at]?.e, gen: nil, extra: [:])] + Array(keys.dropFirst(at)), key: nil)
                        picked = at
                    }
                    .frame(maxWidth: .infinity)
                }
                ForEach(RemapPreset.entries, id: \.self) { preset in
                    Press(tr(preset.label), action: { picked = -1; state.setRemapKeys(keys: preset.keys(end: clip > 0 ? clip : top), key: nil) }) {
                        Drawing { $0.drawRemapPreset(shape: preset.shape) }.box(20).frame(width: 36).tall().background(Am.Button).rounded(4)
                    }
                }
                SpeedChip(tr(R.remap_reverse), true, inset: 2) { state.reverseRemap() }.frame(maxWidth: .infinity)
                SpeedChip(tr(R.remap_turn_off), true, inset: 2) { state.turnOffRemap() }.frame(maxWidth: .infinity)
            }
            .padding(.horizontal, 15).frame(height: 32)
        }
        .padding(.top, 6)
    }

    private func point(_ keys: [Keyframe], _ index: Int, _ length: Int32) {
        guard let key = keys[safe: index] else { return }
        picked = index
        state.scrubTo(layer: layer, ms: layer.startTime + Int32((key.t * Float(length)).rounded()))
    }

    private func label2(_ text: String) -> some View { label(text, 13, Am.OnDark).lineLimit(1).padding(.horizontal, 8).wide(.trailing) }
}
