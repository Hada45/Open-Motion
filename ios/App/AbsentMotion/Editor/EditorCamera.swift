import AmApp
import SwiftUI

struct EditorCamera: View {
    let state: EditorState
    @Environment(\.editorScope) private var scope

    var body: some View {
        Color.black.ignoresSafeArea().task { if let scope { EditorCameraHost.shared.take(state: state, scope: scope) } }
    }
}
