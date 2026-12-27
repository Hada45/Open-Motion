import AmApp
import SwiftUI

struct CommunityItemSheet: View {
    let item: CommunityItem
    let client: CommunityClient
    let engine: EngineThread
    let onDismiss: () -> Void
    var onEffect: ((File) -> Void)?
    var thumb: UIImage?
    var count: Int64?
    var onImport: ((File) -> Void)?
    var onPresetBundle: ((File) -> Void)?
    var onTool: ((File) -> Void)?
    var onTheme: ((File) -> Void)?

    var body: some View {
        Hosted(make: { CommunityItemHost(context: Desk.shared.context, item: item, client: client, engine: engine, onDismiss: onDismiss, onImport: onImport, onEffect: onEffect, onPresetBundle: onPresetBundle, onTool: onTool, onTheme: onTheme) }, stop: { $0.dispose() }) { host in
            ItemSheetBody(host: host, engine: engine, thumb: thumb, count: count)
        }
    }
}

private struct ItemSheetBody: View {
    let host: CommunityItemHost
    let engine: EngineThread
    let thumb: UIImage?
    let count: Int64?

    var body: some View {
        let item = host.item
        let installed = host.installed(catalog: ClockKt.live(flow: engine.effects) as? EffectCatalog)
        CommunitySheet(item.title.isEmpty ? item.name : item.title, back: host.close, bottom: {
            DownloadBar(downloading: host.downloading, addText: installed ? tr(R.community_downloaded) : tr(host.addLabel), icon: installed ? nil : HomeIcons.shared.Plus, enabled: !installed && !host.downloading && host.canAdd, cancel: { if host.downloading { host.stop() } else { host.close() } }, add: host.start)
        }, side: {
            ItemDetails(host: host, count: count)
        }, content: {
            Color.clear.frame(height: 16)
            ItemHero(host: host, thumb: thumb)
            Color.clear.frame(height: 14)
        })
        .onChange(of: host.downloading, initial: true) { _, on in UIApplication.shared.isIdleTimerDisabled = on }
        .onDisappear { UIApplication.shared.isIdleTimerDisabled = false }
    }
}

private struct ItemHero: View {
    let host: CommunityItemHost
    let thumb: UIImage?
    @State private var hero: UIImage?
    @State private var logo: ImageVector?
    @State private var palette: ThemeColours?

    var body: some View {
        let item = host.item
        let picture = hero ?? thumb
        let ratio = picture.map { $0.size.height > 0 && $0.size.width > 0 ? min(max($0.size.width / $0.size.height, 0.2), 5) : 1.5 } ?? 1.5
        let checkered = picture != nil && item.kind != .bundle && !host.hasPackLogo
        ZStack {
            if checkered { Checkered(cell: 8) } else { host.hasPackLogo ? Am.HomePanel : Am.Scrim }
            if item.kind == .tool { Icon(logo ?? HomeIcons.shared.ToolsTab, 72, Am.OnScrim) }
            else if item.kind == .theme { if let palette { ThemeSketch(colours: palette) } }
            else if let picture { Image(uiImage: picture).resizable().scaledToFit() }
            else { Icon(HomeIcons.shared.CommunityTab, 48, Am.OnScrim.opacity(0.7)) }
        }
        .frame(maxWidth: .infinity).aspectRatio(max(ratio, 1), contentMode: .fit).rounded(12).clipped()
        .task { hero = try? await host.hero() }
        .task { if item.kind == .tool { logo = try? await host.toolLogo() } }
        .task { if item.kind == .theme { palette = try? await host.theme() } }
    }
}

private struct ItemDetails: View {
    let host: CommunityItemHost
    let count: Int64?
    @State private var expanded = false
    @State private var overflowed = false
    @State private var rendered: RenderedTiles?
    @State private var settled = false
    private let columns = [GridItem(.adaptive(minimum: 76), spacing: 8, alignment: .top)]

    var body: some View {
        let item = host.item
        VStack(alignment: .leading, spacing: 0) {
            Color.clear.frame(height: 16)
            if item.kind == .effect && item.contents.count > 1 {
                label(trn(P.effects_count, Int32(item.contents.count)), 15, Am.Navy, .semibold)
                Color.clear.frame(height: 2)
            }
            if !item.creator.isEmpty {
                label(tr(R.community_by, item.creator), 15, Am.Navy, .semibold)
                Color.clear.frame(height: 2)
            }
            label(ExportOptionsKt.formatBytes(bytes: item.bytes), 13, Am.HomeDim)
            if !item.description_.isEmpty { description(item.description_) }
            if !item.tags.isEmpty { label(item.tags.joined(separator: "  \u{B7}  "), 13, Am.HomeDim).lineSpacing(1.5).padding(.top, 14) }
            if item.kind == .effect && !item.contents.isEmpty {
                label(tr(R.community_effects_included), 13, Am.Navy, .semibold).padding(.top, 14).padding(.bottom, 8)
                LazyVGrid(columns: columns, spacing: 10) {
                    ForEach(item.contents, id: \.id) { effect in
                        PackEffectTile(title: effect.version == 1 ? effect.name : tr(R.community_effect_version, effect.name, effect.version)) {
                            if let relative = effect.thumbnail { EffectFilePicture { try? await host.effectFile(relative: relative) } }
                            else if let still = rendered?.pictures[effect.id] { Image(uiImage: still).resizable().scaledToFill() }
                            else if !settled { Skeleton() }
                        }
                    }
                }
                .task { rendered = try? await host.rendered(); settled = true }
            }
            if let count { label(downloadsText(count), 13, Am.HomeMid).padding(.top, 14) }
            Color.clear.frame(height: 24)
        }
        .wide(.leading)
    }

