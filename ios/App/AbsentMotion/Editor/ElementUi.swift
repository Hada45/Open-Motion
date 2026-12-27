import AmApp
import SwiftUI

private func elementStore() -> ProjectStore { ProjectStore(context: Droid.context) }

struct ElementPicker: View {
    let state: EditorState
    @State private var items: [ProjectInfo]?
    @State private var search = ""
    @State private var query = ""

    var body: some View {
        let shown = items?.filter { matches(query, $0.title) }
        VStack(spacing: 0) {
            SearchField($search, hint: tr(R.element_search_hint)).frame(height: 32).padding(.leading, 8.5).padding(.trailing, 8).padding(.top, 6)
            Group {
                if let items, let shown {
                    if items.isEmpty { label(tr(R.your_asset_collection_is_empty), 13, Am.OnDarkDim).multilineTextAlignment(.center).fill() }
                    else if shown.isEmpty { NoMatches(query, R.search_no_assets_or_projects) }
                    else {
                        ScrollView(.horizontal, showsIndicators: false) {
                            LazyHStack(spacing: 0) { ForEach(shown, id: \.id) { info in ElementCard(info: info) { add(info) } } }.padding(.leading, 8.5)
                        }
                        .fill()
                    }
                } else { Color.clear }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
        }
        .debounce(search, into: $query)
        .task {
            let id = state.projectId
            items = await Task.detached {
                elementStore().list(includeDamaged: false).filter { $0.id != id }.sorted { ($0.isElement ? 1 : 0, $0.modified) > ($1.isElement ? 1 : 0, $1.modified) }
            }.value
        }
    }

    private func add(_ info: ProjectInfo) {
        if state.addingMedia { return }
        Task {
            state.addingMedia = true
            defer { state.addingMedia = false }
            if let text = try? await state.addElement(store: elementStore(), id: info.id, link: info.isElement) { toast(text, long: true) }
        }
    }
}

private struct ElementCard: View {
    let info: ProjectInfo
    let action: () -> Void

    var body: some View {
        Press(info.title, scale: 0.96, action: action) {
            ZStack(alignment: .bottom) {
                Am.PanelInset
                FileImage(path: info.thumbnail?.path, stamp: info.modified, fit: true)
                label(info.title, 10, .white, .bold).lineLimit(1).truncationMode(.middle).padding(.horizontal, 3).frame(maxWidth: .infinity, alignment: .leading).background(Color.black.opacity(0.27))
            }
            .box(75).rounded(2.5).padding(.horizontal, 2.5)
        }
        .tutorialGuard()
    }
}

struct ElementProperties: View {
    let state: EditorState
    let close: () -> Void
    @State private var missing = false

    var body: some View {
        if let layer = state.selectedLayer {
            let link = layer.link
            VStack(spacing: 0) {
                HStack(spacing: 0) {
                    BarButton(ChromeIcons.shared.Back, tr(R.topbar_back), width: 40, height: 40, action: close)
                    label(tr(R.asset_properties), 15, Am.OnDark).lineLimit(1)
                    Spacer(minLength: 0)
                }
                .frame(height: 40)
                HStack(spacing: 10) {
                    PropertyButton(text: tr(R.element_open_original), enabled: ElementNav.shared.open != nil && link != nil) {
                        Task {
                            let original = await Task.detached { link.flatMap { elementStore().idOfLink(link: $0) } }.value
                            if let original { ElementNav.shared.open?(original) } else { missing = true }
                        }
                    }
                    PropertyButton(text: tr(R.element_unlink), enabled: link != nil) { unlink() }
                }
                .padding(12)
                Spacer(minLength: 0)
            }
            .background(Am.Panel).fill(.top)
            .layer(missing && link != nil) {
                AppDialog(cancel: { missing = false }, title: { EmptyView() }, content: { Text(verbatim: tr(R.this_asset_pointed_to_a_project)) }, buttons: {
                    DialogPill(tr(R.cancel), primary: false, editor: true) { missing = false }
                    DialogPill(tr(R.element_unlink), primary: false, editor: true) { missing = false; unlink() }
                    DialogPill(tr(R.rebuild_source_project)) {
                        missing = false
                        let nested = layer.nested
                        Task {
                            let saved = await Task.detached { () -> Bool in
                                guard let nested, let link else { return false }
                                let store = elementStore()
                                return (try? store.save(id: store.linkOf(id: link), scene: nested)) != nil
                            }.value
                            toast(tr(saved ? R.element_saved_to_my_assets : R.element_save_failed), long: !saved)
                        }
                    }
                })
            }
        }
    }

    private func unlink() {
        state.unlinkElement()
        close()
    }
}

private struct PropertyButton: View {
    let text: String
    let enabled: Bool
    let action: () -> Void

    var body: some View {
        Press(text, enabled: enabled, scale: 0.96, action: action) {
            label(text, 12, Am.OnDark).lineLimit(2).multilineTextAlignment(.center).padding(5).frame(maxWidth: .infinity).frame(height: 40)
                .background(Am.Button, in: RoundedRectangle(cornerRadius: 5, style: .continuous))
        }
        .dimmed(!enabled)
    }
}
