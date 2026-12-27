import AmApp
import AVFoundation
import SwiftUI

@Observable final class SoundPlayer {
    private(set) var uri: String?
    private var player: AVPlayer?
    private var done: NSObjectProtocol?

    func toggle(_ next: String) {
        let same = uri == next
        stop()
        guard !same, let url = URL(string: next) else { return }
        let item = AVPlayerItem(url: url)
        player = AVPlayer(playerItem: item)
        uri = next
        done = NotificationCenter.default.addObserver(forName: .AVPlayerItemDidPlayToEndTime, object: item, queue: .main) { [weak self] _ in self?.stop() }
        player?.play()
    }

    func stop() {
        if let done { NotificationCenter.default.removeObserver(done) }
        done = nil
        player?.pause()
        player = nil
        uri = nil
    }
}

private let palettes: [(UInt32, UInt32)] = [(0xFF85A776, 0xFF8C7968), (0xFFE9B96A, 0xFF895060), (0xFFD26E72, 0xFF772F54), (0xFFB1BD93, 0xFF4F8F7A)]

func soundGradient(_ seed: Int32) -> LinearGradient {
    let pair = palettes[Int(((seed % 4) + 4) % 4)]
    return LinearGradient(colors: [Color(argb: Int32(bitPattern: pair.0)), Color(argb: Int32(bitPattern: pair.1))], startPoint: .top, endPoint: .bottom)
}

func hashCode(_ text: String) -> Int32 { text.utf16.reduce(Int32(0)) { $0 &* 31 &+ Int32($1) } }

private enum Sound: Identifiable {
    case viewAll, files, music, folder, record, access, none
    case file(DeviceAudio)

    var id: String {
        switch self {
        case .viewAll: "viewAll"
        case .files: "files"
        case .music: "music"
        case .folder: "folder"
        case .record: "record"
        case .access: "access"
        case .none: "none"
        case .file(let f): f.uri
        }
    }

    var spans: Bool {
        switch self {
        case .access, .none: true
        default: false
        }
    }
}

struct WaveformArt: View {
    let seed: Int32
    var body: some View { Drawing { $0.drawWaveformArt(seed: seed) } }
}

struct AudioTab: View {
    let state: EditorState
    let library: AddLibrary
    let tall: Bool
    @Environment(\.editorScope) private var scope
    @State private var browsing = false
    @State private var search = ""
    @State private var query = ""
    @State private var view: SoundView
    @State private var sorted: [DeviceAudio] = []
    @State private var player = SoundPlayer()

    init(state: EditorState, library: AddLibrary, tall: Bool) {
        self.state = state
        self.library = library
        self.tall = tall
        _view = State(initialValue: state.settings.soundView)
    }

    private struct Key: Equatable { let count: Int; let revision: Int32; let sort: String; let descending: Bool }

    var body: some View {
        let shown = sorted.filter { matches(query, $0.title, $0.artist, $0.name, $0.album) }
        VStack(spacing: 0) {
            SearchField($search, hint: tr(R.audiotab_search_hint)).frame(height: 32).padding(.horizontal, 6).padding(.top, 6)
            GeometryReader { space in
                let rows = max(2, Int(space.size.height / 84)), rowH = space.size.height / CGFloat(rows)
                let per = max(1, Int(space.size.width / 80)), cellW = space.size.width / CGFloat(per)
                let music = MusicLibrary.shared.open
                let slots: [Sound] = [.viewAll, .files] + (music != nil ? [.music] : []) + (PlatformFeatures.shared.linkFolders ? [.folder] : []) + [.record]
                    + (shown.isEmpty && !query.trimmingCharacters(in: .whitespaces).isEmpty ? [.none] : []) + shown.map { .file($0) }
                LaneGrid(cells: slots, axis: tall ? .vertical : .horizontal, count: tall ? per : rows, spans: \.spans) { slot in
                    cell(slot, music: music, shown: shown, width: tall ? cellW : 80, height: tall ? 84 : rowH, space: space.size)
                }
                .scrollShade(vertical: tall, depth: 36).clipped().tutorialSpot(shown.isEmpty ? nil : "lib_audio_grid")
            }
        }
        .debounce(search, into: $query)
        .task(id: Key(count: library.audio.count, revision: library.audioRevision, sort: view.sort.name, descending: view.descending)) {
            let all = library.audio, current = view
            sorted = await Task.detached { MediaPerms.shared.sorted(all: all, view: current) }.value
        }
        .onAppear { library.audioRevision += 1 }
        .onDisappear { player.stop() }
        .onReceive(NotificationCenter.default.publisher(for: UIApplication.didEnterBackgroundNotification)) { _ in player.stop() }
        .layer(browsing) {
            SoundLibrary(library: library, view: view, change: { view = $0; state.settings.soundView = $0 }, player: player, busy: state.addingMedia, files: fromFiles, add: { add([$0.uri]) }) { player.stop(); browsing = false }
        }
    }

