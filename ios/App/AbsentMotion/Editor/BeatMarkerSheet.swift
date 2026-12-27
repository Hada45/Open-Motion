import AmApp
import SwiftUI

private let panelShape = RoundedRectangle(cornerRadius: 14, style: .continuous)
private let buttonShape = RoundedRectangle(cornerRadius: 12, style: .continuous)

struct BeatSheetShell<Content: View, Footer: View>: View {
    var width: CGFloat = 460
    let close: () -> Void
    @ViewBuilder let content: () -> Content
    @ViewBuilder let footer: () -> Footer
    @Environment(\.wide) private var wide

    var body: some View {
        SheetStage(centred: wide, width: width, dim: 0.62, close: close) {
            VStack(alignment: .leading, spacing: 0) {
                ScrollView { VStack(alignment: .leading, spacing: 0, content: content).wide(.leading) }.capped(Room.size.height - 170)
                footer()
            }
            .padding(.horizontal, 18).padding(.top, 6)
        }
    }
}

extension BeatSheetShell where Footer == EmptyView {
    init(width: CGFloat = 460, close: @escaping () -> Void, @ViewBuilder content: @escaping () -> Content) {
        self.init(width: width, close: close, content: content, footer: { EmptyView() })
    }
}

struct BeatSheetHeader: View {
    let title: String
    let subtitle: String
    let status: String
    let close: () -> Void

    var body: some View {
        HStack(spacing: 0) {
            VStack(alignment: .leading, spacing: 2) {
                label(title, 18, Am.OnDark, .bold).lineLimit(1)
                HStack(spacing: 8) {
                    label(subtitle, 12, Am.OnDarkDim).lineLimit(1)
                    if !status.isEmpty { label(status, 12, Am.Accent, .semibold).lineLimit(1).fixedSize() }
                }
            }
            .wide(.leading)
            Press(tr(R.cancel), action: close) {
                Icon(ChromeIcons.shared.Close, 16, Am.OnDarkDim).box(32).background(Am.Field, in: Circle())
            }
        }
    }
}

struct BeatWaveformPreview: View {
    let analysis: BeatAnalysis?
    let hits: [BeatHit]
    let error: String?
    var height: CGFloat = 68

    var body: some View {
        ZStack {
            if let error {
                label(error, 13, Am.OnDarkDim).lineLimit(1)
            } else if let analysis {
                Drawing { $0.drawBeatWaveform(analysis: analysis, hits: hits) }.padding(.horizontal, 10).padding(.vertical, 8)
            } else {
                label(tr(R.beat_reading), 13, Am.OnDarkDim).lineLimit(1)
            }
        }
        .frame(height: height).wide().background(Am.Well, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
        .overlay { RoundedRectangle(cornerRadius: 12, style: .continuous).strokeBorder(Am.OnDark.opacity(0.06), lineWidth: 1) }
    }
}

struct BeatSegmentedRow: View {
    let labels: [String]
    let selected: Int
    let select: (Int) -> Void

    var body: some View {
        HStack(spacing: 3) {
            ForEach(labels.indices, id: \.self) { i in
                let active = i == selected
                Press(scale: 1, action: { select(i) }) {
                    label(labels[i], 13, active ? .white : Am.OnDarkDim, active ? .semibold : .medium).lineLimit(1).fill()
                        .background(active ? Am.Accent : .clear, in: RoundedRectangle(cornerRadius: 8, style: .continuous))
                }
                .accessibilityLabel(labels[i]).accessibilityAddTraits(active ? .isSelected : [])
            }
        }
        .padding(3).frame(height: 38).background(Am.Field, in: RoundedRectangle(cornerRadius: 10, style: .continuous))
    }
}

struct BeatSliderRow: View {
    let text: String
    let valueText: String
    let value: Float
    let change: (Float) -> Void

