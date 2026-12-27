import AmApp
import SwiftUI

struct BeatLinkSheet: View {
    let state: EditorState
    let layer: Layer
    let close: () -> Void

    var body: some View {
        Hosted(make: { BeatLinkHost(state: state, start: layer, close: close) }, start: { $0.start() }, stop: { $0.stop() }) { host in
            LinkSheet(host: host, layer: layer)
        }
    }
}

private struct LinkSheet: View {
    let host: BeatLinkHost
    let layer: Layer

    private var propLabels: [String] { [tr(R.panel_size), tr(R.beat_prop_shake), tr(R.a11y_tab_rotate), tr(R.beat_prop_flash)] }

    var body: some View {
        BeatSheetShell(close: host.dismiss, content: {
            BeatSheetHeader(title: tr(R.beat_link), subtitle: host.name(layer: host.source), status: host.status, close: host.dismiss)
            gap(12)
            BeatWaveformPreview(analysis: host.analysis, hits: host.hits, error: host.error, height: 58)
            if !host.links.isEmpty { linked }
            gap(12)
            caption(R.beat_target)
            gap(6)
            targets
            gap(12)
            caption(R.beat_property)
            gap(6)
            BeatSegmentedRow(labels: propLabels, selected: Int(host.property)) { host.property = Int32($0) }
            gap(12)
            caption(R.beat_mode)
            gap(6)
            BeatSegmentedRow(labels: [tr(R.beat_mode_beats), tr(R.beat_mode_hits)], selected: Int(host.mode)) { host.mode = Int32($0) }
            gap(12)
            caption(R.beat_band)
            gap(6)
            BeatSegmentedRow(labels: [tr(R.font_source_all), tr(R.beat_bass), tr(R.beat_mid), tr(R.beat_high)], selected: Int(host.band)) { host.band = Int32($0) }
            gap(12)
            BeatSliderRow(text: tr(R.beat_sensitivity), valueText: "\(Int((host.sensitivity * 100).rounded()))%", value: host.sensitivity) { host.sensitivity = $0 }
            gap(8)
            BeatSliderRow(text: tr(R.beat_strength), valueText: "\(Int((host.strength * 100).rounded()))%", value: min(max((host.strength - 0.1) / 1.9, 0), 1)) { host.strength = 0.1 + $0 * 1.9 }
            gap(8)
            markers
        }, footer: {
            BeatFooter(cancel: host.dismiss, apply: host.apply, enabled: host.canApply)
        })
        .onChange(of: ObjectIdentifier(layer)) { host.update(next: layer) }
    }

    private func gap(_ height: CGFloat) -> some View { Color.clear.frame(height: height) }

    private func caption(_ id: Int32) -> some View { label(tr(id), 12, Am.OnDarkDim, .medium).wide(.leading) }

    private var linked: some View {
        VStack(alignment: .leading, spacing: 0) {
            gap(12)
            HStack {
                label(tr(R.beat_linked), 12, Am.OnDarkDim, .medium)
                Spacer(minLength: 0)
                if host.links.count > 1 {
                    Press(scale: 1, action: host.unlinkAll) { label(tr(R.beat_unlink_all), 12, Am.Accent, .semibold) }
                }
            }
            gap(6)
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 6) {
                    ForEach(Array(host.links.enumerated()), id: \.offset) { _, record in
                        let index = Int(host.propertyIndex(record: record))
                        BeatTagPill(text: "\(host.nameOf(id: record.targetId)) · \(propLabels[index])  ×", selected: true) { host.unlink(record: record) }
                    }
                }
            }
        }
    }

    private var targets: some View {
        ScrollViewReader { proxy in
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 6) {
                    ForEach(Array(host.candidates.enumerated()), id: \.offset) { _, candidate in
                        BeatTagPill(text: host.name(layer: candidate), selected: candidate.id == host.target?.id) { host.pickTarget(id: candidate.id) }.id(candidate.id)
                    }
                }
            }
            .onAppear { if let id = host.target?.id { proxy.scrollTo(id, anchor: .leading) } }
        }
    }

    private var markers: some View {
        Press(scale: 1, action: { host.markers.toggle() }) {
            HStack {
                label(tr(R.beat_markers), 14, Am.OnDark, .medium)
                Spacer(minLength: 0)
                ThinSwitch(host.markers, name: tr(R.beat_markers)) { host.markers = $0 }
            }
            .padding(.horizontal, 12).padding(.vertical, 10)
            .background(Am.Field, in: RoundedRectangle(cornerRadius: 10, style: .continuous))
        }
    }
}
