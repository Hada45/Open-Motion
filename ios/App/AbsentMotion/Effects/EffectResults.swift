import AmApp
import SwiftUI

struct ResultsPage: View {
    let ctx: BrowserCtx

    private var columns: [GridItem] {
        [GridItem(.adaptive(minimum: ctx.twoPane ? 120 : 110), spacing: 0, alignment: .topLeading)]
    }

    private func grid<Cells: View>(@ViewBuilder _ cells: () -> Cells) -> some View {
        LazyVGrid(columns: columns, spacing: 0, content: cells).environment(\.tileFills, true)
    }

    var body: some View {
        let nav = ctx.nav
        let catalog = ctx.catalog
        let creators = ctx.creators
        let hits = EffectBrowserKt.searchHits(catalog: catalog, query: nav.query, audio: ctx.audio, searching: nav.searching)
        let byPreset = Set(((hits.second as? [EffectDefinition]) ?? []).map(\.id))
        let creatorPage = ctx.creatorPage
        let folders = EffectBrowserKt.folderCategoriesOf(creators: creators, creatorPage: creatorPage) as [String: [EffectDefinition]]?
        let categoryPage = EffectBrowserKt.categoryPageOf(category: nav.category, searching: nav.searching, audio: ctx.audio, creatorPage: creatorPage)
        let sections = categoryPage.map { page in
            (catalog.packSections(category: page, packs: creators, name: { ctx.name($0, creators[$0] ?? []) }, all: ctx.state.settings.packsInCategories) as [KotlinPair<NSString, NSArray>])
        } ?? []
        let results = (EffectBrowserKt.browserResults(catalog: catalog, creators: creators, category: nav.category, creatorPage: creatorPage, packCategory: nav.packCategory,
                                                      folderCategories: folders, searching: nav.searching, audio: ctx.audio, hits: hits) as [EffectDefinition])
        let addedPage = !nav.searching && nav.category == AddedEffectsKt.AddedEffectCategory
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 0) {
                grid { head(creators: creators, folders: folders, addedPage: addedPage) }
                if addedPage && nav.creator == nil && creators.isEmpty { AddedEffectsEmpty() }
                grid {
                    actions
                    ForEach(results, id: \.id) { effect in
                        EffectTile(catalog: catalog, effect: effect, favourite: ctx.favourites.contains(effect.id),
                                   tap: { if byPreset.contains(effect.id) { nav.detail = effect } else { ctx.pick(effect) } }, hold: { ctx.hold(effect, $0) })
                    }
                }
                ForEach(sections.indices, id: \.self) { index in
                    let key = (sections[index].first as String?) ?? ""
                    let effects = (sections[index].second as? [EffectDefinition]) ?? []
                    SectionHeading(name: ctx.name(key, creators[key] ?? []))
                    grid {
                        ForEach(effects, id: \.id) { effect in
                            EffectTile(catalog: catalog, effect: effect, favourite: ctx.favourites.contains(effect.id), tap: { ctx.pick(effect) }, hold: { ctx.hold(effect, $0) })
                        }
                    }
                }
            }
            .padding(10).background { PullBack(ctx: ctx) }
        }
        .scrollIndicators(.hidden)
    }

    @ViewBuilder private var actions: some View {
        let nav = ctx.nav
        if PlatformFeatures.shared.ai && (nav.searching || nav.category == "ai") {
            ForEach(AiAction.entries.filter { $0.offered && (!ctx.audio || $0.sound) && matchesAny(nav.query, [tr($0.title)] + $0.aliases) }, id: \.name) { action in
                AiTile(action: action, layer: ctx.layer, ai: ctx.host.ai)
            }
        }
    }

    @ViewBuilder private func head(creators: [String: [EffectDefinition]], folders: [String: [EffectDefinition]]?, addedPage: Bool) -> some View {
        let nav = ctx.nav
        let catalog = ctx.catalog
        let captions = tr(R.auto_captions)
        if PlatformFeatures.shared.ai && ctx.hasSound && (nav.category == "ai" || nav.searching && matchesAny(nav.query, [captions])) {
            AudioTile(title: captions, seed: 5, enabled: true) { ctx.state.playing = false; nav.captionClip = ctx.layer?.id }
        }
        if !nav.searching, let folders, nav.packCategory == nil {
            let names = Dictionary(texts(catalog.categories as! [KotlinPair<NSString, NSString>]), uniquingKeysWith: { first, _ in first })
            let order = catalog.categories.compactMap { $0.first as String? }
            let sorted = folders.sorted { (order.firstIndex(of: $0.key) ?? Int.max) < (order.firstIndex(of: $1.key) ?? Int.max) }
            ForEach(sorted, id: \.key) { entry in
                FolderTile(catalog: catalog, name: names[entry.key] ?? entry.key, count: entry.value.count, picture: entry.value.compactMap(\.addedPicture).first) { withAnimation(.enter) { nav.packCategory = entry.key } }
            }
        }
        if addedPage && nav.creator == nil { AddedHead(ctx: ctx, creators: creators) }
    }
}

struct AddedHead: View {
    let ctx: BrowserCtx
    let creators: [String: [EffectDefinition]]

