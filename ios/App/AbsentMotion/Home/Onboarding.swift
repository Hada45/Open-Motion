import AmApp
import SwiftUI

private enum FirstStep { case language, look, check }

struct Onboarding: View {
    let app: IosAppState
    let first: FirstRun
    let done: () -> Void
    @State private var step: FirstStep?
    @State private var back = false
    @State private var leaving = false
    @Environment(\.accessibilityReduceMotion) private var still
    @Environment(\.layoutDirection) private var direction

    var body: some View {
        GeometryReader { box in
            let wide = box.size.width > box.size.height && box.size.width >= 720
            ZStack {
                switch step ?? initial {
                case .language: LanguageStep(wide: wide, onContinue: chosen).id("language").transition(glide)
                case .look: LookStep(settings: app.settings) { if app.settings.onboarding >= OnboardingKt.ONBOARDING_DONE { done() } else { go(.check) } }
                    .modifier(StepBack(on: app.settings.onboarding < OnboardingKt.ONBOARDING_DONE) { go(.language, back: true) }).id("look").transition(glide)
                case .check: Hosted(make: { PhoneCheckHost(app: app) }, stop: { $0.stop() }) { CheckStep(settings: app.settings, host: $0, wide: wide, onDone: finish) }
                    .modifier(StepBack(on: true) { go(.look, back: true) }).id("check").transition(glide)
                }
            }
            .frame(maxWidth: wide ? 1100 : 560).frame(maxWidth: .infinity).opacity(leaving ? 0 : 1)
        }
        .enterFade().background(Am.HomeBg.ignoresSafeArea())
    }

    private var glide: AnyTransition { .asymmetric(insertion: .opacity.combined(with: .offset(x: still ? 0 : back == (direction == .rightToLeft) ? 24 : -24)), removal: .opacity) }

    private func go(_ next: FirstStep, back: Bool = false) {
        self.back = back
        withAnimation(.enter) { step = next }
    }

    private var initial: FirstStep { first.step == .check ? .check : app.settings.onboarding >= OnboardingKt.ONBOARDING_LANGUAGE_CHOSEN ? .look : .language }

    private func chosen(_ language: AppLanguage) {
        let next = { app.settings.onboarding = OnboardingKt.ONBOARDING_LANGUAGE_CHOSEN; go(app.settings.lookChosen ? .check : .look); I18nKt.applyLanguage(context: Desk.shared.context, language: language) }
        if language == I18nKt.currentLanguage(context: Desk.shared.context) { next() } else { withAnimation(.leave) { leaving = true } completion: { next() } }
    }

    private func finish() {
        app.settings.chooseUpdates(on: app.settings.checkUpdates)
        app.settings.onboarding = OnboardingKt.ONBOARDING_DONE
        done()
    }
}

private struct StepBack: ViewModifier {
    let on: Bool
    let back: () -> Void

    func body(content: Content) -> some View { if on { content.modifier(SwipeBack(back: back)) } else { content } }
}

private struct FirstHeading: View {
    let text: String
    var side: CGFloat = 20
    var body: some View { label(text, 24, Am.Navy, .bold).lineSpacing(4).wide(.leading).padding(EdgeInsets(top: 28, leading: side, bottom: 10, trailing: side)).accessibilityAddTraits(.isHeader) }
}

private struct FirstFooter<Content: View>: View {
    @ViewBuilder let content: () -> Content
    var body: some View { VStack(spacing: 0, content: content).padding(EdgeInsets(top: 8, leading: 16, bottom: 12, trailing: 16)) }
}

private struct ContinueButton: View {
    var text = tr(R.action_continue)
    var enabled = true
    let action: () -> Void

    var body: some View {
        Press(text, enabled: enabled, scale: 0.98, action: action) {
            label(text, 16, Am.OnNavy, .medium).lineLimit(1).wide().frame(height: 52).background(Am.Navy, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
        }
    }
}

private struct FirstNote: View {
    var body: some View { label(tr(R.onboarding_language_later), 13, Am.HomeMid).multilineTextAlignment(.center).wide().padding(.bottom, 10) }
}

private struct CheckStep: View {
    let settings: AppSettings
    let host: PhoneCheckHost
    let wide: Bool
    let onDone: () -> Void

