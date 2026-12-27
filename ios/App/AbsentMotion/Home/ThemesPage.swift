import AmApp
import SwiftUI

struct ThemesPage: View {
    let settings: AppSettings
    let host: SettingsHost
    let close: () -> Void
    @State private var deleting: Doomed?

    struct Doomed {
        let id: String
        let name: String
    }

    var body: some View {
        Page(tr(R.community_filter_themes), closing: true, back: close, bottom: { bottom }) {
            VStack(spacing: 12) {
                SystemLook(settings: settings)
                LazyVGrid(columns: [GridItem(.adaptive(minimum: 150), spacing: 12)], spacing: 12) {
                    ForEach(settings.themes.filter { $0.first as String? != Themes.shared.SYSTEM }, id: \.first) { pair in card(pair.first as String? ?? "", settings.themeName(id: pair.first as String? ?? "") ?? pair.second?.shown ?? "") }
                }
                ForEach(settings.removedThemes, id: \.first) { pair in
                    HStack(spacing: 12) {
                        label(pair.second?.shown ?? "", 15, Am.HomeDim).lineLimit(1).wide(.leading)
                        DialogPill(tr(R.restore), primary: false) { settings.restoreTheme(id: pair.first as String? ?? "") }
                    }
                    .padding(.horizontal, 14).padding(.vertical, 6).frame(minHeight: 52).background(Am.Card, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                }
            }
            .padding(.vertical, 12)
        }
        .layer(deleting) { doomed in
            AppDialog(tr(R.settings_delete_model_title, doomed.name), cancel: { deleting = nil }) {
                DialogPill(tr(R.cancel), primary: false) { deleting = nil }
                DialogPill(tr(R.delete)) { deleting = nil; settings.deleteTheme(id: doomed.id) }
            }
        }
    }

    private func card(_ id: String, _ name: String) -> some View {
        LookCard(settings: settings, id: id, palette: settings.palette(id: id), text: name, delete: Themes.shared.canDelete(id: id) ? { deleting = Doomed(id: id, name: name) } : nil)
    }

    private var bottom: some View {
        BigButton(tr(R.settings_import_theme), action: host.pickTheme).padding(16).background(.bar)
    }
}
