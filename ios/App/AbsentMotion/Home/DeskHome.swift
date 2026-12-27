import AmApp
import GameController
import SwiftUI

struct DeskHeader: View {
    let app: IosAppState
    let host: HomeHost
    @Binding var search: String?
    let go: (Int, Int) -> Void
    let new: () -> Void
    let customize: () -> Void
    let settings: () -> Void

    private var tabs: [(page: Int, tab: Int, name: Int32)] {
        [(0, 0, R.home_tab_projects), (0, 1, R.home_tab_assets), (0, 2, R.presets), (3, 0, R.home_tab_community), (1, 0, R.home_tab_templates), (2, 0, R.home_tab_tools)]
    }

    var body: some View {
        GeometryReader { space in
            let width = space.size.width, page = Int(host.page)
            HStack(spacing: 8) {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 2) { ForEach(tabs, id: \.name) { item in pill(item.name, page == item.page && (page != 0 || Int(host.tab) == item.tab), width < 1000 ? 9 : 14) { go(item.page, item.tab) } } }
                }
                .scrollBounceBehavior(.basedOnSize, axes: .horizontal).wide(.leading)
                if width >= 1000 { DeskMenuButton(menu: host.menu, ink: Am.Navy, width: 40, height: 40) }
                if page < 2 {
                    SearchField(Binding(get: { search ?? "" }, set: { search = $0 }), hint: tr(page == 1 || host.tab == 2 ? R.home_search_templates_hint : R.home_search_hint), home: true)
                        .frame(width: min(max(width - (width >= 1240 ? 990 : width >= 1000 ? 942 : 890), 110), 300))
                }
                if page == 2 { ToolsCustomizeButton(action: customize) }
                ChangelogButton(settings: app.settings)
                HStack(spacing: 0) {
                    Press(tr(R.desk_import), action: host.upload) { face(HomeIcons.shared.Upload, width >= 1240 ? R.desk_import : nil).padding(.leading, 12).padding(.trailing, 4).frame(height: 40) }
                    Menu {
                        Button { host.upload() } label: { Label(tr(R.import_a_project_file), systemImage: "doc") }
                        LinkMenu(host: host)
                    } label: { Icon(HomeIcons.shared.ChevronDown, 20, Am.Navy).box(32, 40).contentShape(Rectangle()) }
                    .accessibilityLabel(tr(R.home_more))
                }
                .glass(Capsule())
                Press(tr(R.home_new_project), action: new) { face(HomeIcons.shared.Plus, width >= 1100 ? R.home_new_project : nil, Am.OnAccent).padding(.horizontal, width >= 1100 ? 16 : 8).frame(height: 40).background(Am.Accent, in: Capsule()) }
                Press(tr(R.settings), action: settings) { Icon(ChromeIcons.shared.Gear, 24, Am.Navy).box(40) }
            }
            .padding(.horizontal, width < 1000 ? 12 : 24).fill()
        }
    }

    private func pill(_ name: Int32, _ on: Bool, _ pad: CGFloat, _ action: @escaping () -> Void) -> some View {
        Press(tr(name), action: action) { label(tr(name), 14, on ? Am.OnNavy : Am.HomeMid, .medium).lineLimit(1).fixedSize().padding(.horizontal, pad).frame(height: 36).background(on ? Am.Navy : .clear, in: Capsule()) }
            .accessibilityAddTraits(on ? .isSelected : [])
    }

    private func face(_ icon: ImageVector, _ name: Int32?, _ ink: Color = Am.Navy) -> some View {
        HStack(spacing: 6) {
            Icon(icon, 22, ink)
            if let name { label(tr(name), 14, ink, .medium).lineLimit(1).fixedSize() }
        }
    }
}

struct DeskTitle: View {
    let app: IosAppState
    let host: HomeHost
    let query: String
    let trash: () -> Void

    var body: some View {
        GeometryReader { space in row(narrow: space.size.width < 1000) }
    }

