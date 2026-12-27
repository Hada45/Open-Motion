import AmApp
import SwiftUI

struct CurvePresets: View {
    let state: EditorState
    let layer: Layer
    let edit: ([CurvePoint]) -> Void

    var body: some View {
        let curve = layer.speedCurve(), ramp = curve.flatMap { SpeedCurveKt.ramp($0) }, custom = curve != nil && ramp == nil
        let flat = SpeedCurveKt.flatCurve(speed: 1, count: 3)
        VStack(alignment: .leading, spacing: 6) {
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    CurveTile(text: tr(R.none), points: nil, chosen: curve == nil) { if curve != nil { state.applySpeedCurve(points: nil) } }
                    CurveTile(text: tr(R.speed_curve_custom), points: custom ? curve : flat, chosen: custom) { edit(custom ? curve ?? flat : flat) }
                    ForEach(SpeedRamp.entries, id: \.self) { preset in
                        let chosen = ramp == preset, points = preset.curve
                        CurveTile(text: tr(preset.label), points: points, chosen: chosen) { if chosen { edit(points) } else { state.applySpeedCurve(points: points) } }
                    }
                }
                .padding(.horizontal, 15)
            }
            .frame(height: 100)
            label(tr(R.speed_curve_edit_hint), 11, Am.Caption).lineLimit(2).padding(.horizontal, 15)
            Spacer(minLength: 0)
        }
        .padding(.top, 8)
    }
}

private struct CurveTile: View {
    let text: String
    let points: [CurvePoint]?
    let chosen: Bool
    let action: () -> Void

    var body: some View {
        let tint = chosen ? Am.Accent : Am.OnDark
        Press(action: action) {
            VStack(spacing: 0) {
                ZStack(alignment: .topTrailing) {
                    if let points { Drawing { $0.drawCurveTile(outline: SpeedCurveKt.outline(points, steps: 16), tint: chosen ? AmApp.Am.shared.Accent : AmApp.Am.shared.OnDark) }.padding(.horizontal, 6).padding(.vertical, 9) }
                    else { Icon(PanelIcons.shared.FillNone, 22, tint).fill() }
                    if chosen && points != nil { Icon(ChromeIcons.shared.Pencil, 11, Am.Accent).padding(4) }
                }
                .fill().background(chosen ? Am.PreviewBg : Am.Field).rounded(4)
                label(text, 11, tint).lineLimit(1).minimumScaleFactor(0.7).padding(.top, 4).padding(.bottom, 2).padding(.horizontal, 2)
            }
            .frame(width: 66).frame(maxHeight: .infinity)
        }
        .accessibilityAddTraits(chosen ? .isSelected : [])
    }
}

struct SpeedCurveEditor: View {
    let state: EditorState
    let layer: Layer
    let ai: AiTools
    let base: [CurvePoint]
    let close: () -> Void
    @State private var dragged: [CurvePoint]?
    @State private var picked = -1

