import AmApp
import SwiftUI

private enum Entry: Identifiable {
    case param(EffectParam)
    case section(String, EffectParam?)

    var id: String {
        switch self {
        case .param(let p): return p.id
        case .section(let name, _): return "section:\(name)"
        }
    }
}

private let swatchColours: [Int32] = [0xFF4444, 0xF4B446, 0xFAE965, 0x1ED91E, 0x17E1E1, 0x3D4CF5, 0xDD44DD, 0xFFFFFF, 0xBEBEBE, 0x888888, 0x444444, 0x000000, 0x5EB7D9, 0x98C99C]

private func sectionTitle(_ key: String) -> String {
    let names: [String: Int32] = [
        "range": R.effect_section_range, "transform": R.effect_section_transform, "visual": R.effect_section_visual, "easing": R.effect_section_easing,
        "light": R.effect_section_light, "texture": R.effect_section_texture, "roughness": R.effect_section_roughness, "palette": R.effect_section_palette,
        "sidefront": R.effect_section_side_front, "sidetop": R.effect_section_side_top, "sideleft": R.effect_section_side_left,
        "sideright": R.effect_section_side_right, "sideback": R.effect_section_side_back, "sidebottom": R.effect_section_side_bottom,
        "back": R.effect_section_back, "colorblend": R.effect_section_colorblend, "randomization": R.effect_section_randomization, "advanced": R.shape_param_advanced,
    ]
    return names[key].map { tr($0) } ?? key
}

private func finite(_ text: String) -> Float { text.split(separator: ",").first.flatMap { Float($0.trimmingCharacters(in: .whitespaces)) }.flatMap { $0.isFinite ? $0 : nil } ?? 0 }

struct EffectSettings: View {
    let state: EditorState
    let host: EffectsHost
    let layer: Layer
    let instance: XmlNode
    let definition: EffectDefinition
    let index: Int
    let active: EffectParam?
    @Environment(\.rail) private var rail

    private var enabled: Bool { definition.available }
    private var watched: Set<String> { Set(definition.params.flatMap { Array($0.showWhen?.keys ?? [:].keys) + Array($0.orWhen?.keys ?? [:].keys) }) }
    private var animatedWhen: Bool { instance.children.contains { node in node.name == "property" && node.isKeyframed && watched.contains(node.get(attr: "name") ?? "") } }
    private var visible: [EffectParam] {
        let t: Float = animatedWhen ? state.selected?.t ?? 0 : 0
        return definition.params.filter { definition.shown(param: $0, instance: instance, t: t) }
    }

    private var entries: [Entry] {
        let all = visible
        var out: [Entry] = [], drawn = Set<String>()
        for p in all {
            guard let section = p.section else { out.append(.param(p)); continue }
            if !drawn.insert(section).inserted { continue }
            let members = all.filter { $0.section == section }
            out.append(.section(section, members.first { $0.header }))
            if EffectSections.shared.isOpen(effect: definition.key, section: section) { out += members.filter { !$0.header }.map { .param($0) } }
        }
        return out
    }

    var body: some View {
        let depth = definition.key == "particles" && instance.effectProperty(name: "depth")?.isKeyframed == true
        let mix = definition.mixesPieces(instance: instance, t: depth ? state.selected?.t ?? 0 : 0)
        LazyVStack(spacing: 0) {
            if definition.key == "book3d" && layer.bookPages < 2 { panelHint(tr(R.book3d_hint)) }
            if definition.key == "lightshadow" && layer.isWholePicture { panelHint(tr(R.lightshadow_hint)) }
            if !definition.movesLayer && !(definition.native && definition.category == "repeat") && state.scene.hasChildren(layer: layer) { childrenRow }
            if definition.key == "facetrack" || definition.key == "objecttrack" { FaceTrackRow(state: state, layer: layer, instance: instance, enabled: enabled, objects: definition.key == "objecttrack", index: index) }
            if definition.key == "stabilizer" { StabilizerRow(state: state, host: host, layer: layer, instance: instance, enabled: enabled, index: index).id("\(layer.id):\(index)") }
            if definition.key == "spritecontroller" { spriteButton }
            if mix && !state.inGroup { MixPiecesRow(state: state, layer: layer, enabled: enabled) }
            if definition.key == "splittone" { HotColorWheel(state: state, host: host, layer: layer, instance: instance, definition: definition, enabled: enabled, active: active, index: index) }
            ForEach(entries) { entry in row(entry) }
        }
    }

    @ViewBuilder private func row(_ entry: Entry) -> some View {
        switch entry {
        case .param(let p): EffectRow(state: state, host: host, layer: layer, instance: instance, definition: definition, param: p, enabled: enabled, active: active, index: index)
        case .section(let name, let toggle): section(name, toggle)
        }
    }

    private func section(_ name: String, _ toggle: EffectParam?) -> some View {
        let open = EffectSections.shared.isOpen(effect: definition.key, section: name)
        let on = toggle.map { (instance.effectProperty(name: $0.id)?.valueAt(time: 0) ?? $0.missingDefault) == "true" }
        return SectionBar(title: toggle?.label ?? sectionTitle(name), open: open, on: on, enabled: enabled, onSwitch: { v in
            if let toggle, state.effectIsCurrent(layerId: layer.id, index: Int32(index), id: instance.get(attr: "id")) {
                host.select(param: toggle)
                state.setEffectValue(index: Int32(index), param: toggle, text: "\(v)", gesture: false)
            }
        }) {
            EffectSections.shared.toggle(effect: definition.key, section: name)
            if open && active?.section == name { host.select(param: nil) }
        }
    }