    var body: some View {
        let layout = wide ? AnyLayout(HStackLayout(spacing: 0)) : AnyLayout(VStackLayout(spacing: 0))
        layout {
            ScrollView {
                VStack(alignment: .leading, spacing: 0) {
                    FirstHeading(text: tr(R.onboarding_check_title))
                    label(tr(R.onboarding_check_body), 15, Am.HomeInk).lineSpacing(3).padding(.horizontal, 20)
                    results.padding(.top, 20)
                    if host.failed { label(tr(R.onboarding_check_failed), 14, Am.HomeInk).lineSpacing(3).padding(.horizontal, 20).padding(.top, 12) }
                }
                .multilineTextAlignment(.leading).padding(.bottom, 16)
            }
            .scrollBounceBehavior(.basedOnSize).fill()
            FirstFooter {
                HStack(spacing: 8) {
                    VStack(alignment: .leading, spacing: 2) {
                        label(tr(R.update_check_on_open), 15, Am.HomeInk, .medium)
                        label(tr(R.update_check_note), 13, Am.HomeMid)
                    }
                    .multilineTextAlignment(.leading).wide(.leading)
                    ThinSwitch(settings.checkUpdates, tint: Am.HomeAccent, name: tr(R.update_check_on_open)) { settings.chooseUpdates(on: $0) }
                }
                .padding(EdgeInsets(top: 12, leading: 16, bottom: 12, trailing: 8)).background(Am.Card, in: RoundedRectangle(cornerRadius: 12, style: .continuous)).padding(.bottom, 10)
                if host.finished { ContinueButton(action: onDone) }
                else { ContinueButton(text: tr(host.running ? R.onboarding_check_running : R.onboarding_check_run), enabled: !host.running) { host.run() } }
                Press(tr(R.action_skip), enabled: !host.finished, scale: 0.98, action: onDone) { label(tr(R.action_skip), 16, Am.Navy, .medium).wide().frame(height: 48) }.opacity(host.finished ? 0 : 1)
            }
            .frame(maxWidth: wide ? .infinity : nil)
        }
    }

    private var results: some View {
        VStack(alignment: .leading, spacing: 0) {
            ProgressLine(value: Double(host.progress)).opacity(host.running ? 1 : 0).padding(.bottom, 8)
            label(tr(R.onboarding_check_formats), 13, Am.HomeMid, .medium)
            ForEach(host.formats, id: \.first) { row in
                HStack {
                    label(row.first as String? ?? "", 15, Am.HomeInk, .medium).wide(.leading)
                    label(row.second as String? ?? "\u{2013}", 14, row.second == nil ? Am.HomeMid : Am.HomeInk).multilineTextAlignment(.trailing)
                }
                .padding(.vertical, 6).accessibilityElement(children: .combine)
            }
            label(tr(R.onboarding_check_speed), 13, Am.HomeMid, .medium).padding(.top, 14)
            label(host.speed?.first.map { tr($0.int32Value) } ?? "\u{2013}", 18, host.speed == nil ? Am.HomeMid : Am.Navy, .bold)
            if let note = host.speed?.second { label(tr(note.int32Value), 14, Am.HomeInk).lineSpacing(3).padding(.top, 2) }
        }
        .padding(16).wide(.leading).background(Am.Card, in: RoundedRectangle(cornerRadius: 14, style: .continuous)).padding(.horizontal, 16)
    }
}

struct LookStep: View {
    let settings: AppSettings
    let onContinue: () -> Void

    var body: some View {
        GeometryReader { room in
            let form = OnboardingKt.lookForm(), beside = room.size.height < 440 && room.size.width > room.size.height
            if beside {
                HStack(spacing: 0) {
                    VStack(spacing: 0) { heading; Spacer(minLength: 0); footer }.frame(width: room.size.width * 0.43)
                    LookChoices(settings: settings, form: form, width: room.size.width * 0.57 - 32).padding(16)
                }
                .fill()
            } else {
                let width = min(room.size.width, 760)
                let group = VStack(spacing: 0) { heading; LookChoices(settings: settings, form: form, width: width - 32).padding(.horizontal, 16).padding(.vertical, 18) }
                VStack(spacing: 0) {
                    Group { if LookChoices.rows(width - 32) { ViewThatFits(in: .vertical) { group; ScrollView { group } } } else { group } }.frame(maxHeight: form == .phone ? .infinity : nil)
                    footer
                }
                .frame(maxWidth: width).fill()
            }
        }
    }

    private var heading: some View { FirstHeading(text: tr(R.theme_select), side: 16) }

    private var footer: some View {
        FirstFooter {
            FirstNote()
            ContinueButton { settings.lookChosen = true; onContinue() }
        }
    }
}

struct LookChoices: View {
    let settings: AppSettings
    let form: LookForm
    let width: CGFloat

    private static var names: [String] { [tr(R.theme_system), tr(R.theme_light), tr(R.theme_dark)] }

    private static var widest: CGFloat { names.flatMap { $0.split(separator: " ") }.filter { $0 < "\u{0E00}" }.map { (String($0) as NSString).size(withAttributes: [.font: UiType.ui(15, .medium)]).width }.max() ?? 1 }

    static func rows(_ width: CGFloat) -> Bool { width < UIFontMetrics.default.scaledValue(for: 270) || (width - 36) / 3 < widest * 0.6 }

