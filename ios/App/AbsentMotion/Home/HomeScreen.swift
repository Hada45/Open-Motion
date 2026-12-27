import AmApp
import SwiftUI

struct HomeScreen: View {
    let app: IosAppState
    let host: HomeHost
    @State private var drawer = false
    @State private var side = DrawerPull()
    @GestureState private var pulling = false
    @State private var settings = false
    @State private var creating = false
    @State private var opening = 0
    @State private var element = false
    @State private var search: String?
    @State private var query = ""
    @State private var trash = false
    @State private var customizing = false
    @State private var deleting: [ProjectInfo] = []
    @Environment(\.scenePhase) private var phase
    @Environment(\.tablet) private var tablet
    @Environment(\.layoutDirection) private var direction

    var body: some View {
        asks.onChange(of: app.projectsChanged, initial: true) { host.reload() }
            .onChange(of: phase) { _, now in if now == .active { host.resumed() } }
            .onChange(of: app.imported.count, initial: true) { host.importsArrived() }
            .onChange(of: host.page) { host.chosen = [] }
            .onChange(of: host.tab) { host.chosen = [] }
            .onChange(of: host.folder?.id) { host.chosen = [] }
            .task(id: search) {
                if let search, !search.isEmpty { try? await Task.sleep(for: .milliseconds(150)) }
                if !Task.isCancelled { query = search ?? "" }
            }
            .animation(.enter, value: host.page)
    }

    private var screen: some View {
        ZStack {
            HomePicture(settings: app.settings)
            if desk { deskPage } else { page.modifier(TopBarOver { top }).safeAreaInset(edge: .bottom, spacing: 0) { Color.clear.frame(height: app.settings.classicBar ? 80 : 78) }.simultaneousGesture(pull) }
            VStack(spacing: 8) {
                Pills(pills: host.pills)
                if !desk && host.canMove && !picked.isEmpty { MovePill { host.asks.moving = picked }.transition(.move(edge: .bottom).combined(with: .opacity)) }
                if !desk { HomeBar(page: Int(host.page), wide: tablet, classic: app.settings.classicBar, new: new) { go($0) } }
            }
            .fill(.bottom).ignoresSafeArea(.keyboard).animation(.enter, value: picked.isEmpty)
        }
        .unread(drawer || settings)
        .overlay { Drawer(open: $drawer, side: side) { SettingsDrawer(settings: app.settings, close: { drawer = false }) { drawer = false; settings = true } } }
        .onChange(of: pulling) { _, on in if !on { release(0) } }
        .overlay { Slide(open: settings, card: tablet || desk) { SettingsPage(settings: app.settings, restored: host.reload) { settings = false } } }
    }

    private var desk: Bool { DeskLayoutKt.deskLayout }

    private var deskPage: some View {
        let picked = picked
        return VStack(spacing: 0) {
            DeskHeader(app: app, host: host, search: $search, go: { page, tab in Focus.drop(); go(page); host.tab = Int32(tab) }, new: new, customize: { customizing = true }, settings: { settings = true }).frame(height: 68)
            if host.page == 0 && host.tab < 2 {
                ZStack {
                    if picked.isEmpty { DeskTitle(app: app, host: host, query: query) { trash = true }.transition(.opacity) }
                    else { SelectionBar(host: host, picked: picked, query: query, export: export) { deleting = picked }.padding(.horizontal, 12).transition(.opacity) }
                }
                .animation(.enter, value: picked.isEmpty).frame(height: 48)
            }
            page.fill(.top)
        }
        .ignoresSafeArea(.keyboard)
    }

    private var picked: [ProjectInfo] { host.page == 0 ? host.projects.filter { host.chosen.contains($0.id) } : [] }

    private var sheets: some View {
        screen
            .layer(creating) { NewProjectSheet(app: app, titles: host.projects.map(\.title), element: element, close: { creating = false }) { host.made(id: $0); open($0) }.id(opening) }
            .layer(trash) { RecentlyDeleted(store: app.store, changed: host.reload) { trash = false } }
            .layer(!host.reports().isEmpty) { ImportDialog(reports: host.reports(), close: { app.imported = [] }, open: host.openReported) }
            .layer(!deleting.isEmpty) { DeleteDialog(host: host, targets: deleting) { deleting = [] } }
            .modifier(FolderLayers(host: host))
    }

    private var asks: some View {
        let chrome = HomeChrome.shared
        return sheets
            .onChange(of: covered, initial: true) { _, now in chrome.covered = now }
            .onChange(of: chrome.newAsked, initial: true) { _, asked in if asked { chrome.newAsked = false; new() } }
            .onChange(of: chrome.settingsAsked, initial: true) { _, asked in if asked { chrome.settingsAsked = false; creating = false; settings = true } }
            .onDisappear { chrome.covered = false }
    }

    private var pull: some Gesture {
        DragGesture(minimumDistance: 24).updating($pulling) { _, on, _ in on = true }.onChanged { g in
            let width = Room.size.width, right = direction == .rightToLeft
            let from = right ? width - g.startLocation.x : g.startLocation.x, by = right ? -g.translation.width : g.translation.width
            if !side.held {
                guard host.page != 3, !drawer, !settings, !creating, from < width / 2, by > 0, abs(g.translation.height) < by else { return }
                side.take()
            }
            side.follow(by - 24)
        }
        .onEnded { g in release(direction == .rightToLeft ? -g.velocity.width : g.velocity.width) }
    }