    private var childrenRow: some View {
        SwitchLine(text: tr(R.apply_to_children), on: instance.appliesToChildren, enabled: enabled) { on in
            if enabled && state.effectIndex == Int32(index) { state.edit { $0.withEffect(index: Int32(index)) { $0.applyingToChildren(on: on) } } }
        }
    }

    private var spriteButton: some View {
        AccentPill(tr(R.sprite_open_controller), enabled: enabled, wide: true) { state.playing = false; state.panel = .spritecontroller }
            .padding(.horizontal, 8).padding(.vertical, 8)
    }
}

private struct SwitchLine: View {
    let text: String
    let on: Bool
    var enabled = true
    let change: (Bool) -> Void
    @Environment(\.rail) private var rail

    var body: some View {
        HStack(spacing: 0) {
            label(text, rail ? 15 : 14, Am.OnDark).wide(.leading)
            ThinSwitch(on, name: text) { if enabled { change($0) } }
        }
        .padding(.horizontal, rail ? 12 : 8).frame(height: rail ? 46 : 38).dimmed(!enabled)
    }
}

struct SectionBar: View {
    let title: String
    let open: Bool
    let on: Bool?
    let enabled: Bool
    let onSwitch: (Bool) -> Void
    let onToggle: () -> Void
    @Environment(\.rail) private var rail

    var body: some View {
        VStack(spacing: 0) {
            Color.black.opacity(0.25).frame(height: 1)
            HStack(spacing: 0) {
                Icon(open ? EffectIcons.shared.Expanded : EffectIcons.shared.Expand, rail ? 20 : 18, Am.OnDark)
                label(title, rail ? 15 : 14, Am.OnDark).lineLimit(1).wide(.leading).padding(.leading, 8)
                if let on { ThinSwitch(on, name: title) { if enabled { onSwitch($0) } } }
            }
            .padding(.horizontal, rail ? 12 : 8).frame(height: rail ? 44 : 37).background(Color.black.opacity(0.12)).contentShape(Rectangle()).onTapGesture(perform: onToggle)
            .accessibilityElement(children: .combine).accessibilityAddTraits(.isButton)
        }
        .dimmed(!enabled)
    }
}

struct MixPiecesRow: View {
    let state: EditorState
    let layer: Layer
    var enabled = true

    var body: some View {
        if !state.inGroup {
            SwitchLine(text: tr(R.mix_pieces), on: state.scene.mixing(layer: layer), enabled: enabled) { on in
                state.edit(key: nil, pivot: nil) { $0.withMixing(id: layer.id, on: on) }
            }
        }
    }
}

private struct EffectRow: View {
    let state: EditorState
    let host: EffectsHost
    let layer: Layer
    let instance: XmlNode
    let definition: EffectDefinition
    let param: EffectParam
    let enabled: Bool
    let active: EffectParam?
    let index: Int

    private func set(_ text: String, _ gesture: Bool) {
        guard state.effectIsCurrent(layerId: layer.id, index: Int32(index), id: instance.get(attr: "id")) else { return }
        host.select(param: param)
        state.setEffectValue(index: Int32(index), param: param, text: text, gesture: gesture)
    }

    var body: some View {
        let keyed = instance.effectProperty(name: param.id)?.isKeyframed == true
        let raw = instance.effectProperty(name: param.id)?.valueAt(time: keyed ? state.selected?.t ?? 0 : 0) ?? param.missingDefault
        let on = active?.id == param.id
        switch param.kind {
        case "switch": switchRow(raw)
        case "wheel": WheelRow(state: state, param: param, raw: raw, enabled: enabled, active: on, keyed: keyed, select: { host.select(param: param) }, set: set)
        case "color": ColourRow(state: state, layer: layer, index: index, keying: definition.category == "key", param: param, raw: raw, enabled: enabled, active: on, keyed: keyed, select: { host.select(param: param) }, set: set)
        case "choice": choice(raw)
        case "text": text(raw)
        default: numbers(raw, keyed, on)
        }
    }

    private func switchRow(_ raw: String) -> some View {
        SwitchLine(text: param.label, on: raw == "true", enabled: enabled) { on in
            if definition.key == "collider2d" && param.id == "fit" && on {
                host.select(param: param)
                Task { try? await state.fitCollider(context: Desk.shared.context, layerId: layer.id, index: Int32(index)) }
            } else { set("\(on)", false) }
        }
    }

    @ViewBuilder private func choice(_ raw: String) -> some View {
        if definition.key == "textblips" && param.id == "voice" {
            EffectChoiceRow(host: host, effect: definition.key, param: param, raw: raw, enabled: enabled) { next in
                let custom = TextBlips.shared.CUSTOM, chosen = Int32(finite(next).rounded()) == custom
                if !chosen || (instance.get(attr: "src") != nil && Int32(finite(raw).rounded()) != custom) { set(next, false) } else { host.pickBlip(layerId: layer.id, index: Int32(index)) }
            }
        } else { EffectChoiceRow(host: host, effect: definition.key, param: param, raw: raw, enabled: enabled) { set($0, false) } }
    }

