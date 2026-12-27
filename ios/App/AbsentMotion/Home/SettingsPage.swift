import AmApp
import SwiftUI

struct SettingsPage: View {
    let settings: AppSettings
    let restored: () -> Void
    let close: () -> Void
    @State private var open: SettingsSection? = HomeChrome.shared.settingsSection
    @State private var about = false
    @State private var help = false
    @State private var crashLogs = false
    @State private var language = false
    @State private var demoNote = false
    @State private var whatsNew = false
    @State private var tools = false
    @State private var quick = false
    @State private var export = false

    var body: some View {
        PhoneScreen(width: 640, back: back) {
            Hosted(make: { SettingsHost(settings: settings) }, start: { $0.start() }, stop: { $0.stop() }) { host in
                ZStack {
                    SettingsMain(settings: settings, choose: choose, whatsNew: { whatsNew = true }, about: { about = true }, crashLogs: { crashLogs = true }, close: close).opacity(open == nil ? 1 : 0).allowsHitTesting(open == nil)
                    if let open { SettingsSectionPage(section: open, settings: settings, host: host, restored: restored, help: { help = true }, demo: { demoNote = true }, tools: { tools = true }, quick: { quick = true }, export: { export = true }) { self.open = nil }.modalPage().transition(.move(edge: .trailing).combined(with: .opacity)) }
                }
                .animation(.slide, value: open)
            }
            .fill().background(Am.HomeBg.ignoresSafeArea()).environment(\.bubble, true)
        }
        .onAppear { if let asked = HomeChrome.shared.settingsSection { open = asked; HomeChrome.shared.settingsSection = nil } }
        .layer(language) { LanguageDialog { language = false } }
        .layer(tools) { CustomizeToolsSheet(settings: settings) { tools = false } }
        .layer(quick) { CustomizeQuickSheet(settings: settings) { quick = false } }
        .layer(export) { CustomizeExportSheet(settings: settings) { export = false } }
        .layer(help) { HelpScreen(page: "index.html") { help = false } }
        .layer(about) { AboutScreen(settings: settings) { about = false } }
        .layer(crashLogs) { CrashLogsScreen { crashLogs = false } }
        .layer(whatsNew) { CurrentNotes(settings: settings) { whatsNew = false } }
        .layer(demoNote) { AppDialog(tr(R.demo_mode_is_on), tr(R.the_media_picker_lists_only_albums), cancel: { demoNote = false }) { DialogPill(tr(R.ok)) { demoNote = false } } }
    }

    private func back() { if open != nil { open = nil } else { close() } }

    private func choose(_ section: SettingsSection) {
        switch section {
        case .tools: tools = true
        case .language: language = true
        default: open = section
        }
    }
}

struct SettingsBadge: View {
    let name: String
    let tint: Color
    let size: CGFloat

    var body: some View {
        RoundedRectangle(cornerRadius: size * 0.3, style: .continuous).fill(tint.opacity(0.14)).box(size)
            .overlay { Icon(SettingsPageKt.icon(name: name), size * 0.52, tint) }.accessibilityHidden(true)
    }
}

struct SettingsChevron: View {
    var body: some View { Icon(SettingsPageKt.icon(name: "chev"), 18, Am.HomeMid).accessibilityHidden(true) }
}

struct BubbleDivider: View {
    var body: some View { Am.HomeLine.opacity(0.65).frame(height: 1).padding(.leading, 66).padding(.trailing, 16) }
}

struct SettingsHeader: View {
    let title: String
    let back: () -> Void

    var body: some View { PageBar(title: title, back: back, trailing: { EmptyView() }) }
}

struct SettingsMain: View {
    let settings: AppSettings
    let choose: (SettingsSection) -> Void
    let whatsNew: () -> Void
    let about: () -> Void
    let crashLogs: () -> Void
    let close: () -> Void
    @State private var links = ReportLinks.companion.stored(context: Desk.shared.context)
    @Environment(\.openURL) private var openURL

    private let primary: [SettingsSection] = [.editor, .playback, .projects, .ai, .backup, .tools, .language, .help, .advanced]

    var body: some View {
        VStack(spacing: 0) {
            SettingsHeader(title: tr(R.settings), back: close)
            ScrollView {
                VStack(spacing: 14) {
                    MainAppCard(settings: settings, whatsNew: whatsNew).enterFade(rise: 24)
                    SettingsWideTile(section: .customization) { choose(.customization) }.enterFade(rise: 24, delay: 0.025)
                    SettingsBubble { ForEach(Array(primary.enumerated()), id: \.offset) { i, section in
                        if i > 0 { BubbleDivider() }
                        SectionRow(section: section) { choose(section) }
                    } }.enterFade(rise: 24, delay: 0.05)
                    label(tr(R.settings_section_support), 13, Am.HomeDim, .semibold).wide(.leading).padding(.leading, 8).padding(.top, 4).accessibilityAddTraits(.isHeader).enterFade(rise: 24, delay: 0.075)
                    support.enterFade(rise: 24, delay: 0.1)
                }
                .padding(.horizontal, 16).padding(.top, 8).padding(.bottom, 28)
            }
        }
        .modifier(FreshLinks(links: $links))
    }

