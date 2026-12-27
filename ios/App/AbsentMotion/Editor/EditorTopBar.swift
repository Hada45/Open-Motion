import AmApp
import SwiftUI

struct EditorTopBar: View {
    let state: EditorState
    var place = BarPlace.whole
    let exit: () -> Void
    @State private var settingsOpen = false
    @State private var menuOpen = false
    @State private var parentOpen = false
    @State private var parentAt = CGRect.zero
    @State private var menuAt = CGRect.zero
    @Environment(\.wide) private var wide

    var body: some View {
        if place == .project { bar }
        else if let points = state.drawing as? PointMode { PointTopBar(state: state, mode: points) }
        else if MultiSelect.shared.active && state.sourcePick == nil { MultiTopBar(state: state) }
        else if place == .layer && state.selected == nil { Am.Button }
        else { bar }
    }

    private var bar: some View {
        let layer = place == .project ? nil : state.selected
        let inPanel = layer != nil && state.panel != .tools
        let crumbs = layer == nil && state.inGroup
        let effects = place == .layer && state.panel == .effects && layer != nil
        return HStack(spacing: 0) {
            if effects { Color.clear.frame(width: 40) }
            else if place == .project { if !crumbs { Color.clear.frame(width: 8) } }
            else if !crumbs {
                BarButton(layer == nil ? ChromeIcons.shared.Exit : ChromeIcons.shared.Back, tr(layer == nil ? R.topbar_exit_to_project_list : R.topbar_back), width: 40) {
                    act { if layer == nil { exit() } else { animate { _ = state.stepBack() } } }
                }
                .tutorialSpot(layer == nil ? nil : "back")
            }
            if inPanel { label(tr(state.panel.title), 15, Am.OnDark, .medium).lineLimit(1).wide(effects ? .center : .leading).accessibilityAddTraits(.isHeader) }
            else if crumbs { GroupCrumbs(state: state) { act($0) }.padding(.leading, 8).wide(.leading) }
            else {
                if layer != nil && state.inGroup {
                    Press(tr(R.group_leave), action: { act { animate { state.exitGroup() } } }) {
                        HStack(spacing: 4) { Icon(SelectionIcons.shared.Group, 16); label(state.groupNames.last ?? "", 13, Am.OnDark).lineLimit(1) }
                            .padding(.horizontal, 8).padding(.vertical, 5).frame(maxWidth: 104).background(Am.Field, in: Capsule())
                    }
                    .fixedSize()
                }
                NameField(state: state, value: layer?.shown ?? state.scene.title, clearable: layer.map { !$0.label.isEmpty } ?? false, end: place == .project) { name in
                    if let layer { state.renameLayer(id: layer.id, label: name) } else { state.rename(title: name) }
                }
                .id(layer?.id ?? 0)
            }
            if layer == nil {
                ToolBadges()
                BarButton(ChromeIcons.shared.Gear, tr(R.topbar_project_settings), width: 40) { act { settingsOpen = true } }.tutorialSpot("gear")
                export
            } else if effects, let layer {
                EffectsMore(state: state, layer: layer, wide: false).frame(width: 40)
                BarButton(ChromeIcons.shared.Close, tr(R.action_close), width: 40) { act { state.effectIndex = -1; animate { state.panel = .tools } } }.tutorialSpot("back")
            } else if !inPanel {
                Press(tr(R.structure_link_parent), action: { act { parentOpen = true } }) { Drawing { $0.drawLayerParent(back: AmApp.Am.shared.TopBar, ink: AmApp.Am.shared.OnDark, dot: AmApp.Am.shared.Accent) }.box(40, 42) }
                    .onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { parentAt = $0 }.padding(.leading, 5)
                BarButton(ChromeIcons.shared.Trash, tr(R.topbar_delete_layer), width: 40) { act { animate { state.deleteSelected() } } }.padding(.leading, 6)
                BarButton(ChromeIcons.shared.More, tr(R.topbar_layer_menu), width: 40) { act { menuOpen = true } }
                    .onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { menuAt = $0 }.padding(.leading, 6)
            }
        }
        .frame(maxHeight: .infinity)
        .background((layer == nil ? Am.TimelineBg : inPanel ? Am.Button : Am.TopBar).ignoresSafeArea(edges: place == .whole ? [.top, .horizontal] : .top))
        .animation(.enter, value: layer?.id)
        .animation(.enter, value: state.panel)
        .layer(settingsOpen) { ProjectSettingsPopup(state: state) { settingsOpen = false } }
        .layer(menuOpen) { LayerMenu(state: state, at: menuAt) { menuOpen = false } }
        .layer(parentOpen) { ParentMenu(state: state, at: parentAt) { parentOpen = false } }
    }

