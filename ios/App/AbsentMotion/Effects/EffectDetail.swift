import AmApp
import AVFoundation
import SwiftUI

struct DetailPane: View {
    let ctx: BrowserCtx
    @Environment(\.layoutDirection) private var direction

    var body: some View {
        let nav = ctx.nav
        ZStack {
            Am.Field.ignoresSafeArea()
            if let effect = nav.detail ?? nav.shownDetail {
                EffectPage(ctx: ctx, effect: effect).id("\(effect.id)|\(effect.shortcut ?? "")").transition(.opacity)
            }
        }
        .contentShape(Rectangle()).onTapGesture {}
    }
}

private struct EffectPage: View {
    let ctx: BrowserCtx
    let effect: EffectDefinition

    var body: some View {
        let catalog = ctx.catalog
        let usable = ctx.usable(effect)
        let adds = ctx.state.effectDetail == nil
        let presets = adds && !effect.presets.isEmpty
        GeometryReader { space in
            let wide = max(space.size.width - 32, 0)
            VStack(spacing: 0) {
                ScrollView {
                    VStack(alignment: .leading, spacing: 0) {
                        EffectShow(catalog: catalog, effect: effect).frame(width: wide, height: wide)
                            .frame(width: wide, height: min(wide, space.size.height * (presets ? 0.4 : 0.5))).background(Am.PanelInset)
                            .clipShape(RoundedRectangle(cornerRadius: 18, style: .continuous)).padding(.horizontal, 16).padding(.top, 4)
                            .overlay(alignment: .top) { FadeUnder() }
                            .visualEffect { content, page in content.offset(y: max(-page.frame(in: .scrollView).minY, 0) * 0.5) }
                        HStack(spacing: 0) {
                            label(effect.name, 26, Am.OnDark, .bold).lineLimit(2).frame(maxWidth: .infinity, alignment: .leading).accessibilityAddTraits(.isHeader)
                            if adds { EffectStar(on: ctx.favourites.contains(effect.id), name: tr(R.effectbrowser_favorite), size: 26) { ctx.favourite(effect) } }
                        }
                        .padding(.leading, 16).padding(.trailing, 8).padding(.top, 10)
                        label(effect.description_, 15, Am.OnDark.opacity(0.82)).lineSpacing(3).fixedSize(horizontal: false, vertical: true).padding(.horizontal, 16).padding(.top, 4)
                        if !presets { names(wide) }
                        if !effect.isAdded {
                            Press(tr(R.effect_help), scale: 1, action: { ctx.nav.helpPage = "effects/\(effect.page).html" }) {
                                HStack(spacing: 12) {
                                    Icon(ExportIcons.shared.Help, 22, Am.OnDark)
                                    label(tr(R.effect_help), 15, Am.OnDark).lineLimit(1)
                                    Spacer(minLength: 0)
                                    Icon(HomeIcons.shared.ChevronRight, 18, Am.OnDarkDim)
                                }
                                .padding(.horizontal, 14).frame(height: 48).background(Am.PanelInset, in: card).contentShape(card)
                            }
                            .padding(.horizontal, 16).padding(.top, 14)
                        }
                        if presets {
                            title(tr(R.presets))
                            VStack(spacing: 0) {
                                ForEach(effect.presets, id: \.slug) { preset in PresetRow(ctx: ctx, effect: effect, preset: preset, usable: usable) }
                            }
                            .background(Am.PanelInset, in: card).padding(.horizontal, 16)
                        }
                        if presets { names(wide) }
                        if adds { similar }
                    }
                    .padding(.bottom, 16)
                }
                .scrollIndicators(.hidden)
                if adds { BigButton(tr(R.standard_settings), enabled: usable) { ctx.add(effect, nil) }.padding(.horizontal, 16).padding(.vertical, 10) }
            }
        }
    }

    private func names(_ width: CGFloat) -> some View {
        SettingNames(names: EffectBrowserHostKt.effectSettingNames(effect: effect), width: width).padding(.horizontal, 16).padding(.top, 14)
    }

    private var card: RoundedRectangle { RoundedRectangle(cornerRadius: 12, style: .continuous) }

    private func title(_ text: String) -> some View {
        label(text, 17, Am.OnDark, .semibold).lineLimit(1).padding(.horizontal, 16).padding(.top, 20).padding(.bottom, 8).accessibilityAddTraits(.isHeader)
    }

