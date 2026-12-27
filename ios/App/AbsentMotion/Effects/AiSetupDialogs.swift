import AmApp
import SwiftUI

struct AiCutoutDialog: View {
    let ai: AiTools
    let scene: Scene
    @State private var picture: UIImage?
    @State private var showSecondary = false

    var body: some View {
        if let layer = ai.cutoutSetup {
            let info = AiDialogSupport.shared.cutoutInfo(layer: layer, scene: scene)
            let needDownload = ai.cutoutQuality == CutoutQuality.best && !info.bestInstalled
            DarkDialog(title: tr(R.ai_remove_background), cancel: { ai.cutoutSetup = nil }, content: {
                SubjectPicker(picture: picture, turn: info.turn, taps: ai.subject, hint: tr(R.subject_hint_photo)) { ai.subject = $0 }
                if BestCutout.shared.offered { quality(info) }
                if info.cutBefore { DialogPill(tr(R.cutout_fix), primary: false, editor: true) { ai.fixCutout(id: layer.id) }.frame(maxWidth: .infinity).padding(.top, 10) }
            }, buttons: {
                DialogPill(tr(R.cancel), primary: false, editor: true) { ai.cutoutSetup = nil }
                DialogPill(tr(needDownload ? R.ai_download_and_start : R.start)) { ai.apply(action: AiAction.background, confirmed: true, target: nil, struggles: false) }
            })
            .task(id: "\(layer.id)|\(info.bestInstalled)") { ai.cutoutQuality = info.bestInstalled ? CutoutQuality.best : CutoutQuality.standard }
            .task(id: "\(info.source ?? "")|\(info.turn)") {
                picture = nil
                guard let source = info.source else { return }
                picture = (try? await AiBrowserKt.pickPicture(context: Desk.shared.context, uri: source, turn: info.turn))?.picture()
            }
        }
    }

    private func quality(_ info: CutoutSetupInfo) -> some View {
        let risk = Tier.shared.risk(feature: Feature.bestcutout)
        let downloaded = info.bestInstalled ? CutoutQuality.best : CutoutQuality.standard
        let secondary = downloaded == CutoutQuality.best ? CutoutQuality.standard : CutoutQuality.best
        let selected = ai.cutoutQuality
        let primary = selected == secondary ? secondary : downloaded
        let other = primary == downloaded ? secondary : downloaded
        return VStack(alignment: .leading, spacing: 8) {
            Press(tr(primary.title), scale: 1, action: { ai.cutoutQuality = primary }) {
                HStack(spacing: 10) {
                    Radio(on: true)
                    if risk != nil && primary == CutoutQuality.best { Icon(ExportIcons.shared.Warning, 16, Am.Warning) }
                    VStack(alignment: .leading, spacing: 0) {
                        label(tr(primary.title), 14, Am.Accent, .semibold)
                        label(tr(primary.hint, info.size), 12, Am.Caption).lineLimit(2).multilineTextAlignment(.leading)
                    }
                    Spacer(minLength: 0)
                }
                .padding(.horizontal, 12).padding(.vertical, 10).background(Am.FieldHi, in: RoundedRectangle(cornerRadius: 12, style: .continuous)).contentShape(Rectangle())
            }
            Press(tr(other.title), scale: 1, action: {
                if !showSecondary { showSecondary = true } else { ai.ask(risk: other == CutoutQuality.best ? risk : nil) { ai.cutoutQuality = other } }
            }) {
                label(tr(other.title) + (other == CutoutQuality.best && !info.bestInstalled ? " (\(info.size))" : ""), 12, Am.Caption)
                    .padding(.horizontal, 10).padding(.vertical, 7).background(Am.PanelInset, in: RoundedRectangle(cornerRadius: 10, style: .continuous)).contentShape(Rectangle())
            }
            if showSecondary {
                Press(tr(other.title), scale: 1, action: { ai.ask(risk: other == CutoutQuality.best ? risk : nil) { ai.cutoutQuality = other } }) {
                    HStack(spacing: 10) {
                        Radio(on: selected == other)
                        VStack(alignment: .leading, spacing: 0) {
                            label(tr(other.title), 13, Am.OnDark)
                            label(tr(other.hint, info.size), 11, Am.Caption).lineLimit(2).multilineTextAlignment(.leading)
                        }
                        Spacer(minLength: 0)
                    }
                    .padding(.horizontal, 12).padding(.vertical, 8).background(Am.PanelInset, in: RoundedRectangle(cornerRadius: 10, style: .continuous)).contentShape(Rectangle())
                }
            }
        }
        .padding(.top, 8)
    }
}