    @ViewBuilder private func text(_ raw: String) -> some View {
        if param.id == "audioSource" {
            LayerPickRow(param: param, raw: raw, enabled: enabled, none: tr(R.effect_audio_all), candidates: state.scene.layers.filter { $0.soundUri != nil }) { set($0, false) }
        } else if definition.key == "textphysics" && param.id == "colliderLayer" {
            LayerPickRow(param: param, raw: raw, enabled: enabled, none: tr(R.text_physics_collider_none), candidates: state.scene.layers.filter { $0.id != layer.id && !$0.hidden && ["shape", "drawing", "text", "embedScene"].contains($0.kind) }) { set($0, false) }
        } else if param.palette {
            PaletteRow(host: host, param: param, raw: raw, enabled: enabled, target: "\(layer.id):\(index)") { set($0, false) }
        } else { TextRow(state: state, param: param, raw: raw, enabled: enabled) { set($0, true) } }
    }

    private func numbers(_ raw: String, _ keyed: Bool, _ on: Bool) -> some View {
        let seconds = Float(layer.endTime - layer.startTime) / 1000
        let animated = instance.children.contains { $0.isKeyframed }
        let t: Float = animated ? state.selected?.t ?? 0 : 0
        let bounded = definition.bounded(param: param, seconds: seconds) { p in KotlinFloat(value: finite(instance.effectProperty(name: p.id)?.valueAt(time: t) ?? p.missingDefault)) }
        let within = bounded === param ? raw : "\(min(max(finite(raw), bounded.min), bounded.max))"
        return EffectNumbers(state: state, param: bounded, raw: within, enabled: enabled, active: on, select: { host.select(param: param) }, keyframed: keyed ? true : false) { text, gesture in set(text, gesture) }
    }
}

private struct PickLabel: View {
    let text: String
    @Environment(\.rail) private var rail

    var body: some View {
        label(text, rail ? 14 : 12, Am.OnDark).lineLimit(2).minimumScaleFactor(9 / (rail ? 14 : 12)).padding(.trailing, 4).frame(width: rail ? 96 : 70, alignment: .leading)
    }
}

private struct PickButton<Items: View>: View {
    let text: String
    let enabled: Bool
    @ViewBuilder let items: (@escaping () -> Void) -> Items
    @State private var open = false
    @State private var at = CGRect.zero
    @Environment(\.rail) private var rail

    var body: some View {
        Press(text, enabled: enabled, scale: 1, action: { open = true }) {
            HStack(spacing: 4) {
                label(text, rail ? 15 : 14, Am.Accent).lineLimit(1).wide(.trailing)
                Icon(ChromeIcons.shared.ChevronDown, 16, Am.Accent)
            }
            .padding(.leading, 10).padding(.trailing, 6).fill().background(Color.black.opacity(0.2)).rounded(4)
        }
        .frame(height: rail ? 34 : 30)
        .onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { at = $0 }
        .layer(open) { Popup(at: at) { open = false } content: { items { open = false } } }
    }
}

private struct LayerPickRow: View {
    let param: EffectParam
    let raw: String
    let enabled: Bool
    let none: String
    let candidates: [Layer]
    let set: (String) -> Void
    @Environment(\.rail) private var rail

    var body: some View {
        let chosen = Int64(raw).flatMap { id in candidates.first { $0.id == id } }
        HStack(spacing: 4) {
            PickLabel(text: param.label)
            PickButton(text: chosen.map(name) ?? none, enabled: enabled) { close in
                PopupItem(none) { set(""); close() }
                ForEach(candidates, id: \.id) { target in PopupItem(name(target)) { set("\(target.id)"); close() } }
            }
        }
        .padding(.leading, rail ? 12 : 8).padding(.trailing, rail ? 10 : 2).frame(height: rail ? 46 : 38).dimmed(!enabled)
    }

    private func name(_ layer: Layer) -> String { layer.shownName { tr($0.int32Value) } }
}

private struct EffectChoiceRow: View {
    let host: EffectsHost
    let effect: String
    let param: EffectParam
    let raw: String
    let enabled: Bool
    let set: (String) -> Void
    @State private var pictures: [UIImage?]?
    @State private var sheet = false
    @Environment(\.rail) private var rail

    private var chosen: Int { min(max(Int(finite(raw).rounded()), 0), max(param.options.count - 1, 0)) }

    private func pick(_ i: Int) { set("\(Float(i))") }

    var body: some View {
        HStack(spacing: 4) {
            PickLabel(text: param.label)
            if param.options.count <= 3 { segments } else if pictures != nil { pictured } else { menu }
        }
        .padding(.leading, rail ? 12 : 8).padding(.trailing, rail ? 10 : 2).frame(height: rail ? 46 : 38).dimmed(!enabled)
        .task(id: "\(effect).\(param.id)") {
            guard param.options.count > 3 else { return }
            pictures = try? await host.pictures(effect: effect, param: param.id, count: Int32(param.options.count)) as? [UIImage?]
        }
        .layer(sheet) { MotionSheet(title: param.label, close: { sheet = false }) { tiles } }
    }

