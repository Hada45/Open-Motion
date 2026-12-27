import AmApp
import SwiftUI

private let choiceShape = RoundedRectangle(cornerRadius: 6, style: .continuous)
private let cardShape = RoundedRectangle(cornerRadius: 14, style: .continuous)
private let swatches: [Int32] = [0xFFFFFFFF, 0xFFFFE14D, 0xFFFF9F1C, 0xFFFF4D4D, 0xFFFF5FC8, 0xFF00FFA8, 0xFF4DB8FF, 0xFF000000].map { Int32(truncatingIfNeeded: $0) }

struct CaptionsSheet: View {
    let state: EditorState
    var clipId: Int64?
    let close: () -> Void
    @Environment(\.editorScope) private var scope

    var body: some View {
        if let scope {
            Hosted(make: { CaptionsHost(state: state, clipId: clipId.map { KotlinLong(value: $0) }, scope: scope, close: close) }, start: { $0.start() }, stop: { $0.stop() }) { host in
                if !host.picking { CaptionsStage(state: state, host: host) }
            }
        }
    }
}

private struct CaptionsStage: View {
    let state: EditorState
    let host: CaptionsHost
    @Environment(\.wide) private var wide

    var body: some View {
        GeometryReader { space in
            let sub = host.subSheet
            let max = CGFloat(CaptionsSheetKt.captionSheetHeight(widthDp: Float(space.size.width), heightDp: Float(space.size.height), expanded: sub))
            let columns = wide && min(space.size.width - 48, 1100) >= 720
            SheetStage(centred: wide, width: wide ? 1100 : 560, dim: wide ? 0.6 : 0.5, close: host.scrimTap) {
                content(max: max, columns: columns)
                    .frame(height: wide ? min(space.size.height - 48, 800) : (sub ? max : nil))
            }
        }
    }

    @ViewBuilder private func content(max: CGFloat, columns: Bool) -> some View {
        let panel = Swift.min(max, 300)
        VStack(spacing: 0) {
            if host.browsing {
                FontBrowser(library: host.fonts, select: { host.setFont(name: $0) }) { host.browsing = false }
            } else if host.choosingLanguage {
                LanguageBrowser(host: host)
            } else if host.confirming {
                ConfirmScreen(host: host, minHeight: panel)
            } else if host.working {
                WorkingScreen(host: host, minHeight: panel)
            } else {
                SetupScreen(state: state, host: host, columns: columns, limit: max)
            }
        }
    }
}

private struct Choices: View {
    let options: [String]
    let chosen: Int
    let choose: (Int) -> Void

    var body: some View {
        HStack(spacing: 0) {
            ForEach(options.indices, id: \.self) { i in
                Press(options[i], scale: 1, action: { choose(i) }) {
                    label(options[i], 13, i == chosen ? Am.OnAccent : Am.OnDark).lineLimit(1).padding(.horizontal, 10).frame(maxHeight: .infinity)
                        .background(i == chosen ? Am.Accent : .clear, in: choiceShape)
                }
                .accessibilityAddTraits(i == chosen ? .isSelected : [])
            }
        }
        .padding(2).frame(height: 32).background(Am.PanelInset, in: choiceShape)
    }
}

private struct SetupScreen: View {
    let state: EditorState
    let host: CaptionsHost
    let columns: Bool
    let limit: CGFloat

    var body: some View {
        VStack(spacing: 0) {
            HStack(spacing: 0) {
                label(tr(R.auto_captions), 18, Am.OnDark, .bold).wide(.leading).accessibilityAddTraits(.isHeader)
                BarButton(ChromeIcons.shared.Close, tr(R.action_close), width: 40, height: 40, action: host.dismiss)
            }
            .frame(minHeight: 44).padding(.horizontal, 16)
            ScrollView {
                VStack(spacing: 0) {
                    if columns {
                        HStack(alignment: .top, spacing: 24) {
                            VStack(spacing: 0) { source }.wide()
                            VStack(spacing: 0) { options }.wide()
                        }
                    } else {
                        source
                        options
                    }
                    Color.clear.frame(height: 16)
                }
                .padding(.horizontal, 16)
            }
            .capped(columns ? .infinity : Swift.max(limit - 118, 120))
            footer
        }
    }

