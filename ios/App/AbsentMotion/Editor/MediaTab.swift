import AmApp
import SwiftUI

private enum Slot: Identifiable {
    case albums, camera, files, paste, access, none
    case file(DeviceMedia)

    var id: String {
        switch self {
        case .albums: "albums"
        case .camera: "camera"
        case .files: "files"
        case .paste: "paste"
        case .access: "access"
        case .none: "none"
        case .file(let f): "\(f.uri)"
        }
    }

    var spans: Bool {
        switch self {
        case .access, .none: true
        default: false
        }
    }
}

struct MediaTab: View {
    let state: EditorState
    let library: AddLibrary
    let tall: Bool
    @Environment(\.editorScope) private var scope
    @State private var album = MediaPerms.shared.album
    @State private var albumsOpen = false
    @State private var albumsAt = CGRect.zero
    @State private var search = ""
    @State private var query = ""
    @State private var searching = false
    @State private var rev = 0

    var body: some View {
        let _ = rev
        let media = library.media
        let shown = MediaPerms.shared.shown(media: media, album: album, query: query)
        let full = MediaPerms.shared.full, some = MediaPerms.shared.some, blocked = MediaPerms.shared.blocked
        let picks = MediaPerms.shared.picked(library: library)
        GeometryReader { space in
            let rows = max(2, Int(space.size.height / 96)), rowH = space.size.height / CGFloat(rows)
            let per = max(1, Int(space.size.width / 96)), cellW = space.size.width / CGFloat(per)
            let slots: [Slot] = [.albums, .camera, .files, .paste] + (full || !shown.isEmpty ? [] : [.access]) + (shown.isEmpty && !query.trimmingCharacters(in: .whitespaces).isEmpty ? [.none] : []) + shown.map { .file($0) } + (full || shown.isEmpty ? [] : [.access])
            ZStack(alignment: .top) {
                LaneGrid(cells: slots, axis: tall ? .vertical : .horizontal, count: tall ? per : rows, spans: \.spans) { slot in
                    cell(slot, media: media, picks: picks, full: full, some: some, blocked: blocked, height: tall ? 96 : rowH, width: tall ? cellW : 97, space: space.size)
                }
                .scrollShade(vertical: tall, depth: 36).tutorialSpot(shown.isEmpty ? nil : "lib_media_grid")
                if searching {
                    SearchField($search, hint: tr(R.mediatab_search_hint), focusNow: true) { search = ""; searching = false }
                        .frame(height: 36).padding(6).frame(maxWidth: .infinity).background(Am.Panel)
                        .transition(.move(edge: .top).combined(with: .opacity))
                }
            }
            .overlay {
                if DeskLayoutKt.deskLayout && full && media.isEmpty && query.isEmpty {
                    label(tr(R.desk_media_empty), 13, Am.OnDarkDim).multilineTextAlignment(.center).padding(24).allowsHitTesting(false)
                }
            }
            .clipped()
        }
        .animation(.enter, value: searching)
        .debounce(search, into: $query)
        .task { MediaPerms.shared.first(state: state, library: library) { rev += 1 } }
        .onDisappear { MediaPerms.shared.clear(library: library) }
        .onChange(of: media.count) { _, _ in
            if let now = album, !media.isEmpty, !media.contains(where: { $0.albumId == now }) { album = nil }
        }
        .onChange(of: album) { _, now in MediaPerms.shared.album = now }
        .onReceive(NotificationCenter.default.publisher(for: UIApplication.didBecomeActiveNotification)) { _ in rev += 1 }
        .layer(albumsOpen) {
            Popup(at: albumsAt, width: 220, close: { albumsOpen = false }) {
                PopupItem(tr(R.mediatab_all)) { album = nil; albumsOpen = false }
                ForEach(Array(Dictionary(grouping: media, by: \.albumId).keys.sorted { first($0, media) < first($1, media) }), id: \.self) { id in
                    PopupItem(media.first { $0.albumId == id }?.album ?? "") { album = id; albumsOpen = false }
                }
            }
        }
    }

