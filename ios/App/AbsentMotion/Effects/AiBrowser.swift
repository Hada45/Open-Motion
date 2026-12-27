import AmApp
import SwiftUI

struct AiTile: View {
    let action: AiAction
    let layer: Layer?
    let ai: AiTools

    var body: some View {
        let reason = action.unavailable(layer: layer)?.resolve(context: nil)
        VStack(spacing: 0) {
            Press(tr(action.title), enabled: reason == nil && ai.running == nil, scale: 0.93, action: { ai.apply(action: action, confirmed: false, target: nil, struggles: false) }) {
                VStack(spacing: 0) {
                    AiBackdropView(action: action).frame(width: 93, height: 93).clipShape(effectThumbShape)
                        .overlay(alignment: .topTrailing) {
                            if action == AiAction.enhance && !Tier.shared.has(feature: Feature.aienhance) { Icon(ExportIcons.shared.Warning, 16, Am.Warning).padding(5) }
                        }
                    label(tr(action.title), 8, Am.OnDark).multilineTextAlignment(.center).lineLimit(2).frame(maxWidth: .infinity, minHeight: 26, alignment: .top).padding(.top, 4)
                }
                .dimmed(reason != nil)
            }
            label(reason ?? "", 8, Am.OnDark.opacity(0.7)).multilineTextAlignment(.center).lineLimit(1).frame(maxWidth: .infinity, minHeight: 16)
        }
        .padding(5).frame(maxWidth: .infinity)
    }
}

private struct AiDialogs: View {
    let ai: AiTools
    let scene: Scene
    let sharpen: () -> Void

    var body: some View {
        ZStack {
            AiVideoDialog(ai: ai, scene: scene)
            AiNoiseDialog(ai: ai)
            AiStemsDialog(ai: ai)
            AiDepthDialog(ai: ai)
            AiCutoutDialog(ai: ai, scene: scene)
            AiRemoveDialog(tools: ai, scene: scene)
            AiEnhanceDialog(ai: ai, scene: scene, sharpen: sharpen)
            AiSmoothDialog(ai: ai, scene: scene)
            AiProgressDialog(ai: ai)
        }
    }
}

private extension AiTools {
    var asking: Bool {
        let setups = [videoSetup, noiseSetup, stemsSetup, depthSetup, cutoutSetup, removeSetup, enhanceSetup, smoothSetup]
        return risk != nil || !message.isEmpty || setups.contains { $0 != nil }
    }
}

extension View {
    func aiDialogs(_ ai: AiTools, state: EditorState, sharpen: @escaping () -> Void = {}) -> some View {
        layer(ai.asking) { AiDialogs(ai: ai, scene: state.scene, sharpen: sharpen) }
    }

    func addedEffectDialogs(_ importer: AddedEffectImport, showImport: Bool, pick: (() -> Void)? = nil) -> some View {
        let files = (showImport || importer.projectPrompt is ProjectEffectPromptMissing) && (!importer.previews.isEmpty || importer.loading != nil || importer.error != nil)
        return layer(files || importer.projectPrompt != nil || importer.removing != nil) { AddedEffectDialogs(importer: importer, showImport: showImport, pick: pick) }
    }
}

struct AiChoice: View {
    let on: Bool
    let title: String
    let hint: String
    var risk = false
    let pick: () -> Void

    var body: some View {
        Press(title, scale: 1, action: pick) {
            HStack(spacing: 10) {
                Radio(on: on)
                if risk { Icon(ExportIcons.shared.Warning, 16, Am.Warning) }
                VStack(alignment: .leading, spacing: 0) {
                    label(title, 14, on ? Am.Accent : Am.OnDark).multilineTextAlignment(.leading)
                    label(hint, 12, Am.Caption).multilineTextAlignment(.leading)
                }
                Spacer(minLength: 0)
            }
            .padding(10).background(on ? Am.FieldHi : Am.PanelInset, in: RoundedRectangle(cornerRadius: 6, style: .continuous)).contentShape(Rectangle())
        }
        .accessibilityAddTraits(on ? .isSelected : [])
    }
}

struct Radio: View {
    let on: Bool

    var body: some View {
        Circle().strokeBorder(on ? Am.Accent : Am.OnDark, lineWidth: 2).frame(width: 20, height: 20)
            .overlay { if on { Circle().fill(Am.Accent).padding(5) } }
    }
}

struct AiPills<Option: Hashable>: View {
    let options: [Option]
    let selected: Option
    var enabled = true
    let title: (Option) -> String
    var risk: (Option) -> Risk? = { _ in nil }
    let ask: (Risk?, @escaping () -> Void) -> Void
    let pick: (Option) -> Void