    private var support: some View {
        SettingsBubble {
            SupportRow(name: "flag", text: tr(R.settings_report_issue), tint: Color(argb: Int32(bitPattern: 0xFFE5484D))) { openLink(links.form, openURL) }
            BubbleDivider()
            SupportRow(name: "bulb", text: tr(R.settings_suggest_feature), tint: Color(argb: Int32(bitPattern: 0xFFE0A100))) { openLink(links.feature, openURL) }
            BubbleDivider()
            SupportRow(name: "chat", text: tr(R.join_discord), tint: Color(argb: Int32(bitPattern: 0xFF5865F2))) { openLink(links.discord, openURL) }
            BubbleDivider()
            SupportRow(name: "alert", text: tr(R.crash_logs), tint: Color(argb: Int32(bitPattern: 0xFF8A8F98)), action: crashLogs)
            BubbleDivider()
            SupportRow(name: "info", text: tr(R.settings_about), tint: Color(argb: Int32(bitPattern: 0xFF8A8F98)), value: IosPlatformKt.appVersion().trimmingCharacters(in: .whitespacesAndNewlines), action: about)
        }
    }
}

struct SupportRow: View {
    let name: String
    let text: String
    let tint: Color
    var value: String?
    let action: () -> Void

    var body: some View {
        Press(text, scale: 0.98, action: action) {
            HStack(spacing: 14) {
                SettingsBadge(name: name, tint: tint, size: 34)
                label(text, 15, Am.HomeInk, .medium).wide(.leading).multilineTextAlignment(.leading)
                if let value, !value.isEmpty { label(value, 13, Am.HomeDim).padding(.trailing, -8) }
                SettingsChevron()
            }
            .padding(.horizontal, 16).padding(.vertical, 12).frame(minHeight: 54)
        }
    }
}

struct SectionRow: View {
    let section: SettingsSection
    let action: () -> Void

    var body: some View {
        Press(tr(section.title), scale: 0.98, action: action) {
            HStack(spacing: 14) {
                SettingsBadge(name: section.icon, tint: Color(section.tint), size: 34)
                VStack(alignment: .leading, spacing: 0) {
                    label(tr(section.title), 15, Am.HomeInk, .medium).lineLimit(1)
                    if section == .language { label(I18nKt.currentLanguage(context: Desk.shared.context).nativeName, 12, Am.HomeDim).lineLimit(1) }
                }
                .wide(.leading)
                SettingsChevron()
            }
            .padding(.horizontal, 16).padding(.vertical, 12).frame(minHeight: 56)
        }
    }
}

struct SettingsWideTile: View {
    let section: SettingsSection
    let action: () -> Void

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: 22, style: .continuous)
        Press(tr(section.title), scale: 0.97, action: action) {
            HStack(spacing: 14) {
                SettingsBadge(name: section.icon, tint: Color(section.tint), size: 40)
                VStack(alignment: .leading, spacing: 0) {
                    label(tr(section.title), 16, Am.HomeInk, .semibold).lineLimit(1)
                    label(tr(section.summary), 13, Am.HomeDim).lineLimit(2).multilineTextAlignment(.leading)
                }
                .wide(.leading)
                HStack(spacing: -6) {
                    ForEach(Array([Am.Accent, Am.HomeAccent, Am.Navy, Am.TopBar].enumerated()), id: \.offset) { _, color in
                        Circle().fill(color).box(18).overlay { Circle().strokeBorder(Am.Card, lineWidth: 2) }
                    }
                }
                .padding(.trailing, 6).accessibilityHidden(true)
                SettingsChevron()
            }
            .padding(16).background(Am.Card, in: shape).overlay { shape.strokeBorder(Am.HomeLine.opacity(0.45), lineWidth: 1) }
        }
    }
}

struct MainAppCard: View {
    let settings: AppSettings
    let whatsNew: () -> Void
    @Environment(\.layoutDirection) private var direction
    private let notes = WhatsNewNotes.shared.currentName(context: Desk.shared.context) != nil

    var body: some View {
        let version = IosPlatformKt.appVersion().trimmingCharacters(in: .whitespacesAndNewlines)
        VStack(spacing: 16) {
            HStack(spacing: 14) {
                AppLogo(size: 56)
                VStack(alignment: .leading, spacing: 0) {
                    label("AbsentMotion", 19, Am.HomeInk, .semibold)
                    if !version.isEmpty { label(tr(R.about_version, isolated(version, direction)), 14, Am.HomeDim) }
                }
                .wide(.leading)
            }
            HStack(spacing: 10) {
                CardButton(text: tr(R.update_check_now), primary: true, busy: Updates.shared.checking) { Updates.shared.check(context: Desk.shared.context, settings: settings, manual: true) }
                if notes { CardButton(text: tr(R.settings_whats_new), primary: false, busy: false, action: whatsNew) }
            }
        }
        .padding(16).background(Am.Card, in: RoundedRectangle(cornerRadius: 22, style: .continuous))
    }
}

