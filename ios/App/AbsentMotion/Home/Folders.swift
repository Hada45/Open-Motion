import AmApp
import SwiftUI

struct FolderPictures: View {
    let host: HomeHost
    let items: [ProjectInfo]
    var gap: CGFloat = 4

    var body: some View {
        let first = Array(items.filter { $0.thumbnail != nil }.prefix(4))
        if first.isEmpty { Icon(HomeIcons.shared.Folder, 32, Am.HomeDim).fill() } else {
            VStack(spacing: gap) {
                ForEach(0..<2, id: \.self) { line in
                    HStack(spacing: gap) {
                        ForEach(0..<2, id: \.self) { side in
                            Am.HomeLine.overlay { if let info = first[safe: line * 2 + side] { ProjectPicture(host: host, info: info, whole: false).id(info.id) } }.rounded(5)
                        }
                    }
                }
            }
        }
    }
}

struct FolderFact: View {
    let text: String
    var color: Color = Am.HomeDim

    var body: some View { HStack(spacing: 6) { Icon(HomeIcons.shared.Folder, 16, color); label(text, 12, color).lineLimit(1) } }
}

struct FolderMenu: View {
    let host: HomeHost
    let folder: Folder

    var body: some View {
        Button { host.asks.renaming = folder } label: { Label(tr(R.rename), systemImage: "pencil") }
        Button(role: .destructive) { host.asks.deleting = folder } label: { Label(tr(R.home_delete_folder), systemImage: "trash") }
    }
}

struct FolderCard: View {
    let host: HomeHost
    let folder: Folder
    let items: [ProjectInfo]
    let open: () -> Void
    @State private var hovered = false

    var body: some View {
        let selecting = !desk && !host.chosen.isEmpty
        Group { if desk { tile } else if host.app.settings.homeCards { square } else { row } }
            .accessibilityElement(children: .contain)
            .contextMenu { FolderMenu(host: host, folder: folder) }
            .disabled(selecting).dimmed(selecting, 0.4)
    }

    private var desk: Bool { DeskLayoutKt.deskLayout }
    private var count: String { trn(P.home_folder_items, Int32(items.count)) }
    private var voice: String { "\(folder.name), \(tr(R.home_folder)), \(count)" }
    private func act() { if desk || host.chosen.isEmpty { open() } }

    private var row: some View {
        let shape = RoundedRectangle(cornerRadius: 18, style: .continuous)
        return HStack(spacing: 0) {
            FolderPictures(host: host, items: items).padding(5).background(Am.HomePanel).box(80).rounded(12).padding(8).accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 8) {
                label(folder.name, 17, Am.Navy, .bold).lineLimit(1)
                FolderFact(text: count)
            }
            .padding(.leading, 8).wide(.leading).spoken(voice, action: act)
            Menu { FolderMenu(host: host, folder: folder) } label: { Icon(HomeIcons.shared.More, 24, Am.HomeDim).box(48, 80).contentShape(Rectangle()) }.accessibilityLabel(tr(R.home_more))
        }
        .frame(minHeight: 96).background(Am.Card, in: shape).contentShape(shape).onTapGesture(perform: act)
    }

    private var square: some View {
        let shape = RoundedRectangle(cornerRadius: 16, style: .continuous)
        return Am.Card.aspectRatio(1, contentMode: .fit)
            .overlay { FolderPictures(host: host, items: items).padding(5).background(Am.HomePanel).accessibilityHidden(true) }
            .overlay(alignment: .bottom) { SquareCaption(title: folder.name) { FolderFact(text: count, color: .white) }.spoken(voice, action: act) }
            .overlay(alignment: .topTrailing) { Menu { FolderMenu(host: host, folder: folder) } label: { PictureMore() }.accessibilityLabel(tr(R.home_more)) }
            .clipShape(shape).contentShape(shape).onTapGesture(perform: act)
    }

    private var tile: some View {
        let shape = RoundedRectangle(cornerRadius: 14, style: .continuous)
        return VStack(alignment: .leading, spacing: 0) {
            Color.clear.aspectRatio(1.6, contentMode: .fit).overlay { FolderPictures(host: host, items: items, gap: 6).padding(12) }.background(Am.HomePanel)
            VStack(alignment: .leading, spacing: 4) {
                label(folder.name, 14, Am.Navy, .bold).lineLimit(1)
                FolderFact(text: count)
            }
            .padding(.horizontal, 12).padding(.vertical, 10)
        }
        .background(Am.Card).clipShape(shape).overlay { shape.strokeBorder(hovered ? Am.HomeDim.opacity(0.5) : .clear, lineWidth: 2) }.contentShape(shape)
        .onHover { hovered = $0 }.onTapGesture(perform: act).spoken(voice, action: act)
        .overlay(alignment: .topTrailing) {
            Menu { FolderMenu(host: host, folder: folder) } label: { Icon(HomeIcons.shared.More, 20, Am.HomeDim).box(30).background(Am.Card.opacity(0.85), in: Circle()).box(46).contentShape(Rectangle()) }.accessibilityLabel(tr(R.home_more))
        }
    }
}

