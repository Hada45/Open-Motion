import AmApp
import SwiftUI
import WebKit

struct AppLogo: View {
    let size: CGFloat

    var body: some View {
        RoundedRectangle(cornerRadius: size * 0.22, style: .continuous).fill(Color(argb: Int32(bitPattern: 0xFFFF5A36))).box(size)
            .overlay { Icon(AdaptiveKt.LogoMark, size, .white) }.accessibilityHidden(true)
    }
}

struct AboutScreen: View {
    let settings: AppSettings
    let close: () -> Void
    @State private var licences = false
    @State private var whatsNew = false

    var body: some View {
        ZStack {
            if licences { LicencesPage { licences = false }.transition(.move(edge: .trailing)) }
            else { AboutPage(close: close, licences: { licences = true }, whatsNew: { whatsNew = true }) }
        }
        .animation(.slide, value: licences)
        .layer(whatsNew) { CurrentNotes(settings: settings) { whatsNew = false } }
    }
}

private struct AboutPage: View {
    let close: () -> Void
    let licences: () -> Void
    let whatsNew: () -> Void
    @Environment(\.layoutDirection) private var direction
    @Environment(\.openURL) private var openURL

    var body: some View {
        let version = IosPlatformKt.appVersion()
        let notes = WhatsNewNotes.shared.currentName(context: Desk.shared.context)
        Page(tr(R.settings_about), closing: true, back: close) {
            VStack(alignment: .leading, spacing: 0) {
                HStack(spacing: 16) {
                    VStack(alignment: .leading, spacing: 2) {
                        label("AbsentMotion", 26, Am.Navy, .bold)
                        if !version.isEmpty { label(tr(Tier.shared.compatible ? R.about_version_compatible : R.about_version, isolated(version, direction)), 14, Am.HomeMid) }
                        if let notes {
                            Press(tr(R.whats_new_see, WhatsNewNotes.shared.key(versionName: version) ?? notes), scale: 0.97, action: whatsNew) {
                                label(tr(R.whats_new_see, WhatsNewNotes.shared.key(versionName: version) ?? notes), 15, Am.OnNavy, .medium).padding(.horizontal, 20).padding(.vertical, 10).frame(minHeight: 44).background(Am.Navy, in: Capsule())
                            }
                            .padding(.top, 14)
                        }
                    }
                    Spacer(minLength: 0)
                    AppLogo(size: 104)
                }
                .padding(.top, 24)
                body(tr(R.about_licence_line)).padding(.top, 20)
                body(tr(R.about_independent_note)).padding(.top, 12)
                body(tr(R.about_compatibility_note)).padding(.top, 12)
                if let note = SettingsHostKt.compatibleAboutNote() { body(note).padding(.top, 12) }
                DiscordButton().padding(.top, 20)
                Press(tr(R.open_source_licences), scale: 0.98, action: licences) {
                    HStack {
                        label(tr(R.open_source_licences), 14, Am.HomeInk).wide(.leading)
                        Icon(HomeIcons.shared.ChevronRight, 24, Am.HomeMid)
                    }
                    .padding(.leading, 15).padding(.trailing, 7).frame(height: 44).background(Am.Card, in: RoundedRectangle(cornerRadius: 7, style: .continuous))
                }
                .padding(.top, 12)
                link(tr(R.project_home_page), AboutScreenKt.HOME_PAGE).padding(.top, 24)
                link(tr(R.about_website), AboutScreenKt.WEBSITE).padding(.top, 16)
                HStack(spacing: 12) {
                    BrandButton(name: "TikTok", icon: HomeIcons.shared.TikTok, color: .black) { openLink(AboutScreenKt.TIKTOK, openURL) }
                    BrandButton(name: "YouTube", icon: HomeIcons.shared.YouTube, color: Color(argb: Int32(bitPattern: 0xFFE60000))) { openLink(AboutScreenKt.YOUTUBE, openURL) }
                }
                .padding(.vertical, 24)
            }
        }
    }

    private func body(_ text: String) -> some View { label(text, 14, Am.HomeInk).lineSpacing(4).wide(.leading).multilineTextAlignment(.leading) }