    private var segments: some View {
        EvenRow(texts: param.options.map { $0.uppercased() }, size: rail ? 14 : 13, inset: 8, bold: true) { size in
            HStack(spacing: 1) {
                ForEach(Array(param.options.enumerated()), id: \.offset) { i, option in
                    let on = i == chosen
                    Press(option, enabled: enabled, scale: 1, action: { if !on { pick(i) } }) {
                        label(option.uppercased(), size, on ? Am.Accent : Am.OnDark, .bold).lineLimit(1).minimumScaleFactor(0.7).padding(.horizontal, 3).fill()
                            .background(Am.FieldHi.opacity(on ? 0.75 : 0.3))
                    }
                    .accessibilityAddTraits(on ? .isSelected : [])
                }
            }
        }
        .frame(height: rail ? 34 : 30).rounded(4)
    }

    private var menu: some View {
        PickButton(text: param.options[chosen], enabled: enabled) { close in
            ForEach(Array(param.options.enumerated()), id: \.offset) { i, option in PopupItem(option) { pick(i); close() } }
        }
    }

    private var pictured: some View {
        Press(param.options[chosen], enabled: enabled, scale: 1, action: { sheet = true }) {
            HStack(spacing: 4) {
                label(param.options[chosen], rail ? 15 : 14, Am.Accent).lineLimit(1).wide(.trailing)
                Icon(ChromeIcons.shared.ChevronDown, 16, Am.Accent)
            }
            .padding(.leading, 10).padding(.trailing, 6).fill().background(Color.black.opacity(0.2)).rounded(4)
        }
        .frame(height: rail ? 34 : 30)
    }

    private var tiles: some View {
        let columns = Array(repeating: GridItem(.flexible(), spacing: 10), count: 4)
        return LazyVGrid(columns: columns, spacing: 10) {
            ForEach(Array(param.options.enumerated()), id: \.offset) { i, option in
                Press(option, scale: 0.95, action: { pick(i) }) {
                    VStack(spacing: 5) {
                        Group {
                            if let picture = pictures?[safe: i] ?? nil { Image(uiImage: picture).resizable().interpolation(.none).scaledToFill() } else { Color.clear }
                        }
                        .aspectRatio(1, contentMode: .fit).background(Am.Well).clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous)).clipped()
                        .overlay { RoundedRectangle(cornerRadius: 12, style: .continuous).strokeBorder(i == chosen ? Am.Accent : .clear, lineWidth: 2) }
                        label(option, 12, i == chosen ? Am.Accent : Am.OnDarkDim, i == chosen ? .semibold : .medium).lineLimit(1).minimumScaleFactor(8.5 / 12).wide().frame(height: 16)
                    }
                }
                .accessibilityAddTraits(i == chosen ? .isSelected : [])
            }
        }
        .padding(.bottom, 12)
    }
}

private struct TextRow: View {
    let state: EditorState
    let param: EffectParam
    let raw: String
    let enabled: Bool
    let set: (String) -> Void
    @FocusState private var focused: Bool

    var body: some View {
        HStack(spacing: 0) {
            label(param.label, 14, Am.OnDark).padding(.trailing, 12)
            TextField("", text: Binding(get: { raw }, set: { if enabled { set(String($0.replacingOccurrences(of: "\n", with: " ").prefix(200))) } }))
                .font(UiType.font(14)).foregroundStyle(Am.OnDark).tint(Am.Accent).focused($focused).disabled(!enabled).submitLabel(.done)
                .padding(.horizontal, 10).padding(.vertical, 6).background(Color.black.opacity(0.2)).rounded(4)
        }
        .padding(.horizontal, 8).frame(height: 38).dimmed(!enabled)
        .onChange(of: focused) { was, now in if was && !now { state.endGesture() } }
        .onDisappear { if focused { state.endGesture() } }
    }
}

private struct SwatchGrid: View {
    let colours: [Int32]

    var body: some View {
        Canvas { c, size in
            let rows = Int(EffectSettingsKt.swatchRows(count: Int32(colours.count), width: Float(size.width), height: Float(size.height)))
            let cell = size.height / CGFloat(rows), columns = max(Int(size.width / cell), 1)
            let top = CGFloat(rows - min(rows, (colours.count + columns - 1) / columns)) * cell / 2
            for (i, rgb) in colours.prefix(columns * rows).enumerated() {
                let left = (CGFloat(i % columns) * cell).rounded(), up = (top + CGFloat(i / columns) * cell).rounded()
                let right = (CGFloat(i % columns + 1) * cell).rounded(), down = (top + CGFloat(i / columns + 1) * cell).rounded()
                c.fill(Path(CGRect(x: left, y: up, width: right - left, height: down - up)), with: .color(Color(argb: rgb | Colours.opaque)))
            }
        }
        .padding(4).background(Color.black.opacity(0.2)).rounded(4)
    }
}

private struct SmallButton: View {
    let text: String
    let enabled: Bool
    let action: () -> Void