struct CardButton: View {
    let text: String
    let primary: Bool
    let busy: Bool
    let action: () -> Void

    var body: some View {
        let ink = primary ? Am.OnNavy : Am.HomeInk
        Press(text, scale: 0.97, action: action) {
            ZStack {
                label(text, 15, ink, .semibold).multilineTextAlignment(.center).lineLimit(2).opacity(busy ? 0 : 1)
                if busy { Spinner(size: 18, color: ink) }
            }
            .padding(.horizontal, 10).padding(.vertical, 6).wide().frame(minHeight: 46).background(primary ? Am.Navy : Am.HomePanel, in: Capsule())
        }
    }
}

struct SettingsSectionPage: View {
    let section: SettingsSection
    let settings: AppSettings
    let host: SettingsHost
    let restored: () -> Void
    let help: () -> Void
    let demo: () -> Void
    let tools: () -> Void
    let quick: () -> Void
    let export: () -> Void
    let back: () -> Void

    var body: some View {
        VStack(spacing: 0) {
            SettingsHeader(title: tr(section.title), back: back)
            ScrollView {
                VStack(spacing: 14) {
                    HStack(spacing: 12) {
                        SettingsBadge(name: section.icon, tint: Color(section.tint), size: 38)
                        label(summary, 14, Am.HomeMid).wide(.leading).multilineTextAlignment(.leading)
                    }
                    .padding(.horizontal, 6).padding(.vertical, 2).enterFade(rise: 24)
                    rows
                }
                .padding(.horizontal, 16).padding(.top, 8).padding(.bottom, 28)
            }
            .scrollDismissesKeyboard(.interactively)
        }
    }

    private var summary: String { section == .language ? I18nKt.currentLanguage(context: Desk.shared.context).nativeName : tr(section == .playback ? R.preview_quality : section.summary) }

    @ViewBuilder private var rows: some View {
        switch section {
        case .customization:
            bubble(1, 4) { CustomizationAppearanceRows(settings: settings, host: host) }
            bubble(2, 4) { CustomizationBehaviorRows(settings: settings, host: host, tools: tools, quick: quick, export: export) }
        case .editor:
            bubble(1, 4) { EditorBehaviorRows(settings: settings) }
            bubble(2, 6) { EmojiRow(settings: settings, host: host) }
            bubble(3, 4) { EditorNewRows(settings: settings) }
        case .playback:
            bubble(1, 6) { PreviewRows(settings: settings) }
            bubble(2, 6) { ProxyRows(settings: settings, host: host) }
        case .projects:
            bubble(1, 4) { ProjectFileRows(settings: settings) }
            bubble(2, 4) { ExportFolderRows(settings: settings) }
            if !DeskLayoutKt.deskLayout { bubble(3, 4) { PrefSwitch(tr(R.settings_ask_mobile_data), settings.askMobileData) { settings.askMobileData = $0 } } }
            bubble(4, 4) {
                PrefSwitch(tr(R.settings_mute_videos_on_add), settings.muteVideosOnAdd) { settings.muteVideosOnAdd = $0 }
                PrefDivider()
                LiveLinkRow()
            }
        case .ai: bubble(1, 6) { AiRows(settings: settings, host: host) }
        case .backup: bubble(1, 6) { BackupRows(settings: settings, restored: restored) }
        case .help:
            bubble(1, 4) {
                PrefAction(tr(R.settings_help), action: help)
                PrefDivider()
                TutorialRows(settings: settings)
            }
        case .advanced: advanced
        default: EmptyView()
        }
    }

    @ViewBuilder private var advanced: some View {
        bubble(1, 4) { PrefSwitch(tr(R.update_check_on_open), settings.autoUpdateCheck) { settings.chooseUpdates(on: $0) } }
        bubble(2, 6) { PlaybackAdvancedRows(settings: settings) }
        if settings.demoModeShown || (host.gpuAvailable && host.gpuKnown) {
            bubble(3, 4) {
                DemoModeRow(settings: settings) { if $0 { demo() } }
                if settings.demoModeShown && host.gpuKnown { PrefDivider() }
                AiGpuRow(host: host)
            }
        }
    }

    private func bubble<Inside: View>(_ index: Int, _ padding: CGFloat, @ViewBuilder _ inside: @escaping () -> Inside) -> some View {
        SettingsBubble { VStack(spacing: 0, content: inside).padding(.vertical, padding) }.enterFade(rise: 24, delay: 0.025 * Double(index))
    }
}
