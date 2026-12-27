import AmApp
import SwiftUI

struct GifScreen: View {
    var initial: Uri?
    let close: () -> Void

    var body: some View {
        ToolHolder { work in
            VideoPicker(initial: initial, onNew: { work.cancel(); work.reset() }) { pick in GifBody(work: work, pick: pick, close: close) }
        }
    }
}

private struct GifKey: Hashable {
    let job: GifJob?
    let running: Bool
}

private struct GifBody: View {
    let work: ToolWork
    let pick: VideoPick
    let close: () -> Void
    @State private var range = ToolPlansKt.fullRange(durationUs: 0, maxSpanUs: ToolPlansKt.MAX_GIF_US)
    @State private var choice = ToolScreensHostKt.defaultGif()
    @State private var measured: Int64?
    @State private var checked = false

    var body: some View {
        let picked = pick.picked
        let source = picked?.source
        let job = picked.map { ToolPlansKt.planGif(src: $0.source, turn: $0.rotation, choice: choice, range: range) }
        let bytes: Int64? = job.flatMap { measured ?? (checked ? ToolPlansKt.estimateGif(job: $0) : nil) }
        let big = bytes.map { $0 >= ToolPlansKt.GIF_BIG_BYTES } ?? false
        let sides = ToolPlansKt.GifSides.map(\.int32Value)
        let rates = ToolPlansKt.GifRates.map(\.int32Value)
        let running = work.running
        let hint: String = {
            if picked == nil { return tr(R.tools_choose_first) }
            guard let bytes, let job else { return tr(R.tools_checking_size) }
            return tr(R.tools_gif_estimate, shownBytes(bytes), job.frames) + (big ? "\n" + tr(R.tools_gif_big) : "")
        }()
        let done = work.step as? ToolStepDone
        ToolSheet(tr(R.tools_gif), back: { if running { work.cancel() } else { close() } }, bottom: {
            ToolBar(work: work, hint: hint, warn: big, doneText: done.map { tr(R.tools_done_gif, shownBytes($0.bytes), $0.result.frames) } ?? "", running: R.tools_making_gif, startLabel: tr(R.tools_gif_start), startIcon: HomeIcons.shared.Gif, canStart: picked != nil && job != nil) {
                if let picked, let job { ToolScreensHostKt.startGif(work: work, media: picked, job: job) }
            }
        }, side: {
            ToolLabel(tr(R.compress_size))
            Chips(sides.map { "\($0) px" }, max(sides.firstIndex(of: choice.side) ?? 0, 0), enabled: !running) { i in work.change { choice = choice.doCopy(side: sides[i], fps: choice.fps, loop: choice.loop) } }
            ToolLabel(tr(R.compress_frame_rate))
            Chips(rates.map { "\($0)" }, max(rates.firstIndex(of: choice.fps) ?? 0, 0), enabled: !running) { i in work.change { choice = choice.doCopy(side: choice.side, fps: rates[i], loop: choice.loop) } }
            ToolLabel(tr(R.tools_gif_loop))
            Chips([tr(R.tools_gif_forever), tr(R.tools_gif_once)], choice.loop ? 0 : 1, enabled: !running) { i in work.change { choice = choice.doCopy(side: choice.side, fps: choice.fps, loop: i == 0) } }
            Color.clear.frame(height: 24)
        }, content: {
            Color.clear.frame(height: 20)
            PickCard(picked: picked, unreadable: pick.problem != nil, enabled: !running, pick: R.tools_choose_video, problem: pick.problem?.int32Value ?? R.compress_unreadable) { _ = pick.launch() }
            if let done { ToolResult(result: done.result, kind: .gif) }
            if let picked, let source {
                sectionTitle(tr(R.tools_part))
                RangePicker(uri: picked.uri, durationUs: source.durationUs, range: range, maxSpanUs: ToolPlansKt.MAX_GIF_US, enabled: !running) { next in work.change { range = next } }
                    .id(picked.uri.description())
                if source.durationUs > ToolPlansKt.MAX_GIF_US { BarText(tr(R.tools_gif_limit, Int32(ToolPlansKt.MAX_GIF_US / 1_000_000)), Am.HomeDim) }
            }
        })
        .task(id: picked?.uri.description()) { range = ToolPlansKt.fullRange(durationUs: source?.durationUs ?? 0, maxSpanUs: ToolPlansKt.MAX_GIF_US) }
        .task(id: GifKey(job: job, running: running)) { await measure(picked, job, running) }
    }

    private func measure(_ picked: PickedMedia?, _ job: GifJob?, _ running: Bool) async {
        measured = nil
        checked = false
        guard let picked, let job, !running else { return }
        try? await Task.sleep(for: .milliseconds(450))
        if Task.isCancelled { return }
        let made = (try? await MediaToolsKt.gifSizeEstimate(context: Droid.context, picked: picked, job: job))?.int64Value
        if Task.isCancelled { return }
        measured = made
        checked = true
    }
}
