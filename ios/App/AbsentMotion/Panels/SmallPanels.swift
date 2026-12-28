import AmApp
import SwiftUI

struct LightPanel: View {
    let state: EditorState
    let layer: Layer
    @State private var active = "intensity"

    private var type: String { layer.lightType }
    private var shadows: Bool { layer.lightShadows }
    private var colour: Int32 { SceneKt.parseColor(text: layer.propText(name: "color")).map(\.int32Value) ?? Int32(bitPattern: 0xFFFFFFFF) }

    var body: some View {
        let type = type, colour = colour, shadows = shadows
        ScrollView(showsIndicators: false) {
            VStack(spacing: 0) {
                HStack(spacing: 0) {
                    ForEach([("ambient", R.light_ambient), ("directional", R.light_directional), ("point", R.light_point), ("photo", R.light_photo)], id: \.0) { id, name in
                        Press(action: { state.edit { $0.doCopy(node: $0.node.with(attr: "type", value: id), t: $0.t, snap: $0.snap) } }) {
                            label(tr(name), 13, id == type ? Am.Accent : Am.OnDark).lineLimit(1).fill().background(id == type ? Am.Field : Am.PreviewBg).padding(2)
                        }
                    }
                }
                .frame(height: 40)
                if type == "photo" {
                    Press(action: { ColourHost.shared.pickFill(state: state, layer: layer) }) {
                        let name = state.lightPhoto(layer: layer)
                        HStack(spacing: 0) {
                            label(tr(R.light_photo), 14, Am.OnDark).wide(.leading)
                            label(name ?? tr(R.tools_enhance_pick), 14, name == nil ? Am.Caption : Am.OnDark).lineLimit(1).wide(.leading)
                        }
                        .padding(.horizontal, 8).frame(height: 40)
                    }
                } else { Press(action: {
                    active = "color"
                    state.fullColor = FullColor(start: colour, sampled: nil) { value, drag in state.setColour(ref: LightPanelKt.LightColorRef, argb: value.int32Value, key: drag.boolValue ? "light-color" : nil) }
                }) {
                    HStack(spacing: 0) {
                        label(tr(R.color), 14, Am.OnDark).wide(.leading)
                        Color(argb: colour).frame(height: 28).frame(maxWidth: .infinity)
                    }
                    .padding(.horizontal, 8).frame(height: 40)
                } }
                ForEach(rows(type), id: \.0.id) { plain, name in numbers(plain, name) }
                if type == "photo" {
                    numbers(LightPanelKt.LightPhotoTurn, R.puppet_rotation)
                    label(tr(R.light_photo_hint), 12, Am.OnDarkDim).wide(.leading).padding(.horizontal, 8).padding(.vertical, 6)
                }
                if type == "directional" || type == "point" {
                    SwitchRow(tr(R.light_shadows), shadows, home: false) { on in state.edit { $0.withLightShadows(on: on) } }.frame(height: 40)
                }
                if shadows {
                    numbers(LightPanelKt.LightShadowStrength, R.beat_strength)
                    numbers(LightPanelKt.LightShadowSoftness, R.cutout_softness)
                    label(tr(R.light_shadows_hint), 12, Am.OnDarkDim).wide(.leading).padding(.horizontal, 8).padding(.vertical, 6)
                }
            }
        }
        .onAppear(perform: target)
        .onChange(of: active) { target() }
        .onChange(of: type) { if type != "point" && active == "falloff" || type != "photo" && active == "photoTurn" || type == "photo" && active == "color" { active = "intensity" } }
        .onChange(of: shadows) { if !shadows && active.hasPrefix("shadow") { active = "intensity" } }
    }

    private func numbers(_ plain: EffectParam, _ name: Int32) -> some View {
        let param = plain.doCopy(id: plain.id, label: tr(name), kind: plain.kind, default: plain.default_, min: plain.min, max: plain.max, step: plain.step, percent: plain.percent, options: plain.options, pixels: plain.pixels, unit: plain.unit, layerTime: plain.layerTime, after: plain.after, legacyDefault: plain.legacyDefault, showWhen: plain.showWhen, palette: plain.palette, slow: plain.slow, section: plain.section, header: plain.header, slider: plain.slider, drag: plain.drag, orWhen: plain.orWhen)
        return EffectNumbers(state: state, param: param, raw: layer.propText(name: param.id) ?? param.default_, enabled: true, active: active == param.id, select: { active = param.id }) { text, gesture in
            active = param.id
            state.edit(gesture ? "light-\(param.id)" : nil) { $0.withProp(name: param.id, type: "float", value: text) }
        }
    }

    private func rows(_ type: String) -> [(EffectParam, Int32)] {
        type == "point" ? [(LightPanelKt.LightIntensity, R.light_intensity), (LightPanelKt.LightFalloff, R.light_falloff)] : [(LightPanelKt.LightIntensity, R.light_intensity)]
    }

    private func target() {
        state.keyTarget = active == "color" ? KeyTarget(ref: LightPanelKt.LightColorRef, default: "#ffffffff", type: "color") : KeyTarget(ref: PropRef.companion.shape(name: active), default: LightPanelKt.lightDefault(active: active), type: "")
    }
}

struct EdgePanel: View {
    let state: EditorState
    let layer: Layer

    private func set(_ next: MatteEdge, _ key: String? = "cutout-edge") { state.edit(key) { $0.withCutoutEdge(edge: next) } }