    var body: some View {
        HStack(spacing: 0) {
            ForEach(options, id: \.self) { option in
                let on = option == selected
                Press(title(option), enabled: enabled, scale: 1, dim: 1, action: { if !on { ask(risk(option)) { pick(option) } } }) {
                    HStack(spacing: 3) {
                        if risk(option) != nil { Icon(ExportIcons.shared.Warning, 12, Am.Warning) }
                        label(title(option), 12, on ? Am.Accent : Am.OnDark).multilineTextAlignment(.center).lineLimit(2)
                    }
                    .frame(maxWidth: .infinity, minHeight: 32).background(on ? Am.FieldHi : .clear, in: RoundedRectangle(cornerRadius: 5, style: .continuous)).padding(2).contentShape(Rectangle())
                }
                .accessibilityAddTraits(on ? .isSelected : [])
            }
        }
        .frame(minHeight: 36).background(Am.PanelInset, in: RoundedRectangle(cornerRadius: 6, style: .continuous)).dimmed(!enabled, 0.4).padding(.top, 6)
    }
}

extension AiTools {
    func decide(_ risk: Risk?, _ go: @escaping () -> Void) { ask(risk: risk, go: go) }
}

struct DarkDialog<Content: View, Buttons: View>: View {
    let title: String
    var icon: ImageVector?
    let cancel: (() -> Void)?
    var height: CGFloat = 440
    var info: (name: String, action: () -> Void)?
    @ViewBuilder let content: () -> Content
    @ViewBuilder let buttons: () -> Buttons

    var body: some View {
        AppDialog(cancel: cancel, fill: Am.Field, title: {
            HStack(spacing: 10) {
                if let icon { Icon(icon, 22, Am.Warning) }
                label(title, 19, Am.OnDark, .semibold)
                if let info { Press(info.name, scale: 1, action: info.action) { Icon(ExportIcons.shared.Help, 20, Am.Caption).box(36) } }
            }
        }, content: {
            ScrollView { VStack(alignment: .leading, spacing: 0, content: content).frame(maxWidth: .infinity, alignment: .leading) }.scrollBounceBehavior(.basedOnSize).capped(height)
        }, buttons: buttons)
    }
}

struct SubjectPicker: View {
    let picture: UIImage?
    let turn: Int32
    let taps: [KotlinPair<KotlinFloat, KotlinFloat>]
    let hint: String
    let change: ([KotlinPair<KotlinFloat, KotlinFloat>]) -> Void

    private func box(_ picture: UIImage, _ size: CGSize) -> CGRect {
        let scale = min(size.width / picture.size.width, size.height / picture.size.height)
        let w = picture.size.width * scale, h = picture.size.height * scale
        return CGRect(x: (size.width - w) / 2, y: (size.height - h) / 2, width: w, height: h)
    }

    private func spot(_ tap: KotlinPair<KotlinFloat, KotlinFloat>, _ box: CGRect) -> CGPoint {
        let view = MatteRefineKt.frameToView(u: tap.first?.floatValue ?? 0, v: tap.second?.floatValue ?? 0, turn: turn)
        return CGPoint(x: box.minX + CGFloat(view.first?.floatValue ?? 0) * box.width, y: box.minY + CGFloat(view.second?.floatValue ?? 0) * box.height)
    }

    var body: some View {
        let all = taps.isEmpty
        VStack(alignment: .leading, spacing: 0) {
            ZStack(alignment: .topLeading) {
                Am.PanelInset
                if let picture {
                    GeometryReader { space in
                        let area = box(picture, space.size)
                        ZStack(alignment: .topLeading) {
                            Image(uiImage: picture).resizable().frame(width: area.width, height: area.height).offset(x: area.minX, y: area.minY)
                            ForEach(taps.indices, id: \.self) { index in
                                let at = spot(taps[index], area)
                                ZStack { Circle().fill(Color.black.opacity(0.55)).frame(width: 21, height: 21); Circle().fill(Am.Accent).frame(width: 18, height: 18); Circle().fill(.white).frame(width: 6, height: 6) }
                                    .position(at)
                            }
                        }
                        .contentShape(Rectangle())
                        .onTapGesture { place($0, picture, area) }
                    }
                } else {
                    label(tr(R.about_loading), 12, Am.Caption).frame(maxWidth: .infinity, maxHeight: .infinity)
                }
                Press(tr(R.subject_keep_all), scale: 1, action: { change([]) }) {
                    label(tr(R.subject_keep_all), 13, all ? Am.OnAccent : .white).lineLimit(1).padding(.horizontal, 12).frame(height: 30)
                        .background(all ? Am.Accent : Color.black.opacity(0.6), in: Capsule())
                }
                .padding(6)
            }
            .frame(height: 180).rounded(6).padding(.top, 12)
            label(all ? hint : tr(R.subject_chosen), 12, Am.Caption).lineLimit(3).frame(maxWidth: .infinity, minHeight: 48, alignment: .topLeading).padding(.top, 6)
        }
    }

