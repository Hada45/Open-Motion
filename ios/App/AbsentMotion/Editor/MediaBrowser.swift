import AmApp
import SwiftUI

private func cutClock(_ ms: Int32) -> String { String(format: "%d:%02d.%d", ms / 60000, ms / 1000 % 60, ms / 100 % 10) }

struct MediaBrowser: View {
    let state: EditorState
    let library: AddLibrary
    @Environment(\.editorScope) private var scope
    @State private var shelf = MediaPerms.shared.shelf
    @State private var order = MediaPerms.shared.order
    @State private var album = MediaPerms.shared.album
    @State private var search = ""
    @State private var query = ""
    @State private var chosen: [DeviceMedia] = []
    @State private var cuts: [String: ClosedRange<Int32>] = [:]
    @State private var shown: DeviceMedia?
    @State private var used: [DeviceMedia]?

    var body: some View {
        let source = shelf == .used ? used ?? [] : library.media
        let files = MediaBrowserKt.shelved(source, shelf: shelf, order: order, album: album, query: query)
        GeometryReader { space in
            let wide = space.size.width > space.size.height
            ZStack {
                Am.TopBar.ignoresSafeArea()
                VStack(spacing: 0) {
                    header
                    HStack(spacing: 0) {
                        if wide, let shown { stage(shown).frame(maxWidth: .infinity, maxHeight: .infinity) }
                        VStack(spacing: 0) {
                            tabs
                            SearchField($search, hint: tr(R.mediatab_search_hint)).frame(height: 38).padding(.horizontal, 10)
                            ScrollViewReader { grid in
                                ScrollView(showsIndicators: false) {
                                    LazyVGrid(columns: [GridItem(.adaptive(minimum: 96), spacing: 0)], spacing: 0) {
                                        ForEach(files, id: \.uri.description) { file in
                                            MediaTile(file: file, order: (chosen.firstIndex { $0.uri == file.uri } ?? -1) + 1, revision: library.mediaRevision, enabled: !state.addingMedia) { tap(file) }
                                                .aspectRatio(1, contentMode: .fit)
                                        }
                                    }
                                }
                                .onChange(of: shown?.uri.description) { _, id in
                                    if !wide, let id { DispatchQueue.main.async { withAnimation { grid.scrollTo(id) } } }
                                }
                            }
                            .padding(.top, 6).frame(maxHeight: .infinity)
                            if files.isEmpty && !query.trimmingCharacters(in: .whitespaces).isEmpty { NoMatches(query, R.search_no_photos_or_videos).frame(height: 96) }
                            if !wide, let shown { stage(shown).frame(height: space.size.height * 0.4) }
                        }
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                    }
                    .frame(maxHeight: .infinity)
                }
            }
        }
        .modifier(SwipeBack { if chosen.isEmpty { close() } else { chosen = []; shown = nil } })
        .debounce(search, into: $query)
        .task(id: shelf == .used) {
            if shelf == .used, used == nil { used = await Task.detached { [store = state.store] in store.usedMedia(context: Droid.context) }.value }
        }
        .onChange(of: shelf) { _, now in MediaPerms.shared.shelf = now }
        .onChange(of: order) { _, now in MediaPerms.shared.order = now }
        .onChange(of: album) { _, now in MediaPerms.shared.album = now }
    }

    private func close() { state.mediaBrowserOpen = false }

    private func add() {
        let picked = chosen
        let made = NSMutableDictionary()
        for (key, range) in cuts { if let file = picked.first(where: { "\($0.uri)" == key }) { made[file.uri] = KotlinIntRange(start: range.lowerBound, endInclusive: range.upperBound) } }
        close()
        if let scope { state.addDeviceMedia(context: Droid.context, scope: scope, files: picked, cuts: made as? [Uri: KotlinIntRange] ?? [:]) }
    }

    private func tap(_ file: DeviceMedia) {
        if let at = chosen.firstIndex(where: { $0.uri == file.uri }) {
            if shown?.uri != file.uri { shown = file } else { chosen.remove(at: at); shown = chosen.last }
        } else { chosen.append(file); shown = file }
    }

