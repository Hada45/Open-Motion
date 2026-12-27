import AmApp
import SwiftUI

struct ModelPanel: View {
    let state: EditorState
    let layer: Layer
    @State private var active = 0

    var body: some View {
        let params = ModelPanelKt.ModelParams
        ScrollView(showsIndicators: false) {
            VStack(spacing: 0) {
                MixPiecesRow(state: state, layer: layer)
                ForEach(Array(params.enumerated()), id: \.offset) { i, pair in
                    let param = (pair.first as? EffectParam)?.withLabel(tr(pair.second?.int32Value ?? 0))
                    if let param {
                        EffectNumbers(state: state, param: param, raw: layer.propText(name: param.id) ?? param.default_, enabled: true, active: active == i, select: { active = i }) { text, gesture in
                            active = i
                            state.edit(gesture ? "model-\(param.id)" : nil) { $0.withProp(name: param.id, type: "float", value: text) }
                        }
                    }
                }
                SwitchRow(tr(R.model_real_materials), layer.node.get(attr: "look") == ModelsKt.MODEL_REAL_LOOK, home: false) { on in
                    state.edit { l in
                        var attrs = l.node.attrs as [String: String]
                        if on { attrs["look"] = ModelsKt.MODEL_REAL_LOOK } else { attrs["look"] = nil }
                        return l.doCopy(node: l.node.doCopy(name: l.node.name, attrs: attrs, children: l.node.children, text: l.node.text), t: l.t, snap: l.snap)
                    }
                }
                .frame(height: 40).padding(.horizontal, 8)
            }
        }
        .onChange(of: active, initial: true) {
            let plain = (params[active].first as? EffectParam)
            if let plain { state.keyTarget = KeyTarget(ref: PropRef.companion.shape(name: plain.id), default: plain.default_, type: "") }
        }
    }
}

private extension EffectParam {
    func withLabel(_ text: String) -> EffectParam {
        doCopy(id: id, label: text, kind: kind, default: default_, min: min, max: max, step: step, percent: percent, options: options, pixels: pixels, unit: unit, layerTime: layerTime, after: after, legacyDefault: legacyDefault, showWhen: showWhen, palette: palette, slow: slow, section: section, header: header, slider: slider, drag: drag, orWhen: orWhen)
    }
}

struct TexturesPanel: View {
    let state: EditorState
    let layer: Layer

    var body: some View {
        Hosted(make: { TexturesHost(state: state) }, stop: { $0.close() }) { host in
            Hosted(make: { ModelFactsHost(layer: layer) }, start: { $0.start() }, stop: { $0.stop() }) { facts in TexturesBody(state: state, layer: layer, host: host, facts: facts) }
        }
    }
}

private struct TexturesBody: View {
    let state: EditorState
    let layer: Layer
    let host: TexturesHost
    let facts: ModelFactsHost

    var body: some View {
        let _ = syncLayer()
        let known = facts.facts, materials = known?.materials ?? [], missing = materials.filter { $0.missing(layer: layer) }
        let folder = layer.node.get(attr: "src").flatMap { MediaAccessKt.modelFolder(uri: $0) }
        ScrollView(showsIndicators: false) {
            VStack(spacing: 6) {
                HStack(spacing: 0) {
                    label(trn(AmApp.R.plurals.shared.model_materials, Int32(materials.count), "\(materials.count)"), 12, Am.Caption).lineLimit(1).wide(.leading)
                    if !materials.isEmpty {
                        label(missing.isEmpty ? tr(R.model_pictures_found) : trn(AmApp.R.plurals.shared.model_pictures_missing, Int32(missing.count), "\(missing.count)"), 12, missing.isEmpty ? Am.Caption : Am.Warning).lineLimit(1)
                    }
                }
                if known != nil && materials.isEmpty { label(tr(R.model_no_materials), 13, Am.Caption).wide(.leading) }
                if !missing.isEmpty { label(tr(R.model_pictures_hint), 12, Am.Caption).lineSpacing(0.7).wide(.leading) }
                ForEach(materials, id: \.index) { m in
                    MaterialRow(state: state, layer: layer, material: m, picture: facts.picture(texture: m.texture), editable: folder != nil) { host.replace(layer: layer, index: m.index) }
                }
                AccentPill(missing.isEmpty ? tr(R.model_add_missing) : tr(R.model_add_missing_count, "\(missing.count)"), enabled: !missing.isEmpty && folder != nil, wide: true) { host.addMissing(layer: layer, materials: materials) }.frame(height: 40)
                if DeskLayoutKt.deskLayout && !materials.isEmpty { label(tr(R.model_textures_note), 11, Am.Caption).lineSpacing(2).multilineTextAlignment(.leading).wide(.leading) }
            }
            .padding(.horizontal, 10).padding(.vertical, 8)
        }
    }

