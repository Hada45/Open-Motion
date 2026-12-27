import AmApp
import SwiftUI

struct FontPreview: View {
    let library: FontLibrary
    let name: String
    let content: String
    var size: CGFloat = 20
    @State private var face: (font: CTFont, upper: Bool)?
    @State private var tick = 0

    var body: some View {
        Text(verbatim: face?.upper == true ? content.uppercased() : content).font(face.map { Font($0.font) } ?? UiType.font(size)).foregroundStyle(Am.OnDark)
            .lineLimit(1).minimumScaleFactor(0.4).environment(\.layoutDirection, .leftToRight).fill()
            .task(id: name) {
                guard let file = library.renderFile(name: name) else { face = nil; return }
                let index = library.fontIndex(name: name)
                face = (Typefaces.font(file.path, index: Int(index), size: size), FontFileKt.uppercaseOnly(file: file, index: index))
            }
    }
}

private func onlineFonts(_ openURL: OpenURLAction) {
    if let url = URL(string: "https://online-fonts.com/") { openURL(url) }
}

private struct FontStar: View {
    let on: Bool
    let name: String
    let action: () -> Void

    var body: some View {
        Press(name, action: action) {
            Icon(on ? PanelIcons.shared.StarFilled : PanelIcons.shared.Star, 20, on ? Am.Favorite : Am.OnDark.opacity(0.38)).scaleEffect(on ? 1 : 0.92).animation(.bouncy, value: on).box(34)
        }
        .accessibilityAddTraits(on ? .isSelected : [])
    }
}

struct FontBrowser: View {
    let library: FontLibrary
    var sample: String?
    let select: (String) -> Void
    let close: () -> Void

    var body: some View {
        Hosted(make: { FontBrowserHost(library: library, onSelect: select, sample: sample) }, stop: { $0.close() }) { host in
            FontBrowserBody(host: host, close: close)
        }
    }
}

private struct FontBrowserBody: View {
    let host: FontBrowserHost
    let close: () -> Void
    @State private var drawer = false
    @State private var daFont = false
    @State private var languageMenu = false
    @State private var languageAt = CGRect.zero
    @State private var first = 0
    @FocusState private var typing: Bool
    @Environment(\.wide) private var wide
    @Environment(\.tablet) private var tablet
    @Environment(\.openURL) private var openURL

    private var searching: Bool { !(host.search ?? "").trimmingCharacters(in: .whitespaces).isEmpty }

    var body: some View {
        let results = host.results
        ZStack {
            VStack(spacing: 0) {
                bar
                if host.search != nil { sources }
                ScrollViewReader { proxy in
                    ZStack(alignment: .trailing) {
                        ScrollView { list(results) }
                        GridSlider(count: results.local.count) { proxy.scrollTo(results.local[$0].name.xml, anchor: .top) }
                    }
                    .onChange(of: host.source) { _, _ in if let top = host.results.local.first { proxy.scrollTo(top.name.xml, anchor: .top) } }
                }
            }
            .background(Am.PanelInset)
            .gesture(DragGesture(minimumDistance: 28).onEnded { g in
                guard abs(g.translation.width) > abs(g.translation.height) * 1.5 else { return }
                if g.translation.width > 70 && g.startLocation.x > 24 && !drawer && !host.loading && !daFont { animate { drawer = true } }
                else if g.translation.width < -70 && drawer { animate { drawer = false } }
            })
            if drawer { drawerView.transition(.opacity) }
            if daFont {
                DaFontPanel(host: host, initial: host.search) { animate { daFont = false } }.background(Am.PanelInset).modifier(SwipeBack { animate { daFont = false } }).transition(.move(edge: .trailing))
            }
            if host.loading {
                Color.black.opacity(0.5).contentShape(Rectangle()).onTapGesture {}.overlay {
                    VStack(spacing: 8) { Spinner(); label(tr(R.loading_font), 16, .white) }
                }
            }
        }
        .animation(.enter, value: drawer)
        .animation(.enter, value: daFont)
        .when(!tablet) { $0.modifier(SwipeBack { if drawer { drawer = false } else if host.search != nil || host.source != .all { endSearch() } else { close() } }) }
        .layer(host.deleting) { entry in
            AppDialog(tr(R.remove_this_imported_font), entry.name.label, cancel: { host.deleting = nil }) {
                DialogPill(tr(R.delete_font)) { host.delete(entry: entry) }
                DialogPill(tr(R.cancel), primary: false, editor: true) { host.deleting = nil }
            }
        }
        .layer(host.notice) { notice in
            AppDialog(tr(notice.title), tr(notice.body, notice.detail), cancel: { host.notice = nil }) { DialogPill(tr(R.ok)) { host.notice = nil } }
        }
    }