    var body: some View {
        let rows = LookChoices.rows(width), gap: CGFloat = form == .phone ? 12 : 18, names = LookChoices.names
        let letters = 15 * min(1, max(0.4, ((rows ? width - 144 : (width - gap * 2) / 3) - 1) / LookChoices.widest))
        let layout = rows ? AnyLayout(VStackLayout(spacing: 16)) : AnyLayout(HStackLayout(alignment: .top, spacing: gap))
        layout {
            LookChoice(settings: settings, form: form, id: Themes.shared.SYSTEM, name: names[0], letters: letters, row: rows, picture: { $0.drawSystemLook(form: form, light: Palette.companion.AbsentMotion, dark: Palette.companion.Dark, floating: !settings.classicBar, mac: nil) })
            LookChoice(settings: settings, form: form, id: "AbsentMotion", name: names[1], letters: letters, row: rows, picture: { $0.drawLook(form: form, p: Palette.companion.AbsentMotion, floating: !settings.classicBar, mac: nil) })
            LookChoice(settings: settings, form: form, id: "Dark", name: names[2], letters: letters, row: rows, picture: { $0.drawLook(form: form, p: Palette.companion.Dark, floating: !settings.classicBar, mac: nil) })
        }
    }
}

private struct LookChoice: View {
    let settings: AppSettings
    let form: LookForm
    let id: String
    let name: String
    let letters: CGFloat
    let row: Bool
    let picture: (DrawScope) -> Void
    @Environment(\.layoutDirection) private var direction

    var body: some View {
        let chosen = settings.theme == id
        Press(name, scale: 0.98, action: { if !chosen { settings.theme = id } }) {
            if row {
                HStack(spacing: 14) {
                    sketch(chosen).frame(width: 96, height: 72)
                    title(chosen).multilineTextAlignment(.leading).wide(.leading)
                    mark(chosen)
                }
            } else {
                VStack(spacing: 0) {
                    sketch(chosen).aspectRatio(CGFloat(form.ratio), contentMode: .fit)
                    mark(chosen).padding(.top, 14)
                    title(chosen).multilineTextAlignment(.center).wide().padding(.top, 6)
                }
            }
        }
        .accessibilityAddTraits(chosen ? .isSelected : []).animation(.fast, value: chosen)
    }

    private func title(_ chosen: Bool) -> some View { label(name, letters, chosen ? Am.HomeInk : Am.HomeMid, .medium).lineLimit(2, reservesSpace: !row).minimumScaleFactor(0.6) }

    private func sketch(_ chosen: Bool) -> some View {
        Drawing(paint: picture).scaleEffect(x: direction == .rightToLeft ? -1 : 1).modifier(PictureFrame())
            .background { RoundedRectangle(cornerRadius: 12, style: .continuous).fill(Am.HomeBg).shadow(color: .black.opacity(0.18), radius: 3, y: 1) }
            .overlay { RoundedRectangle(cornerRadius: 17, style: .continuous).inset(by: -5.25).stroke(Am.HomeAccent, lineWidth: 2.5).opacity(chosen ? 1 : 0) }
            .accessibilityHidden(true)
    }

    private func mark(_ chosen: Bool) -> some View {
        ZStack {
            Circle().strokeBorder(Am.HomeFaint, lineWidth: 1.5)
            Circle().fill(Am.HomeAccent).overlay { Icon(PanelIcons.shared.Check, 13, Am.OnNavy) }.opacity(chosen ? 1 : 0)
        }
        .box(20)
    }
}

private struct PictureFrame: ViewModifier {
    func body(content: Content) -> some View {
        content.padding(0.5).clipShape(RoundedRectangle(cornerRadius: 11.5, style: .continuous)).overlay { RoundedRectangle(cornerRadius: 12, style: .continuous).strokeBorder(Am.HomeLine, lineWidth: 1) }
    }
}

struct SystemLook: View {
    let settings: AppSettings

    var body: some View {
        let chosen = settings.theme == Themes.shared.SYSTEM
        let shape = RoundedRectangle(cornerRadius: 16, style: .continuous)
        Press(tr(R.theme_system), scale: 0.98, action: { if !chosen { settings.theme = Themes.shared.SYSTEM } }) {
            HStack {
                label(tr(R.theme_system), 16, Am.HomeInk, .medium).wide(.leading)
                ZStack { if chosen { Icon(PanelIcons.shared.Check, 20, Am.HomeAccent) } }.box(20)
            }
            .padding(.horizontal, 14).padding(.vertical, 10).frame(minHeight: 56).overlay { shape.strokeBorder(chosen ? Am.HomeAccent : Am.HomeLine, lineWidth: 2) }.clipShape(shape)
        }
        .accessibilityAddTraits(chosen ? .isSelected : [])
    }
}

struct LookCard: View {
    let settings: AppSettings
    let id: String
    let palette: Palette
    let text: String
    var delete: (() -> Void)?

