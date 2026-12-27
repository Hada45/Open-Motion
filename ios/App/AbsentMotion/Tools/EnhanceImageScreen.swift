import AmApp
import SwiftUI

struct EnhanceImageScreen: View {
    let close: () -> Void

    var body: some View { ToolHolder { work in EnhanceBody(work: work, close: close) } }
}

private struct EnhanceKey: Hashable {
    let options: EnhanceOptions
    let uri: String?
}

private struct EnhanceBody: View {
    let work: ToolWork
    let close: () -> Void
    @State private var picked: PickedMedia?
    @State private var unreadable = false
    @State private var options = ToolScreensHostKt.defaultEnhance()
    @State private var risk: RiskAsk?
    @State private var unlocked = false
    @State private var estimate: String?

    var body: some View {
        let source = picked?.source
        let fits = source.map { AiEnhanceKt.imageFits(width: $0.width, height: $0.height, options: options) } ?? false
        let missing = ToolScreensHostKt.enhanceMissingBytes(options: options)
        let download = missing > 0 ? tr(R.ai_download_once, shownBytes(missing)) : nil
        let cap = AiEnhance.shared.imageCapText(options: options)
        let note = [cap, estimate, download].compactMap { $0 }.joined(separator: "\n")
        let barNote = source != nil && !fits ? cap : [download, estimate].compactMap { $0 }.joined(separator: "\n")
        let done = work.step as? ToolStepDone
        let running = work.running
        ToolSheet(tr(R.tools_enhance_image), back: { if running { work.cancel() } else { close() } }, bottom: {
            ToolBar(work: work, hint: barNote, warn: source != nil && !fits, doneText: tr(R.compress_result), running: R.tools_enhance_running, startLabel: tr(missing > 0 ? R.ai_download_and_start : R.start), startIcon: HomeIcons.shared.Compress, canStart: fits, share: false, start: enhance)
        }, side: {
            sectionTitle(tr(R.ai_enhance))
            Chips([tr(R.ai_enhance_realistic), tr(R.ai_enhance_anime)], options.cartoon ? 1 : 0, enabled: !running) { i in work.change { options = copy(cartoon: i == 1) } }
            label(tr(options.cartoon ? R.ai_enhance_anime_hint : R.ai_enhance_realistic_hint), 14, Am.HomeDim).frame(minHeight: UIFontMetrics.default.scaledValue(for: 48), alignment: .topLeading).wide(.leading).padding(.top, 6)
            FoldedChoices(title: tr(R.smooth_slowmo_model), chosen: tr(options.mode.title)) { close in
                ForEach(EnhanceMode.entries.filter { $0 != .faces || PlatformFeatures.shared.aiFaces }, id: \.self) { mode in
                    ToolChoiceRow(title: tr(mode.title), about: tr(mode.imageHint), selected: options.mode == mode, enabled: !running) { work.change { options = copy(mode: mode) }; close() }
                }
            }
            if !options.cartoon && !options.max { ToolChoiceRow(title: tr(R.ai_enhance_grain), selected: options.grain, enabled: !running) { work.change { options = copy(grain: !options.grain) } } }
            label(note, 14, source != nil && !fits ? Am.Accent : Am.HomeDim).lineSpacing(2.3).wide(.leading).padding(.top, 12)
            Color.clear.frame(height: 24)
        }, content: {
            Color.clear.frame(height: 20)
            PickCard(picked: picked, unreadable: unreadable, enabled: !running, pick: R.tools_enhance_pick) { choose() }
            if let done, let picked {
                sectionTitle(tr(R.ai_compare))
                EnhanceCompare(images: CompareImages(before: picked.uri.description(), after: Uri.companion.fromFile(file: done.result.file).description(), beforeTurn: picked.rotation, afterTurn: 0))
            }
        })
        .task(id: EnhanceKey(options: options, uri: picked?.uri.description())) { await estimating(source, fits) }
        .layer(risk) { ask in riskDialog(ask) }
    }

    private func estimating(_ source: CompressSource?, _ fits: Bool) async {
        estimate = nil
        guard let source, fits else { return }
        try? await ToolScreensHostKt.enhanceEstimate(options: options, width: source.width, height: source.height) { text in estimate = text }
    }

    private func copy(mode: EnhanceMode? = nil, cartoon: Bool? = nil, grain: Bool? = nil) -> EnhanceOptions {
        options.doCopy(mode: mode ?? options.mode, cartoon: cartoon ?? options.cartoon, grain: grain ?? options.grain, quick: options.quick, max: options.max)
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

    private func enhance() {
        guard let picked else { return }
        if !unlocked, let warning = Tier.shared.risk(feature: Feature.aienhance) {
            risk = RiskAsk(risks: [warning]) { unlocked = true; enhance() }
            return
        }
        ToolScreensHostKt.startEnhance(work: work, media: picked, chosen: options)
    }

    private func riskDialog(_ ask: RiskAsk) -> some View {
        let reasons = Array(NSOrderedSet(array: ask.risks.map { $0.reason.resolve(context: nil) })) as? [String] ?? []
        return AppDialog(cancel: { risk = nil }, title: {
            HStack(spacing: 10) { Icon(ExportIcons.shared.Warning, 22, Am.Warning); Text(verbatim: tr(R.unlock_title)) }
        }, content: {
            ScrollView { label((reasons + [tr(R.unlock_text)]).joined(separator: "\n\n"), 15, Am.Navy).wide(.leading) }.capped(320)
        }, buttons: {
            DialogPill(tr(R.cancel), primary: false) { risk = nil }
            DialogPill(tr(R.unlock_use_anyway)) { risk = nil; ask.proceed() }
        })
    }
}
