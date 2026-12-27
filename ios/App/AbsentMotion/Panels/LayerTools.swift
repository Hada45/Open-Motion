import AmApp
import SwiftUI

struct LayerTools: View {
    let state: EditorState
    let side: Bool
    @Environment(\.editorScope) private var scope
    @State private var acts = Acts()

    @Observable final class Acts { var properties = false; var moving = false; var captions = false }

    var body: some View {
        let layer = state.selectedLayer
        ZStack {
            if acts.properties { ElementProperties(state: state) { acts.properties = false } }
            else if let scope {
                Hosted(make: { [acts] in LayerToolsHost(state: state, scope: scope, properties: { acts.properties = true }, cameraMoves: { acts.moving = true }, captions: { acts.captions = true }) }, start: { $0.start() }, stop: { $0.stop() }) { host in
                    tools(host, layer).aiDialogs(host.ai, state: state)
                }
            }
        }
        .onChange(of: state.selectedId, initial: true) { _, _ in acts.properties = false; acts.moving = false; acts.captions = false; state.loopOpen = false }
        .layer(acts.captions) { CaptionsSheet(state: state, clipId: state.selectedId?.int64Value) { acts.captions = false } }
        .layer(state.loopOpen ? layer : nil) { LoopSheet(state: state, layer: $0) { state.loopOpen = false } }
        .layer(acts.moving && layer?.kind == "camera" ? layer : nil) { CameraMovesSheet(state: state, id: $0.id) { acts.moving = false } }
    }

    private func tools(_ host: LayerToolsHost, _ layer: Layer?) -> some View {
        let rows = host.rows(layer: layer), more = host.more(layer: layer)
        return VStack(spacing: 0) {
            CutRow(state: state, layer: layer).frame(height: px(107)).padding(.bottom, px(28))
            if side { SideTiles(tiles: rows.flatMap { $0 } + more) }
            else if more.isEmpty { TileRows(rows: rows, columns: nil) }
            else { TilePages(state: state, pages: [rows] + more.chunks(4).chunks(rows.count)).id(layer?.id) }
        }
        .padding(.horizontal, px(62)).padding(.top, px(42)).fill(.top)
    }
}

extension Array {
    func chunks(_ size: Int) -> [[Element]] { stride(from: 0, to: count, by: Swift.max(size, 1)).map { Array(self[$0..<Swift.min($0 + Swift.max(size, 1), count)]) } }
}

private struct CutRow: View {
    let state: EditorState
    let layer: Layer?

    var body: some View {
        let past = layer.map { state.sampleMs > $0.endTime } ?? false, before = layer.map { state.timeMs < $0.startTime } ?? false
        let sound = layer.map { $0.kind == "audio" || $0.mediaFill?.video == true } ?? false
        let muted = !sound || (state.selected?.gain ?? 1) <= 0
        HStack(spacing: px(17)) {
            tool(PanelIcons.shared.Speed, R.a11y_speed, enabled: layer?.speedable == true) { state.panel = .speed }.frame(width: px(183))
            HStack(spacing: px(3)) {
                if past { tool(PanelIcons.shared.TrimRight, R.a11y_extend_end) { state.moveClipEdges(end: true, extend: true) } }
                else { tool(PanelIcons.shared.TrimLeft, before ? R.a11y_extend_start : R.a11y_trim_start) { if before { state.moveClipEdges(end: false, extend: true) } else { state.trimStart() } } }
                tool(past ? ChromeIcons.shared.SkipForward : before ? ChromeIcons.shared.SkipBack : PanelIcons.shared.Split, past || before ? R.a11y_move_to_playhead : R.a11y_split) {
                    if past || before { state.moveClipEdges(end: past, extend: false) } else { state.split() }
                }
                .tutorialSpot("tool_split")
                if !before && !past { tool(PanelIcons.shared.TrimRight, R.a11y_trim_end) { state.trimEnd() } }
            }
            .rounded(10)
            tool(muted ? PanelIcons.shared.AudioMuted : AudioIcons.shared.Speaker, R.volume_volume, enabled: sound, size: muted ? 24 : 32) { state.volumeOpen = true }.frame(width: px(183)).tutorialSpot("tool_volume")
        }
    }