struct AiEnhanceDialog: View {
    let ai: AiTools
    let scene: Scene
    let sharpen: () -> Void
    @State private var help: EnhanceMode?
    @State private var estimate: String?
    @State private var cannot = false

    var body: some View {
        if let layer = ai.enhanceSetup {
            let options = ai.enhance
            let info = AiDialogSupport.shared.enhanceInfo(layer: layer, scene: scene, options: options)
            let missing = info.missing
            DarkDialog(title: tr(R.ai_enhance), cancel: { ai.enhanceSetup = nil }, content: { content(options, info) }, buttons: {
                DialogPill(tr(R.cancel), primary: false, editor: true) { ai.enhanceSetup = nil }
                DialogPill(tr(options.usesAi && missing > 0 ? R.ai_download_and_start : R.start), enabled: !options.usesAi || (info.fits && !info.tooLong && (!cannot || AiNative.shared.loaded))) {
                    if options.usesAi { ai.apply(action: AiAction.enhance, confirmed: true, target: nil, struggles: cannot) } else { ai.enhanceSetup = nil; sharpen() }
                }
            })
            .task(id: "\(layer.id)|\(options)|\(info.known)") {
                try? await AiDialogSupport.shared.enhanceEstimate(layer: layer, scene: scene, options: options) { text, hard in
                    Task { @MainActor in estimate = text; cannot = hard.boolValue }
                }
            }
        }
    }

    @ViewBuilder private func content(_ options: EnhanceOptions, _ info: EnhanceSetupInfo) -> some View {
        let modes = EnhanceMode.entries.filter { $0 != EnhanceMode.faces || PlatformFeatures.shared.aiFaces }
        AiPills(options: [false, true], selected: options.cartoon, title: { tr($0 ? R.ai_enhance_anime : R.ai_enhance_realistic) }, ask: { _, go in go() }) { ai.enhance = options.doCopy(mode: options.mode, cartoon: $0, grain: options.grain, quick: options.quick, max: options.max) }
        label(tr(options.cartoon ? R.ai_enhance_anime_hint : R.ai_enhance_realistic_hint), 12, Am.Caption).frame(maxWidth: .infinity, minHeight: 40, alignment: .topLeading).padding(.top, 4).padding(.bottom, 8)
        if info.image && PlatformFeatures.shared.desktop {
            label(tr(R.ai_enhance_quality), 14, Am.OnDark)
            AiPills(options: [false, true], selected: options.max, title: { tr($0 ? R.ai_enhance_max : R.ai_enhance_standard) }, ask: { _, go in go() }) { ai.enhance = options.doCopy(mode: options.mode, cartoon: options.cartoon, grain: options.grain, quick: options.quick, max: $0) }
            Color.clear.frame(height: 8)
        }
        VStack(spacing: 6) { ForEach(modes, id: \.name) { mode in modeRow(mode, options, info.image) } }
        if !info.image {
            ZStack { if options.mode == EnhanceMode.sharpen { EnhanceSwitch(title: tr(R.ai_enhance_quick), on: options.quick) { ai.enhance = options.doCopy(mode: options.mode, cartoon: options.cartoon, grain: options.grain, quick: $0, max: options.max) } } }
                .frame(maxWidth: .infinity, minHeight: 48)
        }
        ZStack { if options.usesAi && !options.cartoon && !options.max { EnhanceSwitch(title: tr(R.ai_enhance_grain), on: options.grain) { ai.enhance = options.doCopy(mode: options.mode, cartoon: options.cartoon, grain: $0, quick: options.quick, max: options.max) } } }
            .frame(maxWidth: .infinity, minHeight: 48)
        HStack(alignment: .top, spacing: 0) {
            if options.usesAi && info.fits && !info.tooLong && cannot { Icon(ExportIcons.shared.Warning, 16, Am.Warning).padding(.trailing, 6) }
            label(note(options, info), 12, !info.fits || info.tooLong || cannot ? Am.Warning : Am.Caption)
        }
        .frame(maxWidth: .infinity, minHeight: 40, alignment: .topLeading).padding(.top, 12)
    }