    private var title: String {
        if let id = host.title { return tr(id.int32Value) }
        if let language = host.titleLanguage { return tr(R.font_title_language, tr(language.int32Value)) }
        if let category = host.titleCategory { return tr(R.font_title_category, tr(category.int32Value)) }
        return tr(R.font_title_filtered)
    }

    private func endSearch() {
        host.setSearch(text: nil)
        host.source = .all
        typing = false
    }

    private var bar: some View {
        HStack(spacing: 0) {
            BarButton(TextIcons.shared.Menu, tr(R.font_menu), width: 42, size: CGSize(width: 24, height: 24)) { animate { drawer = true } }
            if !tablet && host.search == nil { BarButton(ChromeIcons.shared.Back, tr(R.topbar_back), width: 42, action: close) }
            if let text = host.search {
                TextField("", text: Binding(get: { text }, set: { host.setSearch(text: $0) }), prompt: label(tr(R.type_here_to_search), 16, Am.OnDark.opacity(0.3)))
                    .font(UiType.font(16)).foregroundStyle(Am.Gold).tint(Am.Accent).focused($typing).submitLabel(.search).autocorrectionDisabled().wide()
                    .onAppear { typing = true }
            } else { label(title, 16, Am.OnDark).lineLimit(1).multilineTextAlignment(.center).wide() }
            if host.search == nil {
                BarButton(TextIcons.shared.Recent, tr(R.font_source_recent), width: 42, tint: host.source == .recent ? Am.Accent : Am.OnDark) {
                    host.source = host.source == .recent ? .all : .recent
                }
            }
            BarButton(host.search == nil ? TextIcons.shared.Search : TextIcons.shared.Tick, tr(host.search == nil ? R.font_search : R.done), width: 42) {
                if host.search == nil { host.setSearch(text: ""); host.source = .all } else { endSearch() }
            }
        }
        .frame(height: 42).overlay(alignment: .bottom) { Am.Line.frame(height: 0.5) }
    }