    var body: some View {
        VStack(spacing: 4) {
            HStack {
                label(text, 12, Am.OnDarkDim, .medium).lineLimit(1)
                Spacer(minLength: 0)
                label(valueText, 13, Am.OnDark, .semibold).lineLimit(1)
            }
            GeometryReader { space in
                let clamped = min(max(value, 0), 1)
                Drawing { $0.drawBeatSlider(clamped: clamped) }
                    .contentShape(Rectangle())
                    .gesture(DragGesture(minimumDistance: 0).onChanged { g in change(min(max(Float((g.location.x - 9) / max(space.size.width - 18, 1)), 0), 1)) })
            }
            .frame(height: 30)
        }
        .accessibilityElement(children: .ignore).accessibilityLabel(text).accessibilityValue(valueText)
        .accessibilityAdjustableAction { direction in change(min(max(value + (direction == .increment ? 0.05 : -0.05), 0), 1)) }
    }
}

struct BeatTagPill: View {
    let text: String
    let selected: Bool
    let action: () -> Void

    var body: some View {
        Press(scale: 1, action: action) {
            label(text, 13, selected ? .white : Am.OnDarkDim, selected ? .semibold : .medium).lineLimit(1).padding(.horizontal, 12).frame(height: 34)
                .background(selected ? Am.Accent : Am.Field, in: RoundedRectangle(cornerRadius: 10, style: .continuous))
        }
        .accessibilityLabel(text).accessibilityAddTraits(selected ? .isSelected : [])
    }
}

struct BeatWeights: Layout {
    let weights: [CGFloat]
    var spacing: CGFloat = 10

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let width = proposal.width ?? 300
        let each = proportions(width, subviews.count)
        return CGSize(width: width, height: zip(subviews, each).map { $0.sizeThatFits(ProposedViewSize(width: $1, height: nil)).height }.max() ?? 0)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        var x = bounds.minX
        for (view, width) in zip(subviews, proportions(bounds.width, subviews.count)) {
            view.place(at: CGPoint(x: x, y: bounds.minY), proposal: ProposedViewSize(width: width, height: bounds.height))
            x += width + spacing
        }
    }

    private func proportions(_ width: CGFloat, _ count: Int) -> [CGFloat] {
        let total = weights.prefix(count).reduce(0, +)
        let free = width - spacing * CGFloat(max(count - 1, 0))
        return weights.prefix(count).map { free * $0 / max(total, 0.001) }
    }
}

struct BeatFooter: View {
    let cancel: () -> Void
    let apply: () -> Void
    var enabled = true

    var body: some View {
        VStack(spacing: 0) {
            Color.clear.frame(height: 14)
            BeatWeights(weights: [1, 1.4]) {
                MediaAction(text: tr(R.cancel), action: cancel)
                MediaAction(text: tr(R.apply), primary: true, enabled: enabled, action: apply)
            }
        }
    }
}

private struct IntensitySlider: View {
    let step: Int
    let enabled: Bool
    let change: (Int) -> Void

    var body: some View {
        VStack(spacing: 4) {
            GeometryReader { space in
                Drawing { $0.drawBeatIntensity(step: Int32(step)) }
                    .contentShape(Rectangle())
                    .gesture(DragGesture(minimumDistance: 0).onChanged { g in
                        let fraction = min(max((g.location.x - 7.5) / max(space.size.width - 15, 1), 0), 1)
                        change(min(max(Int((fraction * 4).rounded()), 0), 4))
                    })
            }
            .frame(height: 26)
            HStack {
                label(tr(R.beat_intensity_light), 12, Am.OnDarkDim, .medium).lineLimit(1)
                Spacer(minLength: 0)
                label(tr(R.beat_intensity_intense), 12, Am.OnDarkDim, .medium).lineLimit(1)
            }
        }
        .dimmed(!enabled, 0.4)
        .accessibilityElement(children: .ignore).accessibilityLabel(tr(R.beat_intensity_light) + " / " + tr(R.beat_intensity_intense)).accessibilityValue("\(step + 1)")
        .accessibilityAdjustableAction { direction in change(min(max(step + (direction == .increment ? 1 : -1), 0), 4)) }
    }
}