    private func note(_ options: EnhanceOptions, _ info: EnhanceSetupInfo) -> String {
        if !options.usesAi { return tr(R.ai_enhance_quick_note) }
        if !info.known { return tr(R.aibrowser_no_size) }
        let minutes = Int32(VideoBackgroundKt.MAX_MATTE_SECONDS / 60)
        if info.tooLong { return trn(P.aibrowser_too_long, minutes, "\(minutes)") }
        if !info.fits { return AiDialogSupport.shared.enhanceCap(options: options, image: info.image) }
        let first = estimate ?? tr(info.image ? R.ai_checking_device : R.ai_checking_phone)
        return info.missing > 0 ? first + "\n" + AiDialogSupport.shared.downloadText(bytes: info.missing) : first
    }

    private func modeRow(_ mode: EnhanceMode, _ options: EnhanceOptions, _ image: Bool) -> some View {
        let on = mode == options.mode
        return VStack(alignment: .leading, spacing: 0) {
            HStack(spacing: 10) {
                Press(tr(mode.title), scale: 1, action: { ai.enhance = options.doCopy(mode: mode, cartoon: options.cartoon, grain: options.grain, quick: options.quick, max: options.max) }) {
                    HStack(spacing: 10) {
                        Radio(on: on)
                        VStack(alignment: .leading, spacing: 0) {
                            label(tr(mode.title), 14, on ? Am.Accent : Am.OnDark).multilineTextAlignment(.leading)
                            label(tr(image ? mode.imageHint : mode.hint), 12, Am.Caption).multilineTextAlignment(.leading)
                        }
                        Spacer(minLength: 0)
                    }
                    .contentShape(Rectangle())
                }.accessibilityAddTraits(on ? .isSelected : [])
                Press(tr(R.export_what_is, tr(mode.title)), scale: 1, action: { help = help == mode ? nil : mode }) {
                    label("?", 12, Am.OnDark, .bold).frame(width: 20, height: 20).overlay { Circle().strokeBorder(Am.OnDark, lineWidth: 1.5) }.box(32)
                }
            }
            if help == mode { label(tr(image ? mode.imageHelp : mode.help), 12, Am.OnDark).multilineTextAlignment(.leading).padding(.top, 6) }
        }
        .padding(10).background(on ? Am.FieldHi : Am.PanelInset, in: RoundedRectangle(cornerRadius: 6, style: .continuous))
    }
}

struct EnhanceSwitch: View {
    let title: String
    let on: Bool
    let change: (Bool) -> Void

    var body: some View {
        HStack {
            label(title, 14, Am.OnDark)
            Spacer(minLength: 0)
            ThinSwitch(on, name: title, change: change)
        }
        .padding(.top, 8)
    }
}

struct RiskAskDialog: View {
    let ai: AiTools