    var body: some View {
        Press(enabled: enabled, scale: 1, action: action) {
            label(text, 13, Am.OnDark).lineLimit(1).padding(.horizontal, 10).padding(.vertical, 8).background(Color.black.opacity(0.2)).rounded(4)
        }
        .accessibilityLabel(text)
    }
}

private struct PaletteRow: View {
    let host: EffectsHost
    let param: EffectParam
    let raw: String
    let enabled: Bool
    let target: String
    let set: (String) -> Void
    @State private var menu = false
    @State private var at = CGRect.zero
    @State private var asked: String?

    var body: some View {
        let colours = Palettes.shared.read(text: raw).ints, preset = Palettes.shared.presetOf(text: raw)
        VStack(spacing: 0) {
            HStack(spacing: 0) {
                label(param.label, 14, Am.OnDark).lineLimit(1)
                label(preset?.name ?? trn(P.effect_palette_colors, Int32(colours.count), "\(colours.count)"), 12, Am.OnDarkDim).lineLimit(1).wide(.leading).padding(.horizontal, 8)
                SmallButton(text: tr(R.effect_palette_import), enabled: enabled) { asked = target; importFile() }
                SmallButton(text: tr(R.effect_palette_presets), enabled: enabled) { menu = true }.padding(.leading, 4)
                    .onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { at = $0 }
            }
            .frame(height: 38)
            SwatchGrid(colours: colours).frame(height: 36)
        }
        .padding(.leading, 8).padding(.trailing, 8).padding(.bottom, 4).dimmed(!enabled)
        .layer(menu) {
            Popup(at: at) { menu = false } content: {
                ForEach(Array(Palettes.shared.presets.enumerated()), id: \.offset) { _, p in
                    Press(p.name, scale: 1, tint: Am.OnDark.opacity(0.1), action: { set(Palettes.shared.format(colors: kInts(p.colors.ints))); menu = false }) {
                        HStack(spacing: 0) {
                            label(p.name, 15, p == preset ? Am.Accent : Am.OnDark).lineLimit(1).wide(.leading)
                            PaletteStrip(colors: p.colors.ints).frame(width: 88, height: 14).rounded(4)
                        }
                        .padding(.horizontal, 14).frame(height: 40)
                    }
                }
            }
        }
    }

    private func importFile() {
        host.importPalette { text in
            guard asked == target else { return }
            asked = nil
            if let text { set(text) } else { toast(tr(R.effect_palette_unreadable), long: true) }
        }
    }
}

private struct FaceTrackRow: View {
    let state: EditorState
    let layer: Layer
    let instance: XmlNode
    let enabled: Bool
    let objects: Bool
    let index: Int

    var body: some View {
        let face = state.scene.faceState(layer: layer, effect: instance)
        HStack(spacing: 0) {
            label(message(face), 12, Am.Caption).lineLimit(2).lineSpacing(0.7).wide(.leading).padding(.trailing, 8)
            SmallButton(text: tr(face == .partial ? R.face_tracking_again : objects ? R.object_tracking_pick : R.face_tracking_pick), enabled: enabled && face != .notvideo) {
                state.pickFace(effectIndex: Int32(index), again: face == .partial)
            }
        }
        .padding(.horizontal, 8).frame(height: 48).dimmed(!enabled)
    }

    private func message(_ face: FaceState) -> String {
        switch face {
        case .notvideo: return tr(objects ? R.object_tracking_video_only : R.face_tracking_video_only)
        case .noface: return tr(objects ? R.object_tracking_none : R.face_tracking_none)
        case .partial: return tr(R.face_tracking_partial)
        default: return tr(objects ? R.object_tracking_ready : R.face_tracking_ready)
        }
    }
}

private struct StabilizerRow: View {
    let state: EditorState
    let layer: Layer
    let instance: XmlNode
    let enabled: Bool
    let index: Int
    @State private var run: StabilizerRun

    init(state: EditorState, host: EffectsHost, layer: Layer, instance: XmlNode, enabled: Bool, index: Int) {
        self.state = state
        self.layer = layer
        self.instance = instance
        self.enabled = enabled
        self.index = index
        _run = State(initialValue: host.stabilizer(failed: tr(R.track_motion_failed), cancelled: tr(R.stabilizer_cancelled)))
    }

    var body: some View {
        let status = state.scene.stabState(layer: layer, effect: instance)
        let wanted = StabilizeKt.stabLevel(effect: instance) > 0 && (status == .none || status == .partial)
        HStack(spacing: 0) {
            if run.job != nil {
                VStack(alignment: .leading, spacing: 6) {
                    label(tr(R.stabilizer_analyzing, "\(Int(run.progress * 100))"), 12, Am.Caption).lineLimit(1)
                    ProgressLine(value: Double(run.progress))
                }
                .wide(.leading).padding(.trailing, 8)
                SmallButton(text: tr(R.cancel), enabled: true) { run.cancel() }
            } else {
                label(run.note ?? message(status), 12, Am.Caption).lineLimit(2).lineSpacing(0.7).wide(.leading).padding(.trailing, 8)
                SmallButton(text: tr(R.stabilizer_analyze), enabled: enabled && status != .notvideo) { run.analyze(layer: layer, index: Int32(index), instance: instance) }
            }
        }
        .padding(.horizontal, 8).frame(height: 48).dimmed(!enabled)
        .task(id: wanted) { if wanted && enabled { run.analyze(layer: layer, index: Int32(index), instance: instance) } }
        .onDisappear { run.cancel() }
    }