    private func release(_ speed: CGFloat) {
        guard side.held else { return }
        side.held = false
        if speed > 300 || speed > -300 && side.at > 0.35 { drawer = true } else { side.close() }
    }

    private var covered: Bool { settings || creating || drawer || !host.chosen.isEmpty || !deleting.isEmpty || !host.reports().isEmpty || customizing || host.asks.busy }

    private func new() {
        element = HomeScreenKt.doNewProjectIsAsset(page: host.page, tab: host.tab)
        opening += 1
        creating = true
    }

    private func go(_ page: Int) {
        host.page = Int32(page)
        if page >= 2 { search = nil }
        if page != 2 { customizing = false }
    }

    private func open(_ id: String) { Task { try? await app.open(id: id) } }

    @ViewBuilder private var top: some View {
        let picked = picked
        ZStack {
            if picked.isEmpty { HomeTop(app: app, page: Int(host.page), search: $search, menu: { animate { drawer = true } }, settings: { settings = true }, customize: { customizing = true }).transition(.opacity) }
            else { SelectionBar(host: host, picked: picked, query: query, export: export) { deleting = picked }.transition(.opacity) }
        }
        .animation(.enter, value: picked.isEmpty).frame(height: 57)
    }

    private func export(_ id: String) { Task { try? await app.exportFromList(id: id) } }

    @ViewBuilder private var page: some View {
        let version = Int(host.version)
        switch host.page {
        case 3: CommunityTab(app: app)
        case 2: ToolsTab(app: app, customizing: $customizing) { host.reload(); open($0) }
        case 1: TemplatesTab(app: app, version: version, query: query)
        default:
            if host.tab == 2 { VStack(spacing: 0) { if !desk { HomeChips(host: host).padding(.top, tablet ? 8 : 24) }; TemplatesTab(app: app, version: version, query: query, presets: true) } }
            else { ProjectsPane(app: app, host: host, query: query, folder: { host.folder = $0; if $0 != nil { search = nil } }, open: open, export: export, trash: { trash = true }) { deleting = host.chosen.count > 1 && host.chosen.contains($0.id) ? picked : [$0] } }
        }
    }
}

struct HomePicture: View {
    let settings: AppSettings
    @State private var picture: UIImage?

    var body: some View {
        ZStack {
            if let picture { Color.clear.overlay { Image(uiImage: picture).resizable().scaledToFill() }.clipped().opacity(Double(settings.homePictureOpacity) / 100).ignoresSafeArea().allowsHitTesting(false).accessibilityHidden(true) }
        }
        .task(id: settings.homePicture?.path) { picture = try? await HomeHostKt.homePicture(file: settings.homePicture) }
    }
}

@Observable final class DrawerPull {
    fileprivate(set) var at: CGFloat = 0
    fileprivate(set) var mounted = false
    @ObservationIgnored var held = false
    @ObservationIgnored private var turn = 0
    var width: CGFloat { min(360, Room.size.width - 48) }

    func take() { held = true; mounted = true; turn += 1 }
    func follow(_ by: CGFloat) { at = min(max(by / width, 0), 1) }

    func open() {
        take()
        held = false
        let mine = turn
        DispatchQueue.main.async { if self.turn == mine { withAnimation(.slide) { self.at = 1 } } }
    }

    func close() {
        turn += 1
        let mine = turn
        withAnimation(.slide) { at = 0 } completion: { [weak self] in if let self, self.turn == mine { self.mounted = false } }
    }
}

struct Drawer<Inside: View>: View {
    @Binding var open: Bool
    let side: DrawerPull
    @ViewBuilder let inside: () -> Inside
    @GestureState private var pulling = false
    @State private var held = false
    @Environment(\.layoutDirection) private var direction

    var body: some View {
        ZStack(alignment: .leading) {
            if side.mounted {
                Scrim(dim: 0.6) { open = false }.opacity(side.at).accessibilityHidden(true)
                inside().frame(maxWidth: 360).frame(maxHeight: .infinity).background { UnevenRoundedRectangle(bottomTrailingRadius: 44, topTrailingRadius: 44, style: .continuous).fill(Am.HomeBg).ignoresSafeArea() }
                    .padding(.trailing, 48).geometryGroup().visualEffect { [at = side.at, way = direction == .rightToLeft ? -1.0 : 1] view, space in view.offset(x: (at - 1) * (space.size.width - 48) * way) }
                    .simultaneousGesture(pull)
                    .modalPage(open).accessibilityAction(.escape) { open = false }
            }
        }
        .onChange(of: open, initial: true) { was, now in if now { side.open() } else if was { side.close() } }
        .onChange(of: pulling) { _, on in if !on { release(0) } }
    }

    private var pull: some Gesture {
        DragGesture(minimumDistance: 20).updating($pulling) { _, on, _ in on = true }.onChanged { g in
            let by = direction == .rightToLeft ? -g.translation.width : g.translation.width
            if !held {
                guard open, by < 0, abs(by) > abs(g.translation.height) else { return }
                held = true
            }
            side.follow(min(by + 20, 0) + side.width)
        }
        .onEnded { g in release(direction == .rightToLeft ? -g.velocity.width : g.velocity.width) }
    }