    var body: some View {
        if let edge = layer.cutoutEdge {
            ScrollView(showsIndicators: false) {
                VStack(spacing: 0) {
                    EdgeSlider(state: state, text: tr(R.cutout_softness), value: edge.softness, range: 0...MatteEdge.companion.MAX_SOFTNESS) { set(edge.doCopy(softness: $0, grow: edge.grow)) }
                    EdgeSlider(state: state, text: tr(R.cutout_grow_shrink), value: edge.grow, range: -MatteEdge.companion.MAX_GROW...MatteEdge.companion.MAX_GROW) { set(edge.doCopy(softness: edge.softness, grow: $0)) }
                    HStack(spacing: 8) {
                        label(tr(R.cutout_edge_hint), 12, Am.Caption).lineSpacing(1.7).wide(.leading)
                        DialogPill(tr(R.cutout_edge_reset), primary: false, enabled: !edge.isEqual(MatteEdge(softness: 0, grow: 0)), editor: true) { set(MatteEdge(softness: 0, grow: 0), nil) }
                    }
                    .padding(.top, 4)
                    DialogPill(tr(R.cutout_fix), primary: false, editor: true) { state.fixCutout(id: layer.id) }.frame(maxWidth: .infinity).padding(.top, 10)
                }
                .padding(.horizontal, 16).padding(.vertical, 8)
            }
        }
    }
}

private struct EdgeSlider: View {
    let state: EditorState
    let text: String
    let value: Int32
    let range: ClosedRange<Int32>
    let change: (Int32) -> Void

    var body: some View {
        HStack(spacing: 0) {
            label(text, 14, Am.OnDark).lineLimit(2).lineSpacing(0).frame(width: 96, alignment: .leading)
            ThinSlider(Float(value), range: Float(range.lowerBound)...Float(range.upperBound), done: { state.endGesture() }) { v in
                let next = min(max(Int32(v.rounded()), range.lowerBound), range.upperBound)
                if next != value { change(next) }
            }
            .accessibilityLabel(text).accessibilityValue("\(value)")
            label(value > 0 && range.lowerBound < 0 ? "+\(value)" : "\(value)", 14, Am.OnDark).monospacedDigit().lineLimit(1).frame(width: 36, alignment: .trailing).contentShape(Rectangle())
                .twoTaps(type: {
                    state.type([field(text, Float(value), "", min: Float(range.lowerBound), max: Float(range.upperBound))]) { v in
                        let next = min(max(Int32(v[0].rounded()), range.lowerBound), range.upperBound)
                        if next != value { change(next) }
                        state.endGesture()
                    }
                })
        }
        .frame(height: 44)
    }
}

struct AdjustTextPanel: View {
    let state: EditorState
    let layer: Layer

    var body: some View {
        Hosted(make: { FontAxesHost(state: state) }, stop: { $0.close() }) { host in AxesList(state: state, layer: layer, host: host) }
    }
}

private struct AxesList: View {
    let state: EditorState
    let layer: Layer
    let host: FontAxesHost

    var body: some View {
        let _ = host.show(font: layer.font)
        if let choices = host.choices {
            let spots = choices.axes.sorted { ($0.tag != "wght" ? 1 : 0) < ($1.tag != "wght" ? 1 : 0) }.map { layer.axisSpot(axis: $0) }
            let chosen = spots.first { $0.ref == state.textAxis?.ref } ?? spots.first
            Group {
                if spots.isEmpty {
                    label(tr(R.adjust_text_none), 14, Am.OnDarkDim).multilineTextAlignment(.center).padding(.horizontal, 24).fill()
                } else {
                    ScrollView(showsIndicators: false) {
                        VStack(spacing: 0) { ForEach(spots, id: \.axis.tag) { row($0, chosen) } }
                    }
                }
            }
            .onChange(of: chosen.map { "\($0.ref)\($0.value)" }, initial: true) { sync(chosen) }
        }
    }

    private func sync(_ chosen: AxisSpot?) {
        let target = chosen.map { KeyTarget(ref: $0.ref, default: SceneKt.formatFloats(values: KotlinFloatArray([$0.value])), type: "") }
        if state.textAxis != target { state.textAxis = target }
    }

    private func row(_ spot: AxisSpot, _ chosen: AxisSpot?) -> some View {
        let name = spot.axis.tag == "wght" ? tr(R.font_weight) : axisName(spot.axis)
        let param = AdjustTextPanelKt.axisParam(axis: spot.axis, label: name)
        return EffectNumbers(state: state, param: param, raw: "\(min(max(spot.value, param.min), param.max))", enabled: true, active: spot.ref == chosen?.ref,
            select: { state.textAxis = KeyTarget(ref: spot.ref, default: SceneKt.formatFloats(values: KotlinFloatArray([spot.value])), type: "") },
            keyframed: !layer.keyframes(ref: spot.ref).isEmpty) { text, gesture in
            guard let value = Float(text) else { return }
            state.edit(gesture ? "font-axis-\(spot.axis.tag)" : nil) { $0.withAxis(spot: spot, value: min(max(value, param.min), param.max)) }
        }
    }
}

private func axisName(_ axis: FontAxis) -> String {
    switch axis.tag {
    case "wdth": tr(R.font_axis_width)
    case "slnt": tr(R.font_axis_slant)
    case "ital": tr(R.font_axis_italic)
    case "opsz": tr(R.font_axis_optical_size)
    default: axis.name ?? axis.tag.trimmingCharacters(in: .whitespaces)
    }
}
