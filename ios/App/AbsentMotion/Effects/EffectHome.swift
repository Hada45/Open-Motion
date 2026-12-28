import AmApp
import SwiftUI

extension BrowserCtx {
    var recentEffects: [EffectDefinition] {
        var seen = Set<String>()
        return (host.model.recent as [AnyObject]).compactMap { ($0 as? String).flatMap { catalog.find(id: $0) } }.filter { seen.insert($0.id).inserted }
    }

    var starred: [(EffectDefinition, EffectPreset?)] {
        let presets = (host.presetFavourites.resolve(definitions: catalog.definitions) as [KotlinPair<EffectDefinition, EffectPreset>]).compactMap { pair -> (EffectDefinition, EffectPreset?)? in
            guard let effect = pair.first, let preset = pair.second else { return nil }
            return (effect, preset)
        }
        let plain = host.model.favourites.compactMap { ($0 as? String).flatMap { catalog.find(id: $0) } }.map { ($0, nil as EffectPreset?) }
        return presets + plain
    }
}

struct HomePage: View {
    let ctx: BrowserCtx

    var body: some View {
        let math = PageMath(ctx)
        let columns = ctx.twoPane ? 4 : 2
        let rows = stride(from: 0, to: math.listed.count, by: columns).map { Array(math.listed[$0..<min($0 + columns, math.listed.count)]) }
        ScrollView {
            VStack(spacing: 0) {
                RecommendedBlock(ctx: ctx, padding: 10)
                Pager(ctx: ctx)
                ForEach(rows.indices, id: \.self) { index in
                    HStack(spacing: 1.5) {
                        ForEach(rows[index], id: \.0) { item in CategoryTile(ctx: ctx, key: item.0, name: item.1).frame(height: 66.5).padding(.bottom, 1.5) }
                        ForEach(0..<(columns - rows[index].count), id: \.self) { _ in Color.clear.frame(maxWidth: .infinity) }
                    }
                }
            }
            .background { PullBack(ctx: ctx) }
        }
        .scrollIndicators(.hidden)
    }
}

struct RecommendedBlock: View {
    let ctx: BrowserCtx
    let padding: CGFloat
    @State private var room: CGFloat = 0

    var body: some View {
        let effects = ctx.host.recommended
        if !effects.isEmpty {
            let width = min(max((room - padding * 2 - 16) / 3, 24), 121)
            VStack(alignment: .leading, spacing: 6) {
                label(tr(R.desk_recommended), 12, Am.OnDarkDim, .medium).padding(.leading, padding).accessibilityAddTraits(.isHeader)
                HStack(alignment: .top, spacing: 8) {
                    ForEach(effects, id: \.id) { effect in
                        EffectTile(catalog: ctx.catalog, effect: effect, width: width, favourite: ctx.favourites.contains(effect.id), recommended: true, tap: { ctx.pick(effect) }, hold: { ctx.hold(effect, $0) })
                    }
                }
                .padding(.horizontal, padding).padding(.vertical, 4)
                .background(Am.PanelInset, in: RoundedRectangle(cornerRadius: 8, style: .continuous))
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            .padding(.top, 8).background(Am.PanelInset)
            .onGeometryChange(for: CGFloat.self) { $0.size.width } action: { room = $0 }
        }
    }
}

struct Pager: View {
    let ctx: BrowserCtx
    @Environment(\.layoutDirection) private var direction

    var body: some View {
        let nav = ctx.nav
        let fav = nav.favPage && !ctx.twoPane
        let shown: [(EffectDefinition, EffectPreset?)] = fav ? ctx.starred : Array(ctx.recentEffects.prefix(10)).map { ($0, nil) }
        ZStack {
            ZStack {
                if fav { favourites(shown) } else { recents(shown) }
                if shown.isEmpty {
                    label(tr(fav ? R.effectbrowser_favorite_empty : R.effectbrowser_recent_empty), 13, Am.OnDarkDim).multilineTextAlignment(.center).padding(.horizontal, 24)
                }
            }
            .id(fav)
            .transition(.opacity)
            if !ctx.twoPane {
                EffectPageDots(fav: nav.favPage) { nav.favPage = $0 }.frame(maxHeight: .infinity, alignment: .bottom)
            }
        }
        .animation(.easeOut(duration: 0.15), value: fav)
        .frame(height: 210)
        .modifier(PagerSwipe(on: !ctx.twoPane, fav: nav.favPage) { nav.favPage = $0 })
    }

    private func favourites(_ shown: [(EffectDefinition, EffectPreset?)]) -> some View {
        let columns = stride(from: 0, to: shown.count, by: 2).map { Array(shown[$0..<min($0 + 2, shown.count)]) }
        return ScrollView(.horizontal) {
            HStack(alignment: .top, spacing: 0) {
                ForEach(columns.indices, id: \.self) { index in
                    VStack(spacing: 0) {
                        ForEach(columns[index].indices, id: \.self) { row in
                            let item = columns[index][row]
                            EffectTile(catalog: ctx.catalog, effect: item.0, width: 62, favourite: true, preset: item.1, tap: { ctx.addOrDetail(item.0, item.1) }, hold: { ctx.hold(item.0, $0) }).frame(height: 100, alignment: .top)
                        }
                        if columns[index].count < 2 { Color.clear.frame(height: 100) }
                    }
                    .frame(width: 68)
                }
            }
            .padding(.horizontal, 10).padding(.vertical, 5)
        }
        .scrollIndicators(.hidden)
        .frame(maxHeight: .infinity, alignment: .top)
    }

