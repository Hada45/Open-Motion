import AmApp
import SwiftUI

let creatorPrefix = "creator:"

enum TileMenu {
    case effect(EffectDefinition, CGRect)
    case creator([String], Bool, CGRect)
    case more(CGRect)
}

@Observable final class BrowserNav {
    var category: String?
    var creator: String?
    var packCategory: String?
    var searching = false
    var query = ""
    var detail: EffectDefinition?
    var shownDetail: EffectDefinition?
    var favPage = false
    var fromAudio = false
    var helpPage: String?
    var captionClip: Int64?
    var askPack: OfficialPackGroup?
    var openPack: OfficialPackGroup?
    var menu: TileMenu?
    var shift: CGFloat = 0
    var pulled: CGFloat = 0
    var lastDepth = 0
    var way = 0
    var slidKey: String?
    var sliding: Task<Void, Never>?

    init(state: EditorState, catalog: EffectCatalog) {
        let audio = state.selectedLayer?.kind == "audio"
        category = state.effectCategory ?? (audio ? "audio" : nil)
        detail = state.effectDetail.flatMap { catalog.find(id: $0) }
        shownDetail = detail
    }
}

struct BrowserCtx {
    let state: EditorState
    let host: EffectBrowserHost
    let nav: BrowserNav
    let catalog: EffectCatalog
    let twoPane: Bool
    let layer: Layer?
    let audio: Bool
    let hasSound: Bool
    let blocked: String?
    let layerKind: String?
    let close: () -> Void
    let back: () -> Void

    var creators: [String: [EffectDefinition]] { host.creators(catalog: catalog) as [String: [EffectDefinition]] }
    var creatorPage: String? { nav.category.flatMap { $0.hasPrefix(creatorPrefix) ? String($0.dropFirst(creatorPrefix.count)) : nil } ?? nav.creator }
    var favourites: Set<String> { Set(host.model.favourites.compactMap { $0 as? String }) }

    func name(_ key: String, _ effects: [EffectDefinition]) -> String { host.creatorName(key: key, effects: effects) }
    func favourite(_ effect: EffectDefinition) { host.model.favourite(effect: effect) }
    func add(_ effect: EffectDefinition, _ preset: EffectPreset?) { host.model.add(effect: effect, preset: preset, close: close) }
    func addAudio(_ kind: FxKind) { host.model.addAudio(kind: kind, close: close) }
    func applyVoice(_ preset: VoicePreset) { host.model.applyVoice(preset: preset, close: close) }
    func usable(_ effect: EffectDefinition) -> Bool { effect.usable(blocked: blocked, layerKind: layerKind) }

    func pick(_ effect: EffectDefinition) {
        if !effect.isAdded && usable(effect) { add(effect, nil) } else { nav.detail = effect }
    }

    func addOrDetail(_ effect: EffectDefinition, _ preset: EffectPreset?) {
        if preset == nil { pick(effect) } else if usable(effect) { add(effect, preset) } else { nav.detail = effect }
    }

    func hold(_ effect: EffectDefinition, _ frame: CGRect) {
        if effect.isAdded { nav.menu = .effect(effect, frame) } else { nav.detail = effect }
    }

    var rules: TileRules { TileRules(blocked: blocked, layerKind: layerKind, importer: true, all: state.settings.packsInCategories) }
}

struct EffectBrowser: View {
    let state: EditorState
    @Environment(\.editorScope) private var scope

    var body: some View {
        if let scope {
            Hosted(make: { EffectBrowserHost(state: state, scope: scope) }, start: { $0.start() }, stop: { $0.stop() }) { host in
                BrowserFrame(state: state, host: host)
            }
        }
    }
}

private struct BrowserFrame: View {
    let state: EditorState
    let host: EffectBrowserHost
    @Environment(\.wide) private var wide
    @Environment(\.tablet) private var tablet