    private func release(_ speed: CGFloat) {
        guard held else { return }
        held = false
        if speed < -300 || speed < 300 && side.at < 0.75 { open = false } else { side.open() }
    }
}

private struct HomeTop: View {
    let app: IosAppState
    let page: Int
    @Binding var search: String?
    let menu: () -> Void
    let settings: () -> Void
    let customize: () -> Void

    var body: some View {
        let searching = search != nil
        GlassGroup {
            HStack(spacing: 8) {
                HStack(spacing: 0) {
                    icon(HomeIcons.shared.Menu, R.settings, menu)
                    if !searching { ChangelogButton(settings: app.settings).transition(.opacity) }
                }
                .glass(Capsule())
                if let text = search { SearchField(Binding(get: { text }, set: { if search != nil { search = $0 } }), hint: tr(page == 1 ? R.home_search_templates_hint : R.home_search_hint), home: true, focusNow: true).transition(.opacity.combined(with: .scale(scale: 0.9, anchor: .trailing))) }
                else { HomeTitle().wide().transition(.opacity).accessibilityAddTraits(.isHeader) }
                HStack(spacing: 0) {
                    if !searching { icon(ChromeIcons.shared.Gear, R.settings_advanced_open, settings).transition(.opacity) }
                    if page < 2 { icon(searching ? HomeIcons.shared.Close : TextIcons.shared.Search, searching ? R.home_close_search : R.home_search) { search = searching ? nil : "" } }
                    else if page == 2 { ToolsCustomizeButton(action: customize) }
                }
                .glass(Capsule()).padding(.trailing, page > 2 ? 44 : 0)
            }
        }
        .padding(.horizontal, 12).fill().animation(.fast, value: searching)
    }

    private func icon(_ vector: ImageVector, _ name: Int32, _ action: @escaping () -> Void) -> some View { Press(tr(name), action: action) { Icon(vector, 24, Am.Navy).box(44) } }
}

struct SelectionBar: View {
    let host: HomeHost
    let picked: [ProjectInfo]
    let query: String
    let export: (String) -> Void
    let delete: () -> Void

    var body: some View {
        let single = picked.count == 1, healthy = !picked.contains { $0.damaged }
        HStack(spacing: 0) {
            BarButton(HomeIcons.shared.Close, tr(R.action_close), height: 44, tint: Am.Navy) { host.chosen = [] }
            label(trn(P.home_selected, Int32(picked.count)), 18, Am.Navy, .medium).lineLimit(1).minimumScaleFactor(0.65).wide(.leading)
            BarButton(ChromeIcons.shared.SelectAll, tr(R.home_select_all), width: 42, height: 44, tint: Am.Navy) { host.chosen = Set(host.shown(query: query).map(\.id)) }
            BarButton(HomeIcons.shared.Export, tr(R.export), width: 42, height: 44, enabled: single && healthy, tint: Am.Navy) { host.chosen = []; export(picked[0].id) }
            BarButton(HomeIcons.shared.Duplicate, tr(R.home_duplicate), width: 42, height: 44, enabled: healthy, tint: Am.Navy) { let ids = picked.map(\.id); host.chosen = []; host.duplicate(ids: ids) }
            BarButton(HomeIcons.shared.Devices, tr(R.send_to_device), width: 42, height: 44, enabled: single && healthy, tint: Am.Navy) { host.chosen = []; DeviceSend.shared.scan(context: Desk.shared.context, project: picked[0]) }
            BarButton(HomeIcons.shared.Delete, tr(R.delete), width: 42, height: 44, tint: Am.Navy, action: delete)
        }
        .padding(.horizontal, 4).glass(Capsule()).padding(.horizontal, 12).fill()
    }
}

struct HomeChips: View {
    let host: HomeHost

    var body: some View {
        HStack(spacing: 10) {
            ForEach(Array([R.home_tab_projects, R.home_tab_assets, R.presets].enumerated()), id: \.offset) { i, name in Chip(tr(name), Int(host.tab) == i, large: true) { host.tab = Int32(i) } }
        }
        .padding(.horizontal, 16).wide(.leading)
    }
}

private struct ProjectsPane: View {
    let app: IosAppState
    let host: HomeHost
    let query: String
    let folder: (Folder?) -> Void
    let open: (String) -> Void
    let export: (String) -> Void
    let trash: () -> Void
    let delete: (ProjectInfo) -> Void
    @Environment(\.tablet) private var tablet
    @Environment(\.verticalSizeClass) private var tall