    private func message(_ status: StabState) -> String {
        switch status {
        case .notvideo: return tr(R.stabilizer_video_only)
        case .none: return tr(R.stabilizer_none)
        case .partial: return tr(R.stabilizer_partial)
        default: return tr(R.stabilizer_ready)
        }
    }
}

private struct HueDisc: View {
    let hue: Float
    let amount: Float
    let dot: Color
    let line: Bool

    var body: some View {
        Canvas { c, size in
            let centre = CGPoint(x: size.width / 2, y: size.height / 2), radius = min(size.width, size.height) / 2
            let disc = Path(ellipseIn: CGRect(x: centre.x - radius, y: centre.y - radius, width: radius * 2, height: radius * 2))
            c.fill(disc, with: .conicGradient(Gradient(colors: (0..<13).map { hueColor(Float($0 * 30 % 360)) }), center: centre, angle: .zero))
            c.fill(disc, with: .radialGradient(Gradient(colors: [.white, .white.opacity(0)]), center: centre, startRadius: 0, endRadius: radius))
            c.stroke(disc, with: .color(.black.opacity(0.4)), lineWidth: 1)
            let angle = Double(hue) * .pi / 180, reach = CGFloat(min(max(amount, 0), 1)) * radius
            let at = CGPoint(x: centre.x + CGFloat(cos(angle)) * reach, y: centre.y + CGFloat(sin(angle)) * reach)
            if line { c.stroke(Path { $0.move(to: centre); $0.addLine(to: at) }, with: .color(.black), lineWidth: 1.5) }
            c.fill(Path(ellipseIn: CGRect(x: at.x - 7, y: at.y - 7, width: 14, height: 14)), with: .color(.black))
            c.fill(Path(ellipseIn: CGRect(x: at.x - 5.5, y: at.y - 5.5, width: 11, height: 11)), with: .color(dot))
        }
    }
}

private struct DiscDrag: ViewModifier {
    let radius: Float
    let current: () -> (Float, Float)
    let end: () -> Void
    let change: (Float, Float) -> Void
    @State private var knob: Offset?
    @State private var last = CGPoint.zero
    @State private var hue: Float = 0
    @State private var moved = false

    func body(content: Content) -> some View {
        content.contentShape(Circle()).gesture(DragGesture(minimumDistance: 0).onChanged { drag in
            if knob == nil {
                let (h, a) = current()
                hue = h
                knob = WheelDrag.shared.polarOf(hue: h, amount: a, radius: radius)
                last = drag.startLocation
                moved = false
            }
            let delta = CGPoint(x: drag.location.x - last.x, y: drag.location.y - last.y)
            last = drag.location
            guard delta != .zero, let now = knob else { return }
            let next = WheelDrag.shared.stepDisc(knob: now, delta: Offset(x: Float(delta.x), y: Float(delta.y)), radius: radius)
            knob = next
            let pair = WheelDrag.shared.hueAmountOf(knob: next, radius: radius, fallbackHue: hue)
            hue = pair.first?.floatValue ?? hue
            moved = true
            change(hue, pair.second?.floatValue ?? 0)
        }.onEnded { _ in
            knob = nil
            if moved { end() }
        })
    }
}

private struct WheelRow: View {
    let state: EditorState
    let param: EffectParam
    let raw: String
    let enabled: Bool
    let active: Bool
    let keyed: Bool
    let select: () -> Void
    let set: (String, Bool) -> Void

    private func parts(_ text: String) -> [Float] {
        let v = text.split(separator: ",", omittingEmptySubsequences: false).map { Float($0.trimmingCharacters(in: .whitespaces)).flatMap { $0.isFinite ? $0 : nil } ?? 0 }
        return (0..<3).map { v[safe: $0] ?? 0 }
    }

    private func store(_ hue: Float, _ amount: Float, _ bias: Float, _ gesture: Bool) { set(EffectSettingsKt.wheelText(hue: hue, amount: amount, bias: bias), gesture) }

    private func keypad(_ i: Int, _ v: [Float]) {
        select()
        let units = ["\u{BA}", "%", "%"], scale: [Float] = [1, 100, 100], lows: [Float] = [0, 0, -100]
        state.type((0..<3).map { field(param.label, v[$0] * scale[$0], units[$0], min: lows[$0], max: $0 == 0 ? 360 : 100) }, i) { n in store(n[0], n[1] / 100, n[2] / 100, false) }
    }

