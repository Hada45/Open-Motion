import AmApp
import SwiftUI

private struct DeskMenuKey: EnvironmentKey { static let defaultValue: IosMenu? = nil }

extension EnvironmentValues {
    var deskMenu: IosMenu? { get { self[DeskMenuKey.self] } set { self[DeskMenuKey.self] = newValue } }
}

struct DeskMenuButton: View {
    let menu: IosMenu
    let ink: Color
    let width: CGFloat
    let height: CGFloat

    var body: some View {
        let menus = menu.menus()
        Menu { MenuItems(menu: menu, items: menus) } label: { Icon(TextIcons.shared.Menu, 20, ink).box(width, height).contentShape(Rectangle()) }
            .menuOrder(.fixed).accessibilityLabel(tr(R.desk_menu))
    }
}

private struct MenuItems: View {
    let menu: IosMenu
    let items: [DeskMenuItem]

    var body: some View {
        ForEach(Array(items.enumerated()), id: \.offset) { _, item in
            if menu.divides(item: item) { Divider() }
            else if let children = item.children { Menu(item.label) { MenuItems(menu: menu, items: children) }.disabled(!item.enabled) }
            else { MenuItem(item.label, sub: menu.keys(item: item), enabled: item.enabled) { menu.run(item: item) } }
        }
    }
}

struct MenuPages: ViewModifier {
    let app: IosAppState
    let restored: () -> Void

    func body(content: Content) -> some View {
        content.layer(app.menuPage) { page in
            let close = { app.menuPage = nil }
            switch page {
            case .settings: SettingsPage(settings: app.settings, restored: restored, close: close)
            case .help: HelpScreen(page: "index.html", close: close)
            case .shortcuts: ShortcutsPage(close: close)
            case .about: AboutScreen(settings: app.settings, close: close)
            default: CrashLogsScreen(close: close)
            }
        }
    }
}

private struct ShortcutClash {
    let action: Shortcut
    let keys: [MenuKey]
    let other: String
}

struct ShortcutsPage: View {
    let close: () -> Void
    @State private var asked: Shortcut?
    @State private var clash: ShortcutClash?
    @State private var help = false
    private let edit = ShortcutEdit.shared

