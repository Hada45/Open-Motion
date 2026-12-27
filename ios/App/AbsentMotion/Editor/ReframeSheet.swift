import AmApp
import SwiftUI

struct ReframeSheet: View {
    let state: EditorState
    let layer: Layer
    let close: () -> Void
    @Environment(\.editorScope) private var scope

    var body: some View {
        if let scope {
            Hosted(make: { ReframeHost(state: state, start: layer, scope: scope, close: close) }, stop: { $0.stop() }) { host in
                Reframe(host: host, layer: layer)
            }
        }
    }
}

private struct Reframe: View {
    let host: ReframeHost
    let layer: Layer

    var body: some View {
        BeatSheetShell(close: host.dismiss, content: {
            BeatSheetHeader(title: tr(R.reframe_title), subtitle: host.subtitle, status: host.status, close: host.dismiss)
            heading(R.reframe_format)
            BeatSegmentedRow(labels: [tr(R.reframe_format_project)] + host.ratioLabels, selected: Int(host.ratio)) { host.ratio = Int32($0) }
            heading(R.reframe_movement)
            BeatSegmentedRow(labels: host.paceLabels, selected: Int(host.pace)) { host.pace = Int32($0) }
            Color.clear.frame(height: 12)
            BeatSliderRow(text: tr(R.reframe_zoom), valueText: "\(Int((host.zoom * 100).rounded()))%", value: host.zoom - 1) { host.zoom = 1 + min(max($0, 0), 1) }
        }, footer: {
            BeatFooter(cancel: host.dismiss, apply: host.apply, enabled: host.progress == nil)
        })
        .onChange(of: ObjectIdentifier(layer)) { host.update(next: layer) }
    }

    private func heading(_ id: Int32) -> some View {
        VStack(alignment: .leading, spacing: 0) {
            Color.clear.frame(height: 12)
            label(tr(id), 12, Am.OnDarkDim, .medium)
            Color.clear.frame(height: 6)
        }
        .wide(.leading)
    }
}