    var body: some View {
        let rows = host.rows(query: query)
        ScrollViewReader { reader in
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 0) {
                    head(!rows.isEmpty).id("head")
                    if tablet || desk || app.settings.homeCards { grid(rows) } else { ForEach(rows, id: \.id) { row(rows, $0) } }
                }
                .padding(.horizontal, desk ? 24 : 16).padding(.bottom, (host.hasFolders || !host.chosen.isEmpty) && !desk ? 72 : 28)
            }
            .scrollDismissesKeyboard(.immediately)
            .onChange(of: host.tab) { reader.scrollTo("head", anchor: .top) }
            .onChange(of: host.folder?.id) { reader.scrollTo("head", anchor: .top) }
        }
        .background { if inside != nil { FolderBack { if !desk && !host.chosen.isEmpty { host.chosen = [] } else { folder(nil) } } } }
        .overlay { if host.loaded && rows.isEmpty { empty } }
        .dropDestination(for: URL.self) { urls, _ in take(urls) }
    }

    private func take(_ urls: [URL]) -> Bool {
        let inbox = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try? FileManager.default.createDirectory(at: inbox, withIntermediateDirectories: true)
        let paths = urls.compactMap { Files.copyIn($0, to: inbox)?.path }
        host.dropped(paths: paths)
        return !paths.isEmpty
    }

    @ViewBuilder private func head(_ filled: Bool) -> some View {
        VStack(spacing: 0) {
            if !desk { HomeChips(host: host).padding(.horizontal, -16).padding(.top, tablet ? 8 : 24) }
            if (filled || inside != nil) && !desk { ListHeader(settings: app.settings, title: inside?.name ?? (host.tab == 0 ? tr(R.home_your_projects) : ""), trash: trash, back: inside == nil ? nil : { folder(nil) }).padding(.top, 13) }
            HStack(spacing: 8) {
                if app.settings.xmlUpload { ImportButton(icon: HomeIcons.shared.ImportFile, text: tr(host.tab == 1 ? R.home_import_asset_row : R.home_import_project_row), action: host.upload) }
                if host.tab == 0 && !desk { LinkButton(host: host) }
            }
            .fixedSize(horizontal: false, vertical: true).frame(maxWidth: tablet ? 560 : .infinity).wide(.leading).padding(.top, 8)
        }
        .padding(.bottom, 12)
    }

    @ViewBuilder private func row(_ rows: [HomeRow], _ row: HomeRow) -> some View {
        if let date = row.date { label(date, 15, Am.Navy).padding(.top, row.id == rows.first?.id ? 0 : 12).padding(.bottom, 12).accessibilityAddTraits(.isHeader) }
        else { cell(row).padding(.bottom, 12) }
    }

    @ViewBuilder private func cell(_ row: HomeRow) -> some View {
        if let info = row.info { if desk { deskCard(info) } else { card(info) } }
        else if let held = row.folder { FolderCard(host: host, folder: held, items: row.items) { folder(held) } }
    }

    private var inside: Folder? { host.inside(query: query) }

    @ViewBuilder private func grid(_ rows: [HomeRow]) -> some View {
        ForEach(sections(rows), id: \.id) { part in
            if let date = part.date { label(date, 15, Am.Navy).padding(.top, !tablet && !desk && app.settings.homeCards && part.id == rows.first?.id ? 0 : 12).padding(.bottom, 12).accessibilityAddTraits(.isHeader) }
            if !desk && app.settings.homeCards { LazyVGrid(columns: squares, spacing: 12) { ForEach(part.items, id: \.id) { cell($0) } }.padding(.bottom, 12) }
            else if desk { LazyVGrid(columns: [GridItem(.adaptive(minimum: 240, maximum: 400), spacing: 16)], alignment: .leading, spacing: 16) { ForEach(part.items, id: \.id) { cell($0) } }.padding(.bottom, 8) }
            else { LazyVGrid(columns: [GridItem(.adaptive(minimum: 320), spacing: 12)], spacing: 12) { ForEach(part.items, id: \.id) { cell($0) } } }
        }
    }

    private var squares: [GridItem] { tablet || tall == .compact ? [GridItem(.adaptive(minimum: 160), spacing: 12)] : [GridItem(.flexible(), spacing: 12), GridItem(.flexible())] }

    private struct Part { let id: String; let date: String?; var items: [HomeRow] }

    private func sections(_ rows: [HomeRow]) -> [Part] {
        rows.reduce(into: [Part]()) { out, row in
            if row.date == nil { if out.isEmpty { out.append(Part(id: "top", date: nil, items: [])) }; out[out.count - 1].items.append(row) } else { out.append(Part(id: row.id, date: row.date, items: [])) }
        }
    }

    private var desk: Bool { DeskLayoutKt.deskLayout }

    private func start(_ info: ProjectInfo) { if info.damaged { app.historyFor = HistoryFor(id: info.id, title: info.title, damaged: true) } else { open(info.id) } }

    private func deskCard(_ info: ProjectInfo) -> some View {
        DeskCard(app: app, host: host, info: info, searching: !query.isEmpty, open: { start(info) }, export: { export(info.id) }, delete: { delete(info) })
    }

    private func card(_ info: ProjectInfo) -> some View {
        ProjectCard(app: app, host: host, info: info, searching: !query.isEmpty, open: { start(info) }, export: { export(info.id) }, delete: { delete(info) })
    }

    @ViewBuilder private var empty: some View {
        if inside != nil { EmptyFolder { folder(nil) }.padding(.horizontal, 32).padding(.top, desk ? 0 : 190).padding(.bottom, 16).fill().enterFade() }
        else if !query.isEmpty { label(tr(host.tab == 1 ? R.search_no_assets : R.search_no_projects, query), 17, Am.Navy).multilineTextAlignment(.center).lineLimit(3).padding(.horizontal, 12).padding(.top, 120).fill(.top).allowsHitTesting(false) }
        else if host.tab == 1 {
            VStack(spacing: 8) {
                label(tr(R.home_empty_assets), 24, Am.Navy, .bold)
                Text("\(label(tr(R.home_asset_prompt_first), 17, Am.Navy))\n\(label(tr(R.home_asset_prompt_bold), 17, Am.Navy, .bold))").multilineTextAlignment(.center)
                if host.hasTrash { deleted }
            }
            .padding(.top, 243).fill(.top).overlay(alignment: .bottom) { Icon(HomeIcons.shared.ArrowDown, 56, Am.HomeInk).padding(.bottom, 28).allowsHitTesting(false) }.enterFade()
        } else {
            VStack(spacing: 0) {
                Drawing { $0.drawEmptyProjects() }.frame(width: 220, height: 150).accessibilityHidden(true)
                label(tr(R.home_empty_projects), 24, Am.Navy, .bold).multilineTextAlignment(.center).padding(.top, 18)
                label(tr(R.home_empty_projects_body), 16, Am.HomeMid).multilineTextAlignment(.center).frame(maxWidth: 320).padding(.top, 6)
                BigButton(tr(R.home_create_project), icon: HomeIcons.shared.Plus) { HomeChrome.shared.newAsked = true }.frame(width: 240).padding(.top, 22)
                if desk { label(tr(R.desk_drop_hint), 14, Am.HomeDim).multilineTextAlignment(.center).padding(.top, 16) }
                if host.hasTrash { deleted.padding(.top, 8) }
            }
            .padding(.horizontal, 32).padding(.top, desk ? 0 : 190).padding(.bottom, 16).fill().enterFade()
        }
    }

    private var deleted: some View { Press(action: trash) { label(tr(R.home_recently_deleted), 16, Am.HomeMid).padding(12) }.accessibilityLabel(tr(R.home_recently_deleted)) }
}

