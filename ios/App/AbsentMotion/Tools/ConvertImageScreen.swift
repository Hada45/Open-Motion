import AmApp
import SwiftUI

struct ConvertImageScreen: View {
    let close: () -> Void

    var body: some View { ToolHolder { work in ConvertBody(work: work, close: close) } }
}

private struct ConvertBody: View {
    let work: ToolWork
    let close: () -> Void
    @State private var picked: PickedMedia?
    @State private var unreadable = false
    @State private var target = PictureFormat.png

    var body: some View {
        let done = work.step as? ToolStepDone
        let running = work.running
        let doneText = done.map { $0.result.frames > 1 ? tr(R.tools_done_gif, shownBytes($0.bytes), $0.result.frames) : tr(R.tools_done_facts, shownBytes($0.bytes), target.label_) } ?? ""
        ToolSheet(tr(R.tools_convert_image), back: { if running { work.cancel() } else { close() } }, bottom: {
            ToolBar(work: work, doneText: doneText, running: R.tools_converting, startLabel: tr(R.tools_convert_start), startIcon: HomeIcons.shared.ImageConvert, canStart: picked != nil) {
                if let picked { ToolScreensHostKt.startConvert(work: work, media: picked, to: target) }
            }
        }, side: {
            ToolLabel(tr(R.tools_convert_to))
            Chips(PictureFormat.entries.map(\.label_), Int(target.ordinal), enabled: !running) { i in work.change { target = PictureFormat.entries[i] } }
            Color.clear.frame(height: 24)
        }, content: {
            Color.clear.frame(height: 20)
            PickCard(picked: picked, unreadable: unreadable, enabled: !running, pick: R.tools_convert_pick) { choose() }
            if let done { ToolResult(result: done.result, kind: done.result.frames > 1 || done.result.mime == PictureFormat.gif.mime ? .gif : .frameas) }
        })
    }

    private func choose() {
        IosPick.shared.media(kind: 2, multiple: false) { uris in
            guard let uri = uris.first else { return }
            Task {
                let media = (try? await CompressorKt.readPicked(context: Droid.context, uri: uri)).flatMap { $0.source.video ? nil : $0 }
                work.change { picked = media; unreadable = media == nil }
            }
        }
    }
}