struct EmptyFolder: View {
    let back: () -> Void

    var body: some View {
        VStack(spacing: 0) {
            Icon(HomeIcons.shared.Folder, 40, Am.HomeMid).box(88).background(Am.HomePanel, in: Circle()).accessibilityHidden(true)
            label(tr(R.home_folder_empty), 24, Am.Navy, .bold).multilineTextAlignment(.center).padding(.top, 18)
            label(tr(R.home_folder_empty_body), 16, Am.HomeMid).multilineTextAlignment(.center).frame(maxWidth: 340).padding(.top, 6)
            BigButton(tr(R.home_back), primary: false, action: back).frame(width: 160).padding(.top, 20)
        }
    }
}

struct MovePill: View {
    let action: () -> Void

    var body: some View {
        Press(tr(R.home_move_to_folder), action: action) {
            HStack(spacing: 8) {
                Icon(HomeIcons.shared.Folder, 20, Am.OnNavy)
                label(tr(R.home_move_to_folder), 15, Am.OnNavy, .medium).lineLimit(1)
            }
            .padding(.horizontal, 20).frame(height: 48).glass(Capsule(), tint: Am.Navy, interactive: true)
        }
        .padding(.horizontal, 16)
    }
}

struct FolderLayers: ViewModifier {
    let host: HomeHost

    func body(content: Content) -> some View {
        content
            .layer(host.asks.moving) { infos in MoveToFolder(host: host, infos: infos) { host.asks.moving = nil } }
            .layer(host.asks.renaming) { folder in
                FolderName(title: tr(R.rename), start: folder.name, close: { host.asks.renaming = nil }) { name in host.asks.renaming = nil; host.rename(folder: folder, name: name) }
            }
            .layer(host.asks.deleting) { folder in
                AppDialog(tr(R.home_delete_folder_title), tr(R.home_delete_folder_body), cancel: { host.asks.deleting = nil }) {
                    DialogPill(tr(R.cancel), primary: false) { host.asks.deleting = nil }
                    DialogPill(tr(R.delete)) { host.asks.deleting = nil; host.remove(folder: folder) }
                }
            }
    }
}

private struct FolderName: View {
    let title: String
    let start: String
    let close: () -> Void
    let done: (String) -> Void

    var body: some View {
        NamePrompt(title: title, start: start, hint: tr(R.home_folder_name), limit: 80, close: close) { name in if !name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty { done(name) } }
    }
}

private struct MoveToFolder: View {
    let host: HomeHost
    let infos: [ProjectInfo]
    let close: () -> Void
    @State private var naming = false

    var body: some View {
        let own = host.targets(infos: infos)
        if naming || own.isEmpty {
            FolderName(title: tr(R.home_new_folder), start: "", close: { if own.isEmpty { close() } else { naming = false } }) { name in close(); host.makeFolder(name: name, infos: infos) }
        } else {
            AppDialog(cancel: close, title: { Text(verbatim: tr(R.home_move_to_folder)) }, content: {
                ScrollView {
                    VStack(spacing: 0) {
                        ForEach(own, id: \.id) { folder in line(HomeIcons.shared.Folder, folder.name, infos.allSatisfy { folder.items.contains($0.id) }) { close(); host.move(infos: infos, folder: folder) } }
                        line(HomeIcons.shared.ProjectsTabOff, tr(R.home_no_folder), infos.allSatisfy { host.folders.of(info: $0) == nil }) { close(); host.move(infos: infos, folder: nil) }
                    }
                }
                .capped(380)
            }, buttons: {
                DialogPill(tr(R.cancel), primary: false, action: close)
                DialogPill(tr(R.home_new_folder)) { naming = true }
            })
        }
    }

    private func line(_ icon: ImageVector, _ name: String, _ on: Bool, _ action: @escaping () -> Void) -> some View {
        Press(name, scale: 1, tint: Am.PressHome, action: action) {
            HStack(spacing: 12) {
                Icon(icon, 22, Am.Navy)
                label(name, 16, Am.Navy).lineLimit(1).wide(.leading)
                if on { Icon(PanelIcons.shared.Check, 20, Am.HomeAccent) }
            }
            .padding(.horizontal, 8).frame(minHeight: 48)
        }
        .accessibilityAddTraits(on ? .isSelected : [])
    }
}