    private func place(_ at: CGPoint, _ picture: UIImage, _ area: CGRect) {
        guard area.contains(at) else { return }
        if let near = taps.firstIndex(where: { hypot(spot($0, area).x - at.x, spot($0, area).y - at.y) < 24 }) {
            change(taps.enumerated().filter { $0.offset != near }.map(\.element))
            return
        }
        let made = MatteRefineKt.viewToFrame(x: Float((at.x - area.minX) / area.width), y: Float((at.y - area.minY) / area.height), turn: turn)
        let pair = KotlinPair(first: made.first ?? KotlinFloat(float: 0), second: made.second ?? KotlinFloat(float: 0))
        change(Array((taps + [pair]).suffix(Int(MatteRefineKt.MAX_TAPS))))
    }
}

private func uiImage(_ made: ImageBitmap?) -> UIImage? { made?.picture() }

struct AiVideoDialog: View {
    let ai: AiTools
    let scene: Scene
    @State private var frame: UIImage?

    var body: some View {
        if let layer = ai.videoSetup {
            let info = AiDialogSupport.shared.videoInfo(layer: layer, scene: scene, side: ai.videoSide)
            let sizes = [R.aibrowser_size_small, R.aibrowser_size_medium, R.aibrowser_size_large]
            let sides = (VideoBackgroundKt.MatteSides).map { $0.int32Value }
            DarkDialog(title: tr(AiAction.video.title), cancel: { ai.videoSetup = nil }, content: {
                label(tr(R.every_frame_of_this_clip_is), 14, Am.OnDark).multilineTextAlignment(.leading)
                HStack(spacing: 0) {
                    ForEach(Array(zip(sides, sizes)), id: \.0) { side, name in
                        let on = side == ai.videoSide
                        Press(tr(R.aibrowser_size_option, tr(name), "\(side)"), scale: 1, action: { ai.videoSide = side }) {
                            label(tr(R.aibrowser_size_option, tr(name), "\(side)"), 12, on ? Am.Accent : Am.OnDark).lineLimit(1).frame(maxWidth: .infinity, minHeight: 32)
                                .background(on ? Am.FieldHi : .clear, in: RoundedRectangle(cornerRadius: 5, style: .continuous)).padding(2).contentShape(Rectangle())
                        }.accessibilityAddTraits(on ? .isSelected : [])
                    }
                }
                .frame(minHeight: 36).background(Am.PanelInset, in: RoundedRectangle(cornerRadius: 6, style: .continuous)).padding(.top, 14)
                SubjectPicker(picture: frame, turn: info.orientation, taps: ai.subject, hint: tr(R.subject_hint_video)) { ai.subject = $0 }
                label(note(info), 12, info.tooLong ? Am.Warning : Am.Caption).frame(maxWidth: .infinity, minHeight: 54, alignment: .topLeading).padding(.top, 12)
            }, buttons: {
                DialogPill(tr(R.cancel), primary: false, editor: true) { ai.videoSetup = nil }
                DialogPill(tr(R.start), enabled: !info.tooLong && !info.missingSize) { ai.apply(action: AiAction.video, confirmed: true, target: nil, struggles: false) }
            })
            .task(id: "\(layer.mediaFill?.uri ?? "")|\(layer.mediaFill?.inTime ?? 0)") {
                guard let fill = layer.mediaFill else { return }
                frame = nil
                frame = uiImage(try? await AiBrowserKt.pickFrame(context: Desk.shared.context, uri: fill.uri, timeUs: Int64(fill.inTime) * 1000))
            }
        }
    }

    private func note(_ info: VideoSetupInfo) -> String {
        let minutes = Int32(VideoBackgroundKt.MAX_MATTE_SECONDS / 60)
        if info.tooLong { return trn(P.aibrowser_too_long, minutes, "\(minutes)") }
        if info.missingSize { return tr(R.aibrowser_no_size) }
        return trn(info.long_ ? P.aibrowser_estimate_long : P.aibrowser_estimate, info.frames, "\(info.frames)", "\(info.width)", "\(info.height)", "\(info.megabytes)")
    }
}

