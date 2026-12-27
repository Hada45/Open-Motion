import AmApp
import SwiftUI

private let boxShape = RoundedRectangle(cornerRadius: 12, style: .continuous)

struct SmoothSlowmoHost: View {
    let state: EditorState
    let id: Int64

    var body: some View {
        if LongJobsHostKt.slowmoReady(state: state, id: id) {
            SlowmoContent(make: { SlowmoJob.companion.forLayer(state: state, id: id) { state.smoothSlowmoLayer = nil } }).id(id)
        } else {
            Color.clear.onAppear { state.smoothSlowmoLayer = nil }
        }
    }
}

struct SmoothSlowmoScreen: View {
    var engine: EngineThread?
    let close: () -> Void

    var body: some View { SlowmoContent(make: { SlowmoJob.companion.standalone(engine: engine, close: close) }) }
}

private struct SlowmoContent: View {
    let make: () -> SlowmoJob

    var body: some View {
        Hosted(make: make, start: { $0.start() }, stop: { $0.stop() }) { job in SlowmoSheet(job: job) }
    }
}

private struct SlowmoSheet: View {
    let job: SlowmoJob

    var body: some View {
        ZStack {
            ToolSheet(tr(R.smooth_slowmo), back: job.back, bottom: { bottom }, side: { side }) { content }
            if job.needsModel { SlowmoModelGate(job: job) }
        }
    }

    @ViewBuilder private var bottom: some View {
        if !job.editing {
            ToolBar(work: job.work, hint: job.hint, warn: job.tooLong, doneText: job.doneText, running: R.smooth_slowmo_running, startLabel: job.startLabel, startIcon: HomeIcons.shared.Slowmo, canStart: job.canStart, start: job.generate)
        } else {
            EditorSlowmoBar(job: job)
        }
    }

    @ViewBuilder private var side: some View {
        let running = job.work.running
        sectionTitle(tr(R.smooth_slowmo_speed))
        Chips(job.speeds, Int(job.speedIndex), enabled: !running) { job.setSpeed(i: Int32($0)) }
        ToolLabel(tr(R.smooth_slowmo_fps))
        Chips(job.fpsList, Int(job.fpsIndex), enabled: !running) { job.setFps(i: Int32($0)) }
        FoldedChoices(title: tr(R.smooth_slowmo_model), chosen: job.modelName(model: job.options.model)) { close in
            ForEach(job.models, id: \.name) { model in
                ToolChoiceRow(title: job.modelName(model: model), about: job.modelAbout(model: model), selected: job.options.model == model, enabled: !running) {
                    job.setModel(model: model)
                    close()
                }
            }
        }
        ToolLabel(job.blurTitle)
        Chips(job.blurLabels, Int(job.blurIndex), enabled: !running) { job.setBlur(i: Int32($0)) }
        if !job.sideNote.isEmpty { label(job.sideNote, 14, job.tooLong ? Am.Accent : Am.HomeDim).lineSpacing(2.3).wide(.leading).padding(.top, 12) }
        Color.clear.frame(height: 24)
    }

    @ViewBuilder private var content: some View {
        Color.clear.frame(height: 20)
        if job.origin == nil {
            PickCard(picked: job.pick.picked, unreadable: job.pick.problem != nil, enabled: !job.work.running, pick: R.smooth_slowmo_pick, problem: job.pick.problem?.int32Value ?? R.compress_unreadable) { _ = job.pick.launch() }
        }
        if job.done != nil, let before = job.beforeUri, let after = job.doneUri {
            SlowmoCompare(job: job, before: before, after: after)
        } else if let origin = job.origin, let before = job.beforeUri {
            sectionTitle(origin.name)
            ZStack(alignment: .topLeading) {
                ResultPreview(ExportKind.video, [before], window: job.beforeWindow).id("\(before.description())\(job.beforeWindow.first)")
                pill(tr(R.ai_compare_before), fill: Color.black.opacity(0.65), ink: .white, weight: .semibold)
            }
            .frame(height: 240).wide().background(Am.Scrim).clipShape(boxShape)
        }
        if job.origin == nil, let picked = job.pick.picked {
            sectionTitle(tr(R.tools_part))
            RangePicker(uri: picked.uri, durationUs: picked.source.durationUs, range: job.range, maxSpanUs: job.spanLimitUs, enabled: !job.work.running) { job.setRange(next: $0) }
                .id(picked.uri.description())
        }
        Color.clear.frame(height: 16)
    }
}

