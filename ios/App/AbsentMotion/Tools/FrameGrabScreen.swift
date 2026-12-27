import AmApp
import SwiftUI

struct FrameGrabScreen: View {
    let state: EditorState
    let close: () -> Void
    @State private var atMs: Int32
    @State private var picture: UIImage?
    @State private var ready = false
    @State private var failed = false
    @State private var busy = false
    @State private var note = ""

    init(state: EditorState, close: @escaping () -> Void) {
        self.state = state
        self.close = close
        _atMs = State(initialValue: state.timeMs)
    }

    private var file: File { File(parent: Droid.context.cacheDir, child: "frame-grab/" + FrameGrabScreenKt.frameGrabName(projectTitle: state.project.title, atMs: atMs)) }

    var body: some View {
        let size = state.scene.frameSize()
        let width = size.first?.intValue ?? 0, height = size.second?.intValue ?? 0
        ToolSheet(tr(R.tools_frame_grab), back: close, bottom: {
            HStack(spacing: 12) {
                BigButton(tr(R.desk_export_copy), icon: ChromeIcons.shared.Copy, primary: false, enabled: ready && !busy) { act { copy() } }
                BigButton(tr(R.tools_save), icon: HomeIcons.shared.Download, enabled: ready && !busy) { act { await save() } }
            }
            .padding(16).background(Am.Card)
        }, content: {
            Color.clear.frame(height: 20)
            preview(min(max(CGFloat(width) / CGFloat(max(height, 1)), 0.4), 3))
            label("\(width) × \(height) · \(ToolPlansKt.clock(us: Int64(atMs) * 1000))", 14, Am.HomeDim).padding(.top, 10)
            label(note, 15, Am.Navy).lineLimit(2, reservesSpace: true).wide(.leading).padding(.top, 6)
            Color.clear.frame(height: 24)
        })
        .task { await grab() }
    }

    private func preview(_ ratio: CGFloat) -> some View {
        ZStack {
            Am.Scrim
            if let picture { Image(uiImage: picture).resizable().scaledToFit() }
            else if failed { label(tr(R.frame_grab_failed), 15, Am.OnScrim).padding(16) }
            else { Spinner(color: Am.OnScrim) }
        }
        .aspectRatio(ratio, contentMode: .fit).rounded(12).frame(maxWidth: .infinity, maxHeight: 460)
    }

    private func grab() async {
        let target = file
        let ok = (try? await FrameGrabScreenKt.grabFrameFile(context: Droid.context, state: state, atMs: atMs, file: target))?.boolValue ?? false
        if ok { picture = await Task.detached { (TemplatesTabKt.decodeThumbnail(file: target, limit: 1280))?.picture() }.value }
        ready = ok
        failed = !ok
    }

    private func act(_ work: @escaping () async -> String) {
        guard ready, !busy else { return }
        busy = true
        Task {
            note = await work()
            busy = false
        }
    }

    private func copy() -> String {
        let copied = UIImage(contentsOfFile: file.path).map { UIPasteboard.general.image = $0; return true } ?? false
        return tr(copied ? R.frame_grab_copied : R.frame_grab_copy_failed)
    }

    private func save() async -> String {
        if let where_ = try? await CompressorKt.saveToGallery(context: Droid.context, result: Compressed(file: file, mime: "image/png", video: false, frames: 0, others: [], unread: [])) { return tr(R.compress_saved_to, where_) }
        return tr(R.frame_grab_save_failed)
    }
}