    private func row(narrow: Bool) -> some View {
        let inside = host.inside(query: query)
        return HStack(alignment: .firstTextBaseline, spacing: 10) {
            if inside != nil { BarButton(ExportIcons.shared.Back, tr(R.home_back), width: 36, height: 40, tint: Am.Navy) { host.folder = nil }.padding(.horizontal, -6).alignmentGuide(.firstTextBaseline) { $0[VerticalAlignment.center] + 7 } }
            label(inside?.name ?? tr(host.tab == 1 ? R.home_tab_assets : R.home_tab_projects), 20, Am.Navy, .bold).lineLimit(1).accessibilityAddTraits(.isHeader)
            if host.loaded { label("\(host.shown(query: query).count)", 14, Am.HomeDim).monospacedDigit() }
            Spacer(minLength: 0)
            if narrow { DeskMenuButton(menu: host.menu, ink: Am.Navy, width: 40, height: 36).alignmentGuide(.firstTextBaseline) { $0[VerticalAlignment.center] + 5 } }
            SortMenu(settings: app.settings, trash: trash)
        }
        .padding(.horizontal, 24).fill()
    }
}

struct DeskCard: View {
    let app: IosAppState
    let host: HomeHost
    let info: ProjectInfo
    let searching: Bool
    let open: () -> Void
    let export: () -> Void
    let delete: () -> Void
    @State private var hovered = false

    var body: some View {
        let selected = host.chosen.contains(info.id), pinned = app.settings.pinned.contains(info.id)
        let shape = RoundedRectangle(cornerRadius: 14, style: .continuous)
        VStack(alignment: .leading, spacing: 0) {
            Color.clear.aspectRatio(1.6, contentMode: .fit).overlay { ProjectPicture(host: host, info: info).rounded(6).padding(12) }.background(Am.HomePanel)
                .overlay(alignment: .bottomLeading) { if !info.damaged { ProjectLength(info: info).padding(8) } }
            VStack(alignment: .leading, spacing: 4) {
                HStack(spacing: 4) {
                    if pinned { Icon(HomeIcons.shared.Pin, 14, Am.Accent) }
                    label(info.title, 14, Am.Navy, .bold).lineLimit(1)
                }
                label(info.damaged ? tr(R.damaged_restore_a_version) : HomeScreenKt.facts(p: info).flatMap { $0 }.compactMap { $0.second as String? }.joined(separator: "  \u{00B7}  "), 12, info.damaged ? Am.Accent : Am.HomeDim).lineLimit(1)
                if searching, let place = host.folders.of(info: info)?.name { FolderFact(text: place, color: Am.HomeAccent) }
            }
            .padding(.horizontal, 12).padding(.vertical, 10)
        }
        .background(Am.Card).clipShape(shape).overlay { shape.strokeBorder(selected ? Am.Accent : hovered ? Am.HomeDim.opacity(0.5) : .clear, lineWidth: 2) }.contentShape(shape)
        .accessibilityElement(children: .combine).accessibilityValue(pinned ? tr(R.home_pinned) : "").accessibilityAddTraits(selected ? [.isButton, .isSelected] : .isButton).accessibilityAction { start() }
        .overlay(alignment: .topTrailing) {
            Menu { menu(pinned) } label: { Icon(HomeIcons.shared.More, 20, Am.HomeDim).box(30).background(Am.Card.opacity(0.85), in: Circle()).box(46).contentShape(Rectangle()) }.accessibilityLabel(tr(R.home_more))
        }
        .onHover { hovered = $0 }
        .onTapGesture {
            if host.chosen.count > 1 || adding { host.choose(id: info.id) } else if selected { start() } else { host.chosen = [info.id] }
        }
        .contextMenu { menu(pinned) }
        .animation(.fast, value: selected)
    }

    private var adding: Bool {
        let keys = GCKeyboard.coalesced?.keyboardInput
        return [GCKeyCode.leftGUI, .rightGUI, .leftShift, .rightShift, .leftControl, .rightControl].contains { keys?.button(forKeyCode: $0)?.isPressed == true }
    }

    private func start() {
        host.chosen = []
        open()
    }

    @ViewBuilder private func menu(_ pinned: Bool) -> some View {
        if host.chosen.count > 1 && host.chosen.contains(info.id) {
            Button(role: .destructive, action: delete) { Label(tr(R.home_delete_chosen, host.chosen.count), systemImage: "trash") }
            Button { host.asks.moving = host.projects.filter { host.chosen.contains($0.id) } } label: { Label(tr(R.home_move_to_folder), systemImage: "folder.badge.plus") }
        } else { ProjectMenu(app: app, host: host, info: info, pinned: pinned, export: export, delete: delete) }
    }
}