private func pill(_ text: String, fill: Color, ink: Color, weight: Font.Weight) -> some View {
    label(text, 12, ink, weight).lineLimit(1).padding(.horizontal, 10).padding(.vertical, 4).background(fill, in: Capsule()).padding(10)
}

private struct SlowmoCompare: View {
    let job: SlowmoJob
    let before: Uri
    let after: Uri

    var body: some View {
        let showAfter = job.showAfter
        let current = showAfter ? after : before
        sectionTitle(tr(R.ai_compare))
        ZStack(alignment: .topLeading) {
            ResultPreview(ExportKind.video, [current], window: showAfter ? nil : job.beforeWindow).id("\(showAfter)\(current.description())")
            if showAfter { pill("\(tr(R.ai_compare_after)) · \(job.badge)", fill: Am.Accent.opacity(0.92), ink: Am.OnAccent, weight: .bold) }
            else { pill(tr(R.ai_compare_before), fill: Color.black.opacity(0.65), ink: .white, weight: .bold) }
        }
        .frame(height: 260).wide().background(Am.Scrim).clipShape(boxShape)
        Color.clear.frame(height: 10)
        HStack(spacing: 10) {
            CompareToggle(text: tr(R.ai_compare_before), selected: !showAfter) { job.showAfter = false }
            CompareToggle(text: tr(R.ai_compare_after), selected: showAfter) { job.showAfter = true }
        }
        label(tr(R.smooth_slowmo_compare_hint), 13, Am.HomeDim).lineSpacing(2.5).wide(.leading).padding(.top, 8)
    }
}

private struct CompareToggle: View {
    let text: String
    let selected: Bool
    let action: () -> Void

    var body: some View {
        Press(scale: 0.97, action: action) {
            label(text, 15, selected ? Am.OnAccent : Am.Navy, .bold).lineLimit(1).padding(.horizontal, 14).wide().frame(height: 46)
                .background(selected ? Am.Accent : Am.Card, in: boxShape).overlay { boxShape.strokeBorder(selected ? Am.Accent : Am.HomeLine, lineWidth: 1.5) }
        }
        .animation(.fast, value: selected).accessibilityAddTraits(selected ? .isSelected : [])
    }
}

private struct EditorSlowmoBar: View {
    let job: SlowmoJob
    @State private var reporting: String?

    var body: some View {
        let step = job.work.step
        VStack(spacing: 0) {
            ZStack(alignment: .leading) { status(step) }.frame(height: 48, alignment: .leading).wide(.leading)
            Color.clear.frame(height: 10)
            HStack(spacing: 12) { buttons(step) }.fixedSize(horizontal: false, vertical: true)
        }
        .padding(16).background(Am.Card)
        .onChange(of: job.work.running, initial: true) { _, on in UIApplication.shared.isIdleTimerDisabled = on }
        .onDisappear { UIApplication.shared.isIdleTimerDisabled = false }
        .layer(reporting) { text in ReportDialog(kind: text) { reporting = nil } }
    }

    @ViewBuilder private func status(_ step: any ToolStep) -> some View {
        if let step = step as? ToolStepRunning { ToolProgress(work: job.work, text: tr(R.smooth_slowmo_running, Int(step.percent)), percent: Int(step.percent)) }
        else if step is ToolStepDone { BarText(job.doneText, Am.Navy) }
        else if let step = step as? ToolStepFailed { BarText(tr(R.tools_failed, step.message), Am.Accent) }
        else { BarText(job.hint, job.tooLong ? Am.Accent : Am.Navy) }
    }

