import AmApp
import SwiftUI

struct ActionChip: View {
    let text: String
    let enabled: Bool
    let action: () -> Void

    init(_ text: String, _ enabled: Bool, action: @escaping () -> Void) {
        self.text = text
        self.enabled = enabled
        self.action = action
    }

    var body: some View {
        Press(text, enabled: enabled, action: action) {
            label(text, 13, Am.Accent).lineLimit(1).minimumScaleFactor(0.7).padding(.horizontal, 4).frame(width: 84, height: 36).background(Am.Button, in: RoundedRectangle(cornerRadius: 6))
        }
        .padding(.leading, 8)
    }
}

struct TrackingStatus: View {
    let progress: Float
    let idle: String
    var running: Bool
    var tint: Color = Am.Caption

    var body: some View {
        Group {
            if running {
                VStack(alignment: .leading, spacing: 6) {
                    label(tr(R.track_tracking, "\(Int(progress * 100))"), 12, Am.OnDark).lineLimit(1)
                    ProgressView(value: Double(progress)).tint(Am.Accent)
                }
            } else { label(idle, 12, tint).lineLimit(4).lineSpacing(0.7) }
        }
        .wide(.leading).frame(maxHeight: .infinity, alignment: .leading)
    }
}

struct TrackPanel: View {
    let state: EditorState
    let mode: TrackMode
    let host: DrawingHost
    @State private var targetOpen = false
    @State private var targetAt = CGRect.zero

    var body: some View {
        let idle = !mode.running
        let resume = mode.lostFrame != nil
        VStack(spacing: 6) {
            ChoiceRow(name: tr(R.track_track), options: [(tr(R.track_position), 1), (tr(R.track_position_rotation_scale), 2)], chosen: Int(mode.points.count), enabled: idle) { state.setTrackPointCount(mode: mode, count: Int32($0)) }
            ChoiceRow(name: tr(R.track_direction), options: TrackRange.entries.map { (rangeName($0), $0) }, chosen: mode.range, enabled: idle && !resume) { mode.range = $0 }
            target(idle && !resume)
            HStack(spacing: 0) {
                TrackingStatus(progress: mode.progress, idle: mode.message.isEmpty ? tr(mode.points.count > 1 ? R.track_hint_two : R.track_hint_one) : mode.message, running: mode.running, tint: resume ? Am.Warning : Am.Caption)
                ActionChip(tr(mode.running ? R.cancel : resume ? R.action_continue : R.track_track), true) { if mode.running { host.cancelJob() } else { host.track(resume: resume) } }
                ActionChip(tr(R.done), idle) { state.leaveDrawing() }
            }
            .frame(height: 64)
            Spacer(minLength: 0)
        }
        .padding(.horizontal, 12).padding(.vertical, 8)
    }

    private func rangeName(_ range: TrackRange) -> String {
        switch range {
        case .forward: tr(R.track_forward)
        case .backward: tr(R.track_backward)
        default: tr(R.track_whole_clip)
        }
    }

    private func target(_ enabled: Bool) -> some View {
        let video = state.scene.layer(id: mode.layerId)
        let targets = video.map { state.scene.trackTargets(video: $0) } ?? []
        let chosen = mode.target.flatMap { id in targets.first { $0.id == id.int64Value } }
        return HStack(spacing: 0) {
            label(tr(R.apply_to), 12, Am.Caption).lineLimit(1).minimumScaleFactor(0.66).frame(width: 72, alignment: .leading).padding(.trailing, 4)
            Press(tr(R.apply_to), enabled: enabled, dim: 1, action: { targetOpen = true }) {
                label(chosen?.shown ?? tr(R.track_new_null), 12, Am.OnDark).lineLimit(1).padding(.horizontal, 10).fill(.leading).background(Am.PanelInset, in: RoundedRectangle(cornerRadius: 6))
            }
            .accessibilityValue(chosen?.shown ?? tr(R.track_new_null))
            .onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { targetAt = $0 }
        }
        .frame(height: 34).dimmed(!enabled)
        .layer(targetOpen) {
            Popup(at: targetAt, close: { targetOpen = false }) {
                PopupItem(tr(R.track_new_null)) { mode.target = nil; targetOpen = false }
                ForEach(targets, id: \.id) { layer in PopupItem(layer.shown) { mode.target = KotlinLong(value: layer.id); targetOpen = false } }
            }
        }
    }
}
