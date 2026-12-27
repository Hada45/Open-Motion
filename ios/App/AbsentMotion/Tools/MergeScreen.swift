import AmApp
import SwiftUI

struct MergeScreen: View {
    let close: () -> Void

    var body: some View { ToolHolder { work in MergeBody(work: work, close: close) } }
}

private struct MergeBody: View {
    let work: ToolWork
    let close: () -> Void
    @State private var clips: [MergeClip] = []
    @State private var unreadable = false
    @State private var reading = false

    var body: some View {
        let facts = clips.map(\.facts)
        let job = MergeKt.planMerge(clips: facts)
        let estimate = tr(R.compress_estimate, shownBytes(MergeKt.estimateMerge(clips: facts, job: job)), shownBytes(facts.reduce(0) { $0 + $1.source.bytes }))
        let hint = clips.count < 2 ? tr(R.tools_merge_need_two) : ToolScreensHostKt.mergeCopies(job: job) ? estimate : tr(R.tools_merge_no_fast) + "\n" + estimate
        let done = work.step as? ToolStepDone
        let running = work.running
        ToolSheet(tr(R.tools_merge), back: { if running { work.cancel() } else { close() } }, bottom: {
            ToolBar(work: work, hint: hint, doneText: done.map { tr(R.tools_done_facts, shownBytes($0.bytes), ToolPlansKt.clockWhole(us: MergeKt.mergeLengthUs(clips: facts))) } ?? "", running: R.tools_merging, startLabel: tr(R.tools_merge_start), startIcon: HomeIcons.shared.Merge, canStart: clips.count >= 2 && !reading) {
                ToolScreensHostKt.startMerge(work: work, clips: clips, job: job)
            }
        }, content: {
            Color.clear.frame(height: 20)
            ForEach(Array(clips.enumerated()), id: \.element) { index, clip in
                ClipRow(clip: clip, up: index > 0, down: index < clips.count - 1, enabled: !running, move: { step in
                    work.change { var next = clips; next.insert(next.remove(at: index), at: index + step); clips = next }
                }, remove: { work.change { clips = clips.filter { $0 !== clip } } })
            }
            PickCard(picked: nil, unreadable: unreadable, enabled: !running && !reading, pick: R.tools_merge_add) { choose() }
            if let done { ToolResult(result: done.result, kind: .video) }
            Color.clear.frame(height: 24)
        })
    }

    private func choose() {
        IosPick.shared.media(kind: 1, multiple: true) { uris in
            if uris.isEmpty { return }
            Task {
                reading = true
                var read: [MergeClip?] = []
                for uri in uris { read.append(try? await MergeKt.readMergeClip(context: Droid.context, uri: uri)) }
                reading = false
                work.change { clips += read.compactMap { $0 }; unreadable = read.contains { $0 == nil } }
            }
        }
    }
}

private struct ClipRow: View {
    let clip: MergeClip
    let up: Bool
    let down: Bool
    let enabled: Bool
    let move: (Int) -> Void
    let remove: () -> Void
    @State private var thumb: UIImage?

    var body: some View {
        HStack(spacing: 0) {
            ZStack {
                Am.HomeLine
                if let thumb { Image(uiImage: thumb).resizable().scaledToFill() }
            }
            .frame(width: 56, height: 56).clipShape(RoundedRectangle(cornerRadius: 8, style: .continuous))
            VStack(alignment: .leading, spacing: 0) {
                label(clip.picked.name, 16, Am.Navy, .bold).lineLimit(1)
                label(PickCard.details(clip.picked), 14, Am.HomeDim).lineLimit(1)
            }
            .wide(.leading).padding(.leading, 12)
            rowButton(HomeIcons.shared.ChevronUp, tr(R.tools_merge_up), enabled && up) { move(-1) }
            rowButton(HomeIcons.shared.ChevronDown, tr(R.tools_merge_down), enabled && down) { move(1) }
            rowButton(HomeIcons.shared.Close, tr(R.added_effect_remove), enabled, remove)
        }
        .padding(.leading, 12).padding(.trailing, 4).frame(height: 80).background(Am.Card, in: RoundedRectangle(cornerRadius: 12, style: .continuous)).padding(.bottom, 10)
        .task(id: clip.picked.uri.description()) { thumb = try? await IosPlatformKt.slotPicture(context: Droid.context, uri: clip.picked.uri.description(), video: true)?.picture() }
    }

    private func rowButton(_ icon: ImageVector, _ name: String, _ on: Bool, _ action: @escaping () -> Void) -> some View {
        Press(name, enabled: on, dim: 0.3, action: action) { Icon(icon, 22, Am.Navy).box(44) }
    }
}