    @ViewBuilder private var similar: some View {
        let near = EffectBrowserHostKt.similarEffects(catalog: ctx.catalog, effect: effect)
        if !near.isEmpty {
            title(ctx.catalog.categories.first { $0.first as String? == effect.category }?.second as String? ?? "")
            ScrollView(.horizontal) {
                LazyHStack(alignment: .top, spacing: 0) {
                    ForEach(near, id: \.self) { other in
                        EffectTile(catalog: ctx.catalog, effect: other, width: 104, recommended: true, tap: { ctx.nav.detail = other }, hold: { ctx.hold(other, $0) })
                    }
                }
                .padding(.horizontal, 11)
            }
            .scrollIndicators(.hidden).environment(\.tileFills, false)
        }
    }
}

private struct FadeUnder: View {
    var body: some View {
        GeometryReader { page in
            let up = max(-page.frame(in: .scrollView).minY, 0), tall = max(page.size.height, 1)
            LinearGradient(colors: [Am.Field.opacity(0), Am.Field], startPoint: UnitPoint(x: 0.5, y: 1 - up * 1.2 / tall), endPoint: UnitPoint(x: 0.5, y: 1 - up * 0.2 / tall))
                .opacity(up > 0 ? 1 : 0)
        }
        .allowsHitTesting(false)
    }
}

private struct SettingNames: View {
    let names: [String]
    let width: CGFloat

    var body: some View {
        FlowLayout(spacing: 6) {
            ForEach(names, id: \.self) { name in
                label(name, 12, Am.OnDarkDim).lineLimit(1).padding(.horizontal, 10).padding(.vertical, 5).background(Am.PanelInset, in: RoundedRectangle(cornerRadius: 8, style: .continuous))
            }
        }
        .frame(width: width, alignment: .leading).capped(58).clipped()
    }
}

private struct PresetRow: View {
    let ctx: BrowserCtx
    let effect: EffectDefinition
    let preset: EffectPreset
    let usable: Bool
    @State private var starred = false

    var body: some View {
        let favourites = ctx.host.presetFavourites
        HStack(spacing: 0) {
            Press(preset.name, enabled: usable, scale: 1, action: { ctx.add(effect, preset) }) {
                HStack(spacing: 12) {
                    EffectThumb(catalog: ctx.catalog, path: effect.thumbnail(preset: preset)).frame(width: 56, height: 56).clipShape(effectThumbShape)
                    label(preset.name, 15, Am.OnDark).lineLimit(1)
                    Spacer(minLength: 0)
                }
                .padding(.horizontal, 8).frame(maxHeight: .infinity).contentShape(Rectangle())
            }
            EffectStar(on: favourites.contains(effect: effect, preset: preset) || starred && favourites.contains(effect: effect, preset: preset), name: tr(R.effectbrowser_favorite_preset)) {
                favourites.toggle(effect: effect, preset: preset)
                starred.toggle()
            }
        }
        .frame(height: 72)
    }
}

private struct EffectShow: View {
    let catalog: EffectCatalog
    let effect: EffectDefinition

    var body: some View {
        if let movie = EffectBrowserHostKt.effectMovieFile(path: effect.loop) { EffectMovie(file: movie) }
        else { EffectPicture(catalog: catalog, path: effect.hero, crop: true, hero: true, fallback: effect.thumbnail).accessibilityHidden(true) }
    }
}

private struct EffectMovie: UIViewRepresentable {
    let file: String

    final class Host: UIView {
        override class var layerClass: AnyClass { AVPlayerLayer.self }
        private let player = AVQueuePlayer()
        private var looper: AVPlayerLooper?
        private var waking: NSObjectProtocol?

        func play(_ file: String) {
            guard looper == nil else { return }
            isAccessibilityElement = false
            player.isMuted = true
            player.preventsDisplaySleepDuringVideoPlayback = false
            player.allowsExternalPlayback = false
            looper = AVPlayerLooper(player: player, templateItem: AVPlayerItem(url: URL(fileURLWithPath: file)))
            (layer as? AVPlayerLayer)?.player = player
            (layer as? AVPlayerLayer)?.videoGravity = .resizeAspectFill
            waking = NotificationCenter.default.addObserver(forName: UIApplication.didBecomeActiveNotification, object: nil, queue: .main) { [weak player] _ in player?.play() }
            player.play()
        }

        deinit { if let waking { NotificationCenter.default.removeObserver(waking) } }
    }

    func makeUIView(context: Context) -> Host { Host() }

    func updateUIView(_ view: Host, context: Context) { view.play(file) }
}

struct BrowserMenu: View {
    let ctx: BrowserCtx
    let menu: TileMenu