private struct TempoChip: View {
    let text: String
    let selected: Bool
    let enabled: Bool
    let action: () -> Void

    var body: some View {
        Press(enabled: enabled, scale: 1, dim: 0.4, action: action) {
            label(text, 13, selected ? Am.OnAccent : Am.OnDark, .semibold).lineLimit(1).minimumScaleFactor(0.65).padding(.horizontal, 4).fill().frame(height: 34)
                .background(selected ? Am.Accent : Am.Field, in: RoundedRectangle(cornerRadius: 10, style: .continuous))
        }
        .accessibilityLabel(text).accessibilityAddTraits(selected ? .isSelected : [])
    }
}

private struct BeatTimeline: View {
    let host: BeatMarkerHost
    @State private var dragging = false
    @State private var lastX: CGFloat = 0
    private let pxPerMs: CGFloat = 96.0 / 1000

    var body: some View {
        ZStack {
            GeometryReader { space in
                Drawing { $0.drawBeatTimeline(analysis: host.analysis, beats: host.beats, cursorMs: host.cursorMs, clipLengthMs: host.clipLengthMs, onBeat: host.onBeat, progress: host.error == nil ? host.progress : 0) }
                    .contentShape(Rectangle())
                    .gesture(drag(space.size.width))
            }
            if let error = host.error { label(error, 13, Am.OnDarkDim).lineLimit(1) } else if host.analysis == nil { label(tr(R.beat_reading), 13, Am.OnDarkDim).lineLimit(1) } else if host.none { label(tr(R.beat_none), 13, Am.OnDarkDim).lineLimit(1).padding(.leading, 12).padding(.bottom, 9).frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottomLeading).allowsHitTesting(false) }
        }
        .frame(height: 104).background(Am.Well, in: RoundedRectangle(cornerRadius: 14, style: .continuous)).clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
        .overlay { RoundedRectangle(cornerRadius: 14, style: .continuous).strokeBorder(Am.OnDark.opacity(0.06), lineWidth: 1) }
        .accessibilityElement(children: .ignore).accessibilityLabel(tr(R.beat_mode_beats)).accessibilityValue(clock(Int64(host.cursorMs)))
        .accessibilityAdjustableAction { direction in host.scrubTo(ms: host.cursorMs + (direction == .increment ? 100 : -100)) }
    }

    private func drag(_ width: CGFloat) -> some Gesture {
        DragGesture(minimumDistance: 0)
            .onChanged { g in
                if !dragging {
                    if abs(g.translation.width) < 8 { return }
                    dragging = true
                    lastX = g.location.x
                    return
                }
                host.scrubTo(ms: min(max(host.cursorMs - Double((g.location.x - lastX) / pxPerMs), 0), host.clipLengthMs))
                lastX = g.location.x
            }
            .onEnded { g in
                defer { dragging = false }
                if dragging { return }
                let tapped = min(max(host.cursorMs + Double((g.startLocation.x - width * 0.5) / pxPerMs), 0), host.clipLengthMs)
                host.scrubTo(ms: host.nearest(ms: tapped, within: Double(14 / pxPerMs))?.doubleValue ?? tapped)
            }
    }
}

struct BeatMarkerSheet: View {
    let state: EditorState
    let layer: Layer
    let close: () -> Void

    var body: some View {
        Hosted(make: { BeatMarkerHost(state: state, start: layer, close: close) }, start: { $0.start() }, stop: { $0.stop() }) { host in
            Sheet(host: host, layer: layer)
        }
    }
}

private struct Sheet: View {
    let host: BeatMarkerHost
    let layer: Layer

    var body: some View {
        BeatSheetShell(width: 500, close: host.dismiss) {
            header
            Color.clear.frame(height: 14)
            BeatTimeline(host: host)
            Color.clear.frame(height: 14)
            ZStack {
                HStack { playButton; Spacer(minLength: 0) }
                actionButton
            }
            Color.clear.frame(height: 14)
            intensityPanel
            Color.clear.frame(height: 10)
            tempoRow
        }
        .onChange(of: ObjectIdentifier(layer)) { host.update(next: layer) }
    }

