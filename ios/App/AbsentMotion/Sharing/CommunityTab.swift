import AmApp
import SwiftUI

struct CommunityTab: View {
    let app: IosAppState

    var body: some View { Hosted(make: { CommunityHost(app: app) }, stop: { $0.stop() }) { CommunityPage(app: app, host: $0) } }
}

private struct Pick {
    let item: CommunityItem
    let thumb: UIImage?
}

private struct CommunityPage: View {
    let app: IosAppState
    let host: CommunityHost
    @State private var page: Int32 = 0
    @State private var picked: Pick?
    @State private var below: CGFloat = 0

    var body: some View {
        Group {
            if !host.allowed { ErrorState(title: R.community_ask_title, note: R.community_ask_note, button: R.community_ask_button, action: host.connect) }
            else if host.loading { VStack(spacing: 0) { header; Skeletons() } }
            else if host.failed && host.refused { ErrorState(title: R.community_ask_title, note: R.mobile_data_refused, button: R.community_ask_button, action: host.again) }
            else if host.failed || host.index == nil { ErrorState(title: R.community_error_title, note: R.community_error_note, button: R.community_try_again, action: host.retry) }
            else if host.tooNew { MessageState(title: tr(R.community_too_new)) }
            else {
                VStack(spacing: 0) {
                    header
                    TabView(selection: Binding(get: { Int(page) }, set: { page = Int32($0) })) {
                        ForEach(0..<Int(host.categoryCount), id: \.self) { ItemsPage(host: host, page: Int32($0), below: below) { item, thumb in picked = Pick(item: item, thumb: thumb) }.tag($0) }
                    }
                    .tabViewStyle(.page(indexDisplayMode: .never)).fill(.top).ignoresSafeArea(.container, edges: .bottom)
                }
            }
        }
        .fill(.top)
        .onGeometryChange(for: CGFloat.self) { $0.safeAreaInsets.bottom } action: { below = $0 }
        .task(id: "\(host.allowed)-\(host.attempt)") { try? await host.load() }
        .task(id: host.polling) { if host.polling { try? await host.poll() } }
        .layer(picked) { pick in
            CommunityItemSheet(item: pick.item, client: host.client, engine: app.engine, onDismiss: { picked = nil }, onEffect: { host.effect(file: $0, item: pick.item) }, thumb: pick.thumb, count: host.count(item: pick.item)?.int64Value, onImport: host.importFile, onPresetBundle: host.presetBundle, onTool: { host.reviewed(file: $0, item: pick.item) }, onTheme: host.applyTheme)
        }
        .layer(host.toolReview) { review in ToolReviewDialog(review: review) { _ in host.toolReview = nil } }
    }

    private var header: some View {
        VStack(spacing: 0) {
            Color.clear.frame(height: 8)
            ShareCard(host: host).padding(.horizontal, 16)
            Color.clear.frame(height: 8)
            BrowseControls(host: host, page: page).padding(.horizontal, 16)
            Color.clear.frame(height: 8)
            CategoryBar(host: host, page: Binding(get: { Int(page) }, set: { page = Int32($0) })).padding(.horizontal, 16)
            Color.clear.frame(height: 4)
        }
    }
}

private struct ShareCard: View {
    let host: CommunityHost

