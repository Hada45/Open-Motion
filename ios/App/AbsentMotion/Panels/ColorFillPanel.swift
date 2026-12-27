import AmApp
import SwiftUI

extension Layer {
    func withNode(_ node: XmlNode) -> Layer { doCopy(node: node, t: t, snap: snap) }
}

struct ColorFillPanel: View {
    let state: EditorState
    let layer: Layer
    @Binding var media: Bool

    var body: some View {
        let type = layer.fillType, shown = type == "media" || media
        ZStack(alignment: .topLeading) {
            FillTabs(state: state, layer: layer, media: shown, onMedia: { media = $0 }).at(28, 37, 856, 83)
            if !shown && type == "color" { ColourPicker(state: state, layer: layer).offset(x: px(28), y: px(162)) }
            if !shown && type == "gradient" { GradientPanel(state: state, layer: layer) }
            if shown {
                let uri = type == "media" ? layer.node.get(attr: "fillImage") ?? layer.node.get(attr: "fillVideo") : nil
                let name: String? = uri.map { u in
                    let file = state.scene.media(uri: u)?.filename ?? ""
                    return file.isEmpty ? String(u.split(separator: "/").last ?? "") : file
                }
                Press(action: { ColourHost.shared.pickFill(state: state, layer: layer) }) {
                    HStack(spacing: px(16)) {
                        label(name ?? tr(R.media_fill_select), 15, name != nil ? Am.OnDark : Am.Caption).lineLimit(1).truncationMode(.tail).wide(.leading)
                        Icon(PanelIcons.shared.FillMedia, 24, Am.OnDark)
                    }
                    .padding(.horizontal, px(24)).frame(width: px(856), height: px(104)).background(Am.Field).rounded(4)
                }
                .offset(x: px(28), y: px(162))
                if uri != nil { MediaFitRow(state: state, layer: layer).at(28, 286, 856, 83) }
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
    }
}

private struct MediaFitRow: View {
    let state: EditorState
    let layer: Layer

    var body: some View {
        let current = MediaFillMode.entries.first { $0.xml == layer.node.get(attr: "mediaFillMode") } ?? .fill
        HStack(spacing: px(3)) {
            ForEach(MediaFillMode.entries, id: \.name) { mode in
                let active = mode == current
                Press(action: { if !active { state.edit { $0.withNode($0.node.with(attr: "mediaFillMode", value: mode.xml)) } } }) {
                    label(tr(mode == .fill ? R.media_fill_fill : mode == .fit ? R.media_fill_fit : R.media_fill_stretch), 15, active ? Am.Accent : Am.OnDark, active ? .semibold : .regular).lineLimit(1)
                        .fill().background(active ? Am.PanelInset : Am.Field)
                }
                .accessibilityAddTraits(active ? .isSelected : [])
            }
        }
        .rounded(4)
    }
}

private struct FillTabs: View {
    let state: EditorState
    let layer: Layer
    let media: Bool
    let onMedia: (Bool) -> Void

    var body: some View {
        let type = layer.fillType
        let stored = layer.node.get(attr: "fillImage") != nil || layer.node.get(attr: "fillVideo") != nil
        let pickable = layer.kind == "text" || layer.kind == "shape" || layer.kind == "embedScene"
        HStack(spacing: px(3)) {
            tab(PanelIcons.shared.FillNone, tr(R.none), !media && type == "none", true) { onMedia(false); state.edit { $0.withFill(type: "none", color: nil) } }
            tab(PanelIcons.shared.PaintBucket, tr(R.color), !media && type == "color", true) { onMedia(false); state.edit { $0.withFill(type: "color", color: nil) } }
            tab(nil, tr(R.a11y_gradient), !media && type == "gradient", true) {
                onMedia(false)
                state.edit { l in
                    let filled = l.withFill(type: "gradient", color: nil)
                    return filled.node.child(name: "gradient") == nil ? filled.withGradient(g: filled.gradient) : filled
                }
            }
            tab(PanelIcons.shared.FillMedia, tr(R.add_tab_media), media, pickable || stored) {
                if type != "media" && stored { state.edit { $0.withFill(type: "media", color: nil) } } else if type != "media" { onMedia(true) }
            }
        }
        .rounded(4)
    }

    private func tab(_ icon: ImageVector?, _ name: String, _ active: Bool, _ enabled: Bool, _ action: @escaping () -> Void) -> some View {
        Press(name, enabled: enabled, scale: 1, action: action) {
            Group {
                if let icon { Icon(icon, 24, active ? Am.Accent : Am.OnDark) } else {
                    let tint = active ? Am.Accent : Am.OnDark, box = RoundedRectangle(cornerRadius: px(7))
                    box.fill(LinearGradient(colors: [tint, tint.opacity(0)], startPoint: .leading, endPoint: .trailing)).overlay { box.stroke(tint, lineWidth: 1.5) }.box(px(58), px(48))
                }
            }
            .fill().background(active ? Am.PanelInset : Am.Field)
        }
    }
}