    private func add(_ uris: [String]) {
        if uris.isEmpty || state.addingMedia { return }
        let parsed = uris.map { Uri.companion.parse(text: $0) }
        Task { try? await state.addSounds(context: Droid.context, uris: parsed) }
    }

    private func fromFiles() { MediaPicks.shared.openSounds() }

    @ViewBuilder private func cell(_ slot: Sound, music: (() -> Void)?, shown: [DeviceAudio], width: CGFloat, height: CGFloat, space: CGSize) -> some View {
        switch slot {
        case .viewAll: ActionTile(text: tr(R.view_all), icon: { MediaGridIcon(size: 20) }) { browsing = true }.frame(width: width, height: height)
        case .files: ActionTile(text: tr(R.sounds_from_files), icon: { Icon(TextIcons.shared.Import, 20, Am.OnDark) }, action: fromFiles).tutorialSpot("lib_audio_files").frame(width: width, height: height)
        case .music: ActionTile(text: tr(R.sounds_tab_songs), icon: { Icon(ChromeIcons.shared.AudioTab, 20, Am.OnDark) }) { player.stop(); music?() }.frame(width: width, height: height)
        case .folder: ActionTile(text: IosPlatformKt.linkFolderLabel(), icon: { Icon(HomeIcons.shared.Folder, 20, Am.OnDark) }) { IosPlatformKt.linkMediaFolder() }.frame(width: width, height: height)
        case .record: ActionTile(text: tr(R.audio_record), icon: { Icon(PanelIcons.shared.Mic, 20, Am.OnDark) }) { player.stop(); state.recordOpen = true }.frame(width: width, height: height)
        case .access: AccessNotice(blocked: false, ask: {}).padding(6).frame(width: tall ? space.width : 168, height: tall ? 120 : space.height)
        case .none: NoMatches(query, R.search_no_sounds).frame(width: tall ? space.width : 200, height: tall ? 84 : space.height)
        case .file(let file): SoundTile(file: file, playing: player.uri == file.uri, busy: state.addingMedia, play: { player.toggle(file.uri) }, add: { add([file.uri]) }).deskDrag(file.title) { add([file.uri]) }.deskTile({ IosPlatformKt.libraryFolderName(uri: Uri.companion.parse(text: file.uri)) }, add: { add([file.uri]) }) { IosPlatformKt.removeFromLibrary(uri: Uri.companion.parse(text: file.uri), unlinkFolder: true) }.frame(width: width, height: height)
        }
    }
}

private struct ActionTile<Icon: View>: View {
    let text: String
    @ViewBuilder let icon: () -> Icon
    let action: () -> Void

    var body: some View {
        Press(scale: 0.96, action: action) {
            VStack(spacing: 0) {
                icon()
                label(text, 11, Am.OnDark).lineLimit(2).multilineTextAlignment(.center).padding(.top, 4).padding(.horizontal, 2)
            }
            .box(75).background(Am.Well).rounded(2)
        }
        .accessibilityLabel(text).tutorialGuard()
    }
}