    var body: some View {
        GeometryReader { space in
            let width = space.size.width, height = space.size.height
            let landscape = width > height
            if (tablet || wide) && landscape && width - 48 >= 720 {
                let card = CGSize(width: min(width - 48, 1100), height: min(height - 48, 800))
                ZStack {
                    Scrim(dim: 0.6, close: { state.effectBrowserOpen = false })
                    BrowserView(state: state, host: host, twoPane: card.width >= 720).frame(width: card.width, height: card.height).rounded(16).shadow(radius: 24)
                }
            } else if tablet || wide {
                if wide && width >= 900 { BrowserView(state: state, host: host, twoPane: false) }
                else {
                    ZStack {
                        Scrim(dim: 0.6, close: { state.effectBrowserOpen = false })
                        BrowserView(state: state, host: host, twoPane: false).frame(maxWidth: 720)
                    }
                }
            } else {
                BrowserView(state: state, host: host, twoPane: false)
            }
        }
    }
}

struct BrowserView: View {
    let state: EditorState
    let host: EffectBrowserHost
    let twoPane: Bool
    @State private var once: Once<BrowserNav>
    private var nav: BrowserNav { once.value }
    @Environment(\.layoutDirection) private var direction
    @Environment(\.tablet) private var tablet
    @FocusState private var searchFocus: Bool

    init(state: EditorState, host: EffectBrowserHost, twoPane: Bool) {
        self.state = state
        self.host = host
        self.twoPane = twoPane
        _once = State(initialValue: Once { BrowserNav(state: state, catalog: ClockKt.live(flow: state.engine.effects) as! EffectCatalog) })
    }

    private var catalog: EffectCatalog { ClockKt.live(flow: state.engine.effects) as! EffectCatalog }

    private func context(_ catalog: EffectCatalog) -> BrowserCtx {
        let layer = state.selectedLayer
        let audio = layer?.kind == "audio"
        let single = state.effectTargets == nil
        return BrowserCtx(state: state, host: host, nav: nav, catalog: catalog, twoPane: twoPane, layer: layer, audio: audio,
                          hasSound: audio || layer?.mediaFill?.video == true,
                          blocked: single ? EffectBrowserKt.blockedCategory(layer: layer) : nil, layerKind: single ? layer?.kind : nil,
                          close: close, back: back)
    }

    private func close() {
        searchFocus = false
        UIApplication.shared.sendAction(#selector(UIResponder.resignFirstResponder), to: nil, from: nil, for: nil)
        state.effectBrowserOpen = false
    }

    private func back() {
        let layer = state.selectedLayer
        let audio = layer?.kind == "audio"
        withAnimation(.enter) {
            if nav.detail != nil { if state.effectDetail != nil { close() } else { nav.detail = nil } }
            else if nav.searching { searchFocus = false; nav.searching = false; nav.query = "" }
            else if nav.packCategory != nil { nav.packCategory = nil }
            else if nav.creator != nil { nav.creator = nil }
            else if nav.fromAudio { nav.fromAudio = false; nav.category = "audio" }
            else if nav.category != nil && !audio { nav.category = nil }
            else { close() }
        }
    }

    var body: some View {
        let catalog = catalog
        let ctx = context(catalog)
        ZStack {
            Am.Field.ignoresSafeArea()
            VStack(spacing: 0) {
                BrowserHeader(ctx: ctx, focus: $searchFocus)
                BrowserBody(ctx: ctx)
            }
            if let help = nav.helpPage { HelpScreen(page: help) { nav.helpPage = nil } }
        }
        .environment(\.tileRules, ctx.rules)
        .when(!tablet) { $0.modifier(SwipeBack(back: back)) }
        .modifier(BrowserTracking(state: state, host: host, nav: nav, ctx: ctx, catalog: catalog))
        .modifier(BrowserLayers(state: state, host: host, nav: nav, ctx: ctx, close: close))
    }
}

func texts(_ pairs: [KotlinPair<NSString, NSString>]) -> [(String, String)] {
    pairs.map { (($0.first as String?) ?? "", ($0.second as String?) ?? "") }
}

struct BrowserHeader: View {
    let ctx: BrowserCtx
    var focus: FocusState<Bool>.Binding
    @State private var moreFrame = CGRect.zero