struct AiStemsDialog: View {
    let ai: AiTools

    var body: some View {
        if ai.stemsSetup != nil {
            let missing = AiDialogSupport.shared.missingBytes(model: AiModel.soundsplit)
            DarkDialog(title: tr(AiAction.stems.title), cancel: { ai.stemsSetup = nil }, content: {
                label(tr(R.split_sound_about), 14, Am.OnDark)
                if missing > 0 { label(AiDialogSupport.shared.downloadText(bytes: missing), 12, Am.Caption).padding(.top, 8) }
            }, buttons: {
                DialogPill(tr(R.cancel), primary: false, editor: true) { ai.stemsSetup = nil }
                DialogPill(tr(missing > 0 ? R.ai_download_and_start : R.start)) { ai.apply(action: AiAction.stems, confirmed: true, target: nil, struggles: false) }
            })
        }
    }
}

struct AiDepthDialog: View {
    let ai: AiTools

    var body: some View {
        if ai.depthSetup != nil {
            let missing = AiDialogSupport.shared.missingBytes(model: AiModel.depth)
            DarkDialog(title: tr(AiAction.depth.title), cancel: { ai.depthSetup = nil }, content: {
                VStack(spacing: 6) {
                    ForEach(DepthLook.entries, id: \.name) { look in AiChoice(on: look == ai.depthLook, title: tr(look.title), hint: tr(look.hint)) { ai.depthLook = look } }
                }
                if missing > 0 { label(AiDialogSupport.shared.downloadText(bytes: missing), 12, Am.Caption).padding(.top, 8) }
            }, buttons: {
                DialogPill(tr(R.cancel), primary: false, editor: true) { ai.depthSetup = nil }
                DialogPill(tr(missing > 0 ? R.ai_download_and_start : R.start)) { ai.apply(action: AiAction.depth, confirmed: true, target: nil, struggles: false) }
            })
        }
    }
}

struct AiNoiseDialog: View {
    let ai: AiTools

    var body: some View {
        if ai.noiseSetup != nil {
            let missing = AiDialogSupport.shared.missingBytes(model: AiModel.noise)
            DarkDialog(title: tr(AiAction.noise.title), cancel: { ai.noiseSetup = nil }, content: {
                label(tr(R.ai_noise_question), 14, Am.OnDark)
                VStack(spacing: 6) {
                    ForEach(NoiseSource.entries, id: \.name) { source in AiChoice(on: source == ai.noiseSource, title: tr(source.title), hint: tr(source.hint)) { ai.noiseSource = source } }
                }
                .padding(.top, 12)
                VStack(alignment: .leading, spacing: 0) {
                    HStack { label(tr(R.audio_param_amount), 14, Am.OnDark); Spacer(); label("\(ai.noiseAmount)", 14, Am.OnDarkDim) }
                    ThinSlider(Float(ai.noiseAmount), range: 0...100) { ai.noiseAmount = Int32($0.rounded()) }.accessibilityLabel(tr(R.audio_param_amount))
                }
                .padding(.top, 8)
                HStack(spacing: 0) {
                    ForEach([(false, R.ai_noise_quality), (true, R.ai_noise_fast)], id: \.0) { fast, name in
                        let on = ai.noiseFast == fast
                        Press(tr(name), scale: 1, action: { ai.noiseFast = fast }) {
                            label(tr(name), 14, on ? Am.Accent : Am.OnDark).lineLimit(1).frame(maxWidth: .infinity, maxHeight: .infinity)
                                .background(on ? Am.FieldHi : .clear, in: RoundedRectangle(cornerRadius: 5, style: .continuous)).contentShape(Rectangle())
                        }.accessibilityAddTraits(on ? .isSelected : [])
                    }
                }
                .padding(3).frame(height: 44).background(Am.PanelInset, in: RoundedRectangle(cornerRadius: 6, style: .continuous)).padding(.top, 4)
                if missing > 0 { label(AiDialogSupport.shared.downloadText(bytes: missing), 12, Am.Caption).padding(.top, 8) }
            }, buttons: {
                DialogPill(tr(R.cancel), primary: false, editor: true) { ai.noiseSetup = nil }
                DialogPill(tr(missing > 0 ? R.ai_download_and_start : R.start)) { ai.apply(action: AiAction.noise, confirmed: true, target: nil, struggles: false) }
            })
        }
    }
}