    var body: some View {
        let catalog = ctx.catalog
        let groups = ctx.host.groups
        let folders = Dictionary(uniqueKeysWithValues: groups.map { ($0.name, EffectBrowserKt.groupFolder(group: $0, definitions: catalog.definitions)) })
        let handled = Set(folders.values.compactMap { $0.first as String? })
        let shownCreators = Set(catalog.shownAddedCreators.compactMap { $0 as? String })
        let tile = { (group: OfficialPackGroup) -> PackTile in
            let folder = folders[group.name]?.first as String?
            let slugs = (folders[group.name]?.second as? [String]) ?? []
            let download = { if CommunityTabKt.sessionAllowed { ctx.nav.openPack = group } else { ctx.nav.askPack = group } }
            return PackTile(group: group, slugs: slugs, add: download,
                            open: { if let folder { withAnimation(.enter) { ctx.nav.creator = folder } } else { download() } },
                            hold: { ctx.nav.menu = .creator(slugs, slugs.contains { shownCreators.contains($0) }, $0) })
        }
        let late = EffectBrowserKt.LatePacks
        ForEach(groups.filter { !late.contains($0.name) }, id: \.name) { tile($0) }
        let rest = creators.sorted { ctx.name($0.key, $0.value).lowercased() < ctx.name($1.key, $1.value).lowercased() }.filter { !handled.contains($0.key) }
        ForEach(rest, id: \.key) { entry in
            CreatorTile(catalog: catalog, name: ctx.name(entry.key, entry.value), picture: EffectBrowserKt.creatorPicture(effects: entry.value, covers: ctx.host.covers),
                        tap: { withAnimation(.enter) { ctx.nav.creator = entry.key } }, hold: { ctx.nav.menu = .creator([entry.key], shownCreators.contains(entry.key), $0) })
        }
        AddTile { ctx.host.pickFiles() }
        ForEach(groups.filter { late.contains($0.name) }, id: \.name) { tile($0) }
    }
}

struct AddedEffectsEmpty: View {
    @Environment(\.openURL) private var open

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            label(tr(R.added_effect_empty_title), 16, Am.OnDark, .bold)
            label(tr(R.added_effect_empty_body), 14, Am.OnDarkDim)
            label(tr(R.added_effect_safety), 14, Am.OnDarkDim)
            Press(tr(R.added_effect_guide), scale: 1, action: {
                if let url = URL(string: "https://github.com/Comett1225/AbsentMotion-Community/blob/main/effects/README.md") { open(url) }
            }) { label(tr(R.added_effect_guide), 14, Am.Accent).padding(.vertical, 8) }
        }
        .padding(12).frame(maxWidth: .infinity, alignment: .leading)
    }
}

struct PullBack: UIViewRepresentable {
    let ctx: BrowserCtx

    func makeUIView(context: Context) -> PullProbe { PullProbe() }

    func updateUIView(_ view: PullProbe, context: Context) {
        let nav = ctx.nav
        let math = PageMath(ctx)
        view.enabled = nav.detail == nil && !nav.searching && (nav.packCategory != nil || nav.creator != nil || nav.fromAudio || (nav.category != nil && !ctx.audio)) && math.count >= 0
        view.moved = { nav.pulled = $0 }
        view.finished = { far in
            if far { ctx.back() }
            withAnimation(far ? nil : .fast) { nav.pulled = 0 }
        }
    }
}

final class PullProbe: UIView {
    var enabled = false
    var moved: (CGFloat) -> Void = { _ in }
    var finished: (Bool) -> Void = { _ in }
    private weak var scroll: UIScrollView?
    private var watch: NSKeyValueObservation?
    private var active = false
    private let limit: CGFloat = 76

    override func didMoveToWindow() {
        super.didMoveToWindow()
        watch = nil
        var up: UIView? = superview
        while let view = up, !(view is UIScrollView) { up = view.superview }
        guard let found = up as? UIScrollView else { return }
        scroll = found
        found.panGestureRecognizer.addTarget(self, action: #selector(pan(_:)))
        watch = found.observe(\.contentOffset, options: [.new]) { [weak self] view, _ in
            guard let self, self.enabled, view.panGestureRecognizer.state == .changed else { return }
            let over = -(view.contentOffset.y + view.adjustedContentInset.top)
            if over > 0 { self.active = true; self.moved(over) } else if self.active { self.active = false; self.moved(0) }
        }
    }

    override func willMove(toWindow newWindow: UIWindow?) {
        if newWindow == nil { scroll?.panGestureRecognizer.removeTarget(self, action: #selector(pan(_:))); watch = nil }
        super.willMove(toWindow: newWindow)
    }

    @objc private func pan(_ gesture: UIPanGestureRecognizer) {
        guard active, gesture.state == .ended || gesture.state == .cancelled, let scroll else { return }
        active = false
        let over = -(scroll.contentOffset.y + scroll.adjustedContentInset.top)
        let velocity = gesture.velocity(in: scroll).y
        finished(enabled && (over >= limit || (over >= 26 && velocity >= 520)))
    }
}

func matchesAny(_ query: String, _ texts: [String]) -> Bool {
    SearchFieldKt.matchesSearch(query: query, texts: KotlinArray<NSString>(size: Int32(texts.count)) { texts[$0.intValue] as NSString })
}