    private var sources: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
                ForEach([FontSource.all, .imported, .app, .device, .google, .recent], id: \.name) { option in
                    let on = option == host.source
                    Press(tr(host.sourceLabel(option: option)), action: { if !on { host.source = option } }) {
                        label(tr(host.sourceLabel(option: option)), 13, on ? Am.OnAccent : Am.OnDark).lineLimit(1).padding(.horizontal, 14).padding(.vertical, 6).frame(minHeight: 32)
                            .background(on ? Am.Accent : Am.Field, in: Capsule())
                    }
                    .accessibilityAddTraits(on ? .isSelected : [])
                }
            }
            .padding(.horizontal, 8)
        }
        .frame(height: 44)
    }

    @ViewBuilder private func list(_ results: FontResults) -> some View {
        let favourites = host.favourites
        VStack(spacing: 0) {
            LazyVGrid(columns: wide ? [GridItem(.adaptive(minimum: 180), spacing: 0)] : [GridItem(.flexible(), spacing: 0), GridItem(.flexible(), spacing: 0)], spacing: 0) {
                ForEach(results.local, id: \.name.xml) { entry in cell(entry, favourites).id(entry.name.xml) }
            }
            if !results.google.isEmpty && host.source == .all {
                SectionLine(title: tr(R.font_source_google))
            }
            LazyVStack(spacing: 0) { ForEach(results.google, id: \.family) { family in googleRow(family) } }
            if host.source == .google && !searching { label(tr(R.font_google_hint), 13, Am.Caption).multilineTextAlignment(.center).wide().padding(16) }
            Press(tr(R.dafont_find), action: { animate { daFont = true } }) {
                VStack(alignment: .leading, spacing: 4) {
                    label(tr(R.dafont_find), 15, Am.Gold)
                    label(tr(R.dafont_hint), 12, Am.Caption).multilineTextAlignment(.leading)
                }
                .padding(.horizontal, 16).padding(.vertical, 12).wide(.leading)
            }
            if !results.open.isEmpty {
                SectionLine(title: tr(R.open_fonts))
                LazyVGrid(columns: wide ? [GridItem(.adaptive(minimum: 180), spacing: 0)] : [GridItem(.flexible(), spacing: 0), GridItem(.flexible(), spacing: 0)], spacing: 0) {
                    ForEach(results.open, id: \.name.xml) { entry in cell(entry, favourites) }
                }
            }
            Press(tr(R.online_fonts_find), action: { onlineFonts(openURL) }) {
                VStack(alignment: .leading, spacing: 4) {
                    label(tr(R.online_fonts_find), 15, Am.Gold)
                    label(tr(R.online_fonts_hint), 12, Am.Caption).multilineTextAlignment(.leading)
                }
                .padding(.horizontal, 16).padding(.vertical, 12).wide(.leading)
            }
        }
    }

    private func cell(_ entry: FontEntry, _ favourites: Set<String>) -> some View {
        let imported = entry.name.source == "imported"
        return Press(entry.name.label, long: imported ? { host.deleting = entry } : nil, action: { host.choose(name: entry.name.xml) }) {
            ZStack {
                VStack(spacing: 0) {
                    FontPreview(library: host.library, name: entry.name.xml, content: host.example).frame(height: 46).padding(.top, 13).padding(.horizontal, 10)
                    Spacer(minLength: 0)
                    label(entry.name.label, 12, Am.OnDark).lineLimit(2).multilineTextAlignment(.center).padding(.leading, 10).padding(.trailing, 25).padding(.bottom, 13)
                }
                if entry.category == 100 { Icon(TextIcons.shared.Import, 13, Am.OnDark.opacity(0.38)).padding(8).fill(.topLeading) }
                if host.needsDownload(entry: entry) { Icon(TextIcons.shared.Cloud, 15, Am.OnDark.opacity(0.38)).padding(8).fill(.topTrailing).accessibilityLabel(tr(R.font_downloads_when_chosen)) }
            }
            .frame(height: 100).overlay { Rectangle().strokeBorder(Am.Line, lineWidth: 0.5) }
        }
        .overlay(alignment: .bottomTrailing) { FontStar(on: favourites.contains(entry.name.xml), name: tr(R.font_favorite)) { host.favourite(name: entry.name.xml) } }
    }

    private func googleRow(_ family: GoogleFamily) -> some View {
        Press(family.family, action: { host.chooseFamily(family: family) }) {
            HStack {
                VStack(alignment: .leading, spacing: 0) {
                    label(family.family, 15, Am.OnDark).lineLimit(1)
                    if let id = categoryText(family.category) { label(tr(id), 11, Am.Caption).lineLimit(1) }
                }
                .wide(.leading)
                if host.downloading == family.family { Spinner().frame(width: 18, height: 18).box(34) }
                else { Icon(HomeIcons.shared.Download, 18, Am.OnDark.opacity(0.38)).box(34).accessibilityLabel(tr(R.font_downloads_when_chosen)) }
            }
            .padding(.leading, 14).padding(.trailing, 8).padding(.vertical, 6).frame(minHeight: 56).overlay { Rectangle().strokeBorder(Am.Line, lineWidth: 0.5) }
        }
    }

    private var drawerView: some View {
        ZStack(alignment: .leading) {
            Color.black.opacity(0.6).ignoresSafeArea().contentShape(Rectangle()).onTapGesture { animate { drawer = false } }.accessibilityLabel(tr(R.action_close)).accessibilityAddTraits(.isButton)
            ScrollView {
                VStack(alignment: .leading, spacing: 0) {
                    ForEach(host.drawerCategories, id: \.int32Value) { id in categoryRow(id.int32Value) }
                    Am.Line.frame(height: 1).padding(.vertical, 12)
                    drawerLabel(tr(R.sorting))
                    Segments(host.sortings.map { tr($0.second?.int32Value ?? 0) }, host.sortings.firstIndex { ($0.first as String?) == host.sorting } ?? 0, height: 44) { host.sort(option: (host.sortings[$0].first as String?) ?? "") }
                    drawerLabel(tr(R.languages)).padding(.top, 16)
                    languagePicker
                    Am.Line.frame(height: 1).padding(.vertical, 16)
                    Press(tr(R.import_fonts), action: { host.importFonts() }) {
                        HStack(spacing: 10) { Icon(TextIcons.shared.Import, 20); label(tr(R.import_fonts), 14, Am.OnDark).lineLimit(1) }.frame(height: 44).wide().background(Am.Button, in: RoundedRectangle(cornerRadius: 8))
                    }
                }
                .padding(.horizontal, 16).padding(.vertical, 12)
            }
            .frame(width: 280).background(Am.Panel).transition(.move(edge: .leading))
        }
        .layer(languageMenu) {
            Popup(at: languageAt, width: 260, close: { languageMenu = false }) {
                PopupItem(tr(R.all_languages), checked: host.language == 0) { host.pickLanguage(id: 0); languageMenu = false }
                ForEach(host.languageIds.map(\.int32Value).sorted { name($0) < name($1) }, id: \.self) { id in
                    PopupItem(name(id), checked: host.language == id) { host.pickLanguage(id: id); languageMenu = false }
                }
            }
        }
    }

    private func categoryText(_ id: Int32) -> Int32? { [1, 2, 3, 4, 5].contains(id) ? host.categoryLabel(id: id) : nil }

    private func name(_ id: Int32) -> String { host.languageLabel(id: id).map { tr($0.int32Value) } ?? "" }

    private var languagePicker: some View {
        Press(tr(R.languages), action: { languageMenu = true }) {
            HStack(spacing: 0) {
                label(host.language == 0 ? tr(R.all_languages) : name(host.language), 14, Am.OnDark).lineLimit(1).wide(.leading)
                Icon(ChromeIcons.shared.ChevronDown, 20)
            }
            .padding(.leading, 12).padding(.trailing, 8).frame(height: 44).background(Am.Field, in: RoundedRectangle(cornerRadius: 8))
        }
        .onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { languageAt = $0 }
    }

    private func categoryRow(_ id: Int32) -> some View {
        let on = host.categories.contains(KotlinInt(int: id))
        return Press(tr(host.categoryLabel(id: id)), action: { host.toggle(category: id) }) {
            HStack(spacing: 14) {
                RoundedRectangle(cornerRadius: 3).strokeBorder(on ? Am.Accent : Am.Caption, lineWidth: 2).background(on ? Am.Accent : .clear, in: RoundedRectangle(cornerRadius: 3)).frame(width: 18, height: 18)
                    .overlay { if on { Icon(TextIcons.shared.Tick, 14, Am.OnAccent) } }.padding(.leading, 11)
                label(tr(host.categoryLabel(id: id)), 15, Am.OnDark).lineLimit(1)
                Spacer(minLength: 0)
            }
            .frame(height: 46).padding(.horizontal, 4)
        }
        .accessibilityAddTraits(on ? .isSelected : [])
    }

    private func drawerLabel(_ text: String) -> some View { label(text, 12, Am.Caption).lineLimit(1).padding(.leading, 2).padding(.bottom, 8) }
}