    var body: some View {
        if !host.shareHidden {
            VStack(alignment: .leading, spacing: 4) {
                HStack(spacing: 12) {
                    label(tr(R.community_share_title), 15, Am.Navy, .medium).wide(.leading)
                    label(tr(R.community_share_button), 14, Am.OnNavy, .medium).padding(.horizontal, 14).padding(.vertical, 8).frame(minHeight: 36).background(Am.Navy, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                }
                HStack(alignment: .bottom, spacing: 12) {
                    label(tr(R.community_share_hint), 12, Am.HomeDim).lineSpacing(1.7).wide(.leading)
                    Press(action: { animate { host.hideShare() } }) { label(tr(R.community_share_hide), 13, Am.Navy, .medium).lineLimit(1).padding(.horizontal, 6).padding(.vertical, 4) }
                }
            }
            .padding(.horizontal, 16).padding(.vertical, 12).wide(.leading).background(Am.Card, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
            .contentShape(Rectangle()).onTapGesture { if let url = URL(string: host.form) { UIApplication.shared.open(url) } }
            .accessibilityElement(children: .contain).accessibilityAddTraits(.isLink)
        }
    }
}

private struct BrowseControls: View {
    let host: CommunityHost
    let page: Int32
    @State private var sorting = false
    @State private var sortAt = CGRect.zero
    @State private var tagsOpen = false

    var body: some View {
        let sortable = host.sortable(page: page)
        VStack(spacing: 0) {
            HStack(spacing: 6) {
                SearchField(Binding(get: { host.query }, set: { host.query = $0 }), hint: tr(R.community_search), home: true).frame(minHeight: 48)
                Press(tr(R.sounds_sort), enabled: sortable, action: { sorting = true }) { Icon(HomeIcons.shared.ArrowDown, 22, Am.Navy).box(48).background(Am.Card, in: RoundedRectangle(cornerRadius: 8, style: .continuous)) }
                    .dimmed(!sortable, 0.4).onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { sortAt = $0 }
                Press(action: { tagsOpen = true }) { label(tr(R.community_tags), 14, Am.Navy).padding(.horizontal, 10).padding(.vertical, 8).frame(minHeight: 48).background(Am.Card, in: RoundedRectangle(cornerRadius: 8, style: .continuous)) }
            }
            if !host.include.isEmpty || !host.exclude.isEmpty { filters }
        }
        .accessibilityElement(children: .contain)
        .layer(sorting) {
            Popup(at: sortAt, close: { sorting = false }) {
                PopupItem(tr(R.sounds_order_newest), checked: host.newest) { host.sortBy(newest: true); sorting = false }
                PopupItem(tr(R.sounds_order_az), checked: !host.newest) { host.sortBy(newest: false); sorting = false }
            }
        }
        .layer(tagsOpen) { TagsSheet(host: host, page: page) { tagsOpen = false } }
    }

    private var filters: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 6) {
                ForEach((host.include.sorted { "\($0)" < "\($1)" } + host.exclude.sorted { "\($0)" < "\($1)" }).compactMap { $0 as? String }, id: \.self) { tag in
                    let included = host.include.contains(tag)
                    let colour = included ? Am.HomeAccent : Am.Warning
                    Press(action: { host.dropTag(tag: tag) }) {
                        HStack(spacing: 4) {
                            Icon(included ? PanelIcons.shared.Check : ChromeIcons.shared.Minus, 14, colour)
                            label(tag, 12, colour)
                            Icon(HomeIcons.shared.Close, 12, colour)
                        }
                        .padding(.horizontal, 10).padding(.vertical, 8).background(Am.Card, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
                    }
                    .accessibilityLabel(tr(R.community_remove_filter, tag))
                }
                Press(action: host.clear) { label(tr(R.community_clear), 13, Am.Navy).padding(10) }
            }
        }
        .frame(minHeight: 44)
    }
}

private struct TagsSheet: View {
    let host: CommunityHost
    let page: Int32
    let close: () -> Void

    var body: some View {
        CommunitySheet(tr(R.community_tags), closeButton: true, back: close) {
            ForEach(host.tags(page: page), id: \.tag) { entry in
                let included = host.include.contains(entry.tag)
                let excluded = host.exclude.contains(entry.tag)
                let colour = included ? Am.HomeAccent : excluded ? Am.Warning : Am.Navy
                let status = included ? tr(R.community_include_tag, entry.tag) : excluded ? tr(R.community_exclude_tag, entry.tag) : entry.tag
                Press(action: { host.cycle(tag: entry.tag) }) {
                    HStack(spacing: 12) {
                        ZStack { if included || excluded { Icon(included ? PanelIcons.shared.Check : ChromeIcons.shared.Minus, 24, colour) } }.box(24)
                        label(entry.tag, 15, colour).wide(.leading)
                        label("\(entry.count)", 14, Am.HomeDim)
                    }
                    .padding(.vertical, 10).frame(minHeight: 48).contentShape(Rectangle())
                }
                .accessibilityLabel(entry.tag).accessibilityValue(status)
            }
        }
    }
}

private struct CategoryBar: View {
    let host: CommunityHost
    @Binding var page: Int
    private let neon = LinearGradient(colors: [Color(argb: Int32(bitPattern: 0xFFFF7A1A)), Color(argb: Int32(bitPattern: 0xFFFF2D95)), Color(argb: Int32(bitPattern: 0xFFB84DFF))], startPoint: .leading, endPoint: .trailing)