    @ViewBuilder private func buttons(_ step: any ToolStep) -> some View {
        if step is ToolStepRunning {
            BigButton(tr(R.cancel), primary: false) { job.work.cancel() }
        } else if step is ToolStepDone {
            BigButton(tr(R.smooth_slowmo_again), primary: false, enabled: !job.applying, action: job.again)
            BigButton(tr(R.smooth_slowmo_apply), icon: HomeIcons.shared.Slowmo, enabled: !job.applying, action: job.applyNow)
        } else if let failed = step as? ToolStepFailed {
            BigButton(job.startLabel, icon: HomeIcons.shared.Slowmo, enabled: job.canStart, action: job.generate)
            BigButton(tr(R.report_button), primary: false) { reporting = tr(R.tools_failed, failed.message) }
        } else {
            BigButton(job.startLabel, icon: HomeIcons.shared.Slowmo, enabled: job.canStart, action: job.generate)
        }
    }
}

private struct SlowmoModelGate: View {
    let job: SlowmoJob

    var body: some View {
        if let model = job.gatePicked { downloading(model) } else { choosing }
    }

    private var choosing: some View {
        AppDialog(cancel: job.cancel, title: { Text(verbatim: tr(R.smooth_slowmo_get_title)) }, content: {
            VStack(spacing: 10) {
                label(tr(R.smooth_slowmo_get_choice, tr(R.smooth_slowmo)), 15, Am.HomeInk).wide(.leading)
                ModelChoice(job: job, model: SlowmoModel.fast, about: R.smooth_slowmo_get_standard)
                ModelChoice(job: job, model: SlowmoModel.best, about: R.smooth_slowmo_get_pro)
                ModelChoice(job: job, model: SlowmoModel.quick, about: SlowmoModel.quick.about)
            }
        }, buttons: { DialogPill(tr(R.cancel), primary: false, action: job.cancel) })
    }

    private func downloading(_ model: SlowmoModel) -> some View {
        let shown = Double(min(max(job.gateFraction, 0), 1))
        let total = model.aiModel.bytes
        return AppDialog(title: { Text(verbatim: tr(R.smooth_slowmo_downloading, tr(model.title))) }, content: {
            VStack(spacing: 8) {
                if let problem = job.gateFailed {
                    label(problem, 14, Am.Accent).lineSpacing(2.3).wide(.leading)
                } else {
                    ProgressLine(value: shown).frame(height: 8).background(Am.HomeLine, in: Capsule()).clipShape(Capsule())
                    HStack {
                        label(tr(R.update_progress, ExportOptionsKt.formatBytes(bytes: Int64(Double(total) * shown)), ExportOptionsKt.formatBytes(bytes: total)), 13, Am.HomeMid).lineLimit(1)
                        Spacer(minLength: 0)
                        label("\(Int((shown * 100).rounded()))%", 14, Am.Navy, .medium)
                    }
                }
            }
        }, buttons: {
            if job.gateFailed != nil {
                DialogPill(tr(R.cancel), primary: false, action: job.gateStop)
                DialogPill(tr(R.aibrowser_retry)) { job.gateGet(model: model) }
            } else {
                DialogPill(tr(R.cancel), primary: false, action: job.gateStop)
            }
        })
    }
}

private struct ModelChoice: View {
    let job: SlowmoJob
    let model: SlowmoModel
    let about: Int32

    var body: some View {
        Press(scale: 0.98, action: { job.gateGet(model: model) }) {
            VStack(alignment: .leading, spacing: 2) {
                HStack(spacing: 8) {
                    label(job.modelName(model: model), 16, Am.Navy, .bold).lineLimit(1).wide(.leading)
                    label(job.modelBytes(model: model), 13, Am.HomeMid)
                }
                label(tr(about), 13, Am.HomeDim).lineSpacing(1.5).fixedSize(horizontal: false, vertical: true).wide(.leading)
            }
            .padding(.horizontal, 14).padding(.vertical, 12).overlay { RoundedRectangle(cornerRadius: 14, style: .continuous).strokeBorder(Am.HomeLine, lineWidth: 1.5) }
        }
    }
}
