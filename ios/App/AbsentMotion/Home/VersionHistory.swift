import AmApp
import SwiftUI

struct VersionHistory: View {
    let app: IosAppState
    let target: HistoryFor
    var editor = false
    let close: () -> Void
    @State private var items: [VersionEntry]?
    @State private var chosen: VersionEntry?
    @State private var deleting = false

    private var ink: Color { editor ? Am.OnDark : Am.HomeInk }
    private var dim: Color { editor ? Am.OnDarkDim : Am.HomeMid }

    var body: some View {
        AppDialog(cancel: close, fill: editor ? Am.Field : Am.Card, title: { Text(verbatim: tr(target.damaged ? R.library_damaged_project : R.version_history)).foregroundStyle(editor ? Am.OnDark : Am.Navy) }, content: {
            VStack(alignment: .leading, spacing: 12) {
                if !target.title.isEmpty { label(target.title, 14, dim).lineLimit(1) }
                if let items {
                    if let text = explanation(items) { label(text, 15, ink).fixedSize(horizontal: false, vertical: true) }
                    if !items.isEmpty { ScrollView { LazyVStack(spacing: 10) { ForEach(items, id: \.version.time) { row($0) } }.padding(2) }.padding(-2).frame(height: min(CGFloat(items.count) * 66, 420)) }
                } else { Spinner().wide().frame(height: 112) }
            }
        }, buttons: {
            if target.damaged { DialogPill(tr(R.delete), primary: false) { deleting = true } }
            DialogPill(tr(R.action_close), action: close)
        })
        .task { items = (try? await HomeHostKt.versionEntries(store: app.store, id: target.id)) ?? [] }
        .layer(chosen) { entry in
            AppDialog(cancel: { chosen = nil }, fill: editor ? Am.Field : Am.Card, title: { Text(verbatim: tr(R.restore_this_version)).foregroundStyle(editor ? Am.OnDark : Am.Navy) }, content: { Text(verbatim: entry.question).foregroundStyle(ink) }) {
                DialogPill(tr(R.cancel), primary: false) { chosen = nil }
                DialogPill(tr(R.restore)) { chosen = nil; Task { try? await app.restoreVersion(id: target.id, version: entry.version) } }
            }
        }
        .layer(deleting) {
            AppDialog(tr(R.home_delete_project_title), "", cancel: { deleting = false }) {
                DialogPill(tr(R.cancel), primary: false) { deleting = false }
                DialogPill(tr(R.delete)) { deleting = false; Task { try? await app.deleteDamaged(id: target.id) } }
            }
        }
    }

    private func explanation(_ items: [VersionEntry]) -> String? {
        if target.damaged { return tr(items.isEmpty ? R.damaged_explain_no_versions : R.damaged_explain_versions) }
        return items.isEmpty ? tr(R.no_earlier_versions_yet_a_version) : nil
    }

    private func row(_ entry: VersionEntry) -> some View {
        HStack(spacing: 12) {
            VersionPicture(app: app, version: entry.version, fill: editor ? Am.Deepest : Am.HomePanel)
            VStack(alignment: .leading, spacing: 2) {
                label(entry.label, 14, ink, .medium).lineLimit(3).multilineTextAlignment(.leading)
                label(entry.size, 13, dim)
            }
            .wide(.leading)
            DialogPill(tr(R.restore), primary: false) { chosen = entry }
        }
    }
}

private struct VersionPicture: View {
    let app: IosAppState
    let version: ProjectVersions.Version
    let fill: Color
    @State private var picture: UIImage?

    var body: some View {
        ZStack {
            fill
            if let picture { Image(uiImage: picture).resizable().scaledToFit() }
        }
        .box(56).rounded(12).accessibilityHidden(true)
        .task { picture = try? await HomeHostKt.versionPicture(version: version, engine: app.engine) }
    }
}