    var body: some View {
        Page(title: tr(R.desk_shortcuts), closing: true, back: close, trailing: {
            Press(tr(R.settings_help), action: { help = true }) { label("?", 18, Am.Navy, .semibold).box(40).glass(Circle()) }
        }, bottom: { EmptyView() }, content: {
            label(tr(R.desk_shortcuts_note), 13, Am.HomeMid).multilineTextAlignment(.leading).padding(.top, 8)
            Pill(text: tr(R.desk_shortcuts_reset_all), fill: Am.HomePanel, ink: Am.HomeInk) { ask(nil); edit.resetAll() }.dimmed(!edit.changed).disabled(!edit.changed).padding(.top, 10)
            ForEach(edit.groups, id: \.name) { group in
                label(group.name, 13, Am.HomeMid, .medium).padding(.leading, 4).padding(.top, 14).padding(.bottom, 8).accessibilityAddTraits(.isHeader)
                VStack(spacing: 0) { ForEach(group.actions, id: \.self) { row($0) } }.padding(.vertical, 6).background(Am.HomePanel, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
            }
        })
        .onDisappear { KeyView.capture = nil }
        .layer(help) { HelpScreen(page: "keyboard-shortcuts.html") { help = false } }
        .layer(clash) { found in
            AppDialog(tr(R.desk_shortcuts_conflict, found.other), cancel: { clash = nil }) {
                DialogPill(tr(R.cancel), primary: false) { clash = nil }
                DialogPill(tr(R.template_replace)) { edit.assign(action: found.action, keys: found.keys); clash = nil }
            }
        }
    }

    private func row(_ action: Shortcut) -> some View {
        let on = asked == action, keys = edit.text(action: action)
        return HStack(spacing: 4) {
            label(action.text, 14, Am.HomeInk).multilineTextAlignment(.leading).wide(.leading)
            Press(action.text, action: { ask(on ? nil : action) }) {
                label(on ? tr(R.desk_shortcuts_press) : keys.isEmpty ? "\u{2013}" : keys, 13, on ? Am.OnNavy : Am.Navy, .medium).lineLimit(1).minimumScaleFactor(0.7).padding(.horizontal, 8).frame(width: 132, height: 32)
                    .background(on ? Am.Navy : Am.Card, in: RoundedRectangle(cornerRadius: 8, style: .continuous))
            }
            .accessibilityValue(keys)
            BarButton(ChromeIcons.shared.Close, tr(R.desk_shortcut_remove), width: 36, height: 40, enabled: !keys.isEmpty, size: CGSize(width: 18, height: 18), tint: Am.HomeMid) { ask(nil); edit.assign(action: action, keys: []) }.opacity(keys.isEmpty ? 0 : 1)
            BarButton(ChromeIcons.shared.Undo, tr(R.audiofx_reset), width: 36, height: 40, enabled: edit.changed(action: action), size: CGSize(width: 18, height: 18), tint: Am.HomeMid) { ask(nil); give(action, action.defaults) }.opacity(edit.changed(action: action) ? 1 : 0)
        }
        .padding(.leading, 15).padding(.trailing, 6).frame(minHeight: 44)
    }

    private func give(_ action: Shortcut, _ keys: [MenuKey]) {
        if let other = edit.clash(action: action, keys: keys) { clash = ShortcutClash(action: action, keys: keys, other: other) } else { edit.assign(action: action, keys: keys) }
    }

    private func ask(_ action: Shortcut?) {
        asked = action
        guard let action else { KeyView.capture = nil; return }
        KeyView.capture = { code, flags in
            if code == 41 && flags.isDisjoint(with: [.command, .alternate, .shift, .control]) { ask(nil); return }
            guard let chord = edit.chord(code: code, command: flags.contains(.command), alt: flags.contains(.alternate), shift: flags.contains(.shift), ctrl: flags.contains(.control)) else { return }
            ask(nil)
            give(action, [chord])
        }
        KeyView.regain()
    }
}

extension View {
    @ViewBuilder func deskTile(_ folder: @escaping () -> String?, add: @escaping () -> Void, unlink: @escaping () -> Void) -> some View {
        if DeskLayoutKt.deskLayout { modifier(DeskTileMenu(folder: folder, add: add, unlink: unlink)) } else { self }
    }
}

private struct DeskTileMenu: ViewModifier {
    let folder: () -> String?
    let add: () -> Void
    let unlink: () -> Void
    @State private var at: CGPoint?

    func body(content: Content) -> some View {
        content.overlay { RightClick { at = $0 } }
            .layer(at) { point in
                Popup(at: CGRect(origin: point, size: .zero)) { at = nil } content: {
                    PopupItem(tr(R.desk_add)) { at = nil; add() }
                    if let folder = folder() { PopupItem(tr(R.desk_unlink_folder, folder)) { at = nil; unlink() } }
                }
            }
    }
}

struct RightClick: UIViewRepresentable {
    let clicked: (CGPoint) -> Void

    func makeUIView(context: Context) -> RightClickView { RightClickView() }
    func updateUIView(_ view: RightClickView, context: Context) { view.clicked = clicked }
}

final class RightClickView: UIView {
    var clicked: (CGPoint) -> Void = { _ in }

    override init(frame: CGRect) {
        super.init(frame: frame)
        let tap = UITapGestureRecognizer(target: self, action: #selector(tapped))
        tap.buttonMaskRequired = .secondary
        addGestureRecognizer(tap)
    }

    required init?(coder: NSCoder) { nil }

    override func point(inside point: CGPoint, with event: UIEvent?) -> Bool { event?.buttonMask.contains(.secondary) == true && super.point(inside: point, with: event) }

    @objc private func tapped(_ tap: UITapGestureRecognizer) { clicked(tap.location(in: nil)) }
}