    private var source: some View {
        VStack(spacing: 0) {
            label(tr(host.locked ? R.caption_scope_clip : R.caption_intro), 13, Am.OnDarkDim).lineSpacing(2.5).wide(.leading).padding(.bottom, 12)
            VStack(spacing: 0) {
                label(tr(R.caption_source), 12, Am.OnDarkDim, .bold).wide(.leading).padding(.top, 8).padding(.bottom, 4)
                label(host.sourceTitle, 15, Am.OnDark, .medium).lineLimit(2).wide(.leading).padding(.top, 2).padding(.bottom, 6)
                if !host.locked { MediaAction(text: tr(R.caption_select_source), action: host.pick).padding(.top, 4) }
            }
            .padding(12).background(Am.Field, in: cardShape)
            Color.clear.frame(height: 10)
        }
    }

    private var options: some View {
        VStack(spacing: 0) {
            PreviewSample(host: host)
            Color.clear.frame(height: 10)
            VStack(spacing: 0) {
                MediaLine(text: tr(R.settings_language)) {
                    label(host.languageLabel, 14, Am.Accent, .semibold).lineLimit(1)
                    Icon(ChromeIcons.shared.ChevronRight, 22, Am.OnDarkDim).padding(.leading, 4)
                }
                .contentShape(Rectangle()).onTapGesture { host.choosingLanguage = true }.spoken(tr(R.settings_language), host.languageLabel) { host.choosingLanguage = true }
                if host.preciseFits { model }
            }
            .padding(.horizontal, 12).padding(.vertical, 4).background(Am.Field, in: cardShape)
            Color.clear.frame(height: 10)
            advanced
        }
    }

    private var model: some View {
        let labels = [tr(R.caption_model_standard), tr(R.caption_model_precision)].enumerated().map { host.installed[$0.offset].boolValue ? CaptionsSheetKt.modelName(label: $0.element) : $0.element }
        return VStack(alignment: .leading, spacing: 0) {
            label(tr(R.caption_model), 14, Am.OnDark)
            Color.clear.frame(height: 8)
            ScrollView(.horizontal, showsIndicators: false) { Choices(options: labels, chosen: host.style.highPrecision ? 1 : 0) { host.setPrecision(on: $0 == 1) } }
        }
        .wide(.leading).padding(.vertical, 8)
    }

    private var advanced: some View {
        let style = host.style
        return VStack(spacing: 0) {
            MediaLine(text: tr(R.caption_advanced)) { Icon(host.advancedOpen ? ChromeIcons.shared.ChevronDown : ChromeIcons.shared.ChevronRight, 22, Am.OnDark) }
                .contentShape(Rectangle()).onTapGesture { animate { host.advancedOpen.toggle() } }.spoken(tr(R.caption_advanced), on: host.advancedOpen) { animate { host.advancedOpen.toggle() } }
            if host.advancedOpen {
                VStack(spacing: 0) {
                    MediaLine(text: tr(R.caption_words_per_caption)) { MediaSteps(state: state, name: tr(R.caption_words_per_caption), value: Int(style.maxWords), range: 1...10, step: 1, unit: "") { host.setMaxWords(value: Int32($0)) } }
                    MediaLine(text: tr(R.caption_font)) {
                        label(host.fontLabel, 14, Am.OnDark).lineLimit(1).frame(maxWidth: 200, alignment: .trailing)
                        Icon(ChromeIcons.shared.ChevronRight, 22, Am.OnDark)
                    }
                    .contentShape(Rectangle()).onTapGesture { host.browsing = true }.spoken(tr(R.caption_font), host.fontLabel) { host.browsing = true }
                    MediaLine(text: tr(R.caption_size)) { MediaSteps(state: state, name: tr(R.caption_size), value: Int(style.sizePercent), range: 50...200, step: 10, unit: "%") { host.setSize(value: Int32($0)) } }
                    CaptionColours(text: tr(R.color), color: style.color, pick: { host.setColor(argb: $0) }, custom: { host.customColor(outline: false) })
                    MediaLine(text: tr(R.caption_position)) {
                        Choices(options: [tr(R.caption_position_top), tr(R.caption_position_middle), tr(R.caption_position_bottom)], chosen: Int(host.positionOrdinal)) { host.setPosition(index: Int32($0)) }
                    }
                    MediaLine(text: tr(R.caption_outline)) { ThinSwitch(style.outline, name: tr(R.caption_outline)) { host.setOutline(on: $0) } }
                    if style.outline {
                        MediaLine(text: tr(R.caption_outline_thickness)) { MediaSteps(state: state, name: tr(R.caption_outline_thickness), value: Int(style.outlineThickness), range: 0...50, step: 1, unit: "") { host.setThickness(value: Int32($0)) } }
                        CaptionColours(text: tr(R.caption_outline_color), color: style.outlineColor, pick: { host.setOutlineColor(argb: $0) }, custom: { host.customColor(outline: true) })
                    }
                }
                .padding(.bottom, 8).transition(.opacity)
            }
        }
        .padding(.horizontal, 12).background(Am.Field, in: cardShape).clipped()
    }