private struct ListHeader: View {
    let settings: AppSettings
    let title: String
    let trash: () -> Void
    var back: (() -> Void)?

    var body: some View {
        HStack {
            if let back { BarButton(ExportIcons.shared.Back, tr(R.home_back), width: 40, height: 44, tint: Am.Navy, action: back).padding(.horizontal, -8) }
            label(title, 19, Am.Navy, .bold).lineLimit(back == nil ? 2 : 1).minimumScaleFactor(back == nil ? 0.6 : 1).wide(.leading).accessibilityAddTraits(.isHeader)
            HStack(spacing: 0) {
                BarButton(settings.homeCards ? HomeIcons.shared.Rows : HomeIcons.shared.Squares, tr(settings.homeCards ? R.home_view_list : R.home_view_cards), width: 48, height: 48, tint: Am.Navy) { settings.homeCards = !settings.homeCards }
                SortMenu(settings: settings, trash: trash)
            }
        }
        .frame(minHeight: 48)
    }
}

struct SortMenu: View {
    let settings: AppSettings
    let trash: () -> Void

    var body: some View {
        let byName = settings.sortBy == "name"
        Menu {
            Picker("", selection: Binding(get: { byName }, set: { settings.sortBy = $0 ? "name" : "date" })) {
                Text(verbatim: tr(R.home_sort_name)).tag(true)
                Text(verbatim: tr(R.home_sort_date)).tag(false)
            }
            Button { trash() } label: { Label(tr(R.home_recently_deleted), systemImage: "trash") }
        } label: {
            HStack(spacing: 0) { label(tr(byName ? R.home_sort_by_name : R.home_sort_by_date), 15, Am.Navy); Icon(HomeIcons.shared.ChevronDown, 24, Am.Navy) }.frame(height: 48)
        }
    }
}

private struct ImportFace: View {
    let icon: ImageVector
    let text: String

    var body: some View {
        HStack(spacing: 8) {
            Icon(icon, 22, Am.Navy)
            label(text, 14, Am.Navy, .medium).lineSpacing(1.3).lineLimit(3).minimumScaleFactor(0.85).multilineTextAlignment(.leading).wide(.leading)
            Icon(HomeIcons.shared.ChevronRight, 18, Am.HomeMid)
        }
        .padding(.horizontal, 12).padding(.vertical, 8).frame(maxWidth: .infinity, minHeight: 48, maxHeight: .infinity).background(Am.Card, in: RoundedRectangle(cornerRadius: 18, style: .continuous))
    }
}

private struct ImportButton: View {
    let icon: ImageVector
    let text: String
    let action: () -> Void
    var body: some View { Press(scale: 0.97, action: action) { ImportFace(icon: icon, text: text) }.accessibilityLabel(text) }
}

private struct LinkButton: View {
    let host: HomeHost

    var body: some View {
        Menu { LinkMenu(host: host) } label: { ImportFace(icon: HomeIcons.shared.Link, text: tr(R.home_import_link_row)) }
        .accessibilityLabel(tr(R.home_import_link_row))
    }
}

struct LinkMenu: View {
    let host: HomeHost