    var body: some View {
        let count = Int(host.categoryCount)
        let columns = (count + 1) / 2
        let rows = stride(from: 0, to: count, by: columns).map { Array($0..<min($0 + columns, count)) }
        VStack(spacing: 3) {
            ForEach(rows, id: \.self) { row in
                HStack(spacing: 3) {
                    ForEach(row, id: \.self) { segment($0) }
                    ForEach(0..<(columns - row.count), id: \.self) { _ in Color.clear.frame(maxWidth: .infinity) }
                }
                .frame(height: 34)
            }
        }
        .padding(3).background(Am.Card, in: RoundedRectangle(cornerRadius: 8, style: .continuous))
        .overlay { RoundedRectangle(cornerRadius: 8, style: .continuous).stroke(Am.HomeLine, lineWidth: 1) }
        .frame(maxWidth: 420).wide(.leading)
    }

    private func segment(_ index: Int) -> some View {
        let on = page == index
        let isNew = index == 0 && !on
        let text = tr(host.categoryLabel(page: Int32(index)))
        return Press(action: { animate { page = index } }) {
            Group {
                if isNew { Text(verbatim: text).font(UiType.font(14, .bold)).foregroundStyle(neon).shadow(color: Color(argb: Int32(bitPattern: 0xAAFF2D95)), radius: 5) }
                else { label(text, 14, on ? Am.OnNavy : Am.HomeMid, .semibold) }
            }
            .lineLimit(1).minimumScaleFactor(10.0 / 14.0).padding(.horizontal, 4).fill()
            .background(on ? Am.Navy : .clear, in: RoundedRectangle(cornerRadius: 6, style: .continuous))
        }
        .accessibilityAddTraits(on ? [.isSelected, .isButton] : .isButton)
    }
}

private struct ItemsPage: View {
    let host: CommunityHost
    let page: Int32
    let below: CGFloat
    let select: (CommunityItem, UIImage?) -> Void

    var body: some View {
        GeometryReader { space in
            let items = host.matches(page: page)
            let columns = [GridItem(.adaptive(minimum: space.size.width >= 900 ? 220 : 160), spacing: 12, alignment: .top)]
            if items.isEmpty { empty }
            else {
                ScrollView {
                    VStack(spacing: 0) {
                        if host.byDay(page: page) {
                            LazyVGrid(columns: columns, spacing: 12) {
                                ForEach(host.days(items: items), id: \.label) { day in
                                    Section {
                                        ForEach(day.items, id: \.self) { GridCard(host: host, item: $0, select: select) }
                                    } header: {
                                        label(day.label, 15, Am.Navy, .semibold).lineLimit(2).wide(.leading).padding(.top, 4)
                                    }
                                }
                            }
                        } else {
                            LazyVGrid(columns: columns, spacing: 12) { ForEach(items, id: \.self) { GridCard(host: host, item: $0, select: select) } }
                        }
                        FormLine().padding(.top, 8 + 12)
                    }
                    .padding(.horizontal, 16).padding(.top, 12).padding(.bottom, 28)
                }
                .contentMargins(.bottom, below, for: .automatic)
            }
        }
    }

    private var empty: some View {
        VStack(spacing: 0) {
            label(tr(host.filtered ? R.community_no_matches : R.community_empty), 15, Am.HomeMid).multilineTextAlignment(.center)
            Color.clear.frame(height: host.filtered ? 12 : 8)
            if host.filtered { BigButton(tr(R.community_clear_search_filters), primary: false, action: host.clear).fixedSize() } else { FormLine() }
        }
        .padding(.horizontal, 24).fill()
    }
}

private struct FormLine: View {
    var body: some View {
        Press(action: { if let url = URL(string: CommunityTabKt.COMMUNITY_FORM) { UIApplication.shared.open(url) } }) {
            label(tr(R.community_form_line), 14, Am.Navy, .medium).underline().multilineTextAlignment(.center).padding(.horizontal, 8).padding(.vertical, 6)
        }
        .wide()
    }
}