    private func first(_ id: String, _ media: [DeviceMedia]) -> Int { media.firstIndex { $0.albumId == id } ?? 0 }

    @ViewBuilder private func cell(_ slot: Slot, media: [DeviceMedia], picks: [DeviceMedia], full: Bool, some: Bool, blocked: Bool, height: CGFloat, width: CGFloat, space: CGSize) -> some View {
        switch slot {
        case .albums:
            VStack(spacing: 5) {
                Press(tr(R.view_all), scale: 0.96, action: { MediaPicks.shared.openVisual() }) {
                    VStack(spacing: 0) { MediaGridIcon() }.fill().background(Am.Well)
                }
                Press(scale: 0.96, action: { albumsOpen = true }) {
                    label(media.first { $0.albumId == album }?.album ?? tr(R.mediatab_all), 16, Am.OnDark).lineLimit(1).padding(.horizontal, 4)
                        .fill().overlay(alignment: .topTrailing) { Drawing { $0.drawMediaAlbumArrow() }.box(6).padding(3) }.background(Am.Well)
                }
                .onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { albumsAt = $0 }
                .accessibilityLabel(media.first { $0.albumId == album }?.album ?? tr(R.mediatab_all))
            }
            .padding(6).frame(width: width, height: height)
        case .camera:
            VStack(spacing: 5) {
                if PlatformFeatures.shared.camera { MediaSquare(icon: CameraIcons.shared.Camera, text: tr(R.camera), active: false) { state.playing = false; state.cameraOpen = true } }
                MediaSquare(icon: TextIcons.shared.Search, text: tr(R.search_hint), active: searching || !search.isEmpty) { searching = true }
            }
            .padding(6).frame(width: width, height: height)
        case .files:
            VStack(spacing: 5) {
                MediaSquare(icon: TextIcons.shared.Import, text: tr(R.sounds_from_files), active: false) { MediaPicks.shared.openFiles() }.tutorialSpot("lib_media_files")
                if PlatformFeatures.shared.linkFolders { MediaSquare(icon: HomeIcons.shared.Folder, text: IosPlatformKt.linkFolderLabel(), active: false) { IosPlatformKt.linkMediaFolder() }.tutorialSpot("lib_media_link") }
            }
            .padding(6).frame(width: width, height: height)
        case .paste:
            VStack(spacing: 5) {
                MediaSquare(icon: ChromeIcons.shared.Paste, text: tr(R.downloader_paste), active: false) { MediaPicks.shared.paste(project: state.projectId) }
                MediaSquare(icon: TextIcons.shared.ViewAll, text: tr(R.media_browse), active: false) {
                    if full || some { state.playing = false; state.mediaBrowserOpen = true } else { ask() }
                }
            }
            .padding(6).frame(width: width, height: height)
        case .access:
            AccessNotice(blocked: blocked, ask: ask, text: some ? R.media_permission_partial : R.media_permission_body, allow: some ? R.media_permission_more : R.sounds_permission_allow)
                .padding(6).frame(width: tall ? space.width : 168, height: tall ? 120 : space.height)
        case .none:
            NoMatches(query, R.search_no_photos_or_videos).frame(width: tall ? space.width : 200, height: tall ? 96 : space.height)
        case .file(let file):
            let order = (picks.firstIndex { $0.uri == file.uri } ?? -1) + 1
            MediaTile(file: file, order: order, revision: library.mediaRevision, enabled: !state.addingMedia, long: { if order == 0 { MediaPerms.shared.pick(library: library, file: file) } }) {
                if picks.isEmpty { if let scope { state.addDeviceMedia(context: Droid.context, scope: scope, files: [file], cuts: [:]) } }
                else { MediaPerms.shared.toggle(library: library, file: file) }
            }
            .deskDrag(file.name) { if let scope { state.addDeviceMedia(context: Droid.context, scope: scope, files: picks.isEmpty ? [file] : picks, cuts: [:]) } }
            .deskTile({ IosPlatformKt.libraryFolderName(uri: file.uri) }, add: { if let scope { state.addDeviceMedia(context: Droid.context, scope: scope, files: [file], cuts: [:]) } }) { IosPlatformKt.removeFromLibrary(uri: file.uri, unlinkFolder: true) }
            .frame(width: tall ? width : height, height: tall ? width : height)
        }
    }