    var body: some View {
        let v = parts(raw), defaults = parts(param.default_)
        let disc: CGFloat = 96
        HStack(spacing: 0) {
            PropertyLabel(param.label, active, enabled: enabled, action: select).frame(width: 75, height: 45).keyframeMark(keyed)
            HueDisc(hue: v[0], amount: v[1], dot: active ? Am.Accent : .white, line: false).box(disc).padding(.horizontal, 6)
                .modifier(DiscDrag(radius: Float(disc / 2), current: { (v[0], v[1]) }, end: { state.endGesture() }) { h, a in select(); store(h, a, v[2], true) }).allowsHitTesting(enabled)
                .accessibilityLabel(param.label)
            VStack(spacing: 0) {
                Spacer(minLength: 0)
                EffectSlider(value: v[2], low: -1, high: 1, defaultValue: defaults[2], enabled: enabled, start: select, change: { store(v[0], v[1], $0, true) }, end: { state.endGesture() }).frame(height: 36)
                Spacer(minLength: 0)
                HStack(spacing: 3) {
                    ForEach(0..<3, id: \.self) { i in
                        let text = i == 0 ? fixed(v[0], 0) + "\u{BA}" : fixed(v[i] * 100, 0) + "%"
                        ValueBox(text: text, chosen: false, lit: active, endPadding: 5.5, enabled: enabled, select: select) { keypad(i, v) }.frame(maxWidth: .infinity).frame(height: 30)
                    }
                }
                Spacer(minLength: 0)
            }
            .fill()
        }
        .padding(3).frame(height: disc + 8).dimmed(!enabled)
    }
}

private struct HotColorWheel: View {
    let state: EditorState
    let host: EffectsHost
    let layer: Layer
    let instance: XmlNode
    let definition: EffectDefinition
    let enabled: Bool
    let active: EffectParam?
    let index: Int
    @State private var picked = 0
    @Environment(\.rail) private var rail

    private func value(_ p: EffectParam) -> Float { finite(instance.effectProperty(name: p.id)?.valueAt(time: state.selected?.t ?? 0) ?? p.missingDefault) }

    private func keyed(_ p: EffectParam) -> Bool { instance.effectProperty(name: p.id)?.isKeyframed == true }

    var body: some View {
        let pairs = EffectSettingsKt.hotPairs(definition: definition).map { ($0.first!, $0.second!) }
        if pairs.count >= 2 { wheel(pairs) }
    }

    private func wheel(_ pairs: [(EffectParam, EffectParam)]) -> some View {
        let values = pairs.map { (value($0.0), value($0.1)) }
        let chosen = pairs.indices.first { active?.id == pairs[$0].0.id || active?.id == pairs[$0].1.id } ?? picked
        let disc: CGFloat = rail ? 112 : 104
        let names = [tr(R.hot_color_shadows), tr(R.hot_color_highlights)]
        return HStack(spacing: 0) {
            VStack(spacing: 4) { ForEach(0..<2, id: \.self) { i in chip(i, pairs[i], values[i], names[i], chosen == i) } }.frame(width: rail ? 112 : 96).frame(maxHeight: .infinity)
            HueDisc(hue: values[chosen].0, amount: values[chosen].1, dot: Am.Accent, line: true).box(disc)
                .modifier(DiscDrag(radius: Float(disc / 2), current: { values[chosen] }, end: { state.endGesture() }) { h, a in store(pairs[chosen], values[chosen].0, h, a) }).allowsHitTesting(enabled)
                .accessibilityLabel(names[chosen]).frame(maxWidth: .infinity)
        }
        .padding(.horizontal, rail ? 10 : 3).padding(.vertical, 6).frame(height: disc + 12).dimmed(!enabled)
        .onChange(of: chosen) { _, now in picked = now }
    }

    private func chip(_ i: Int, _ pair: (EffectParam, EffectParam), _ v: (Float, Float), _ name: String, _ on: Bool) -> some View {
        let turn = ((v.0.truncatingRemainder(dividingBy: 360)) + 360).truncatingRemainder(dividingBy: 360)
        return Press(enabled: enabled, scale: 1, action: { picked = i; host.select(param: pair.0) }) {
            HStack(spacing: 6) {
                Circle().fill(hueColor(turn, min(max(v.1, 0), 1))).frame(width: 12, height: 12)
                VStack(alignment: .leading, spacing: 0) {
                    label(name, 12, on ? Am.Accent : Am.OnDark).lineLimit(1)
                    label(fixed(v.0, 0) + "\u{BA}  " + fixed(v.1 * 100, 0) + "%", 11, Am.Caption).lineLimit(1)
                }
                .wide(.leading)
            }
            .padding(.horizontal, 6).fill().background(on ? Am.PreviewBg : Am.FieldHi.opacity(0.3)).rounded(4)
        }
        .keyframeMark(keyed(pair.0) || keyed(pair.1)).accessibilityLabel(name).accessibilityAddTraits(on ? .isSelected : []).frame(maxHeight: .infinity)
    }

    private func store(_ pair: (EffectParam, EffectParam), _ before: Float, _ angle: Float, _ amount: Float) {
        guard state.effectIsCurrent(layerId: layer.id, index: Int32(index), id: instance.get(attr: "id")) else { return }
        host.select(param: pair.0)
        state.setHotWheel(index: Int32(index), hp: pair.0, ap: pair.1, angle: angle, amount: amount, before: before)
    }
}