    var body: some View {
        let facts = CurveFacts(layer: layer), stored = facts.stored, points = dragged ?? stored
        let chosen = points.indices.contains(picked) ? picked : nil
        let length = layer.endTime - layer.startTime, after = dragged.map { layer.lengthWithCurve(points: $0) }
        let speedLabel = tr(R.a11y_speed), canSmooth = layer.mediaFill?.video == true && ai.running == nil
        func apply(_ next: [CurvePoint]?, _ index: Int? = nil) { state.applySpeedCurve(points: next); if let index { picked = index } }
        let head: Float? = facts.playhead(sampleMs: state.sampleMs)?.floatValue
        let shown: Float = chosen.map { points[$0].speed } ?? SpeedCurveKt.speedAt(points, u: head ?? 0)
        var typing: (() -> Void)?
        if let i = chosen {
            typing = {
                let current = points[i]
                state.askNumber(label: speedLabel, value: current.speed, unit: "x", min: SpeedCurveKt.CURVE_SLOWEST, max: SpeedCurveKt.CURVE_FASTEST, confirm: false) { v in
                    let stepped = min(max(SpeedCurveKt.steppedSpeed(value: v.floatValue), SpeedCurveKt.CURVE_SLOWEST), SpeedCurveKt.CURVE_FASTEST)
                    if v.floatValue != current.speed { apply(SpeedCurveKt.moved(points, index: Int32(i), u: current.u, speed: stepped)) }
                }
            }
        }
        return VStack(spacing: 6) {
            HStack(spacing: 0) {
                Press(tr(R.topbar_back), action: close) { Icon(PanelIcons.shared.Back, 20).frame(width: 36, height: 30).rounded(4) }
                label(tr(SpeedCurveKt.ramp(points)?.label ?? R.speed_curve_custom), 13, Am.OnDark).lineLimit(1).truncationMode(.tail).padding(.leading, 2).frame(width: 84, alignment: .leading)
                label(after == nil ? tr(R.speed_curve_seconds, seconds(length)) : tr(R.speed_curve_length, seconds(length), seconds(after ?? 0)), 12, after == nil ? Am.Caption : Am.Accent).lineLimit(1).fixedSize().wide(.center)
                SpeedChip(tr(R.speed_curve_reset), !points.elementsEqual(base, by: { $0.isEqual($1) })) { picked = -1; state.applySpeedCurve(points: base) }.fixedSize(horizontal: true, vertical: false).frame(height: 28)
            }
            .frame(height: 30)
            GeometryReader { space in
                PadSurface(make: { CurveGraphPad(state: state, density: $0) }) { wire($0, points, chosen, stored, facts, space.size) }
            }
            .background(Am.PreviewBg).rounded(4).frame(maxHeight: .infinity)
            .accessibilityElement().accessibilityLabel(tr(R.speed_curve_graph)).accessibilityValue(chosen.map { fixed(points[$0].speed, 2) + "x" } ?? "")
            .accessibilityAction(named: tr(R.speed_curve_previous_point)) { let i = max((chosen ?? points.count) - 1, 0); if points.indices.contains(i) { picked = i; scrub(facts, points[i].u) } }
            .accessibilityAction(named: tr(R.speed_curve_next_point)) { let i = min((chosen ?? -1) + 1, points.count - 1); if points.indices.contains(i) { picked = i; scrub(facts, points[i].u) } }
            HStack(spacing: 6) {
                SpeedValue(speed: shown, type: typing).frame(width: 84)
                if let chosen {
                    SpeedChip(tr(R.speed_curve_delete_point), chosen >= 1 && chosen < points.count - 1) { picked = -1; apply(SpeedCurveKt.without(points, index: Int32(chosen))) }.frame(maxWidth: .infinity)
                } else {
                    SpeedChip(tr(R.speed_curve_add_point), points.count < Int(SpeedCurveKt.CURVE_MOST_POINTS)) {
                        if let made = SpeedCurveKt.withPointNear(points, u: facts.playhead(sampleMs: state.sampleMs)?.floatValue ?? -1) { apply(made.first as? [CurvePoint], made.second.map { Int(truncating: $0) }) }
                    }
                    .frame(maxWidth: .infinity)
                }
                label(tr(R.smooth_clip), 12, Am.OnDark).lineLimit(1).fixedSize().dimmed(!canSmooth)
                ThinSwitch(layer.aiMarks.contains { $0.kind == .smooth }, enabled: canSmooth, name: tr(R.smooth_clip)) { on in
                    state.playing = false
                    if on { ai.askSmooth() } else { state.edit { $0.withoutAiMark(kind: .smooth) } }
                }
            }
            .frame(height: 34)
        }
        .padding(.horizontal, 10).padding(.vertical, 6)
        .onChange(of: layer.id) { dragged = nil; picked = -1 }
    }

    private func scrub(_ facts: CurveFacts, _ u: Float) { state.scrubTo(layer: layer, ms: layer.startTime + facts.localMs(u: u)) }

    private func wire(_ pad: CurveGraphPad, _ points: [CurvePoint], _ chosen: Int?, _ stored: [CurvePoint], _ facts: CurveFacts, _ size: CGSize) {
        pad.layer = layer
        pad.points = points
        pad.chosen = Int32(chosen ?? -1)
        pad.tiles = SpeedCurvePanelKt.curveTiles(width: Float(size.width), height: Float(size.height))
        pad.onPick = { i, u in picked = i.map { Int($0.int32Value) } ?? -1; scrub(facts, u.floatValue) }
        pad.onScrub = { scrub(facts, $0.floatValue) }
        pad.onMove = { dragged = $0 }
        pad.onDrop = { result in
            if !result.elementsEqual(stored, by: { $0.isEqual($1) }) { state.applySpeedCurve(points: result) }
            dragged = nil
        }
        pad.onAdd = { u in
            let at = u.floatValue
            guard !points.contains(where: { abs($0.u - at) < SpeedCurveKt.CURVE_GAP }), let made = SpeedCurveKt.withPointNear(points, u: at) else { return }
            state.applySpeedCurve(points: made.first as? [CurvePoint])
            picked = Int(truncating: made.second ?? 0)
        }
    }

    private func seconds(_ ms: Int32) -> String { fixed(Float(ms) / 1000, 1) }
}