private struct GridSlider: View {
    let count: Int
    let scroll: (Int) -> Void
    @State private var held: CGFloat?

    var body: some View {
        GeometryReader { space in
            let room = max(space.size.height - 48, 1)
            if count > 18 {
                Capsule().fill(Am.OnDark.opacity(0.45)).frame(width: 6, height: 40).padding(.trailing, 3).frame(width: 20, height: 48, alignment: .trailing)
                    .offset(y: (held ?? 0))
                    .gesture(DragGesture(minimumDistance: 0, coordinateSpace: .named("slider")).onChanged { g in
                        let y = min(max(g.location.y - 24, 0), room)
                        held = y
                        scroll(Int((y / room * CGFloat(count - 1)).rounded()))
                    }.onEnded { _ in held = nil })
                    .frame(maxWidth: .infinity, alignment: .trailing).opacity(held == nil ? 0.01 : 1)
                    .accessibilityHidden(true)
            }
        }
        .coordinateSpace(name: "slider").frame(width: 20)
    }
}

private struct SectionLine: View {
    let title: String

    var body: some View {
        HStack {
            Am.Caption.opacity(0.4).frame(height: 1)
            label(title, 12, Am.Caption).lineLimit(1).padding(.horizontal, 10).layoutPriority(1)
            Am.Caption.opacity(0.4).frame(height: 1)
        }
        .padding(.horizontal, 12).frame(height: 40)
    }
}