    private func description(_ text: String) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            label(text, 15, Am.Navy).lineSpacing(2.1).lineLimit(expanded ? nil : 4)
                .background(alignment: .topLeading) {
                    label(text, 15, Am.Navy).lineSpacing(2.1).fixedSize(horizontal: false, vertical: true).hidden()
                        .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { full in limit(full) }
                }
                .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { shown in cut(shown) }
            if overflowed || expanded {
                Press(action: { animate { expanded.toggle() } }) {
                    label(tr(expanded ? R.community_show_less : R.community_read_more), 14, Am.HomeAccent, .semibold).padding(.vertical, 4).padding(.horizontal, 2)
                }
            }
        }
        .padding(.top, 14)
    }

    @State private var fullHeight: CGFloat = 0
    @State private var shownHeight: CGFloat = 0

    private func limit(_ full: CGFloat) {
        fullHeight = full
        if !expanded { overflowed = full > shownHeight + 1 }
    }

    private func cut(_ shown: CGFloat) {
        shownHeight = shown
        if !expanded { overflowed = fullHeight > shown + 1 }
    }
}

struct CommunityPackBundleSheet: View {
    let name: String
    let title: String
    let packs: [CommunityItem]
    let client: CommunityClient
    let engine: EngineThread
    let onDismiss: () -> Void
    var onBundle: (([KotlinPair<CommunityItem, File>]) -> Void)?

    var body: some View {
        Hosted(make: { CommunityPackHost(context: Desk.shared.context, name: name, title: title, packs: packs, client: client, onDismiss: onDismiss, onBundle: onBundle) }, stop: { $0.dispose() }) { host in
            PackSheetBody(host: host, engine: engine)
        }
    }
}

private struct PackSheetBody: View {
    let host: CommunityPackHost
    let engine: EngineThread
    @State private var hero: UIImage?
    private let columns = [GridItem(.adaptive(minimum: 76), spacing: 8, alignment: .top)]

    var body: some View {
        let catalog = ClockKt.live(flow: engine.effects) as? EffectCatalog
        let installed = host.installed(catalog: catalog)
        CommunitySheet(host.title, back: host.close, bottom: {
            DownloadBar(downloading: host.downloading, addText: installed ? tr(R.community_downloaded) : tr(R.community_add), icon: installed ? nil : HomeIcons.shared.Plus, enabled: !installed && !host.downloading && host.canAdd, cancel: { if host.downloading { host.stop() } else { host.close() } }, add: { host.start(catalog: catalog) })
        }, side: { details }, content: {
            Color.clear.frame(height: 16)
            ZStack {
                Am.HomePanel
                if let hero { Image(uiImage: hero).resizable().scaledToFit().accessibilityLabel(host.title) } else { Icon(HomeIcons.shared.CommunityTab, 48, Am.OnScrim.opacity(0.7)) }
            }
            .frame(maxWidth: .infinity).aspectRatio(1, contentMode: .fit).rounded(12)
            Color.clear.frame(height: 14)
        })
        .task { hero = try? await host.hero() }
        .onChange(of: host.downloading, initial: true) { _, on in UIApplication.shared.isIdleTimerDisabled = on }
        .onDisappear { UIApplication.shared.isIdleTimerDisabled = false }
    }

    private var details: some View {
        VStack(alignment: .leading, spacing: 0) {
            Color.clear.frame(height: 16)
            label(trn(P.effects_count, host.total), 15, Am.Navy, .semibold)
            Color.clear.frame(height: 2)
            label(ExportOptionsKt.formatBytes(bytes: host.totalBytes), 13, Am.HomeDim)
            label(host.parts, 15, Am.Navy).lineSpacing(2.1).padding(.top, 14)
            if !host.tags.isEmpty { label(host.tags.joined(separator: "  \u{B7}  "), 13, Am.HomeDim).lineSpacing(1.5).padding(.top, 14) }
            if !host.effects.isEmpty {
                label(tr(R.community_effects_included), 13, Am.Navy, .semibold).padding(.top, 14).padding(.bottom, 8)
                LazyVGrid(columns: columns, spacing: 10) {
                    ForEach(Array(host.effects.enumerated()), id: \.offset) { _, pair in
                        if let pack = pair.first, let effect = pair.second {
                            PackEffectTile(title: effect.version == 1 ? effect.name : tr(R.community_effect_version, effect.name, effect.version)) {
                                if let relative = effect.thumbnail { EffectFilePicture { try? await host.effectFile(item: pack, relative: relative) } }
                            }
                        }
                    }
                }
            }
            Color.clear.frame(height: 24)
        }
        .wide(.leading)
    }
}