    private var footer: some View {
        VStack(spacing: 0) {
            if !host.message.isEmpty { label(host.message, 13, Am.Warning).lineSpacing(0.5).lineLimit(2).wide(.leading).padding(.bottom, 8) }
            HStack(spacing: 10) {
                MediaAction(text: tr(R.caption_import_srt), action: host.importSrt)
                MediaAction(text: tr(R.caption_generate), primary: true, action: host.generate)
            }
        }
        .padding(16)
    }
}

private struct CaptionColours: View {
    let text: String
    let color: Int32
    let pick: (Int32) -> Void
    let custom: () -> Void

    var body: some View {
        VStack(spacing: 0) {
            HStack {
                label(text, 14, Am.OnDark).wide(.leading)
                Press(scale: 1, action: custom) { label(tr(R.caption_custom_color), 13, Am.Accent).padding(4) }
            }
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 4) {
                    ForEach(swatches, id: \.self) { argb in
                        Press(colourText(argb), scale: 1, action: { pick(argb) }) {
                            Circle().fill(Color(argb: argb)).overlay { Circle().strokeBorder(Am.OnDarkDim, lineWidth: 1) }.padding(4).box(28)
                                .overlay { Circle().strokeBorder(argb == color ? Am.Accent : .clear, lineWidth: 2) }
                        }
                    }
                }
            }
            .padding(.top, 6)
        }
        .padding(.vertical, 6)
    }

    private func colourText(_ argb: Int32) -> String { ColorFillPanelKt.colourText(argb: argb, separator: " ") }
}

private struct PreviewSample: View {
    let host: CaptionsHost

    var body: some View {
        let style = host.style
        let spot: Alignment = host.positionOrdinal == 0 ? .top : (host.positionOrdinal == 1 ? .center : .bottom)
        Text(verbatim: tr(R.caption_preview_text)).font(.system(size: CGFloat(style.sizePercent) / 100 * 16, weight: .bold)).foregroundStyle(Color(argb: style.color))
            .shadow(color: style.outline ? Color(argb: style.outlineColor) : .clear, radius: CGFloat(style.outlineThickness) / 2)
            .multilineTextAlignment(.center).lineLimit(2).padding(8)
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: spot).frame(height: 96).background(Am.Field, in: choiceShape).clipShape(choiceShape)
    }
}

private struct LanguageBrowser: View {
    let host: CaptionsHost
    @State private var query = ""

    private var shown: [Int] {
        let q = query.trimmingCharacters(in: .whitespaces).lowercased()
        let codes = host.languageCodes, names = host.languageNames
        return codes.indices.filter { q.isEmpty || codes[$0].contains(q) || names[$0].lowercased().contains(q) }
    }