    var body: some View {
        Button { host.pasteLink(text: UIPasteboard.general.string ?? "") } label: { Label(tr(R.project_link_paste), systemImage: "doc.on.clipboard") }
        Menu {
            Button { _ = host.qr.gallery() } label: { Label(tr(R.project_link_qr_gallery), systemImage: "photo.on.rectangle") }
            Button { _ = host.qr.files() } label: { Label(tr(R.project_link_qr_files), systemImage: "folder") }
        } label: { Label(tr(R.project_link_scan_from), systemImage: "photo") }
        Button { host.scanLink() } label: { Label(tr(R.project_link_scan_camera), systemImage: "qrcode.viewfinder") }
        Button { DeviceSend.shared.scan(context: Desk.shared.context, project: nil) } label: { Label(tr(R.project_link_import_from_pc), systemImage: "arrow.down.to.line") }
        Button { LiveLinkPhone.shared.open() } label: { Label(tr(R.live_edit_computer), systemImage: "macwindow") }
    }
}

private struct ProjectCard: View {
    let app: IosAppState
    let host: HomeHost
    let info: ProjectInfo
    let searching: Bool
    let open: () -> Void
    let export: () -> Void
    let delete: () -> Void
    @Environment(\.dynamicTypeSize) private var type

    var body: some View {
        let selected = host.chosen.contains(info.id), pinned = app.settings.pinned.contains(info.id)
        let shape = RoundedRectangle(cornerRadius: app.settings.homeCards ? 16 : 18, style: .continuous)
        let place = searching ? host.folders.of(info: info)?.name : nil
        Group { if app.settings.homeCards { square(selected, pinned, place) } else { row(selected, pinned, place) } }
        .background(Am.Card, in: shape).overlay { shape.strokeBorder(selected ? Am.Accent : .clear, lineWidth: 2) }.contentShape(shape)
        .onTapGesture(perform: act)
        .onLongPressGesture(minimumDuration: 0.4) { Haptic.hold(); choose() }
        .animation(.fast, value: selected)
    }

    private func row(_ selected: Bool, _ pinned: Bool, _ place: String?) -> some View {
        HStack(spacing: 0) {
            Thumbnail(host: host, info: info).padding(8)
            VStack(alignment: .leading, spacing: 8) {
                HStack(spacing: 4) {
                    if pinned { Icon(HomeIcons.shared.Pin, 16, Am.Accent)}
                    label(info.title, 17, Am.Navy, .bold).lineLimit(1)
                }
                if info.damaged { label(tr(R.damaged_restore_a_version), 13, Am.Accent).lineLimit(2).multilineTextAlignment(.leading) } else { facts }
                if let place { FolderFact(text: place, color: Am.HomeAccent) }
            }
            .padding(.leading, 8).wide(.leading).modifier(spoken(selected, pinned, place))
            if host.chosen.isEmpty { more(pinned) } else { mark(selected) }
        }
        .frame(minHeight: 96)
    }

    private func square(_ selected: Bool, _ pinned: Bool, _ place: String?) -> some View {
        Color.clear.aspectRatio(1, contentMode: .fit)
            .overlay { ProjectPicture(host: host, info: info, whole: false).allowsHitTesting(false).accessibilityHidden(true) }
            .overlay(alignment: .bottom) {
                SquareCaption(title: info.title, pinned: pinned) {
                    if info.damaged { label(tr(R.damaged_restore_a_version), 12, .white).lineLimit(2).multilineTextAlignment(.leading) } else {
                        if let place { FolderFact(text: place, color: .white) }
                        if type <= .xxLarge { label(HomeScreenKt.facts(p: info).flatMap { $0 }.map { "\u{2068}\($0.second ?? "")\u{2069}" }.joined(separator: " · "), 11, .white.opacity(0.85)).lineLimit(1) }
                    }
                }
                .modifier(spoken(selected, pinned, place))
            }
            .overlay(alignment: .topLeading) {
                if !info.damaged {
                    label(HomeScreenKt.duration(ms: info.durationMs), 12, .white, .medium).monospacedDigit().lineLimit(1).minimumScaleFactor(0.6)
                        .padding(.horizontal, 8).padding(.vertical, 2).background(pictureShade, in: Capsule()).padding(8).padding(.trailing, 40).accessibilityHidden(true)
                }
            }
            .overlay(alignment: .topTrailing) { if host.chosen.isEmpty { more(pinned, onPicture: true) } else { mark(selected, onPicture: true) } }
            .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
    }

    private func spoken(_ selected: Bool, _ pinned: Bool, _ place: String?) -> Spoken { Spoken(value: voice(pinned, place), selected: selected, action: act) }

    private struct Spoken: ViewModifier {
        let value: String
        let selected: Bool
        let action: () -> Void

        func body(content: Content) -> some View {
            content.accessibilityElement(children: .combine).accessibilityValue(value).accessibilityAddTraits(selected ? [.isButton, .isSelected] : .isButton).accessibilityAction { action() }
        }
    }

    private func voice(_ pinned: Bool, _ place: String?) -> String { [pinned ? tr(R.home_pinned) : nil, place.map { "\(tr(R.home_folder)): \($0)" }].compactMap { $0 }.joined(separator: ", ") }

    private func act() { if host.chosen.isEmpty { open() } else { choose() } }

    private func choose() { host.choose(id: info.id) }