    private var heading: String {
        let nav = ctx.nav
        let names = Dictionary(texts(ctx.catalog.categories as! [KotlinPair<NSString, NSString>]), uniquingKeysWith: { first, _ in first })
        if let detail = nav.detail { return detail.category.flatMap { names[$0] } ?? detail.name }
        let page = ctx.creatorPage
        let effects = page.flatMap { ctx.creators[$0] } ?? []
        if let page, let pack = nav.packCategory { return names[pack] ?? ctx.name(page, effects) }
        if let page { return ctx.name(page, effects) }
        switch nav.category {
        case "audio": return tr(R.effects_category_audio)
        case "voice": return tr(R.layer_tool_voice_filters)
        case AddedEffectsKt.AddedEffectCategory: return tr(R.added_effect_category)
        default: return nav.category.flatMap { names[$0] } ?? tr(R.effectbrowser_title)
        }
    }

    private var stepping: Bool { (ctx.nav.category != nil && !ctx.audio) || ctx.nav.detail != nil || ctx.nav.searching || ctx.nav.fromAudio }

    var body: some View {
        @Bindable var nav = ctx.nav
        HStack(spacing: 0) {
            Press(tr(stepping ? R.topbar_back : R.action_close), action: ctx.back) { Icon(stepping ? PanelIcons.shared.Back : EffectIcons.shared.Close, 24).box(44) }
            if nav.searching {
                TextField("", text: Bindable(nav).query).font(UiType.font(17)).foregroundStyle(Am.OnDark).tint(Am.Accent)
                    .focused(focus).submitLabel(.search).autocorrectionDisabled().frame(maxWidth: .infinity).padding(8)
                    .onAppear { focus.wrappedValue = true }
                    .onChange(of: nav.detail?.id) { _, page in if page != nil && !ctx.twoPane { focus.wrappedValue = false } }
            } else {
                label(heading, 17, Am.OnDark).lineLimit(1).multilineTextAlignment(.center).frame(maxWidth: .infinity).accessibilityAddTraits(.isHeader)
            }
            if ctx.creatorPage != nil && !nav.searching && nav.detail == nil {
                Press(tr(R.effects_more), action: { nav.menu = .more(moreFrame) }) { Icon(EffectIcons.shared.MoreVert, 24).box(44) }
                    .onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { moreFrame = $0 }
            }
            if ctx.audio { Color.clear.box(44) }
            else {
                Press(tr(R.home_search), action: { ctx.state.effectDetail = nil; nav.detail = nil; nav.searching = true }) { Icon(EffectIcons.shared.Search, 24).box(44) }
            }
        }
        .frame(height: 44).background(Am.Field)
    }
}

struct PageMath {
    let listed: [(String, String)]
    let packOrder: [String]?
    let inPack: Bool
    let at: Int
    let count: Int

    init(_ ctx: BrowserCtx) {
        let nav = ctx.nav
        let creators = ctx.creators
        listed = texts(ctx.host.categories(catalog: ctx.catalog, creators: creators as NSDictionary as! [String: [EffectDefinition]], hasSound: ctx.hasSound) as! [KotlinPair<NSString, NSString>])
        let folders = EffectBrowserKt.folderCategoriesOf(creators: creators, creatorPage: ctx.creatorPage) as [String: [EffectDefinition]]?
        let order = ctx.catalog.categories.compactMap { $0.first as String? }
        packOrder = folders?.keys.sorted { (order.firstIndex(of: $0) ?? Int.max) < (order.firstIndex(of: $1) ?? Int.max) }
        inPack = !ctx.audio && !nav.searching && nav.detail == nil && ctx.creatorPage != nil && nav.packCategory != nil && packOrder != nil
        count = inPack ? (packOrder?.count ?? 0) : listed.count
        if inPack { at = packOrder?.firstIndex(of: nav.packCategory ?? "") ?? -1 }
        else if ctx.audio || nav.searching || nav.detail != nil || nav.creator != nil { at = -1 }
        else { at = listed.firstIndex { $0.0 == nav.category } ?? -1 }
    }

    func show(_ to: Int, _ nav: BrowserNav) {
        if inPack, let order = packOrder { nav.packCategory = order[to] } else { nav.category = listed[to].0 }
    }
}

struct BrowserBody: View {
    let ctx: BrowserCtx
    @Environment(\.layoutDirection) private var direction