    var body: some View {
        switch menu {
        case .effect(let effect, let frame): effectMenu(effect, frame)
        case .creator(let slugs, let shown, let frame): creatorMenu(slugs, shown, frame)
        case .more(let frame): moreMenu(frame)
        }
    }

    private func close() { ctx.nav.menu = nil }

    private func effectMenu(_ effect: EffectDefinition, _ frame: CGRect) -> some View {
        let placement = EffectBrowserKt.addedTileCategory(catalog: ctx.catalog, effect: effect, all: ctx.state.settings.packsInCategories)
        return Popup(at: frame, close: close) {
            if let placement, let name = placement.first as String?, let shown = (placement.second as? KotlinBoolean)?.boolValue {
                PopupItem(tr(shown ? R.added_effect_remove_from_category : R.added_effect_show_in_category, name), icon: shown ? ChromeIcons.shared.Minus : ChromeIcons.shared.Plus) {
                    close()
                    ctx.host.showInCategory(id: effect.id, show: !shown)
                }
            }
            PopupItem(tr(R.added_effect_remove), icon: ChromeIcons.shared.Trash) {
                close()
                ctx.host.importer.removing = effect
            }
        }
    }

    private func creatorMenu(_ slugs: [String], _ shown: Bool, _ frame: CGRect) -> some View {
        Popup(at: frame, close: close) {
            PopupItem(tr(shown ? R.added_effect_remove_creator_category : R.added_effect_show_creator_category), icon: shown ? ChromeIcons.shared.Minus : ChromeIcons.shared.Plus) {
                close()
                ctx.host.showCreator(slugs: slugs, show: !shown)
            }
        }
    }

    private func moreMenu(_ frame: CGRect) -> some View {
        let page = ctx.creatorPage
        let plan = page.flatMap { ctx.creators[$0] }.map { ctx.host.merge(catalog: ctx.catalog, effects: $0) }
        return Popup(at: frame, close: close) {
            if let plan {
                PopupItem(tr(plan.packOn ? R.added_effect_remove_from_categories : R.added_effect_show_in_categories), icon: plan.packOn ? ChromeIcons.shared.Minus : ChromeIcons.shared.Plus, enabled: !plan.all) {
                    close()
                    ctx.host.merge(plan: plan, key: nil)
                }
                if plan.categories.count > 1 {
                    Divider().overlay(Am.OnDarkDim.opacity(0.3))
                    ForEach(texts(plan.categories as! [KotlinPair<NSString, NSString>]), id: \.0) { item in
                        let on = plan.on(key: item.0)
                        PopupItem(tr(on ? R.added_effect_remove_from_category : R.added_effect_show_in_category, item.1), icon: on ? ChromeIcons.shared.Minus : ChromeIcons.shared.Plus, enabled: !plan.packOn) {
                            close()
                            ctx.host.merge(plan: plan, key: item.0)
                        }
                    }
                }
            }
        }
    }
}

struct AskPackDialog: View {
    let nav: BrowserNav
    let pack: OfficialPackGroup

    var body: some View {
        AppDialog(cancel: { nav.askPack = nil }, title: { label(tr(R.community_ask_title), 19, Am.Navy, .semibold) }, content: { label(tr(R.community_ask_note), 15, Am.HomeMid) }, buttons: {
            DialogPill(tr(R.cancel), primary: false) { nav.askPack = nil }
            DialogPill(tr(R.community_ask_button)) { CommunityTabKt.sessionAllowed = true; nav.askPack = nil; nav.openPack = pack }
        })
    }
}

struct OpenPack: View {
    let ctx: BrowserCtx
    let group: OfficialPackGroup
    @State private var live: [CommunityItem]?

    var body: some View {
        let host = ctx.host, packs = live ?? group.packs
        Group {
            if group.single != nil, let single = packs.first {
                CommunityItemSheet(item: single, client: host.client, engine: ctx.state.engine, onDismiss: { ctx.nav.openPack = nil }, onEffect: { host.pickCommunity(file: $0, item: single) })
            } else {
                CommunityPackBundleSheet(name: group.name, title: group.title, packs: packs, client: host.client, engine: ctx.state.engine, onDismiss: { ctx.nav.openPack = nil },
                                         onBundle: { host.pickCommunityBundle(title: group.title, packs: $0) })
            }
        }
        .id(live != nil)
        .task(id: group.name) { if let found = try? await host.livePacks(group: group), found != group.packs { live = found } }
    }
}