    private var facts: some View {
        let shown = HomeScreenKt.facts(p: info)
        return VStack(alignment: .leading, spacing: 4) {
            ForEach(shown.indices, id: \.self) { i in
                HStack(spacing: 0) {
                    ForEach(shown[i].indices, id: \.self) { j in
                        HStack(spacing: 6) { Icon(shown[i][j].first!, 16, Am.HomeDim); label("\(shown[i][j].second ?? "")", 12, Am.HomeDim).lineLimit(1) }.frame(minWidth: 85, alignment: .leading)
                    }
                }
            }
        }
    }

    private func mark(_ on: Bool, onPicture: Bool = false) -> some View {
        Circle().fill(on ? Am.Accent : onPicture ? pictureShade : .clear).overlay { Circle().strokeBorder(on ? Am.Accent : onPicture ? .white : Am.HomeDim, lineWidth: 2) }.overlay { if on { Icon(PanelIcons.shared.Check, 16, Am.OnAccent) } }.box(24).box(48)
    }

    private func more(_ pinned: Bool, onPicture: Bool = false) -> some View {
        Menu { ProjectMenu(app: app, host: host, info: info, pinned: pinned, export: export, delete: delete) } label: {
            if onPicture { PictureMore() } else { Icon(HomeIcons.shared.More, 24, Am.HomeDim).box(48, 80).contentShape(Rectangle()) }
        }
        .accessibilityLabel(tr(R.home_more))
    }
}

struct ProjectMenu: View {
    let app: IosAppState
    let host: HomeHost
    let info: ProjectInfo
    let pinned: Bool
    let export: () -> Void
    let delete: () -> Void

    var body: some View {
        if !info.damaged {
            item(R.export, "square.and.arrow.up", export)
            item(info.isElement ? R.home_duplicate_asset : R.home_duplicate, "plus.square.on.square") { host.duplicate(ids: [info.id]) }
            item(R.home_collect_media, "folder") { Task { try? await app.collectMedia(id: info.id) } }
        }
        item(R.version_history, "clock.arrow.circlepath") { app.historyFor = HistoryFor(id: info.id, title: info.title, damaged: info.damaged) }
        if !info.damaged { item(R.send_to_device, "paperplane") { DeviceSend.shared.scan(context: Desk.shared.context, project: info) } }
        Button(role: .destructive, action: delete) { Label(tr(info.isElement ? R.home_delete_asset : R.delete), systemImage: "trash") }
        item(R.home_select, "checklist") { host.choose(id: info.id) }
        item(pinned ? R.home_unpin : R.home_pin, pinned ? "pin.slash" : "pin") { app.settings.togglePin(id: info.id) }
        item(R.home_move_to_folder, "folder.badge.plus") { host.asks.moving = [info] }
    }

    private func item(_ name: Int32, _ symbol: String, _ action: @escaping () -> Void) -> some View { Button(action: action) { Label(tr(name), systemImage: symbol) } }
}

let pictureShade = Color.black.opacity(0.55)

struct PictureMore: View {
    var body: some View { Icon(HomeIcons.shared.More, 24, .white).box(32).background(pictureShade, in: Circle()).box(48).contentShape(Rectangle()) }
}

struct SquareCaption<Below: View>: View {
    let title: String
    var pinned = false
    @ViewBuilder let below: () -> Below

    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            HStack(spacing: 4) {
                if pinned { Icon(HomeIcons.shared.Pin, 14, .white) }
                label(title, 15, .white, .bold).lineLimit(1)
            }
            below()
        }
        .wide(.leading).padding(.horizontal, 10).padding(.top, 24).padding(.bottom, 8)
        .background(LinearGradient(stops: [.init(color: .clear, location: 0), .init(color: .black.opacity(0.65), location: 0.4), .init(color: .black.opacity(0.85), location: 1)], startPoint: .top, endPoint: .bottom), in: Rectangle())
    }
}

private struct Thumbnail: View {
    let host: HomeHost
    let info: ProjectInfo

    var body: some View {
        ProjectPicture(host: host, info: info).fill().background(Am.HomePanel)
            .overlay(alignment: .bottomLeading) { if !info.damaged { ProjectLength(info: info).padding(4) } }
            .box(80).rounded(12).accessibilityHidden(true)
    }
}

struct ProjectLength: View {
    let info: ProjectInfo
    var body: some View { label(HomeScreenKt.duration(ms: info.durationMs), 12, Am.OnNavy, .medium).monospacedDigit().lineLimit(1).minimumScaleFactor(0.6).padding(.horizontal, 4).background(Am.Navy, in: RoundedRectangle(cornerRadius: 5)) }
}

struct ProjectPicture: View {
    let host: HomeHost
    let info: ProjectInfo
    var whole = true
    @State private var picture: UIImage?

    var body: some View {
        ZStack { if let shown = picture ?? host.keptThumb(info: info) { Image(uiImage: shown).resizable().aspectRatio(contentMode: whole ? .fit : .fill) } else { Color.clear } }
        .task(id: "\(info.modified)-\(host.version)-\(info.thumbnail?.path ?? "")") { picture = try? await host.thumb(info: info) }
    }
}

private struct DeleteDialog: View {
    let host: HomeHost
    let targets: [ProjectInfo]
    let close: () -> Void
    @State private var users = ""

