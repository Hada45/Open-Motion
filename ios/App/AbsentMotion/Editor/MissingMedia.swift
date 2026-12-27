import AmApp
import SwiftUI

struct MissingMediaCheck: View {
    let state: EditorState
    @Environment(\.editorScope) private var scope

    var body: some View {
        if let scope {
            Hosted(make: { MissingMediaHost(state: state, scope: scope) }, start: { $0.start() }, stop: { $0.stop() }) { host in
                let groups = host.groups
                Color.clear.allowsHitTesting(false)
                    .layer(host.open && !groups.isEmpty) { dialog(host, groups) }
            }
        }
    }

    private func dialog(_ host: MissingMediaHost, _ groups: [MissingGroup]) -> some View {
        AppDialog(cancel: { host.close() }, title: { Text(verbatim: tr(R.export_missing_title)) }, content: {
            ScrollView(showsIndicators: false) {
                VStack(alignment: .leading, spacing: 12) {
                    Text(verbatim: tr(R.editor_missing_media_list))
                    if !host.needed.isEmpty { DialogPill(tr(R.editor_find_missing_media), primary: false, editor: true) { host.find() } }
                    ForEach(groups.indices, id: \.self) { i in
                        HStack(spacing: 10) {
                            VStack(alignment: .leading, spacing: 0) {
                                label(groups[i].name, 15, Am.HomeInk).lineLimit(2)
                                label(trn(P.editor_missing_layers, groups[i].layers), 13, Am.HomeDim)
                            }
                            .frame(maxWidth: .infinity, alignment: .leading)
                            AccentPill(tr(R.template_replace), primary: false, ink: Am.Navy) { host.replace(group: groups[i]) }
                        }
                    }
                    if groups.filter({ $0.type.hasPrefix("image/") }).count > 1 { DialogPill(tr(R.editor_missing_one_picture), primary: false, editor: true) { host.replacePictures() } }
                }
                .padding(2)
            }
            .capped(420).padding(-2)
        }, buttons: {
            DialogPill(tr(R.dont_show_again), primary: false, editor: true) { host.hide() }
            DialogPill(tr(R.ok)) { host.close() }
        })
    }
}