    private func link(_ text: String, _ url: String) -> some View {
        Press(text, scale: 0.98, action: { openLink(url, openURL) }) {
            VStack(alignment: .leading, spacing: 2) {
                label(text, 12, Am.HomeMid)
                label(url, 14, Am.Accent).underline()
            }
            .wide(.leading).padding(.vertical, 4)
        }
    }
}

struct DiscordButton: View {
    @State private var links = ReportLinks.companion.stored(context: Desk.shared.context)
    @Environment(\.openURL) private var openURL

    var body: some View {
        BrandButton(name: tr(R.join_discord), icon: HomeIcons.shared.Discord, color: Color(argb: Int32(bitPattern: 0xFF5865F2))) { openLink(links.discord, openURL) }
            .modifier(FreshLinks(links: $links))
    }
}

private struct BrandButton: View {
    let name: String
    let icon: ImageVector
    let color: Color
    let action: () -> Void

    var body: some View {
        Press(name, scale: 0.98, action: action) {
            HStack(spacing: 10) {
                Icon(icon, 26, .white)
                label(name, 16, .white, .bold)
            }
            .wide().frame(height: 52).background(color, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
        }
    }
}

private struct LicencesPage: View {
    let back: () -> Void
    @State private var parts: [LicencePart]?

    var body: some View {
        Page(tr(R.open_source_licences), scrolls: false, back: back) {
            if let parts, !parts.isEmpty {
                ScrollView {
                    LazyVStack(alignment: .leading, spacing: 0) {
                        ForEach(Array(parts.enumerated()), id: \.offset) { _, part in row(part) }
                    }
                    .padding(.horizontal, 16).padding(.vertical, 12)
                }
            } else {
                label(tr(parts == nil ? R.about_loading : R.about_licence_unreadable), 14, Am.HomeMid).fill()
            }
        }
        .task { parts = (try? await SettingsHostKt.licenceTexts()) ?? [] }
    }

    @ViewBuilder private func row(_ part: LicencePart) -> some View {
        let gap: CGFloat = part.last ? 12 : 0
        if part.heading == 0 {
            Text(verbatim: part.text).font(.system(size: 11, design: .monospaced)).foregroundStyle(Am.HomeInk).wide(.leading).padding(.bottom, gap)
        } else {
            label(part.text, part.heading == 2 ? 17 : 13, Am.Navy, .bold).wide(.leading).padding(.top, part.heading == 2 ? 16 : 6).padding(.bottom, gap)
        }
    }
}

struct HelpScreen: View {
    let page: String
    let close: () -> Void

    var body: some View {
        Page(tr(R.settings_help), closing: true, scrolls: false, back: close) {
            if let target = SettingsHostKt.helpTarget(page: page) { HelpWeb(target: target, fragment: page.contains("#") ? String(page.split(separator: "#", maxSplits: 1).last ?? "") : nil).ignoresSafeArea(edges: .bottom) }
            else { Color.clear }
        }
    }
}

private struct HelpWeb: UIViewRepresentable {
    let target: HelpTarget
    let fragment: String?

    final class Links: NSObject, WKNavigationDelegate {
        func webView(_ web: WKWebView, decidePolicyFor action: WKNavigationAction) async -> WKNavigationActionPolicy {
            guard let url = action.request.url, !url.isFileURL, url.scheme != "about" else { return .allow }
            if url.scheme == "https" { await UIApplication.shared.open(url) }
            return .cancel
        }
    }

    func makeCoordinator() -> Links { Links() }

    func makeUIView(context: Context) -> WKWebView {
        let web = WKWebView(frame: .zero)
        web.navigationDelegate = context.coordinator
        web.isOpaque = false
        web.backgroundColor = .clear
        web.scrollView.backgroundColor = .clear
        if #available(iOS 26, *) { web.scrollView.topEdgeEffect.isHidden = true; web.scrollView.bottomEdgeEffect.isHidden = true }
        var url = URL(fileURLWithPath: target.file)
        if let fragment, let full = URL(string: url.absoluteString + "#" + fragment) { url = full }
        web.loadFileURL(url, allowingReadAccessTo: URL(fileURLWithPath: target.root))
        return web
    }

    func updateUIView(_ web: WKWebView, context: Context) {}
}