    var body: some View {
        let chosen = settings.theme == id, form = OnboardingKt.lookForm()
        let shape = RoundedRectangle(cornerRadius: 16, style: .continuous)
        Press(text, scale: 0.98, action: { if !chosen { settings.theme = id } }) {
            VStack(spacing: 10) {
                Drawing { $0.drawLook(form: form, p: palette, floating: !settings.classicBar, mac: nil) }.aspectRatio(CGFloat(form.ratio), contentMode: .fit).modifier(PictureFrame())
                    .frame(maxWidth: form == .phone ? 80 : nil).accessibilityHidden(true)
                HStack(spacing: 2) {
                    label(text, 16, Am.HomeInk, .medium).lineLimit(1).minimumScaleFactor(0.8).wide(.leading)
                    ZStack { if chosen { Icon(PanelIcons.shared.Check, 20, Am.HomeAccent) } }.box(20)
                    if delete != nil { Color.clear.box(30) }
                }
                .frame(minHeight: 32)
            }
            .padding(10).overlay { shape.strokeBorder(chosen ? Am.HomeAccent : Am.HomeLine, lineWidth: 2) }.clipShape(shape)
        }
        .accessibilityAddTraits(chosen ? .isSelected : [])
        .overlay(alignment: .bottomTrailing) {
            if let delete { Press(tr(R.settings_delete_model_title, text), scale: 0.9, action: delete) { Icon(HomeIcons.shared.Delete, 20, Am.HomeMid).box(44).contentShape(Rectangle()) } }
        }
    }
}

private struct LanguageStep: View {
    let wide: Bool
    let onContinue: (AppLanguage) -> Void
    @State private var chosen = I18nKt.currentLanguage(context: Desk.shared.context)
    private let top = I18nKt.currentLanguage(context: Desk.shared.context)

    var body: some View {
        VStack(spacing: 0) {
            FirstHeading(text: tr(R.onboarding_language_title))
            LanguageList(top: top, chosen: chosen, columns: wide ? 2 : 1, inset: wide ? 24 : 16) { chosen = $0 }
            FirstFooter {
                FirstNote()
                ContinueButton { onContinue(chosen) }
            }
        }
    }
}

struct LanguageDialog: View {
    let close: () -> Void
    private let current = I18nKt.currentLanguage(context: Desk.shared.context)

    var body: some View {
        Page(tr(R.settings_language), closing: true, scrolls: false, back: close) {
            LanguageList(top: current, chosen: current, columns: 1, inset: 16) { language in
                close()
                if language != current { I18nKt.applyLanguage(context: Desk.shared.context, language: language) }
            }
        }
    }
}

private struct LanguageList: View {
    let top: AppLanguage
    let chosen: AppLanguage
    let columns: Int
    let inset: CGFloat
    let pick: (AppLanguage) -> Void
    @State private var rows = SettingsHostKt.languageRows()

    var body: some View {
        let others = Array(rows.dropFirst())
        ScrollView {
            VStack(alignment: .leading, spacing: 8) {
                if let first = rows.first { LanguageChoice(row: first, chosen: first.language == chosen) { pick(first.language) } }
                label(tr(R.onboarding_language_others), 13, Am.HomeMid, .medium).padding(.horizontal, 4).padding(.top, 12).accessibilityAddTraits(.isHeader)
                ForEach(Array(stride(from: 0, to: others.count, by: columns)), id: \.self) { start in
                    HStack(spacing: 12) {
                        ForEach(others[start..<min(start + columns, others.count)], id: \.language.tag) { row in LanguageChoice(row: row, chosen: row.language == chosen) { pick(row.language) } }
                        if start + columns > others.count { Color.clear.frame(height: 0) }
                    }
                }
            }
            .padding(EdgeInsets(top: 10, leading: inset, bottom: 12, trailing: inset))
        }
        .fill()
    }
}

private struct LanguageChoice: View {
    let row: LanguageRow
    let chosen: Bool
    let action: () -> Void

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: 12, style: .continuous)
        Press(row.name, scale: 0.98, action: action) {
            HStack {
                VStack(alignment: .leading, spacing: 0) {
                    label(row.name, 17, Am.HomeInk, .medium).lineLimit(1)
                    if let local = row.local { label(local, 13, Am.HomeMid).lineLimit(1) }
                }
                .wide(.leading)
                ZStack { if chosen { Icon(PanelIcons.shared.Check, 24, Am.Navy) } }.box(24)
            }
            .padding(.horizontal, 16).frame(minHeight: 62).background(Am.Card, in: shape).overlay { shape.strokeBorder(chosen ? Am.Navy : .clear, lineWidth: 2) }
        }
        .accessibilityAddTraits(chosen ? .isSelected : [])
    }
}