private struct FontAddButton: View {
    let added: Bool
    let busy: Bool
    let action: () -> Void

    var body: some View {
        Press(tr(added ? R.dafont_added : R.dafont_add), enabled: !busy, action: action) {
            ZStack {
                label(tr(R.dafont_add), 13, Am.OnAccent).lineLimit(1).opacity(!added && !busy ? 1 : 0)
                label(tr(R.dafont_added), 13, Am.OnDark).lineLimit(1).opacity(added ? 1 : 0)
                if busy { Spinner().frame(width: 18, height: 18) }
            }
            .padding(.horizontal, 14).frame(minWidth: 84, minHeight: 34).background(added ? Am.Field : Am.Accent, in: Capsule())
        }
        .padding(.leading, 10)
    }
}

private struct DaFontPanel: View {
    let host: FontBrowserHost
    let initial: String?
    let back: () -> Void
    @Environment(\.wide) private var wide
    @Environment(\.openURL) private var openURL

    var body: some View {
        Hosted(make: { DaFontHost(browser: host, initial: initial) }, stop: { $0.close() }) { dafont in
            VStack(spacing: 0) {
                HStack(spacing: 0) {
                    BarButton(ChromeIcons.shared.Back, tr(R.topbar_back), width: 42, action: back)
                    TextField("", text: Binding(get: { dafont.query }, set: { dafont.type(text: $0) }), prompt: label(tr(R.type_here_to_search), 16, Am.OnDark.opacity(0.3)))
                        .font(UiType.font(16)).foregroundStyle(Am.Gold).tint(Am.Accent).autocorrectionDisabled().wide()
                    ZStack { if dafont.busy { Spinner().frame(width: 18, height: 18) } }.box(42)
                }
                .frame(height: 42).overlay(alignment: .bottom) { Am.Line.frame(height: 0.5) }
                ScrollView { rows(dafont) }
            }
        }
    }

    private func site(_ dafont: DaFontHost) {
        if let url = URL(string: dafont.siteUrl) { openURL(url) }
    }