private struct ColourRow: View {
    let state: EditorState
    let layer: Layer
    let index: Int
    let keying: Bool
    let param: EffectParam
    let raw: String
    let enabled: Bool
    let active: Bool
    let keyed: Bool
    let select: () -> Void
    let set: (String, Bool) -> Void
    @State private var expanded = false
    @State private var library = false
    @State private var picking = false
    @State private var at = CGRect.zero
    @State private var latest = PickLatest()
    @Environment(\.rail) private var rail

    private var argb: Int32 { SceneKt.parseColor(text: raw)?.int32Value ?? -1 }

    private func unaffected(_ scene: Scene) -> Scene {
        let catalog = ClockKt.live(flow: state.engine.effects) as? EffectCatalog
        return scene.pickingFrom(layerId: layer.id, effectIndex: Int32(index)) { id in KotlinBoolean(value: keying && catalog?.find(id: id)?.category == "key") }
    }

    private func stop() {
        if picking { picking = false }
    }

    var body: some View {
        let color = argb
        VStack(spacing: 0) {
            HStack(spacing: 0) {
                PropertyLabel(param.label, active, enabled: enabled, action: select).frame(width: rail ? 96 : 75).frame(maxHeight: .infinity).keyframeMark(keyed)
                Press(tr(R.a11y_full_color_picker), enabled: enabled, scale: 1, action: {
                    select()
                    stop()
                    expanded = false
                    let l = latest
                    state.fullColor = FullColor(start: color, sampled: { scene in unaffected(scene) }) { c, drag in l.apply(c.int32Value, drag.boolValue) }
                }) { Color(argb: color).padding(5).fill().rounded(4) }.frame(maxWidth: .infinity)
                Press(tr(R.palettes), enabled: enabled, scale: 1, action: { select(); expanded.toggle() }) { Icon(PanelIcons.shared.Palette, rail ? 22 : 20).box(rail ? 36 : 32) }
                    .onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { at = $0 }
                label(raw.uppercased(), rail ? 12 : 10, Am.OnDark).lineLimit(1).multilineTextAlignment(.center).frame(width: rail ? 88 : 82).frame(maxHeight: .infinity).contentShape(Rectangle())
                    .twoTaps(select: select) { rgba(color) }.allowsHitTesting(enabled).accessibilityLabel(raw)
            }
            .padding(.horizontal, rail ? 10 : 3).padding(.vertical, 3).frame(height: rail ? 46 : 38).dimmed(!enabled)
        }
        .onAppear { latest.argb = color; latest.apply = { c, d in set(formatColourText(c), d) } }
        .onChange(of: raw) { latest.argb = argb; latest.apply = { c, d in set(formatColourText(c), d) } }
        .onChange(of: picking) { _, on in
            if on {
                let l = latest
                state.eyedropper = { rgb in l.apply((l.argb & -0x1000000) | (rgb.int32Value & 0xFFFFFF), true) }
                state.previewChange = { scene in unaffected(scene) }
            } else {
                state.eyedropper = nil
                state.previewChange = nil
                state.endGesture()
            }
        }
        .onChange(of: active) { _, now in if !now && picking { picking = false } }
        .onChange(of: state.playing) { _, now in if now && picking { picking = false } }
        .onDisappear { if picking { state.eyedropper = nil; state.previewChange = nil } }
        .layer(library) { PaletteSheet(current: color) { library = false } }
        .layer(expanded) { Popup(at: at) { expanded = false } content: { palettePopup } }
    }

    private func formatColourText(_ c: Int32) -> String { SceneKt.formatColor(argb: c) }

    private func rgba(_ color: Int32) {
        select()
        let shifts: [Int32] = [16, 8, 0, 24], names = ["R", "G", "B", "A"]
        state.type(names.indices.map { field(names[$0], Float((color >> shifts[$0]) & 255), "", min: 0, max: 255) }) { next in
            var out: Int32 = 0
            for i in 0..<4 { out |= Int32(min(max(Int(next[i].rounded()), 0), 255)) << shifts[i] }
            set(formatColourText(out), false)
        }
    }

    @ViewBuilder private var palettePopup: some View {
        let palettes = Colours.library
        PopupItem(tr(R.a11y_eyedropper), icon: PanelIcons.shared.Eyedropper, checked: picking, enabled: enabled) { expanded = false; picking.toggle() }
        swatches(swatchColours)
        PaletteChip(palette: palettes.chosen, tint: Am.OnDark, wide: true) { expanded = false; library = true }.frame(height: 36).padding(3)
        ScrollView(showsIndicators: false) { swatches(palettes.swatches(saved: state.settings.savedColours).ints) }.frame(maxHeight: 160)
    }

    private func swatches(_ colours: [Int32]) -> some View {
        VStack(spacing: 0) {
            ForEach(Array(stride(from: 0, to: colours.count, by: 7)), id: \.self) { start in
                HStack(spacing: 2) {
                    ForEach(Array(colours[start..<min(start + 7, colours.count)].enumerated()), id: \.offset) { _, rgb in
                        Press(Colours.text(rgb | Colours.opaque), enabled: enabled, scale: 1, action: { picking = false; set(formatColourText(rgb | Colours.opaque), false); expanded = false }) {
                            Color(argb: rgb | Colours.opaque).frame(width: 30)
                        }
                    }
                    Spacer(minLength: 0)
                }
                .frame(height: 32).padding(3)
            }
        }
    }
}