    private func recents(_ shown: [(EffectDefinition, EffectPreset?)]) -> some View {
        let favourites = ctx.favourites
        return VStack(spacing: 0) {
            ForEach(0..<2, id: \.self) { row in
                HStack(spacing: 0) {
                    ForEach(0..<5, id: \.self) { col in
                        ZStack {
                            if let effect = shown[safe: row * 5 + col]?.0 {
                                EffectTile(catalog: ctx.catalog, effect: effect, width: 62, favourite: favourites.contains(effect.id), tap: { ctx.pick(effect) }, hold: { ctx.hold(effect, $0) })
                            }
                        }
                        .frame(maxWidth: .infinity, maxHeight: 100, alignment: .top)
                    }
                }
                .frame(height: 100)
            }
        }
        .padding(.horizontal, 10).padding(.vertical, 5).frame(maxHeight: .infinity, alignment: .top)
    }
}

struct PagerSwipe: ViewModifier {
    let on: Bool
    let fav: Bool
    let go: (Bool) -> Void

    func body(content: Content) -> some View {
        if on { content.effectPageSwipe(fav, go) } else { content }
    }
}

struct CategoryTile: View {
    let ctx: BrowserCtx
    let key: String
    let name: String
    @State private var spot = Spot()

    private var slug: String? { key.hasPrefix(creatorPrefix) ? String(key.dropFirst(creatorPrefix.count)) : nil }

    private var enabled: Bool {
        key != ctx.blocked || ctx.catalog.listed(category: key).contains { $0.usable(blocked: key, layerKind: nil) }
    }

    private var picture: String? {
        ctx.catalog.listed(category: key).first { (!$0.isAdded || key == AddedEffectsKt.AddedEffectCategory) && !$0.alsoIn.contains(key) }?.thumbnail
    }

    var body: some View {
        let slugs = slug.flatMap { ctx.creators[$0] }.map { Array(Set($0.map(\.addedCreator))).sorted() }.flatMap { $0.isEmpty ? nil : $0 } ?? slug.map { [$0] } ?? []
        Press(name, scale: 0.93, long: slug == nil ? nil : { ctx.nav.menu = .creator(slugs, true, spot.frame) }, action: { withAnimation(.enter) { ctx.nav.category = key } }) {
            ZStack {
                backdrop
                Color.black.opacity(0.55)
                if key == "new" { SlidingNewLabel(text: name, size: 16, outline: 5).padding(.horizontal, 8) }
                else { label(name, 15, .white, .bold).multilineTextAlignment(.center).padding(.horizontal, 8) }
                if slug != nil { AddedCorner().frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottomLeading) }
            }
            .frame(maxWidth: .infinity).clipped().contentShape(Rectangle())
        }
        .dimmed(!enabled)
        .onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { spot.frame = $0 }
    }

    @ViewBuilder private var backdrop: some View {
        if let slug { EffectThumb(catalog: ctx.catalog, path: ctx.creators[slug].flatMap { EffectBrowserKt.creatorPicture(effects: $0, covers: ctx.host.covers) }, crop: true) }
        else if key == "ai" { AiBackdropView() }
        else if key == "audio" { AudioBackdropView(seed: 0) }
        else { EffectThumb(catalog: ctx.catalog, path: picture, crop: true) }
    }
}

struct FavouritesPane: View {
    let ctx: BrowserCtx

    var body: some View {
        let starred = ctx.starred
        if starred.isEmpty {
            label(tr(R.effectbrowser_favorite_empty), 15, Am.OnDarkDim).multilineTextAlignment(.center).padding(.horizontal, 24).frame(maxWidth: .infinity, maxHeight: .infinity)
        } else {
            ScrollView {
                VStack(alignment: .leading, spacing: 0) {
                    label(tr(R.effectbrowser_favorite), 15, Am.OnDark, .medium).padding(.leading, 6).padding(.top, 6).padding(.bottom, 10)
                    LazyVGrid(columns: [GridItem(.adaptive(minimum: 110), spacing: 0, alignment: .topLeading)], spacing: 0) {
                        ForEach(starred.indices, id: \.self) { index in
                            let item = starred[index]
                            EffectTile(catalog: ctx.catalog, effect: item.0, favourite: true, preset: item.1, tap: { ctx.addOrDetail(item.0, item.1) }, hold: { ctx.hold(item.0, $0) })
                        }
                    }
                    .environment(\.tileFills, true)
                }
                .padding(10)
            }
            .scrollIndicators(.hidden)
        }
    }
}