    var body: some View {
        let nav = ctx.nav
        let edge: Edge = direction == .rightToLeft ? .leading : .trailing
        GeometryReader { space in
            HStack(spacing: 0) {
                ZStack {
                    PageArea(ctx: ctx)
                    if !ctx.twoPane && nav.detail != nil { DetailPane(ctx: ctx).transition(.move(edge: edge)).zIndex(1) }
                }
                .frame(width: ctx.twoPane ? space.size.width * 2 / 3 : space.size.width)
                .mask { Rectangle().ignoresSafeArea(edges: .bottom) }
                if ctx.twoPane {
                    ZStack {
                        Am.PanelInset
                        FavouritesPane(ctx: ctx)
                        if nav.detail != nil { DetailPane(ctx: ctx).transition(.move(edge: edge)).zIndex(1) }
                    }
                    .frame(width: space.size.width / 3).mask { Rectangle().ignoresSafeArea(edges: .bottom) }
                }
            }
            .animation(.easeOut(duration: 0.3), value: nav.detail?.id)
        }
    }
}

struct PageArea: View {
    let ctx: BrowserCtx
    @Environment(\.layoutDirection) private var direction

    private var key: String {
        let nav = ctx.nav
        return "\(nav.searching)|\(nav.category ?? "")|\(nav.creator ?? "")|\(nav.packCategory ?? "")"
    }

    private var depth: Int {
        let nav = ctx.nav
        let base = nav.creator != nil && !nav.searching ? 2 : (nav.searching || nav.category != nil ? 1 : 0)
        return base + (ctx.creatorPage != nil && nav.packCategory != nil && !nav.searching ? 1 : 0)
    }

    var body: some View {
        let nav = ctx.nav
        let sign: CGFloat = direction == .rightToLeft ? -1 : 1
        let slid = nav.slidKey == key
        let share = min(max(nav.pulled / 76, 0), 1)
        let moved = CGFloat(nav.way) * sign * 48
        ZStack {
            Page(ctx: ctx).id(key)
                .transition(.asymmetric(insertion: .opacity.combined(with: .offset(x: slid ? 0 : moved, y: slid || nav.way != 0 ? 0 : 8)), removal: .opacity))
        }
        .animation(.enter, value: key)
        .offset(x: nav.shift)
        .scaleEffect(1 - share * 0.05).opacity(1 - share * 0.7).offset(y: nav.pulled * 0.5)
        .modifier(PageSwipe(ctx: ctx))
        .onChange(of: key) { _, _ in
            let depth = depth
            nav.way = (depth - nav.lastDepth).signum()
            nav.lastDepth = depth
            if nav.slidKey != key { nav.slidKey = nil }
        }
    }

    struct Page: View {
        let ctx: BrowserCtx

        var body: some View {
            let nav = ctx.nav
            let catalog = ctx.catalog
            if catalog.message != nil && !ctx.audio && ctx.creatorPage == nil && nav.category != AddedEffectsKt.AddedEffectCategory
                && (IosPlatformKt.effectsMessageOnHome() || (nav.category != nil && nav.category != "ai" && nav.category != "audio" && nav.category != "voice" && !nav.searching && catalog.listed(category: nav.category).isEmpty)) {
                label(catalog.message ?? "", 14, Am.OnDark).multilineTextAlignment(.center).padding(24).frame(maxWidth: .infinity, maxHeight: .infinity)
            } else if !nav.searching && (nav.category == "audio" || nav.category == "voice") {
                AudioPage(ctx: ctx)
            } else if nav.searching || nav.category != nil {
                ResultsPage(ctx: ctx)
            } else {
                HomePage(ctx: ctx)
            }
        }
    }
}

struct PageSwipe: ViewModifier {
    let ctx: BrowserCtx
    @Environment(\.layoutDirection) private var direction
    @State private var track = Track()

    final class Track {
        var way: Int?
        var pull: CGFloat = 0
        var last: CGFloat = 0
        var stamp = Date()
        var velocity: CGFloat = 0
        var ignored = false
    }

    func body(content: Content) -> some View {
        content.sideDrag(PageMath(ctx).at >= 0, changed: change, ended: { _ in finish() })
    }

