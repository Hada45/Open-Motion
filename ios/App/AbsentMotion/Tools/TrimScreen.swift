import AmApp
import SwiftUI

struct TrimScreen: View {
    var initial: Uri?
    let close: () -> Void

    var body: some View {
        ToolHolder { work in
            VideoPicker(initial: initial, onNew: { work.cancel(); work.reset() }) { pick in TrimBody(work: work, pick: pick, close: close) }
        }
    }
}

private struct TrimBody: View {
    let work: ToolWork
    let pick: VideoPick
    let close: () -> Void
    @State private var fast = true
    @State private var range = ToolPlansKt.fullRange(durationUs: 0, maxSpanUs: Int64.max)
    @State private var keys: KotlinLongArray?

    var body: some View {
        let picked = pick.picked
        let source = picked?.source
        let waiting = fast && keys == nil
        let job = ToolPlansKt.planTrim(range: range, keys: keys ?? KotlinLongArray(size: 0), fast: fast)
        let running = work.running
        let hint: String = {
            guard let source else { return tr(R.tools_choose_first) }
            if waiting { return tr(R.tools_finding_cuts) }
            if fast && !ToolScreensHostKt.trimCopies(job: job) { return tr(R.tools_trim_no_fast) }
            return tr(R.compress_estimate, shownBytes(ToolPlansKt.estimateTrim(src: source, job: job)), shownBytes(source.bytes))
        }()
        let done = work.step as? ToolStepDone
        ToolSheet(tr(R.tools_trim), back: { if running { work.cancel() } else { close() } }, bottom: {
            ToolBar(work: work, hint: hint, doneText: done.map { tr(R.tools_done_facts, shownBytes($0.bytes), ToolPlansKt.clockWhole(us: job.range.lengthUs)) } ?? "", running: R.tools_trimming, startLabel: tr(R.tools_trim_start), startIcon: HomeIcons.shared.Trim, canStart: picked != nil && !waiting) {
                if let picked { ToolScreensHostKt.startTrim(work: work, media: picked, job: job) }
            }
        }, side: {
            sectionTitle(tr(R.tools_trim_how))
            ToolChoiceRow(title: tr(R.tools_trim_fast), about: tr(R.tools_trim_fast_about), selected: fast, enabled: !running) { work.change { fast = true } }
            ToolChoiceRow(title: tr(R.tools_trim_exact), about: tr(R.tools_trim_exact_about), selected: !fast, enabled: !running) { work.change { fast = false } }
            if picked != nil && fast, let keys, keys.size <= 1 { BarText(tr(R.tools_trim_few_cuts), Am.Accent) }
            Color.clear.frame(height: 24)
        }, content: {
            Color.clear.frame(height: 20)
            PickCard(picked: picked, unreadable: pick.problem != nil, enabled: !running, pick: R.tools_choose_video, problem: pick.problem?.int32Value ?? R.compress_unreadable) { _ = pick.launch() }
            if let done { ToolResult(result: done.result, kind: .video) }
            if let picked, let source {
                sectionTitle(tr(R.tools_part))
                RangePicker(uri: picked.uri, durationUs: source.durationUs, range: range, keys: keys, snap: fast, maxSpanUs: Int64.max, enabled: !running && !waiting) { next in work.change { range = next } }
                    .id(picked.uri.description())
            }
        })
        .task(id: picked?.uri.description()) { await reload(picked) }
        .onChange(of: fast) { snap() }
    }

    private func reload(_ picked: PickedMedia?) async {
        range = ToolPlansKt.fullRange(durationUs: picked?.source.durationUs ?? 0, maxSpanUs: Int64.max)
        keys = nil
        guard let picked else { return }
        let found = try? await MediaToolsKt.keyframeTimes(context: Droid.context, uri: picked.uri)
        if Task.isCancelled { return }
        keys = found
        snap()
    }

    private func snap() {
        guard fast, let keys, keys.size > 0 else { return }
        range = TrimRange(startUs: ToolPlansKt.snapStart(timeUs: range.startUs, keys: keys, endUs: range.endUs), endUs: range.endUs)
    }
}
