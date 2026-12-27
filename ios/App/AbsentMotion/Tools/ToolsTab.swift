import AmApp
import SwiftUI

private let cardShape = RoundedRectangle(cornerRadius: 12, style: .continuous)

struct ToolsCustomizeButton: View {
    let action: () -> Void

    var body: some View {
        let name = tr(R.tools_customize)
        Press(name, action: action) { Icon(DrawingIcons.shared.Tune, 24, Am.Navy).box(44) }
    }
}

struct ToolsTab: View {
    let app: IosAppState
    @Binding var customizing: Bool
    let open: (String) -> Void
    @State private var shown = 0
    @State private var compressFrom: Uri?
    @State private var adding = false
    @State private var asking = false
    @State private var userOpen: InstalledTool?
    @State private var gridWidth: CGFloat = 0
    @Environment(\.tablet) private var tablet
    @Environment(\.wide) private var wide

    var body: some View {
        let settings = app.settings
        let hidden = settings.toolsHidden
        let order = settings.toolOrder.filter { !hidden.contains($0) }
        let more = settings.toolOrder.filter { hidden.contains($0) }
        ScrollView {
            VStack(spacing: 0) {
                Color.clear.frame(height: 24)
                if wide || tablet { grid(order) } else { VStack(spacing: 12) { ForEach(order, id: \.self) { card($0) } } }
                if !more.isEmpty {
                    Color.clear.frame(height: order.isEmpty ? 0 : 12)
                    AddMoreTools { adding = true }
                }
                Color.clear.frame(height: 16)
                AddedToolsSection { userOpen = $0 }
                Color.clear.frame(height: 28)
                ToolsFooter()
                Color.clear.frame(height: 28)
            }
            .padding(.horizontal, 16)
        }
        .fill(.top)
        .layer(shown != 0) { screen }
        .layer(customizing) { CustomizeToolsSheet(settings: settings) { customizing = false } }
        .layer(asking) {
            AppDialog(tr(R.tools_downloader), tr(R.tools_downloader_intro_plain, DownloaderAddOn.shared.megabytes), cancel: { asking = false }) {
                DialogPill(tr(R.home_back), primary: false) { asking = false }
                DialogPill(tr(R.downloader_download)) { asking = false; DownloaderAddOn.shared.get(tell: true) }
            }
        }
        .layer(adding) { AddToolsSheet(settings: settings) { adding = false } }
        .layer(userOpen) { tool in ToolPage(tool: tool) { userOpen = nil } }
    }

    @ViewBuilder private var screen: some View {
        switch shown {
        case 1: CompressScreen(from: compressFrom) { shown = 0; compressFrom = nil }
        case 2: DownloaderScreen(app: app, open: { shown = 0; open($0) }, compress: { compressFrom = $0; shown = 1 }) { shown = 0 }
        case 3: TrimScreen { shown = 0 }
        case 4: ExtractAudioScreen { shown = 0 }
        case 5: GifScreen { shown = 0 }
        case 6: EnhanceImageScreen { shown = 0 }
        case 8: ConvertImageScreen { shown = 0 }
        case 9: MergeScreen { shown = 0 }
        case 10: SplitLayersScreen(state: nil) { shown = 0 }
        case 11: SmoothSlowmoScreen(engine: nil) { shown = 0 }
        case 7: SendScreen(app: app) { shown = 0 }
        default: EmptyView()
        }
    }

    private func card(_ id: String) -> some View {
        let info = ToolsTabKt.toolInfo(id: id)
        return ToolCard(icon: info.icon, title: tr(info.title), about: tr(info.about), addOn: id == "downloader" && !DownloaderAddOn.shared.ready) {
            switch id {
            case "downloader" where !DownloaderAddOn.shared.ready: if DownloaderAddOn.shared.getting < 0 { asking = true }
            case "importer": if !app.opening { app.projectLinkInput = "" }
            default: compressFrom = nil; shown = Int(info.open)
            }
        }
    }

    private func grid(_ order: [String]) -> some View {
        let columns = min(max(Int((gridWidth + 16) / 336), 1), 3)
        let rows = stride(from: 0, to: order.count, by: columns).map { Array(order[$0..<min($0 + columns, order.count)]) }
        return VStack(spacing: 16) {
            ForEach(rows, id: \.self) { row in
                HStack(spacing: 16) {
                    ForEach(row, id: \.self) { card($0).frame(maxHeight: .infinity) }
                    ForEach(0..<(columns - row.count), id: \.self) { _ in Color.clear.frame(maxWidth: .infinity) }
                }
                .fixedSize(horizontal: false, vertical: true)
            }
        }
        .background { GeometryReader { space in Color.clear.onAppear { gridWidth = space.size.width }.onChange(of: space.size.width) { _, now in gridWidth = now } } }
    }
}