    private func rows(_ dafont: DaFontHost) -> some View {
        LazyVGrid(columns: wide ? [GridItem(.adaptive(minimum: 300), spacing: 0)] : [GridItem(.flexible(), spacing: 0)], spacing: 0) {
            HStack {
                label(tr(R.dafont_hint), 12, Am.Caption).wide(.leading)
                Press(tr(R.dafont_open_site), action: { site(dafont) }) { label(tr(R.dafont_open_site), 12, Am.Gold).lineLimit(1).padding(8) }
            }
            .padding(.horizontal, 16).padding(.vertical, 8).gridCellColumns(wide ? 1 : 1)
            ForEach(dafont.found, id: \.slug) { item in row(dafont, item) }
            if dafont.more { Spinner().frame(height: 56).wide().onAppear { dafont.loadMore() } }
            if !dafont.busy && (dafont.failed || dafont.found.isEmpty) {
                VStack(spacing: 10) {
                    label(tr(dafont.failed ? R.dafont_failed : R.dafont_no_results), 14, Am.OnDark).multilineTextAlignment(.center)
                    Press(tr(R.dafont_open_site), action: { site(dafont) }) { label(tr(R.dafont_open_site), 14, Am.Gold).padding(8) }
                    Press(tr(R.online_fonts_find), action: { onlineFonts(openURL) }) { label(tr(R.online_fonts_find), 14, Am.Gold).multilineTextAlignment(.center).padding(8) }
                }
                .padding(24).wide()
            }
            if !dafont.busy && (dafont.failed || dafont.found.isEmpty) && !dafont.free.isEmpty {
                Section { ForEach(dafont.free, id: \.family) { font in freeRow(dafont, font) } } header: { SectionLine(title: tr(R.dafont_free_fonts)) }
            }
        }
    }

    private func freeRow(_ dafont: DaFontHost, _ font: FreeFont) -> some View {
        let key = "free:" + font.family
        let detail = font.licence.isEmpty ? dafont.categoryLabel(id: font.category).map { tr($0.int32Value) } ?? "" : font.licence
        return HStack {
            VStack(alignment: .leading, spacing: 0) {
                label(font.family, 15, Am.OnDark).lineLimit(1)
                if !font.author.isEmpty { label(tr(R.dafont_by, font.author), 12, Am.Caption).lineLimit(1) }
                if !detail.isEmpty { label(detail, 12, Am.Gold).lineLimit(1) }
            }
            .wide(.leading)
            FontAddButton(added: dafont.added[key] != nil, busy: dafont.adding.contains(key)) { dafont.addOther(font: font) }
        }
        .padding(12).overlay { Rectangle().strokeBorder(Am.Line, lineWidth: 0.5) }
    }

    private func row(_ dafont: DaFontHost, _ item: DaFontItem) -> some View {
        let font = dafont.added[item.slug]
        let busy = dafont.adding.contains(item.slug)
        _ = dafont.previewRevision
        return VStack(alignment: .leading, spacing: 8) {
            ZStack(alignment: .leading) {
                Color.white
                if let picture = dafont.preview(item: item)?.picture() { Image(uiImage: picture).resizable().scaledToFit().padding(.horizontal, 6).accessibilityLabel(item.name) }
            }
            .frame(height: 60).rounded(6)
            HStack {
                VStack(alignment: .leading, spacing: 0) {
                    label(item.name, 15, Am.OnDark).lineLimit(1)
                    if !item.author.isEmpty { label(tr(R.dafont_by, item.author), 12, Am.Caption).lineLimit(1) }
                    label(item.licence.isEmpty ? tr(R.dafont_licence_unknown) : item.licence, 12, Am.Gold).lineLimit(2)
                }
                .wide(.leading)
                FontAddButton(added: font != nil, busy: busy) { dafont.add(item: item) }
            }
        }
        .padding(12).overlay { Rectangle().strokeBorder(Am.Line, lineWidth: 0.5) }
    }
}