private struct SoundTile: View {
    let file: DeviceAudio
    let playing: Bool
    let busy: Bool
    let play: () -> Void
    let add: () -> Void

    var body: some View {
        let seed = hashCode(file.title)
        ZStack(alignment: .top) {
            soundGradient(seed)
            WaveformArt(seed: seed).frame(height: 30).fill()
            label(file.title, 11, .white).lineLimit(1).truncationMode(.middle).padding(.leading, 3).padding(.top, 0.5).frame(maxWidth: .infinity, alignment: .leading)
                .spoken(file.title, clock(file.durationMs), on: playing, action: play)
            label(clock(file.durationMs), 9, .white).lineLimit(1).padding(.leading, 3).padding(.top, 15).frame(maxWidth: .infinity, alignment: .leading)
            Press(tr(R.audiotab_add), enabled: !busy, scale: 1, action: add) {
                Icon(ChromeIcons.shared.Plus, 16, .white).frame(maxWidth: .infinity).frame(height: 26).background(Color(argb: 0x32000000))
            }
            .fill(.bottom)
        }
        .box(75).rounded(2)
        .overlay { if playing { RoundedRectangle(cornerRadius: 2, style: .continuous).strokeBorder(Am.Accent, lineWidth: 2) } }
        .contentShape(Rectangle()).onTapGesture(perform: play)
    }
}

private func orderText(_ sort: SoundSort, _ descending: Bool) -> String { tr(orderLabel(sort: sort, descending: descending)) }

private struct SoundLibrary: View {
    let library: AddLibrary
    let view: SoundView
    let change: (SoundView) -> Void
    let player: SoundPlayer
    let busy: Bool
    let files: () -> Void
    let add: (DeviceAudio) -> Void
    let close: () -> Void
    @Environment(\.editorScope) private var scope
    @State private var search = ""
    @State private var query = ""
    @State private var shelfKey: String?
    @State private var sortOpen = false
    @State private var sortAt = CGRect.zero
    @State private var found: ([DeviceAudio], [SoundShelf])?

    private struct Key: Equatable { let count: Int; let revision: Int32; let view: String; let query: String }

