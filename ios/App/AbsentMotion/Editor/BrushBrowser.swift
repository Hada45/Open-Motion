import AmApp
import SwiftUI

struct BrushBrowser: View {
    let state: EditorState
    let mode: FreehandMode
    let close: () -> Void

    var body: some View {
        Hosted(make: { BrushHost(engine: state.engine, mode: mode, close: close) }, start: { $0.loadCommunity() }, stop: { $0.stop() }) { host in
            BrushBrowserBody(host: host).modifier(SwipeBack(back: close))
        }
    }
}

private struct BrushBrowserBody: View {
    let host: BrushHost
    @Environment(\.wide) private var wide

    var body: some View {
        let tiles = host.tiles()
        ZStack {
            VStack(spacing: 0) {
                bar
                sources
                ScrollView {
                    LazyVGrid(columns: wide ? [GridItem(.adaptive(minimum: 180), spacing: 0)] : [GridItem(.flexible(), spacing: 0), GridItem(.flexible(), spacing: 0)], spacing: 0) {
                        ForEach(tiles, id: \.key) { tile in cell(tile) }
                    }
                    if host.noneInstalled { label(tr(R.brushes_none_installed), 13, Am.Caption).multilineTextAlignment(.center).wide().padding(16) }
                    if host.wantsCommunity { community }
                    label(tr(R.brushes_formats), 12, Am.Caption).wide(.leading).padding(.horizontal, 16).padding(.vertical, 12)
                }
            }
            .background(Am.PanelInset)
            if host.importing { Color.black.opacity(0.5).contentShape(Rectangle()).onTapGesture {}.overlay { Spinner() } }
        }
        .layer(host.deleting) { brush in
            AppDialog(tr(R.brushes_remove_title), brush.name, cancel: { host.deleting = nil }) {
                DialogPill(tr(R.delete)) { host.delete(brush: brush) }
                DialogPill(tr(R.cancel), primary: false, editor: true) { host.deleting = nil }
            }
        }
        .layer(host.notice) { notice in
            AppDialog(cancel: { host.notice = nil }, title: { Text(verbatim: tr(notice.title)) }, content: {
                ScrollView { VStack(alignment: .leading, spacing: 10) { Text(verbatim: notice.lines); label(tr(R.brushes_formats), 12, Am.Caption) } }.capped(360)
            }, buttons: { DialogPill(tr(R.ok)) { host.notice = nil } })
        }
    }

    private var bar: some View {
        HStack(spacing: 0) {
            BarButton(ChromeIcons.shared.Back, tr(R.draw_back), width: 42, action: host.close)
            label(tr(R.brushes_title), 16, Am.OnDark).lineLimit(1).multilineTextAlignment(.center).wide()
            BarButton(TextIcons.shared.Import, tr(R.brushes_import), width: 42) { host.importFiles() }
        }
        .frame(height: 42).overlay(alignment: .bottom) { Am.Line.frame(height: 0.5) }
    }

    private var sources: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
                ForEach(host.sources, id: \.name) { option in
                    let on = option == host.source
                    Press(tr(host.label(option: option)), action: { host.pick(source: option) }) {
                        label(tr(host.label(option: option)), 13, on ? Am.OnAccent : Am.OnDark).lineLimit(1).padding(.horizontal, 14).padding(.vertical, 6).frame(minHeight: 32)
                            .background(on ? Am.Accent : Am.Field, in: Capsule())
                    }
                    .accessibilityAddTraits(on ? .isSelected : [])
                }
            }
            .padding(.horizontal, 8)
        }
        .frame(height: 44)
    }

    private func cell(_ tile: BrushTile) -> some View {
        let chosen = host.chosen(tile: tile)
        let name = tile.preset.map(presetName) ?? tile.label ?? ""
        _ = host.previewRevision
        return Press(name, long: tile.brush != nil ? { host.askDelete(tile: tile) } : nil, action: { host.tap(tile: tile) }) {
            ZStack {
                if let picture = host.preview(tile: tile)?.picture() {
                    Image(uiImage: picture).resizable().scaledToFit().frame(height: 52).padding(.horizontal, 8).padding(.top, 10).fill(.top)
                }
                label(name, 12, Am.OnDark).lineLimit(1).multilineTextAlignment(.center).padding(.horizontal, 22).padding(.bottom, 10).fill(.bottom)
                if tile.brush != nil { Icon(TextIcons.shared.Import, 13, Am.OnDark.opacity(0.38)).padding(8).fill(.topLeading) }
                if let item = tile.item {
                    Group {
                        if host.adding == item.name { Spinner(size: 14) } else { Icon(TextIcons.shared.Cloud, 15, Am.OnDark.opacity(0.38)) }
                    }
                    .frame(width: 18, height: 18).padding(6).fill(.topTrailing)
                }
            }
            .frame(height: 104).overlay { Rectangle().strokeBorder(chosen ? Am.Accent : Am.Line, lineWidth: chosen ? 2 : 0.5) }
        }
        .accessibilityAddTraits(chosen ? .isSelected : [])
    }

    @ViewBuilder private var community: some View {
        VStack(spacing: 10) {
            switch host.bottom {
            case 0:
                label(tr(R.brushes_community_note), 13, Am.Caption).multilineTextAlignment(.center)
                DialogPill(tr(R.community_ask_button)) { host.allow() }.frame(maxWidth: 280)
            case 1:
                label(tr(R.brushes_community_failed), 13, Am.Caption).multilineTextAlignment(.center)
                DialogPill(tr(R.brushes_retry), primary: false, editor: true) { host.retry() }.frame(maxWidth: 280)
            case 2: Spinner(size: 22)
            case 3: label(tr(R.brushes_community_empty), 13, Am.Caption).multilineTextAlignment(.center)
            default: EmptyView()
            }
        }
        .wide().padding(16)
    }
}