    private func syncLayer() { if facts.layer.node !== layer.node { facts.layer = layer } }
}

private struct MaterialRow: View {
    let state: EditorState
    let layer: Layer
    let material: ModelMaterial
    let picture: UIImage?
    let editable: Bool
    let replace: () -> Void

    var body: some View {
        let m = material, look = layer.material(index: m.index)?.get(attr: "picture"), missing = m.missing(layer: layer), pictured = m.pictured(layer: layer)
        let caption: String = {
            if let look { return look.isEmpty ? tr(R.model_picture_none) : MediaLibraryKt.modelPictureShown(stored: look) }
            if missing { return tr(R.model_picture_missing, m.picture ?? "") }
            guard let named = m.picture else { return tr(R.model_picture_none) }
            return m.embedded && named.isEmpty ? tr(R.model_picture_inside) : named
        }()
        HStack(spacing: 0) {
            Group {
                if let picture, pictured { Image(uiImage: picture).resizable().scaledToFill() }
                else { Am.Field.overlay { if missing { RoundedCornerShapeBorder() } } }
            }
            .frame(width: 40, height: 40).clipShape(RoundedRectangle(cornerRadius: 5, style: .continuous))
            VStack(alignment: .leading, spacing: 0) {
                label(m.name.isEmpty ? tr(R.model_material_number, "\(m.index + 1)") : m.name, 13, Am.OnDark, .bold).lineLimit(1).truncationMode(.tail)
                label(caption, 11, missing ? Am.Warning : Am.Caption).lineLimit(1).truncationMode(.tail)
            }
            .wide(.leading).padding(.horizontal, 8)
            pill(pictured ? HomeIcons.shared.Replace : ChromeIcons.shared.Plus, tr(pictured ? R.model_picture_replace : R.model_picture_add), pictured ? Am.OnDark : Am.Accent, editable, replace)
            Press(tr(R.color), action: {
                state.fullColor = FullColor(start: layer.materialTint(index: m.index), sampled: nil) { value, drag in
                    state.edit(drag.boolValue ? "model-tint-\(m.index)" : nil) { $0.withMaterialTint(index: m.index, argb: value.int32Value) }
                }
            }) { ColourSwatch(layer.materialTint(index: m.index), 20, round: true).frame(width: 40, height: 32).background(Am.Button, in: Capsule()) }
                .padding(.horizontal, 4)
            pill(ChromeIcons.shared.Trash, tr(R.model_picture_remove), Am.OnDark, editable && pictured) { state.edit { $0.withMaterialPicture(index: m.index, picture: "") } }
        }
        .padding(.horizontal, 6).frame(height: 52).background(Am.PreviewBg).rounded(4)
    }

    private func pill(_ icon: ImageVector, _ name: String, _ tint: Color, _ enabled: Bool, _ action: @escaping () -> Void) -> some View {
        Press(name, enabled: enabled, action: action) { Icon(icon, 18, tint).frame(width: 40, height: 32).background(Am.Button, in: Capsule()) }
    }
}

private struct RoundedCornerShapeBorder: View {
    var body: some View { RoundedRectangle(cornerRadius: 5, style: .continuous).strokeBorder(Am.Warning, lineWidth: 1) }
}