private struct GridCard: View {
    let host: CommunityHost
    let item: CommunityItem
    let select: (CommunityItem, UIImage?) -> Void
    @State private var loaded: CardThumb?
    @State private var logo: ImageVector?
    @State private var palette: ThemeColours?

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: 12, style: .continuous)
        let still = loaded?.still
        Press(action: { select(item, still) }) {
            VStack(alignment: .leading, spacing: 0) {
                picture(still).frame(maxWidth: .infinity).aspectRatio(1, contentMode: .fit).rounded(10)
                Color.clear.frame(height: 8)
                label(item.title.isEmpty ? item.name : item.title, 14, Am.Navy, .semibold).lineLimit(1)
                if !item.creator.isEmpty { label(tr(R.community_by, item.creator), 12, Am.HomeMid).lineLimit(1).padding(.top, 2) }
            }
            .padding(8).background(Am.Card, in: shape).overlay { shape.stroke(Am.HomeLine, lineWidth: 1) }.contentShape(shape)
        }
        .onAppear { host.shown(item: item) }
        .onDisappear { host.hidden(item: item) }
        .task(id: host.key(item: item)) {
            loaded = try? await host.thumb(item: item)
            if item.kind == .tool { logo = try? await host.toolLogo(item: item) }
            if item.kind == .theme { palette = try? await host.theme(item: item) }
        }
    }

    private func picture(_ still: UIImage?) -> some View {
        ZStack {
            if still != nil && item.kind != .bundle { Checkered(cell: 5) } else if still == nil && loaded == nil { Skeleton() } else { Am.HomePanel }
            if item.kind == .tool { Icon(logo ?? HomeIcons.shared.ToolsTab, 56, Am.Navy) }
            else if item.kind == .theme { if let palette { ThemeSketch(colours: palette) } }
            else if let file = loaded?.file { EffectPicture(catalog: CommunityTabKt.communityFiles, path: file) }
            else if let still { Image(uiImage: still).resizable().when(item.kind == .bundle) { $0.scaledToFill() }.when(item.kind != .bundle) { $0.scaledToFit() } }
            else if loaded != nil { Icon(HomeIcons.shared.CommunityTab, 36, Am.HomeMid) }
        }
        .animation(.fast, value: loaded != nil)
        .overlay(alignment: .bottomTrailing) {
            if let count = host.count(item: item)?.int64Value {
                ViewThatFits(in: .horizontal) {
                    label(downloadsText(count), 10, Am.HomeMid).lineLimit(1).fixedSize().padding(.horizontal, 6).padding(.vertical, 2).background(Am.Card, in: RoundedRectangle(cornerRadius: 6, style: .continuous))
                    EmptyView()
                }
                .padding(4)
            }
        }
        .clipped()
    }
}

private struct Skeletons: View {
    var body: some View {
        GeometryReader { space in
            let columns = [GridItem(.adaptive(minimum: space.size.width >= 900 ? 220 : 160), spacing: 12, alignment: .top)]
            LazyVGrid(columns: columns, spacing: 12) {
                ForEach(0..<6, id: \.self) { _ in
                    let shape = RoundedRectangle(cornerRadius: 12, style: .continuous)
                    VStack(alignment: .leading, spacing: 0) {
                        Skeleton().aspectRatio(1, contentMode: .fit).rounded(10)
                        Color.clear.frame(height: 8)
                        Skeleton().frame(height: 12).rounded(6).frame(maxWidth: .infinity, alignment: .leading).padding(.trailing, 0).scaleEffect(x: 0.62, anchor: .leading).frame(height: 20)
                        Skeleton().frame(height: 10).rounded(5).scaleEffect(x: 0.4, anchor: .leading).padding(.top, 2).frame(height: 16)
                    }
                    .padding(8).background(Am.Card, in: shape).overlay { shape.stroke(Am.HomeLine, lineWidth: 1) }
                }
            }
            .padding(.horizontal, 16).padding(.top, 12).padding(.bottom, 28)
        }
        .allowsHitTesting(false).accessibilityHidden(true)
    }
}

private struct ErrorState: View {
    let title: Int32
    let note: Int32
    let button: Int32
    let action: () -> Void

    var body: some View {
        VStack(spacing: 0) {
            Icon(HomeIcons.shared.CommunityTab, 40, Am.HomeMid)
            label(tr(title), 19, Am.Navy, .bold).multilineTextAlignment(.center).padding(.top, 14)
            label(tr(note), 14, Am.HomeMid).lineSpacing(2.3).multilineTextAlignment(.center).padding(.top, 8)
            Color.clear.frame(height: 18)
            Press(action: action) { label(tr(button), 14, Am.OnNavy, .semibold).padding(.horizontal, 20).padding(.vertical, 10).background(Am.Navy, in: RoundedRectangle(cornerRadius: 8, style: .continuous)) }
        }
        .padding(.horizontal, 32).fill()
    }
}

private struct MessageState: View {
    let title: String

    var body: some View {
        VStack(spacing: 0) {
            Icon(HomeIcons.shared.CommunityTab, 40, Am.HomeMid)
            label(title, 17, Am.Navy, .semibold).multilineTextAlignment(.center).padding(.top, 14)
        }
        .padding(.horizontal, 32).fill()
    }
}
