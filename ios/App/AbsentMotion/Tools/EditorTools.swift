import AmApp
import SwiftUI

struct EditorTools: View {
    let state: EditorState
    @State private var shown: Int32 = 0
    @State private var compressFrom: Uri?
    @State private var users: [InstalledTool] = []
    @Environment(\.tablet) private var tablet

    private func close() { state.toolOpen = 0 }

    private func add(_ uris: [Uri]) {
        state.toolOpen = 0
        state.addOpen = false
        LongJobsHostKt.addToolUris(state: state, uris: uris)
    }

    var body: some View {
        ZStack {
            if !tablet { Am.HomeBg.ignoresSafeArea() }
            if let key = state.userTool {
                UserToolOpener(tool: users.first { $0.key == key }, project: state.toolProject(context: Droid.context), onAdd: { files in
                    state.userTool = nil
                    state.addOpen = false
                    LongJobsHostKt.addToolFiles(state: state, files: files)
                }) { state.userTool = nil }
            } else {
                screen
            }
        }
        .environment(\.addToProject, add)
        .onChange(of: state.toolOpen, initial: true) { _, open in if open != 0 { shown = open } }
        .task(id: ToolsChanged.shared.revision) {
            users = await Task.detached { ToolStore(context: Droid.context).list() }.value
        }
    }

    @ViewBuilder private var screen: some View {
        switch shown {
        case 1: CompressScreen(from: compressFrom) { close() }
        case 2: DownloaderScreen(compress: { compressFrom = $0; shown = 1 }) { close() }
        case 3: TrimScreen { close() }
        case 4: ExtractAudioScreen { close() }
        case 5: GifScreen { close() }
        case 6: EnhanceImageScreen { close() }
        case 8: ConvertImageScreen { close() }
        case 9: MergeScreen { close() }
        case 10: SplitLayersScreen(state: state) { close() }
        case 11: SmoothSlowmoScreen(engine: state.engine) { close() }
        case 12: FrameGrabScreen(state: state) { close() }
        default: EmptyView()
        }
    }
}

struct UserToolPanel: View {
    let state: EditorState
    @State private var users: [InstalledTool] = []

    var body: some View {
        if let key = state.userPanel {
            ZStack {
                UserToolOpener(tool: users.first { $0.key == key }, project: state.toolProject(context: Droid.context), panel: true, onAdd: { files in
                    LongJobsHostKt.addToolFiles(state: state, files: files)
                }) { state.userPanel = nil }
            }
            .id(key)
            .task(id: ToolsChanged.shared.revision) {
                users = await Task.detached { ToolStore(context: Droid.context).list() }.value
                if !users.contains(where: { $0.key == key }) { state.userPanel = nil }
            }
        }
    }
}