    private var header: some View {
        HStack(spacing: 10) {
            HStack(spacing: 10) {
                label(tr(R.beat_mode_beats), 18, Am.OnDark, .bold).lineLimit(1).fixedSize()
                if let text = host.bpmText { label(text, 12, Am.Accent, .semibold).lineLimit(1) }
            }
            .wide(.leading)
            Press(tr(R.cancel), action: host.dismiss) { Icon(ChromeIcons.shared.Close, 16, Am.OnDarkDim).box(34).background(Am.Field, in: Circle()) }
            Press(tr(R.menu_mark_beats), action: host.confirm) { Icon(PanelIcons.shared.Check, 18, Am.OnAccent).box(34).background(Am.Accent, in: Circle()) }
        }
    }

    private var playButton: some View {
        let playing = host.playing
        return Press(tr(playing ? R.play_pause : R.play_play), scale: 1, action: host.togglePlay) {
            Icon(playing ? ChromeIcons.shared.Pause : ChromeIcons.shared.Play, 17, playing ? Am.Accent : Am.OnDark).box(40)
                .background(playing ? Am.Accent.opacity(0.2) : Am.Button, in: buttonShape)
                .overlay { buttonShape.strokeBorder(playing ? Am.Accent.opacity(0.5) : Am.OnDark.opacity(0.08), lineWidth: 1) }
        }
    }

    private var actionButton: some View {
        let deleting = host.onBeat
        let text = tr(deleting ? R.beat_delete : R.beat_add)
        return Press(scale: 1, action: host.toggleBeatAtPlayhead) {
            HStack(spacing: 8) {
                Drawing { $0.drawBeatAction(deleting: deleting) }.box(13)
                label(text, 14, deleting ? Am.Warning : Am.OnDark, .semibold).lineLimit(1)
            }
            .padding(.horizontal, 20).frame(minWidth: 152, minHeight: 40, maxHeight: 40)
            .background(deleting ? Am.Warning.opacity(0.16) : Am.Button, in: buttonShape)
            .overlay { buttonShape.strokeBorder(deleting ? Am.Warning.opacity(0.45) : Am.OnDark.opacity(0.1), lineWidth: 1) }
        }
        .accessibilityLabel(text)
    }

    private var intensityPanel: some View {
        HStack(spacing: 0) {
            VStack(spacing: 6) {
                ThinSwitch(host.autoGenerate, name: tr(R.beat_auto_generate)) { host.autoGenerate = $0 }
                label(tr(R.beat_auto_generate), 12, Am.OnDarkDim, .medium).lineLimit(1).accessibilityHidden(true)
            }
            .contentShape(Rectangle()).onTapGesture { host.autoGenerate.toggle() }
            Color.clear.frame(width: 16)
            Am.OnDark.opacity(0.1).frame(width: 1, height: 44)
            Color.clear.frame(width: 16)
            IntensitySlider(step: Int(host.intensity), enabled: host.autoGenerate) { next in
                if !host.autoGenerate { host.autoGenerate = true }
                host.intensity = Int32(next)
            }
            .wide()
        }
        .padding(.horizontal, 16).padding(.vertical, 12).background(Am.PanelInset, in: panelShape)
        .overlay { panelShape.strokeBorder(Am.OnDark.opacity(0.06), lineWidth: 1) }
    }

    private var tempoRow: some View {
        HStack(spacing: 8) {
            TempoChip(text: tr(R.beat_tempo_half), selected: host.tempo < 0, enabled: host.autoGenerate) { host.tempo = host.tempo < 0 ? 0 : -1 }
            TempoChip(text: tr(R.beat_tempo_double), selected: host.tempo > 0, enabled: host.autoGenerate) { host.tempo = host.tempo > 0 ? 0 : 1 }
            TempoChip(text: tr(R.beat_shift), selected: host.shift, enabled: host.autoGenerate) { host.shift.toggle() }
        }
    }
}