private struct AddMoreTools: View {
    let action: () -> Void

    var body: some View {
        Press(scale: 0.98, action: action) {
            HStack(spacing: 10) {
                Icon(HomeIcons.shared.Plus, 22, Am.HomeAccent)
                label(tr(R.tools_add_more), 17, Am.HomeAccent, .bold)
            }
            .padding(.horizontal, 16).padding(.vertical, 12).wide().frame(minHeight: 64)
            .background(Am.HomeAccent.opacity(0.1), in: cardShape)
            .overlay { cardShape.strokeBorder(Am.HomeAccent.opacity(0.55), lineWidth: 1.5) }
        }
    }
}

private struct AddToolsSheet: View {
    let settings: AppSettings
    let close: () -> Void

    var body: some View {
        let hidden = settings.toolsHidden
        let off = settings.toolOrder.filter { hidden.contains($0) }
        ToolSheet(tr(R.tools_add_more), closeButton: true, back: close) {
            Color.clear.frame(height: 16)
            VStack(spacing: 10) { ForEach(off, id: \.self) { row($0) } }
            Color.clear.frame(height: 24)
        }
        .onChange(of: off.isEmpty, initial: true) { _, none in if none { close() } }
    }

    private func row(_ id: String) -> some View {
        let tool = ToolsTabKt.toolInfo(id: id)
        return HStack(spacing: 0) {
            Icon(tool.icon, 22, Am.OnNavy).box(44).background(Am.Navy, in: Circle())
            VStack(alignment: .leading, spacing: 0) {
                label(tr(tool.title), 17, Am.Navy, .bold)
                label(tr(tool.about), 14, Am.HomeDim).lineSpacing(0.3)
            }
            .wide(.leading).padding(.leading, 14)
            BigButton(tr(R.community_add)) { var next = settings.toolsHidden; next.remove(id); settings.toolsHidden = next }
                .fixedSize(horizontal: true, vertical: false).frame(minWidth: 72).padding(.leading, 10)
        }
        .padding(14).background(Am.Card, in: cardShape)
    }
}

private struct ToolCard: View {
    let icon: ImageVector
    let title: String
    let about: String
    var addOn = false
    let action: () -> Void

    private var missing: String {
        let getting = DownloaderAddOn.shared.getting
        return getting >= 0 ? tr(R.tools_download_progress, getting) : tr(R.tools_download_addon, DownloaderAddOn.shared.megabytes)
    }

    var body: some View {
        Press(scale: 0.98, action: action) {
            HStack(spacing: 0) {
                Icon(icon, 28, Am.OnNavy).box(56).background(Am.Navy, in: Circle()).opacity(addOn ? 0.45 : 1)
                VStack(alignment: .leading, spacing: 4) {
                    label(title, 19, Am.Navy, .bold).opacity(addOn ? 0.45 : 1)
                    label(about, 15, Am.HomeDim).lineSpacing(2.1).opacity(addOn ? 0 : 1).accessibilityHidden(addOn)
                        .overlay(alignment: .topLeading) { if addOn { label(missing, 15, Am.Accent, .bold).lineLimit(1) } }
                }
                .wide(.leading).padding(.leading, 16)
                Icon(HomeIcons.shared.ChevronRight, 24, Am.HomeMid).opacity(addOn ? 0.45 : 1)
            }
            .padding(16).wide().frame(minHeight: 104).background(Am.Card, in: cardShape)
        }
    }
}

private struct ToolsFooter: View {
    @State private var links = ReportLinks.companion.stored(context: Desk.shared.context)

    var body: some View {
        let github = tr(R.tools_github), form = tr(R.tools_form), discord = "Discord"
        let message = tr(R.tools_suggestions, github, form, discord)
        VStack(alignment: .leading, spacing: 6) {
            Text(verbatim: tr(R.tools_more)).font(UiType.font(13)).foregroundStyle(Am.HomeDim).lineSpacing(3)
            Text(linked(message, [(github, "\(AboutScreenKt.HOME_PAGE)/issues/new/choose"), (form, links.feature), (discord, links.discord)]))
                .font(UiType.font(13)).foregroundStyle(Am.HomeDim).tint(Am.Navy).lineSpacing(3)
        }
        .wide(.leading).modifier(FreshLinks(links: $links))
    }

    private func linked(_ message: String, _ pairs: [(String, String)]) -> AttributedString {
        var text = AttributedString(message)
        for (name, url) in pairs {
            if let range = text.range(of: name), let link = URL(string: url) {
                text[range].link = link
                text[range].underlineStyle = .single
                text[range].foregroundColor = Am.Navy
            }
        }
        return text
    }
}