    private func ask() { MediaPerms.shared.ask(state: state, library: library) { rev += 1 } }
}

struct MediaTile: View {
    let file: DeviceMedia
    let order: Int
    let revision: Int32
    let enabled: Bool
    var long: (() -> Void)?
    let action: () -> Void

    var body: some View {
        Press(enabled: enabled, scale: 0.96, long: long, action: action) {
            ZStack {
                Color.black
                MediaPicture(file: file, revision: revision)
                if file.svg { label(file.name, 11, Am.OnDarkDim).multilineTextAlignment(.center).lineLimit(3).padding(6) }
                if file.video {
                    Drawing { $0.drawMediaPlay() }.box(12).padding(5).fill(.bottomLeading)
                    label(clock(file.durationMs), 10, .white).padding(.horizontal, 2).background(Color(argb: 0x66000000)).padding(4).fill(.bottomTrailing)
                }
                if order > 0 {
                    Rectangle().strokeBorder(Am.Accent, lineWidth: 2)
                    label("\(order)", 12, Am.OnAccent, .bold).lineLimit(1).box(22).background(Am.Accent, in: Circle()).padding(5).fill(.topTrailing)
                }
            }
            .clipped()
        }
        .accessibilityLabel(file.name).accessibilityAddTraits(order > 0 ? .isSelected : [])
        .tutorialGuard()
    }
}

private struct MediaSquare: View {
    let icon: ImageVector
    let text: String
    let active: Bool
    let action: () -> Void

    var body: some View {
        let tint = active ? Am.Accent : Am.OnDark
        Press(scale: 0.96, action: action) {
            VStack(spacing: 0) {
                Icon(icon, 18, tint)
                label(text, 11, tint).lineLimit(2).multilineTextAlignment(.center).padding(.horizontal, 4)
            }
            .fill().background(active ? Am.Accent.opacity(0.16) : Am.Well)
        }
        .animation(.fast, value: active)
        .accessibilityLabel(text).tutorialGuard()
    }
}

struct MediaPickBar: View {
    let state: EditorState
    let library: AddLibrary
    @Environment(\.editorScope) private var scope
    @State private var count = 0

    var body: some View {
        let picks = MediaPerms.shared.picked(library: library)
        ZStack {
            if !picks.isEmpty {
                HStack {
                    Press(tr(R.structure_cancel_selection), action: { MediaPerms.shared.clear(library: library) }) { Icon(ChromeIcons.shared.CloseThick, 18, Am.OnDark).box(40) }
                    Spacer()
                    Press(enabled: !state.addingMedia, action: {
                        if let scope { state.addDeviceMedia(context: Droid.context, scope: scope, files: picks, cuts: [:]) }
                        MediaPerms.shared.clear(library: library)
                    }) {
                        label(tr(R.mediatab_add_picked, count), 15, Am.OnAccent, .bold).lineLimit(1).padding(.horizontal, 20).frame(height: 36).background(Am.Accent, in: Capsule())
                    }
                    .accessibilityLabel(tr(R.mediatab_add_picked, count))
                }
                .padding(.horizontal, 8).background(Am.Button).transition(.opacity)
                .onChange(of: picks.count, initial: true) { _, now in if now > 0 { count = now } }
            }
        }
        .animation(.fast, value: picks.isEmpty)
    }
}
