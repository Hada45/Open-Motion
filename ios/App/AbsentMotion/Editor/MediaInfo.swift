import AmApp
import SwiftUI

struct MediaInfoDialog: View {
    let state: EditorState
    let record: MediaDeclaration
    let video: Bool
    let close: () -> Void
    @Environment(\.editorScope) private var scope
    @State private var rows: [(Int32, String)]

    init(state: EditorState, record: MediaDeclaration, video: Bool, close: @escaping () -> Void) {
        self.state = state
        self.record = record
        self.video = video
        self.close = close
        _rows = State(initialValue: [(R.mediainfo_name, record.title), (R.mediainfo_dimensions, "\(record.width) x \(record.height)")])
    }

    var body: some View {
        AppDialog(cancel: close, title: { Text(verbatim: tr(R.media_info)) }, content: {
            VStack(alignment: .leading, spacing: 0) {
                ForEach(rows.indices, id: \.self) { i in
                    HStack(alignment: .top, spacing: 0) {
                        label(tr(rows[i].0), 14, Am.HomeInk).frame(width: 100, alignment: .leading).padding(.trailing, 15)
                        label(rows[i].1, 14, Am.HomeInk).frame(maxWidth: .infinity, alignment: .leading)
                    }
                }
                Press(tr(R.swap_media_file), action: { if let scope { MediaReplace.shared.pick(state: state, scope: scope, record: record, video: video) } }) {
                    label(tr(R.swap_media_file), 14, Am.Accent).frame(maxWidth: .infinity, alignment: .leading)
                }
                .padding(.top, 12)
            }
        }, buttons: { DialogPill(tr(R.ok), action: close) })
        .task(id: record.uri) {
            let made = try? await MediaInfoDialogKt.mediaInfoRows(context: Droid.context, record: record)
            if let made { rows = made.map { (Int32($0.first?.intValue ?? 0), "\($0.second ?? "")") } }
        }
    }
}