    var body: some View {
        if let ask = ai.risk {
            let reasons = Array(NSOrderedSet(array: ask.risks.map { $0.reason.resolve(context: nil) })) as? [String] ?? []
            DarkDialog(title: tr(R.unlock_title), icon: ExportIcons.shared.Warning, cancel: { ai.risk = nil }, content: {
                label((reasons + [tr(R.unlock_text)]).joined(separator: "\n\n"), 15, Am.OnDark)
            }, buttons: {
                DialogPill(tr(R.cancel), primary: false, editor: true) { ai.risk = nil }
                DialogPill(tr(R.unlock_use_anyway)) { ai.risk = nil; ask.proceed() }
            })
        }
    }
}

struct AiProgressDialog: View {
    let ai: AiTools
    @State private var reporting = false

    var body: some View {
        ZStack {
            RiskAskDialog(ai: ai)
            if !ai.message.isEmpty {
                let action = ai.running
                let retry = ai.retry
                DarkDialog(title: title(action), cancel: action == nil ? { ai.dismiss() } : nil, content: {
                    label(ai.message, 14, Am.OnDark)
                    if action == nil && retry != nil {
                        DialogPill(tr(R.report_button), primary: false, editor: true) { reporting = true }.padding(.top, 12)
                    }
                    if action != nil { ProgressLine(value: Double(ai.progress)).padding(.top, 16) }
                }, buttons: {
                    if action == nil && retry != nil { DialogPill(tr(R.cancel), primary: false, editor: true) { ai.dismiss() } }
                    DialogPill(tr(action != nil ? R.cancel : (retry != nil ? R.aibrowser_retry : R.ok)), primary: action == nil, editor: true) {
                        if action != nil { ai.cancel() } else if let retry { ai.apply(action: retry, confirmed: false, target: nil, struggles: false) } else { ai.dismiss() }
                    }
                })
                .layer(reporting) { ReportDialog(kind: ai.message) { reporting = false } }
                .onChange(of: action != nil, initial: true) { _, running in UIApplication.shared.isIdleTimerDisabled = running }
                .onDisappear { UIApplication.shared.isIdleTimerDisabled = false }
            }
        }
    }

    private func title(_ action: AiAction?) -> String {
        guard let shown = action ?? ai.last else { return tr(R.ai) }
        return tr(shown == AiAction.smooth ? R.smooth_clip : shown.title)
    }
}

struct AiSmoothDialog: View {
    let ai: AiTools
    let scene: Scene
    @State private var help = false
    @State private var estimate: AiEstimate?
    @State private var guide: SmoothHelpText?

    var body: some View {
        ZStack {
            if let layer = ai.smoothSetup { setup(layer) }
            if help { helpDialog }
        }
    }