    var body: some View {
        let shelf = found?.1.first { $0.key == shelfKey }
        let empty = found.map { $0.0.isEmpty && $0.1.isEmpty } ?? false
        ZStack {
            Am.Panel.ignoresSafeArea()
            VStack(spacing: 0) {
                HStack(spacing: 0) {
                    Press(tr(R.action_close), action: { if shelfKey != nil { shelfKey = nil } else { close() } }) { Icon(ExportIcons.shared.Back, 24, Am.OnDark).box(52) }
                    label(shelf.map { shelfLabel($0, view.group) } ?? tr(R.sounds_title), 18, Am.OnDark, .medium).lineLimit(1).frame(maxWidth: .infinity, alignment: .leading)
                    Press(tr(R.sounds_sort), action: { sortOpen = true }) {
                        HStack(spacing: 4) {
                            label(tr(sortLabel(view.sort)) + " · " + orderText(view.sort, view.descending), 13, Am.OnDark).lineLimit(1)
                            Icon(ExportIcons.shared.ChevronDown, 16, Am.OnDark)
                        }
                        .padding(.horizontal, 12).frame(height: 36).background(Am.Field, in: Capsule())
                    }
                    .onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { sortAt = $0 }
                    Color.clear.frame(width: 8)
                }
                .frame(height: 52)
                SearchField($search, hint: tr(R.audiotab_search_hint)).frame(height: 38).padding(.horizontal, 10)
                HStack(spacing: 0) {
                    ForEach(SoundGroup.entries, id: \.self) { group in
                        let active = group == view.group
                        Press(tr(groupLabel(group)), scale: 1, action: { shelfKey = nil; change(view.doCopy(sort: view.sort, descending: view.descending, group: group)) }) {
                            ZStack(alignment: .bottom) {
                                label(tr(groupLabel(group)), 14, active ? Am.Accent : Am.OnDarkDim, active ? .bold : .regular).lineLimit(1).fill()
                                Rectangle().fill(active ? Am.Accent : .clear).frame(height: 2).containerRelativeFrame(.horizontal) { length, _ in length * 0.6 / 4 }
                            }
                            .frame(maxWidth: .infinity).frame(height: 44)
                        }
                        .accessibilityAddTraits(active ? .isSelected : [])
                    }
                }
                .padding(.horizontal, 6).frame(height: 44)
                if view.group.showsShelfGrid(shelfOpen: shelf != nil) { shelves(found?.1 ?? [], empty: empty) } else { songs(shelf?.sounds ?? found?.0 ?? [], empty: empty) }
            }
        }
        .debounce(search, into: $query)
        .task(id: Key(count: library.audio.count, revision: library.audioRevision, view: view.text, query: query)) {
            let all = library.audio, current = view, text = query
            found = await Task.detached { let pair = MediaPerms.shared.found(all: all, view: current, query: text); return (pair.first as? [DeviceAudio] ?? [], pair.second as? [SoundShelf] ?? []) }.value
        }
        .layer(sortOpen) {
            Popup(at: sortAt, close: { sortOpen = false }) {
                ForEach(SoundSort.entries, id: \.self) { sort in
                    PopupItem(tr(sortLabel(sort)), icon: sort == view.sort ? PanelIcons.shared.Check : nil) {
                        change(view.doCopy(sort: sort, descending: sort == view.sort ? view.descending : sort != SoundSort.name, group: view.group)); sortOpen = false
                    }
                }
                PopupItem(orderText(view.sort, !view.descending)) { change(view.doCopy(sort: view.sort, descending: !view.descending, group: view.group)); sortOpen = false }
            }
        }
    }

    private func filesRow() -> some View {
        Press(tr(R.sounds_choose_files), scale: 1, action: files) {
            HStack(spacing: 14) {
                Icon(TextIcons.shared.Import, 22, Am.Accent)
                label(tr(R.sounds_choose_files), 15, Am.Accent).lineLimit(1).frame(maxWidth: .infinity, alignment: .leading)
            }
            .padding(.horizontal, 16).frame(height: 52)
        }
    }

    private func emptyRow(_ empty: Bool) -> some View {
        Group {
            if empty {
                if !query.trimmingCharacters(in: .whitespaces).isEmpty { NoMatches(query, R.search_no_sounds).frame(height: 96) }
                else { label(tr(R.sounds_empty), 13, Am.OnDarkDim).multilineTextAlignment(.center).padding(.horizontal, 16).frame(maxWidth: .infinity).frame(height: 96) }
            }
        }
    }

    private func songs(_ list: [DeviceAudio], empty: Bool) -> some View {
        ScrollView {
            LazyVStack(spacing: 0) {
                if shelfKey == nil { filesRow() }
                ForEach(list, id: \.uri) { SoundRow(file: $0, player: player, busy: busy, add: add) }
                emptyRow(empty)
            }
        }
    }

    private func shelves(_ list: [SoundShelf], empty: Bool) -> some View {
        ScrollView {
            if shelfKey == nil { filesRow() }
            LazyVGrid(columns: [GridItem(.adaptive(minimum: 96), spacing: 10)], spacing: 12) {
                ForEach(list, id: \.key) { shelf in ShelfTile(shelf: shelf, group: view.group, selected: shelf.key == shelfKey) { shelfKey = shelf.key } }
            }
            .padding(.horizontal, 10).padding(.vertical, 8)
            emptyRow(empty)
        }
    }
}

private func sortLabel(_ sort: SoundSort) -> Int32 {
    switch sort {
    case .name: R.sounds_sort_name
    case .added: R.sounds_sort_added
    default: R.sounds_sort_length
    }
}

