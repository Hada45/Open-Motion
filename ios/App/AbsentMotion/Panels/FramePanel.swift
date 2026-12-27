import AmApp
import SwiftUI

struct FramePanel: View {
    let state: EditorState
    let layer: Layer

    var body: some View {
        if let scene = layer.nested {
            let count = Int(scene.frameCount), picking = layer.element(ref: NestedScenesKt.FrameRef) != nil
            let now = Double(state.sampleMs), shown = Int(layer.shownFrame(at: now, hostFps: state.scene.fps)), playing = layer.pickedLabel(at: now)
            let labels = scene.frameLabels, name = tr(R.layer_tool_frame)
            GeometryReader { space in
                let height = space.size.height, strip = min(px(150), height - px(113) - px(80))
                let room = height >= px(113) + px(80) + px(100), rows = height >= px(113) + px(100) + strip + px(130)
                VStack(spacing: px(28)) {
                    HStack(spacing: px(17)) {
                        Step(icon: DrawingIcons.shared.Prev, name: tr(R.draw_previous_frame)) { pick(shown - 1, count) }
                        label("\(shown + 1) / \(count)", 15.5, picking ? Am.OnDark : Am.OnDarkDim).lineLimit(1).frame(width: px(300), height: px(113)).background(Am.Well).rounded(4).contentShape(Rectangle())
                            .twoTaps(type: { state.askNumber(label: name, value: Float(shown + 1), unit: "", min: 1, max: Float(count), confirm: false) { pick(Int($0.floatValue.rounded()) - 1, count) } })
                        Step(icon: DrawingIcons.shared.Next, name: tr(R.draw_next_frame)) { pick(shown + 1, count) }
                        if picking {
                            Press(action: { state.edit { $0.doCopy(node: $0.node.withChild(name: "frame", node: nil), t: $0.t, snap: $0.snap) } }) {
                                label(tr(R.group_retime_off), 14, Am.OnDark).lineLimit(1).minimumScaleFactor(0.65).padding(.horizontal, px(34)).frame(height: px(113)).background(Am.Button).rounded(4)
                            }
                        }
                    }
                    .padding(.horizontal, px(40))
                    if room { FrameStrip(state: state, layer: layer, count: count, shown: shown, size: strip) { pick($0, count) }.id(layer.id) }
                    if rows {
                        if labels.isEmpty {
                            label(tr(R.frame_labels_hint), 12, Am.OnDarkDim).lineLimit(2).multilineTextAlignment(.center).padding(.horizontal, px(40))
                        } else {
                            ScrollView(.horizontal, showsIndicators: false) {
                                HStack(spacing: px(14)) {
                                    let play = playing?.play ?? .loop
                                    ForEach(Array(labels.enumerated()), id: \.offset) { _, part in
                                        Part(text: part.name, chosen: playing?.from == part.from) { state.edit { $0.withPickedLabel(from: part.from, play: play) } }
                                    }
                                    if let playing {
                                        ForEach([(LabelPlay.loop, R.frame_label_loop), (LabelPlay.once, R.frame_label_once)], id: \.1) { way, text in
                                            Part(text: tr(text), chosen: play == way) { state.edit { $0.withPickedLabel(from: playing.from, play: way) } }
                                        }
                                    }
                                }
                                .padding(.horizontal, px(40))
                            }
                        }
                    }
                }
                .frame(width: space.size.width, height: height)
            }
        }
    }

    private func pick(_ frame: Int, _ count: Int) {
        guard count > 0 else { return }
        let wrapped = ((frame % count) + count) % count
        state.edit { $0.withPickedFrame(frame: Int32(wrapped)) }
    }
}

private struct FrameStrip: View {
    let state: EditorState
    let layer: Layer
    let count: Int
    let shown: Int
    let size: CGFloat
    let pick: (Int) -> Void
    @State private var visible: Set<Int> = []

    var body: some View {
        ScrollViewReader { proxy in
            ScrollView(.horizontal, showsIndicators: false) {
                LazyHStack(spacing: px(10)) {
                    ForEach(0..<count, id: \.self) { frame in
                        Press(action: { pick(frame) }) {
                            ZStack(alignment: .bottomTrailing) {
                                Hosted(make: { FrameThumb(layer: layer, frame: Int32(frame), engine: state.engine) }, start: { $0.start() }, stop: { $0.stop() }) { thumb in
                                    if let picture = thumb.picture { Image(uiImage: picture).resizable().scaledToFit() } else { Color.clear }
                                }
                                .padding(px(8))
                                label("\(frame + 1)", 9, Am.OnDark).shadow(color: .black, radius: 3).padding(.horizontal, px(8)).padding(.vertical, px(2))
                            }
                            .frame(width: size, height: size).background(Am.Well).rounded(4)
                            .overlay { if frame == shown { RoundedRectangle(cornerRadius: 4, style: .continuous).strokeBorder(Am.Accent, lineWidth: 2) } }
                        }
                        .id(frame).onAppear { visible.insert(frame) }.onDisappear { visible.remove(frame) }
                    }
                }
                .padding(.horizontal, px(40))
            }
            .onAppear { proxy.scrollTo(max(shown - 2, 0), anchor: .leading) }
            .onChange(of: shown) { if !visible.contains(shown) { proxy.scrollTo(max(shown - 2, 0), anchor: .leading) } }
        }
        .frame(height: size)
    }
}

private struct Part: View {
    let text: String
    let chosen: Bool
    let action: () -> Void

    var body: some View {
        Press(action: action) { label(text, 13, chosen ? Am.OnAccent : Am.OnDark).lineLimit(1).padding(.horizontal, px(30)).frame(height: px(90)).background(chosen ? Am.Accent : Am.Button).rounded(4) }
    }
}

private struct Step: View {
    let icon: ImageVector
    let name: String
    let action: () -> Void

    var body: some View { Press(name, action: action) { Icon(icon, 24).frame(width: px(113), height: px(113)).background(Am.Button).rounded(4) } }
}