    private func setup(_ layer: Layer) -> some View {
        let s = ai.smoothing
        let info = AiDialogSupport.shared.smoothInfo(layer: layer, scene: scene, smoothing: s)
        let plan = info.plan
        let ai_ = s.method == FrameInterpolation.ai
        let cannot = ai_ && estimate?.verdict == AiVerdict.cannot
        let download = ai_ && AiDialogSupport.shared.smoothDownload(level: s.level)
        let flowHigh = Tier.shared.risk(feature: Feature.flowhigh)
        return DarkDialog(title: tr(R.smooth_clip), cancel: { ai.smoothSetup = nil }, info: (tr(R.export_what_is, tr(R.smooth_clip)), { help = true; Task { guide = try? await AiDialogSupport.shared.smoothHelp() } }), content: {
            label(tr(R.smooth_intro), 14, Am.OnDark)
            label(tr(R.smooth_method), 12, Am.Caption).padding(.top, 12)
            AiPills(options: FrameInterpolation.entries, selected: s.method, title: { tr($0.label) },
                  risk: { $0 == FrameInterpolation.ai ? Tier.shared.risk(feature: Feature.aismooth) : ($0 == FrameInterpolation.flow && s.level == SmoothLevel.high ? flowHigh : nil) },
                  ask: { ai.ask(risk: $0, go: $1) }) { ai.smoothing = s.doCopy(method: $0, level: s.level, blur: s.blur, blurScale: s.blurScale, slow: s.slow) }
            AiPills(options: SmoothLevel.entries, selected: s.level, enabled: s.method != FrameInterpolation.off, title: { tr($0.label) },
                  risk: { s.method == FrameInterpolation.flow && $0 == SmoothLevel.high ? flowHigh : nil }, ask: { ai.ask(risk: $0, go: $1) }) { ai.smoothing = s.doCopy(method: s.method, level: $0, blur: s.blur, blurScale: s.blurScale, slow: s.slow) }
            label(tr(R.export_motion_blur), 12, Am.Caption).padding(.top, 12)
            AiPills(options: MotionBlur.entries, selected: s.blur, title: { tr($0.label) }, ask: { _, go in go() }) { ai.smoothing = s.doCopy(method: s.method, level: s.level, blur: $0, blurScale: s.blurScale, slow: s.slow) }
            label(note(info), 12, plan == nil || info.tooLong ? Am.Warning : Am.Caption).frame(maxWidth: .infinity, minHeight: 54, alignment: .topLeading).padding(.top, 12)
            if ai_ && plan != nil && !info.tooLong {
                HStack(alignment: .top, spacing: 0) {
                    if cannot { Icon(ExportIcons.shared.Warning, 16, Am.Warning).padding(.trailing, 6) }
                    label(AiDialogSupport.shared.smoothNote(estimate: estimate, level: s.level), 12, cannot ? Am.Warning : Am.Caption)
                }
                .padding(.top, 4)
            }
        }, buttons: {
            DialogPill(tr(R.cancel), primary: false, editor: true) { ai.smoothSetup = nil }
            DialogPill(tr(download ? R.ai_download_and_start : R.start), enabled: plan != nil && !info.tooLong && (!cannot || AiNative.shared.loaded)) {
                ai.apply(action: AiAction.smooth, confirmed: true, target: nil, struggles: cannot)
            }
        })
        .task(id: "\(layer.id)|\(s.method.name)|\(s.level.name)|\(info.gmac)") {
            guard ai_, info.gmac > 0 else { estimate = nil; return }
            try? await AiDialogSupport.shared.smoothEstimate(gmac: info.gmac, level: s.level) { value in Task { @MainActor in estimate = value } }
        }
    }

    private func note(_ info: SmoothSetupInfo) -> String {
        let minutes = "\(VideoBackgroundKt.MAX_MATTE_SECONDS / 60)"
        guard let plan = info.plan else { return info.missing ? tr(R.ai_video_missing) : tr(R.smooth_nothing) }
        if info.tooLongSeconds { return tr(R.ai_clip_too_long, minutes) }
        if info.tooLong { return tr(R.smooth_too_many_frames, "\(ClipSmoothKt.MAX_SMOOTH_FRAMES)") }
        return trn(P.smooth_estimate, plan.frames, "\(plan.frames)", "\(plan.fps)", "\(plan.width)", "\(plan.height)", "\(plan.bytes / 1_000_000 + 1)")
    }

    private var helpDialog: some View {
        DarkDialog(title: tr(R.export_interpolation), cancel: { help = false }, height: 420, content: {
            if let guide {
                VStack(alignment: .leading, spacing: 10) {
                    if let speed = guide.speed { label(speed, 14, Am.OnDark, .bold) }
                    ForEach(guide.titles.indices, id: \.self) { index in
                        VStack(alignment: .leading, spacing: 0) {
                            label(guide.titles[index], 15, Am.OnDark, .bold)
                            ForEach(Array((guide.lines[index] as? [String] ?? []).enumerated()), id: \.offset) { _, line in label(line, 14, Am.OnDark) }
                        }
                    }
                }
            } else { Spinner() }
        }, buttons: {
            DialogPill(tr(R.ok)) { help = false }
        })
    }
}