    var body: some View {
        let assets = targets.filter(\.isElement)
        AppDialog(cancel: close, title: {
            Text(verbatim: targets.count == 1 && host.chosen.isEmpty ? tr(targets[0].isElement ? R.home_delete_asset_title : R.home_delete_project_title) : trn(assets.count == targets.count ? P.home_delete_assets_title : P.home_delete_projects_title, Int32(targets.count)))
        }, content: { Text(verbatim: (users.isEmpty ? "" : tr(R.home_delete_asset_used, users) + "\n\n") + tr(R.home_delete_kept)) }, buttons: {
            DialogPill(tr(R.cancel), primary: false, action: close)
            DialogPill(tr(R.delete)) { let ids = Set(targets.map(\.id)); host.chosen = []; close(); host.delete(ids: ids) }
        })
        .task { if !assets.isEmpty { users = (try? await host.users(ids: assets.map(\.id))) ?? "" } }
    }
}

private struct Pills: View {
    let pills: HomeImportPills

    var body: some View {
        VStack(spacing: 6) {
            ForEach(pills.visible, id: \.self) { pill in
                label(pill.message.resolve(context: nil), 14, Am.OnDark).lineLimit(2).padding(.horizontal, 18).padding(.vertical, 10).background(Am.Field.opacity(0.7), in: Capsule()).glass(Capsule()).frame(maxWidth: 520)
                    .transition(.move(edge: .bottom).combined(with: .opacity))
                    .task { UIAccessibility.post(notification: .announcement, argument: pill.message.resolve(context: nil)); try? await Task.sleep(for: .seconds(4)); pills.dismiss(pill: pill) }
            }
        }
        .padding(.horizontal, 16).animation(.enter, value: pills.visible.count).allowsHitTesting(false)
    }
}

private struct ImportDialog: View {
    let reports: [ImportReport]
    let close: () -> Void
    let open: () -> Void

    var body: some View {
        AppDialog(cancel: close, title: { Text(verbatim: tr(R.import_complete)) }, content: {
            ViewThatFits(in: .vertical) { list; ScrollView { list } }
        }, buttons: {
            DialogPill(tr(R.ok), primary: false, action: close)
            DialogPill(tr(R.open), action: open)
        })
    }

    private var list: some View { ImportReportList(reports: reports) }
}

struct ImportReportList: View {
    let reports: [ImportReport]

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            ForEach(Array(reports.enumerated()), id: \.offset) { _, report in
                if let info = report.community { CommunityCard(info: info) } else if reports.count > 1 { label(report.title, 16, Am.Navy, .bold).padding(.top, 8) }
                ForEach(Array(report.sections.enumerated()), id: \.offset) { _, part in
                    label(part.first?.resolve(context: nil) ?? "", 15, Am.Navy, .medium).padding(.top, 8)
                    ForEach(Array((part.second as? [UiText] ?? []).enumerated()), id: \.offset) { label("\u{2022} \($0.element.resolve(context: nil))", 14, Am.Navy) }
                }
            }
        }
        .wide(.leading)
    }
}

struct CommunityCard: View {
    let info: CommunityInfo
    @State private var picture: UIImage?

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            if let picture { Image(uiImage: picture).resizable().aspectRatio(min(max(picture.size.width / max(picture.size.height, 1), 0.2), 5), contentMode: .fit).rounded(12).wide() }
            label(info.title, 17, Am.Navy, .bold).padding(.top, 4)
            if !info.creator.isEmpty { label(tr(R.community_by, info.creator), 14, Am.Navy.opacity(0.7)) }
            if !info.description_.isEmpty { label(info.description_, 14, Am.Navy) }
            if !info.tags.isEmpty { label(info.tags.joined(separator: "  \u{00B7}  "), 13, Am.Navy.opacity(0.7)) }
        }
        .padding(.vertical, 4).task { picture = try? await HomeHostKt.communityPicture(info: info) }
    }
}

private struct RecentlyDeleted: View {
    let store: ProjectStore
    let changed: () -> Void
    let close: () -> Void
    @State private var items: [ProjectStore.Trashed]?
    @State private var busy = false

    var body: some View {
        AppDialog(cancel: close, title: { Text(verbatim: tr(R.home_recently_deleted)) }, content: {
            if let items {
                if items.isEmpty { label(tr(R.home_recently_deleted_empty), 15, Am.Navy) } else { ScrollView { list(items).padding(2) }.padding(-2).capped(420) }
            }
        }, buttons: { DialogPill(tr(R.done), primary: false, action: close) })
        .task { await load() }
    }

    private func list(_ items: [ProjectStore.Trashed]) -> some View {
        VStack(alignment: .leading, spacing: 12) {
            ForEach(items, id: \.id) { item in
                VStack(alignment: .leading, spacing: 6) {
                    label(item.title, 16, Am.Navy, .medium).lineLimit(1)
                    HStack(spacing: 8) {
                        DialogPill(tr(R.restore)) { act(item.id, true) }
                        DialogPill(tr(R.home_delete_now), primary: false) { act(item.id, false) }
                    }
                }
            }
        }
    }

    private func load() async { items = try? await HomeHostKt.trashed(store: store) }

    private func act(_ id: String, _ restore: Bool) {
        guard !busy else { return }
        busy = true
        Task {
            if let failed = try? await HomeHostKt.answerTrash(store: store, id: id, restore: restore) { toast(failed, long: true) }
            await load()
            busy = false
            changed()
        }
    }
}