    private var export: some View {
        Press(tr(state.inGroup ? R.export_group : R.topbar_export_share), action: { act { state.playing = false; state.exportOpen = true } }) {
            Icon(ChromeIcons.shared.Share, 18, Am.OnAccent).frame(width: 40, height: 30).glass(Capsule(), tint: Am.Accent, interactive: true).frame(width: 52, height: 42)
        }
        .tutorialSpot("export").tutorialGuard()
    }

    private func act(_ action: () -> Void) {
        Focus.drop()
        action()
    }
}

struct GroupCrumbs: View {
    let state: EditorState
    var size: CGFloat = 15
    let act: (() -> Void) -> Void

    var body: some View {
        let names = state.groupNames
        HStack(spacing: 0) {
            Press(tr(R.group_leave), action: { act { animate { state.leaveGroups() } } }) {
                HStack(spacing: 4) { Icon(SelectionIcons.shared.ToProject, 16); label(state.project.title, size, Am.OnDark).lineLimit(1) }
                    .padding(.horizontal, 8).padding(.vertical, 5).background(Am.Field, in: Capsule())
            }
            ForEach(names.indices, id: \.self) { i in
                Icon(SelectionIcons.shared.Previous, 16, Am.OnDarkDim).padding(.horizontal, 4)
                let last = i == names.count - 1
                Press(names[i], enabled: true, action: { if !last { act { animate { state.exitTo(depth: Int32(i + 1)) } } } }) { label(names[i], size, last ? Am.OnDark : Am.OnDarkDim).lineLimit(1) }
            }
        }
    }
}

struct NamingKey: PreferenceKey {
    static let defaultValue = false
    static func reduce(value: inout Bool, nextValue: () -> Bool) { value = nextValue() || value }
}

struct NameField: View {
    let state: EditorState
    let value: String
    var clearable = false
    var end = false
    let commit: (String) -> Void
    @State private var text = ""
    @State private var shown = ""
    @FocusState private var focused: Bool

    var body: some View {
        TextField("", text: $text).font(UiType.font(15)).foregroundStyle(Am.OnDark).tint(Am.Accent).submitLabel(.done).focused($focused).multilineTextAlignment(end ? .trailing : .leading)
            .padding(.horizontal, 4).frame(maxHeight: .infinity)
            .overlay(alignment: .top) { if !end || focused { Am.OnDark.opacity(0.25).frame(height: 1.4).padding(.horizontal, 4).offset(y: 33).allowsHitTesting(false) } }
            .onChange(of: value, initial: true) { _, now in if !focused { text = now; shown = now } }
            .onChange(of: text) { if focused { state.typing = { save() } } }
            .onChange(of: focused) { _, now in if !now { save() } }
            .onSubmit { focused = false }
            .onDisappear { save() }
            .preference(key: NamingKey.self, value: focused)
    }

    private func save() {
        guard let name = EditorTopBarKt.typedName(typed: text, shown: shown, clearable: clearable) else { text = shown; return }
        shown = name
        text = name
        commit(name)
    }
}