    private func change(_ drag: SideDrag) {
        let math = PageMath(ctx)
        guard math.at >= 0, !track.ignored else { return }
        let width = Room.size.width
        if track.way == nil {
            if EffectSwipe.shared.fromEdge(x: Float(drag.start.x), width: Float(width), edge: 24) { track.ignored = true; return }
            guard drag.by.width != 0 else { return }
            track.way = drag.by.width < 0 ? -1 : 1
            ctx.nav.sliding?.cancel()
            track.pull = 0
            track.last = drag.by.width
        }
        let dx = drag.by.width - track.last
        track.last = drag.by.width
        let now = Date()
        let dt = max(now.timeIntervalSince(track.stamp), 0.001)
        track.velocity = dx / dt
        track.stamp = now
        track.pull += dx
        let to = EffectSwipe.shared.page(at: Int32(math.at), count: Int32(math.count), pull: Float(track.pull), rtl: direction == .rightToLeft)
        ctx.nav.shift = track.pull * (to != nil ? 0.25 : 0.08)
    }

    private func finish() {
        defer { track = Track() }
        guard track.way != nil else { return }
        let nav = ctx.nav
        let math = PageMath(ctx)
        let width = Room.size.width
        let to = EffectSwipe.shared.page(at: Int32(math.at), count: Int32(math.count), pull: Float(track.pull), rtl: direction == .rightToLeft)
        let way: CGFloat = track.pull < 0 ? -1 : 1
        guard let to, EffectSwipe.shared.commits(travel: Float(abs(track.pull)), width: Float(width), velocity: Float(track.velocity * way), share: 0.25, fling: 800) else {
            withAnimation(.spring) { nav.shift = 0 }
            return
        }
        math.show(to.intValue, nav)
        nav.slidKey = "\(nav.searching)|\(nav.category ?? "")|\(nav.creator ?? "")|\(nav.packCategory ?? "")"
        nav.shift = -way * 40
        withAnimation(.enter) { nav.shift = 0 }
    }
}

private struct BrowserLayers: ViewModifier {
    let state: EditorState
    let host: EffectBrowserHost
    let nav: BrowserNav
    let ctx: BrowserCtx
    let close: () -> Void

    private func sharpen() {
        if let found = ctx.catalog.find(id: AiEnhanceKt.QUICK_SHARPEN) { ctx.pick(found) }
    }

    func body(content: Content) -> some View {
        content
            .layer(nav.menu) { menu in BrowserMenu(ctx: ctx, menu: menu) }
            .layer(nav.askPack) { pack in AskPackDialog(nav: nav, pack: pack) }
            .layer(nav.openPack) { group in OpenPack(ctx: ctx, group: group) }
            .layer(nav.captionClip) { id in CaptionsSheet(state: state, clipId: id) { nav.captionClip = nil; close() } }
            .aiDialogs(host.ai, state: state, sharpen: sharpen)
            .addedEffectDialogs(host.importer, showImport: true, pick: host.pickFiles)
    }
}

private struct BrowserTracking: ViewModifier {
    let state: EditorState
    let host: EffectBrowserHost
    let nav: BrowserNav
    let ctx: BrowserCtx
    let catalog: EffectCatalog

    private func wanted() { host.wantRecommended = !ctx.audio && !nav.searching && nav.category == nil && nav.detail == nil }

    private func detailChanged() {
        wanted()
        if let detail = nav.detail { nav.shownDetail = detail }
    }

    private func refresh() {
        guard let id = nav.detail?.id else { return }
        nav.detail = catalog.find(id: id)
    }

    private func creatorsChanged(_ keys: [String]) {
        guard let page = ctx.creatorPage, !keys.contains(page) else { return }
        if nav.category?.hasPrefix(creatorPrefix) == true { nav.category = nil } else { nav.creator = nil }
    }

    func body(content: Content) -> some View {
        let keys: [String] = ctx.creators.keys.sorted()
        let page: String? = ctx.creatorPage
        let layer: Int64? = state.selectedLayer?.id
        content
            .onAppear(perform: wanted)
            .onChange(of: nav.searching) { _, _ in wanted() }
            .onChange(of: nav.category) { _, _ in wanted() }
            .onChange(of: nav.detail?.id) { _, _ in detailChanged() }
            .onChange(of: layer, initial: true) { _, _ in host.runQuick() }
            .onChange(of: ObjectIdentifier(catalog)) { _, _ in refresh() }
            .onChange(of: page) { _, _ in nav.packCategory = nil }
            .onChange(of: keys) { _, now in creatorsChanged(now) }
    }
}