    var body: some View {
        VStack(spacing: 0) {
            HStack(spacing: 0) {
                BarButton(ChromeIcons.shared.Back, tr(R.topbar_back), width: 40, height: 40) { host.choosingLanguage = false }
                label(tr(R.settings_language), 17, Am.OnDark, .bold).wide(.leading).padding(.leading, 6).accessibilityAddTraits(.isHeader)
            }
            .frame(minHeight: 56).padding(.horizontal, 12)
            TextField("", text: $query, prompt: label(tr(R.caption_language_search), 14, Am.OnDarkDim)).font(UiType.font(14)).foregroundStyle(Am.OnDark).tint(Am.Accent)
                .autocorrectionDisabled().textInputAutocapitalization(.never)
                .padding(.horizontal, 12).padding(.vertical, 10).background(Am.Field, in: RoundedRectangle(cornerRadius: 10, style: .continuous))
                .padding(.horizontal, 16).padding(.vertical, 6)
            ScrollView {
                LazyVStack(spacing: 6) {
                    ForEach(shown, id: \.self) { i in row(host.languageCodes[i], host.languageNames[i]) }
                }
                .padding(.horizontal, 16).padding(.vertical, 6)
            }
            .fill(.top)
        }
    }

    private func row(_ code: String, _ name: String) -> some View {
        let active = code == host.style.effectiveLanguage
        return Press(scale: 1, action: { host.setLanguage(code: code) }) {
            HStack(spacing: 0) {
                label(code == "auto" ? tr(R.caption_language_auto) : name, 14, active ? Am.Accent : Am.OnDark, active ? .bold : .regular).wide(.leading)
                if active { label("✓", 14, Am.Accent, .bold) }
            }
            .padding(.horizontal, 14).padding(.vertical, 12).background(active ? Am.Accent.opacity(0.18) : Am.Field, in: RoundedRectangle(cornerRadius: 10, style: .continuous))
        }
        .accessibilityAddTraits(active ? .isSelected : [])
    }
}

private struct ConfirmScreen: View {
    let host: CaptionsHost
    let minHeight: CGFloat

    var body: some View {
        ScrollView {
            VStack(spacing: 0) {
                label(tr(R.auto_captions), 20, Am.OnDark, .bold).multilineTextAlignment(.center)
                Color.clear.frame(height: 16)
                label(host.downloadText, 14, Am.OnDark).lineSpacing(3.3).multilineTextAlignment(.center).wide()
            }
            .padding(.horizontal, 24).padding(.top, 24).frame(maxWidth: .infinity, minHeight: minHeight)
        }
        .capped(.infinity)
        HStack(spacing: 10) {
            MediaAction(text: tr(R.caption_not_now), action: host.notNow)
            MediaAction(text: tr(R.caption_download), primary: true, action: host.download)
        }
        .padding(24)
    }
}

private struct WorkingScreen: View {
    let host: CaptionsHost
    let minHeight: CGFloat

    var body: some View {
        let progress = min(max(Double(host.progress), 0), 1)
        ScrollView {
            VStack(spacing: 0) {
                Spinner(size: 48)
                Color.clear.frame(height: 24)
                label(tr(R.caption_working), 18, Am.OnDark, .bold).multilineTextAlignment(.center)
                Color.clear.frame(height: 8)
                label(host.downloading ? tr(R.caption_downloading_model) : host.status, 14, Am.OnDarkDim).multilineTextAlignment(.center).lineLimit(2).wide()
                Color.clear.frame(height: 12)
                label(tr(R.caption_progress, "\(Int((progress * 100).rounded()))"), 14, Am.OnDark)
                Color.clear.frame(height: 8)
                ProgressLine(value: progress)
                Color.clear.frame(height: 12)
                label(host.remainingText().map { tr(R.caption_remaining, $0) } ?? tr(R.caption_estimating), 13, Am.OnDarkDim).multilineTextAlignment(.center).wide()
            }
            .padding(.horizontal, 24).padding(.top, 24).frame(maxWidth: .infinity, minHeight: minHeight)
        }
        .capped(.infinity)
        MediaAction(text: tr(R.cancel), action: host.cancelJob).padding(24)
    }
}