private func groupLabel(_ group: SoundGroup) -> Int32 {
    switch group {
    case .songs: R.sounds_tab_songs
    case .albums: R.sounds_tab_albums
    case .artists: R.sounds_tab_artists
    default: R.sounds_tab_folders
    }
}

private func orderLabel(sort: SoundSort, descending: Bool) -> Int32 {
    switch sort {
    case .name: descending ? R.sounds_order_za : R.sounds_order_az
    case .added: descending ? R.sounds_order_newest : R.sounds_order_oldest
    default: descending ? R.sounds_order_longest : R.sounds_order_shortest
    }
}

private func shelfLabel(_ shelf: SoundShelf, _ group: SoundGroup) -> String {
    if !shelf.label.isEmpty { return shelf.label }
    switch group {
    case .artists: return tr(R.sounds_unknown_artist)
    case .folders: return tr(R.sounds_unknown_folder)
    default: return tr(R.sounds_unknown_album)
    }
}

private struct ShelfTile: View {
    let shelf: SoundShelf
    let group: SoundGroup
    let selected: Bool
    let action: () -> Void
    @State private var cover: UIImage?

    var body: some View {
        let seed = hashCode(shelf.key), folder = group == .folders
        Press(shelfLabel(shelf, group), scale: 0.96, action: action) {
            VStack(alignment: .leading, spacing: 0) {
                ZStack {
                    if let cover { Color.clear.overlay { Image(uiImage: cover).resizable().scaledToFill() }.clipped() }
                    else {
                        soundGradient(seed)
                        if folder { Icon(HomeIcons.shared.Folder, 36, .white) } else { WaveformArt(seed: seed).frame(height: 30) }
                    }
                    if selected { RoundedRectangle(cornerRadius: 5, style: .continuous).strokeBorder(Am.Accent, lineWidth: 2) }
                }
                .aspectRatio(1, contentMode: .fit).rounded(5)
                label(shelfLabel(shelf, group), 14, selected ? Am.Accent : Am.OnDark).lineLimit(1).padding(.top, 4).padding(.horizontal, 2)
                label(trn(P.sounds_count, Int32(shelf.sounds.count)), 12, Am.OnDarkDim).lineLimit(1).padding(.horizontal, 2)
            }
        }
        .task(id: shelf.key) {
            if !folder, let made = try? await shelf.cover(context: Droid.context, group: group) { cover = made.picture() }
        }
    }
}

private struct SoundRow: View {
    let file: DeviceAudio
    let player: SoundPlayer
    let busy: Bool
    let add: (DeviceAudio) -> Void

    var body: some View {
        let playing = player.uri == file.uri
        HStack(spacing: 0) {
            Icon(playing ? ChromeIcons.shared.Pause : ChromeIcons.shared.Play, 18, playing ? Am.OnAccent : Am.OnDark).box(40).background(playing ? Am.Accent : Am.Well, in: Circle())
            VStack(alignment: .leading, spacing: 0) {
                label(file.title.isEmpty ? file.name : file.title, 15, playing ? Am.Accent : Am.OnDark).lineLimit(1)
                label([file.artist, clock(file.durationMs)].filter { !$0.trimmingCharacters(in: .whitespaces).isEmpty }.joined(separator: " · "), 12, Am.OnDarkDim).lineLimit(1)
            }
            .padding(.horizontal, 12).frame(maxWidth: .infinity, alignment: .leading)
            .spoken(file.title.isEmpty ? file.name : file.title, [file.artist, clock(file.durationMs)].filter { !$0.isEmpty }.joined(separator: ", "), on: playing) { player.toggle(file.uri) }
            Press(tr(R.audiotab_add), enabled: !busy, scale: 1, action: { add(file) }) { Icon(ChromeIcons.shared.Plus, 20, Am.OnDark).box(52) }
        }
        .padding(.leading, 8).frame(height: 60).contentShape(Rectangle()).onTapGesture { player.toggle(file.uri) }
    }
}
