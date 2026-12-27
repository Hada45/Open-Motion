import AmApp
import SwiftUI
import UniformTypeIdentifiers

struct EditorDrop: ViewModifier {
    let host: EditorHost
    @State private var over = false

    func body(content: Content) -> some View {
        content
            .overlay { if over { Rectangle().fill(Am.Accent.opacity(0.1)).border(Am.Accent, width: 2).ignoresSafeArea().allowsHitTesting(false) } }
            .onDrop(of: [.image, .movie, .url, .text], isTargeted: $over, perform: take)
    }

    private func take(_ providers: [NSItemProvider]) -> Bool {
        guard !host.state.exportOpen, !host.state.lookOnly else { return false }
        let media = providers.filter { $0.hasItemConformingToTypeIdentifier(UTType.image.identifier) || $0.hasItemConformingToTypeIdentifier(UTType.movie.identifier) }
        guard media.isEmpty else {
            MediaPick(inbox: URL(fileURLWithPath: host.dropFolder()), stillsOnly: false) { paths in DispatchQueue.main.async { host.dropped(paths: paths, link: nil) } }.load(media)
            return true
        }
        guard let text = providers.first else { return false }
        if text.canLoadObject(ofClass: URL.self) {
            _ = text.loadObject(ofClass: URL.self) { url, _ in DispatchQueue.main.async { host.dropped(paths: [], link: url?.absoluteString) } }
        } else {
            _ = text.loadObject(ofClass: String.self) { found, _ in DispatchQueue.main.async { host.dropped(paths: [], link: found) } }
        }
        return true
    }
}
