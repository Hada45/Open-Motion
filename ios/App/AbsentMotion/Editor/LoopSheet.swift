import AmApp
import SwiftUI

private func refLabel(_ ref: PropRef) -> String {
    if ref.kind == PropRef.Kind.effect { return "\(ref.effectIndex + 1) · \(ref.name)" }
    switch ref.name {
    case "location": return tr(R.history_position)
    case "scale": return tr(R.history_size)
    case "rotation": return tr(R.history_rotation)
    case "opacity": return tr(R.history_opacity)
    case "skew": return tr(R.a11y_tab_skew)
    case "tilt": return tr(R.a11y_tab_tilt)
    case "pivot": return tr(R.a11y_tab_pivot)
    default: return ref.name
    }
}

private struct RampChip: View {
    let text: String
    let active: Bool
    let action: () -> Void

    var body: some View {
        Press(text, scale: 1, action: action) {
            label(text, 12, active ? Am.OnAccent : Am.OnDark).lineLimit(1).minimumScaleFactor(8.0 / 12).padding(.horizontal, 10).frame(maxHeight: .infinity)
                .background(active ? Am.Accent : Am.Button, in: RoundedRectangle(cornerRadius: 4, style: .continuous))
        }
        .accessibilityAddTraits(active ? .isSelected : [])
    }
}

private struct SheetAction: View {
    let text: String
    var primary = false
    var enabled = true
    let action: () -> Void

    var body: some View {
        Press(text, enabled: enabled, scale: 1, dim: 0.4, action: action) {
            label(text, 15, primary ? Am.OnAccent : Am.OnDark, .bold).multilineTextAlignment(.center).padding(.horizontal, 8).frame(maxWidth: .infinity, minHeight: 40)
                .background(primary ? Am.Accent : Am.Button, in: RoundedRectangle(cornerRadius: 6, style: .continuous))
        }
    }
}

struct LoopSheet: View {
    let state: EditorState
    let layer: Layer
    let close: () -> Void
    @Environment(\.wide) private var wide
    @State private var refIndex = 0
    @State private var mode = 0
    @State private var repeats: Int32 = 2
    @State private var pause: Int32 = 0
    @State private var elastic = false
    @State private var live = false

    var body: some View {
        let refs = layer.keyframedRefs()
        SheetStage(centred: wide, width: 520, close: close) {
            VStack(alignment: .leading, spacing: 0) {
                label(tr(R.loop), 17, Am.OnDark, .bold).lineLimit(1).accessibilityAddTraits(.isHeader)
                label(layer.shown, 13, Am.OnDarkDim).lineLimit(1).padding(.top, 4)
                heading(tr(R.loop_property), 12)
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 6) { ForEach(refs.indices, id: \.self) { i in RampChip(text: refLabel(refs[i]), active: i == refIndex) { refIndex = i } } }
                }
                .frame(height: 34).padding(.top, 4)
                heading(tr(R.loop_mode), 10)
                row { RampChip(text: tr(R.loop_repeat), active: mode == 0) { mode = 0 }; RampChip(text: tr(R.loop_ping_pong), active: mode == 1) { mode = 1 } }
                heading(tr(R.loop_repeats), 10)
                row { ForEach([2, 3, 4, 6, 8] as [Int32], id: \.self) { count in RampChip(text: "\(count)", active: count == repeats) { repeats = count } } }
                heading(tr(R.loop_pause), 10)
                row { ForEach([0, 100, 250, 500, 1000] as [Int32], id: \.self) { ms in RampChip(text: ms == 0 ? "0" : "\(ms) ms", active: ms == pause) { pause = ms } } }
                row(top: 10) {
                    RampChip(text: tr(R.loop_elastic), active: elastic) { elastic.toggle() }
                    RampChip(text: tr(R.loop_live), active: live) { live.toggle() }
                    RampChip(text: tr(R.loop_live_off), active: false) {
                        guard refs.indices.contains(refIndex) else { return }
                        let ref = refs[refIndex]
                        state.edit(key: nil, pivot: nil) { scene in scene.update(id: layer.id, timeMs: nil, drawn: false) { $0.withoutRuntimeLoop(ref: ref) ?? $0 } }
                        close()
                    }
                }
                HStack(spacing: 10) {
                    SheetAction(text: tr(R.cancel), action: close)
                    SheetAction(text: tr(R.apply), primary: true, enabled: !refs.isEmpty, action: { apply(refs) })
                }
                .padding(.top, 16)
            }
            .padding(.horizontal, 16).padding(.top, 6).padding(.bottom, 4)
        }
    }

    private func heading(_ text: String, _ top: CGFloat) -> some View { label(text, 12, Am.OnDarkDim).lineLimit(1).padding(.top, top) }

    private func row<Content: View>(top: CGFloat = 4, @ViewBuilder _ content: () -> Content) -> some View { HStack(spacing: 6, content: content).frame(height: 34).padding(.top, top) }

    private func apply(_ refs: [PropRef]) {
        guard refs.indices.contains(refIndex) else { return }
        let ref = refs[refIndex], cycle = mode == 0 ? CycleMode.repeat : CycleMode.pingpong, count = repeats, gap = pause, springy = elastic, runtime = live
        state.edit(key: nil, pivot: nil) { scene in
            scene.update(id: layer.id, timeMs: nil, drawn: false) { current in
                if runtime { return current.withRuntimeLoop(ref: ref, mode: cycle, pauseMs: gap) ?? current }
                return current.withCycleLoop(ref: ref, settings: CycleSettings(mode: cycle, repeats: count, pauseMs: gap, elastic: springy, elasticStrength: 0.5)) ?? current
            }
        }
        close()
    }
}