    @ViewBuilder private func stage(_ file: DeviceMedia) -> some View {
        let cut = cuts["\(file.uri)"]
        VStack(spacing: 0) {
            ZStack {
                Color.black
                if file.video { FoundFile(uri: file.uri) { ClipPane(url: $0, uri: file.uri, window: cut).id("\(file.uri)\(cut.map { "\($0.lowerBound)-\($0.upperBound)" } ?? "")") } } else { StagePicture(file: file) }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            if file.video && file.durationMs > 100 {
                CutStrip(length: Int32(file.durationMs), cut: cut ?? 0...Int32(file.durationMs)) { cuts["\(file.uri)"] = $0 }
                    .id("\(file.uri)\(cut.map { "\($0.lowerBound)-\($0.upperBound)" } ?? "")")
            }
        }
        .background(Am.TopBar)
    }

    private var tabs: some View {
        HStack(spacing: 0) {
            ForEach(MediaShelf.entries, id: \.self) { entry in
                let active = entry == shelf
                Press(tr(entry.label), scale: 1, action: { shelf = entry }) {
                    label(tr(entry.label), 14, active ? Am.Accent : Am.OnDarkDim, active ? .bold : .regular).lineLimit(1).fill()
                }
                .accessibilityAddTraits(active ? .isSelected : [])
            }
        }
        .padding(.horizontal, 6).frame(height: 44)
    }

    private var header: some View {
        HStack(spacing: 0) {
            Press(tr(R.action_close), action: close) { Icon(ChromeIcons.shared.Close, 22, Am.OnDark).box(52) }
            Drop(text: library.media.first { $0.albumId == album && shelf != .used }?.album ?? tr(R.mediatab_all), enabled: shelf != .used) { at, done in
                PopupItem(tr(R.mediatab_all), checked: album == nil || shelf == .used) { album = nil; done() }
                ForEach(albums, id: \.0) { id, name in PopupItem(name, checked: id == album) { album = id; done() } }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            Drop(text: tr(order.label), enabled: true) { at, done in
                ForEach(MediaOrder.entries, id: \.self) { entry in PopupItem(tr(entry.label), checked: entry == order) { order = entry; done() } }
            }
            Press(enabled: !chosen.isEmpty && !state.addingMedia, action: add) {
                label(chosen.isEmpty ? tr(R.audiotab_add) : tr(R.mediatab_add_picked, chosen.count), 15, chosen.isEmpty ? Am.OnDarkDim : Am.OnAccent, .bold).lineLimit(1)
                    .padding(.horizontal, 16).frame(height: 36).background(chosen.isEmpty ? Am.Field : Am.Accent, in: Capsule())
            }
            .padding(.horizontal, 8).accessibilityLabel(chosen.isEmpty ? tr(R.audiotab_add) : tr(R.mediatab_add_picked, chosen.count))
        }
        .frame(height: 52)
    }

    private var albums: [(String, String)] {
        var seen = Set<String>()
        return library.media.compactMap { seen.insert($0.albumId).inserted ? ($0.albumId, $0.album) : nil }
    }
}

private struct Drop<Items: View>: View {
    let text: String
    let enabled: Bool
    @ViewBuilder let items: (CGRect, @escaping () -> Void) -> Items
    @State private var open = false
    @State private var at = CGRect.zero

    var body: some View {
        Press(text, enabled: enabled, scale: 0.96, action: { open = true }) {
            HStack(spacing: 4) {
                label(text, 13, enabled ? Am.OnDark : Am.OnDarkDim).lineLimit(1)
                Icon(ChromeIcons.shared.ChevronDown, 16, Am.OnDark)
            }
            .padding(.horizontal, 12).frame(height: 36).background(Am.Field, in: Capsule())
        }
        .onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { at = $0 }
        .layer(open) { Popup(at: at, close: { open = false }) { items(at) { open = false } } }
    }
}

private struct StagePicture: View {
    let file: DeviceMedia
    @State private var image: UIImage?

    var body: some View {
        ZStack { if let image { Image(uiImage: image).resizable().scaledToFit().accessibilityLabel(file.name) } }
            .task(id: "\(file.uri)") {
                image = MediaLibraryKt.cachedMediaThumbnail(uri: file.uri)?.picture()
                if file.svg { return }
                if let made = await Task.detached(operation: { MediaLibraryKt.uprightPicture(context: Droid.context, uri: file.uri, limit: 1280)?.picture() }).value, !Task.isCancelled { image = made }
            }
    }
}

private struct CutStrip: View {
    let length: Int32
    let cut: ClosedRange<Int32>
    let done: (ClosedRange<Int32>) -> Void
    @State private var from: Int32
    @State private var to: Int32
    @State private var left: Bool?

    init(length: Int32, cut: ClosedRange<Int32>, done: @escaping (ClosedRange<Int32>) -> Void) {
        self.length = length
        self.cut = cut
        self.done = done
        _from = State(initialValue: cut.lowerBound)
        _to = State(initialValue: cut.upperBound)
    }

    var body: some View {
        HStack(spacing: 0) {
            label(cutClock(from), 12, Am.OnDark).lineLimit(1).frame(width: 56, alignment: .leading)
            GeometryReader { space in
                Drawing { $0.drawCutStrip(from: from, to: to, length: length) }
                    .contentShape(Rectangle())
                    .gesture(DragGesture(minimumDistance: 0).onChanged { g in
                        let width = Float(space.size.width)
                        let side = left ?? MediaBrowserKt.cutLeft(start: MediaBrowserKt.cutValue(x: Float(g.startLocation.x), width: width, pad: 12, length: length), from: from, to: to)
                        left = side
                        let range = MediaBrowserKt.cutMoved(left: side, value: MediaBrowserKt.cutValue(x: Float(g.location.x), width: width, pad: 12, length: length), from: from, to: to, length: length)
                        from = range.first
                        to = range.last
                    }
                    .onEnded { _ in left = nil; done(from...to) })
            }
            .accessibilityLabel(tr(R.media_cut))
            label(cutClock(to), 12, Am.OnDark).lineLimit(1).padding(.leading, 8).frame(width: 56, alignment: .leading)
        }
        .environment(\.layoutDirection, .leftToRight)
        .padding(.horizontal, 10).frame(height: 48)
    }
}