    private func tool(_ icon: ImageVector, _ name: Int32, enabled: Bool = true, size: CGFloat = 24, action: @escaping () -> Void) -> some View {
        Press(tr(name), enabled: enabled, action: { animate { action() } }) { Icon(icon, size).fill().background(Am.Button) }.rounded(name == R.a11y_speed || name == R.volume_volume ? 10 : 0).tutorialGuard()
    }
}

struct TileButton: View {
    let tile: Tile

    var body: some View {
        let tool = tile.tool, text = tool.text ?? tr(tool.label)
        Press(text, enabled: tile.enabled, action: { animate { tile.onClick() } }) {
            ZStack(alignment: .top) {
                RoundedRectangle(cornerRadius: 10, style: .continuous).fill(Am.Button)
                Icon(tool.icon, 24, tile.active ? Am.Accent : Am.OnDark).offset(y: CGFloat(tool.iconY) - 12)
                label(text, 10, Am.OnDarkDim).multilineTextAlignment(.center).lineLimit(tileLines(text)).minimumScaleFactor(0.7).padding(.horizontal, 4).frame(height: 24).offset(y: 32)
            }
        }
        .accessibilityAddTraits(tile.active ? .isSelected : [])
        .tutorialSpot(tool === LayerToolsKt.MoveTransform ? "tool_transform" : tool === LayerToolsKt.Effects ? "tool_effects" : nil).tutorialGuard()
    }
}

private struct TileRows: View {
    let rows: [[Tile]]
    let columns: Int?

    var body: some View {
        VStack(spacing: px(17)) {
            ForEach(rows.indices, id: \.self) { i in
                HStack(spacing: px(17)) {
                    ForEach(rows[i].indices, id: \.self) { TileButton(tile: rows[i][$0]) }
                    if let columns, rows[i].count < columns { ForEach(rows[i].count..<columns, id: \.self) { _ in Color.clear } }
                }
                .frame(height: px(160))
            }
        }
    }
}

private struct SideTiles: View {
    let tiles: [Tile]
    @State private var height: CGFloat = 600

    var body: some View {
        let columns = Int(LayerToolsKt.sideColumns(count: Int32(tiles.count), available: Dp(value: Float(height))))
        ScrollView { TileRows(rows: tiles.chunks(columns), columns: columns).padding(.bottom, 12) }.onGeometryChange(for: CGFloat.self) { $0.size.height + 57 } action: { height = $0 }
    }
}

private struct TilePages: View {
    let state: EditorState
    let pages: [[[Tile]]]
    @State private var at: Int?

    var body: some View {
        let rows = pages[0].count, height = px(CGFloat(rows * 160 + (rows - 1) * 17))
        VStack(spacing: 0) {
            ScrollView(.horizontal, showsIndicators: false) {
                LazyHStack(alignment: .top, spacing: px(17)) {
                    ForEach(pages.indices, id: \.self) { TileRows(rows: pages[$0], columns: $0 == 0 ? nil : 4).containerRelativeFrame(.horizontal).id($0) }
                }
                .scrollTargetLayout()
            }
            .scrollTargetBehavior(.viewAligned(limitBehavior: .always)).scrollPosition(id: $at).scrollClipDisabled(false).frame(height: height)
            .overlay(alignment: .leading) { edge(.leading).opacity(page > 0 ? 1 : 0) }.overlay(alignment: .trailing) { edge(.trailing).opacity(page < pages.count - 1 ? 1 : 0) }
            HStack(spacing: 8) { ForEach(pages.indices, id: \.self) { Circle().fill(page == $0 ? Am.OnDark : Am.OnDarkDim.opacity(0.4)).box(6) } }
                .padding(.vertical, px(14)).accessibilityElement().accessibilityLabel("\(page + 1) / \(pages.count)")
        }
        .animation(.fast, value: page)
        .onAppear { if let kept = state.toolPage as? KotlinPair<AnyObject, KotlinInt>, (kept.first as? NSNumber) == state.selectedId, let i = kept.second { at = min(i.intValue, pages.count - 1) } }
        .onChange(of: at) { _, now in state.toolPage = KotlinPair(first: state.selectedId, second: KotlinInt(int: Int32(now ?? 0))) }
    }

    private var page: Int { min(at ?? 0, pages.count - 1) }

    private func edge(_ side: Alignment) -> some View {
        LinearGradient(colors: side == .leading ? [.black.opacity(0.15), .clear] : [.clear, .black.opacity(0.15)], startPoint: .leading, endPoint: .trailing).frame(width: 28).allowsHitTesting(false)
    }
}
