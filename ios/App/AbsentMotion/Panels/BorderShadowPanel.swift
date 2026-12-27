import AmApp
import SwiftUI

private var fields: BorderShadowFields { BorderShadowFields.shared }
private let cardBg = Am.Field
private let buttonBg = Am.PanelInset
private let caps = ["butt", "round", "square"]
private let joins = ["bevel", "round", "miter"]

private func choose(_ i: Int32) {
    fields.tab = i
    fields.endPicker = -1
}

private func editColour(_ ref: PropRef, _ fallback: Int32) {
    fields.colourEditing = ref
    fields.colourDefault = fallback
}

private func sizeParam(_ fallback: String) -> EffectParam { BorderShadowPanelKt.spinner(id: "Size", label: tr(R.panel_size), step: "1", max: nil, type: nil, default: fallback) }

struct BorderShadowLifetime: ViewModifier {
    let state: EditorState
    let id: Int64
    let panel: EditorPanel

    func body(content: Content) -> some View {
        content
            .onAppear { fields.reset() }
            .onChange(of: id) { fields.reset() }
            .onChange(of: panel) { fields.reset() }
            .onDisappear { fields.reset() }
    }
}

struct BorderShadowTabs: View {
    var body: some View {
        let usable = fields.colourEditing == nil, tab = fields.tab
        VStack(spacing: 0) {
            ForEach(0..<3, id: \.self) { i in
                let on = tab == Int32(i), name = tr(BorderShadowPanelKt.TabNames[i].int32Value)
                Press(name, enabled: usable, scale: 0.93, action: { choose(Int32(i)) }) {
                    Icon(BorderShadowPanelKt.TabIcons[i], 24, on ? Am.Accent : Am.OnDark).fill().background(on ? Am.PreviewBg : Color.clear).rounded(4)
                        .padding(EdgeInsets(top: px(11), leading: px(10), bottom: px(11), trailing: px(11)))
                }.accessibilityAddTraits(on ? .isSelected : [])
                .opacity(1).fill()
            }
        }
        .dimmed(!usable)
    }
}

struct BorderShadowPanel: View {
    let state: EditorState
    let layer: Layer
    @Environment(\.rail) private var rail

    var body: some View {
        let editing = fields.colourEditing.flatMap { ref in layer.node.path(path: String(ref.name.split(separator: "/", omittingEmptySubsequences: false).dropLast().joined(separator: "/"))) != nil ? ref : nil }
        ZStack {
            if let editing { ColourEditor(state: state, layer: layer, ref: editing) }
            else if rail {
                VStack(spacing: 0) {
                    RailTabs()
                    tabs.fill()
                }
            } else { tabs.frame(width: px(744)).frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading) }
        }
        .onChange(of: editing == nil && fields.colourEditing != nil) { _, stale in if stale { fields.colourEditing = nil } }
    }

    @ViewBuilder private var tabs: some View {
        switch fields.tab {
        case 0: if fields.endPicker >= 0 { EndPicker(state: state, layer: layer) } else { StrokeTab(state: state, layer: layer) }
        case 1: BorderTab(state: state, layer: layer)
        default: ShadowTab(state: state, layer: layer)
        }
    }
}

private struct RailTabs: View {
    var body: some View {
        HStack(spacing: 4) {
            ForEach(0..<3, id: \.self) { i in
                let active = fields.tab == Int32(i), name = tr(BorderShadowPanelKt.TabNames[i].int32Value)
                Press(scale: 1, action: { choose(Int32(i)) }) {
                    HStack(spacing: 6) {
                        Icon(BorderShadowPanelKt.TabIcons[i], 18, active ? Am.Accent : Am.OnDark)
                        label(name, 14, active ? Am.Accent : Am.OnDark, active ? .semibold : .regular).lineLimit(1)
                    }
                    .padding(.horizontal, 6).fill().background(active ? Am.PreviewBg : Color.clear).rounded(4)
                }.accessibilityAddTraits(active ? .isSelected : [])
                .accessibilityLabel(name).fill()
            }
        }
        .padding(3).frame(height: 44).background(buttonBg).rounded(4).padding(.horizontal, 10).padding(.vertical, 8)
    }
}

private struct ColourEditor: View {
    let state: EditorState
    let layer: Layer
    let ref: PropRef
    @Environment(\.rail) private var rail

    var body: some View {
        let argb = BorderShadowPanelKt.colourOf(layer: layer, ref: ref, default: fields.colourDefault)
        let picker = ColourPicker(state: state, layer: layer, argb: argb) { c, key in state.setColour(ref: ref, argb: c, key: key) }
        if rail {
            VStack(spacing: 10) {
                HStack(spacing: 0) {
                    Press(tr(R.done), scale: 1, action: { fields.colourEditing = nil }) { Icon(PanelIcons.shared.Check, 24, Am.Accent).box(38) }
                    label(tr(R.color), 16, Am.OnDark, .medium).lineLimit(1)
                    Spacer(minLength: 0)
                }
                .padding(.horizontal, 6).frame(height: 44).background(Am.Field).rounded(4)
                GeometryReader { g in
                    let fit = min(g.size.width / px(856), g.size.height / px(359))
                    picker.frame(width: px(856), height: px(359)).scaleEffect(fit).frame(width: g.size.width, height: g.size.height)
                }
            }
            .padding(10)
        } else {
            ZStack(alignment: .topLeading) {
                HStack(spacing: 0) {
                    Press(tr(R.done), scale: 1, action: { fields.colourEditing = nil }) { Icon(PanelIcons.shared.Check, 24, Am.Accent).box(px(83)) }
                    label(tr(R.color), 15, Am.OnDark).lineLimit(1)
                    Spacer(minLength: 0)
                }
                .frame(width: px(856), height: px(83)).background(Am.Field).rounded(4).offset(x: px(28), y: px(37))
                picker.offset(x: px(28), y: px(162))
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        }
    }
}

private struct TitleRow: View {
    let title: String
    let on: Bool
    let swatch: Int32?
    let onSwatch: () -> Void
    let onSwitch: (Bool) -> Void
    @Environment(\.rail) private var rail

    var body: some View {
        if rail {
            HStack(spacing: 10) {
                if let swatch { ColourSwatch(swatch, 30, action: onSwatch) }
                label(title, 17, Am.OnDark, .medium).lineLimit(1).wide(.leading)
                ThinSwitch(on, name: title, change: onSwitch)
            }
            .padding(.horizontal, 12).frame(height: 52)
        } else {
            ZStack(alignment: .topLeading) {
                if let swatch { ColourSwatch(swatch, px(69), action: onSwatch).offset(x: px(36), y: px(18)) }
                label(title, 16, Am.OnDark).lineLimit(1).offset(x: px(swatch != nil ? 130 : 36), y: px(22))
                ThinSwitch(on, name: title, change: onSwitch).offset(x: px(575), y: px(15))
            }
            .frame(maxWidth: .infinity, alignment: .topLeading).frame(height: px(105), alignment: .topLeading)
        }
    }
}

private struct ColourRow: View {
    let argb: Int32
    let active: Bool
    let select: () -> Void
    let open: () -> Void
    @Environment(\.rail) private var rail

    var body: some View {
        HStack(spacing: 0) {
            PropertyLabel(tr(R.color), active, action: select).frame(width: rail ? 96 : 75).fill(.leading).frame(maxHeight: .infinity)
            Spacer(minLength: 0)
            Press(scale: 1, action: { select(); open() }) {
                label("\((argb >> 16) & 255) \((argb >> 8) & 255) \(argb & 255)", rail ? 13 : 9, Am.Caption).lineLimit(1)
            }
            ColourSwatch(argb, rail ? 28 : px(69)) { select(); open() }.padding(.leading, 10).padding(.trailing, rail ? 2 : px(29))
        }
        .padding(.horizontal, rail ? 10 : 3).padding(.vertical, 3).frame(height: rail ? 46 : 38)
    }
}

private struct StrokeTab: View {
    let state: EditorState
    let layer: Layer
    @Environment(\.rail) private var rail

    var body: some View {
        let s = layer.stroke, on = s.present && s.enabled
        let titleRow = TitleRow(title: tr(R.border_stroke), on: on, swatch: s.color, onSwatch: { fields.strokeField = 1; if on { editColour(BorderShadowPanelKt.StrokeColour, StyleColors.shared.Black) } }) { v in state.edit { $0.withStrokeEnabled(on: v) } }
        if rail {
            ScrollView(showsIndicators: false) {
                VStack(spacing: 10) {
                    titleRow
                    VStack(spacing: 8) {
                        VStack(spacing: 6) {
                            HStack(spacing: 8) {
                                PropertyLabel(tr(R.panel_size), fields.strokeField == 0, enabled: on) { fields.strokeField = 0 }.frame(maxHeight: .infinity)
                                ValueBox(text: fixed(s.width, 1), chosen: false, lit: fields.strokeField == 0, endPadding: 8, enabled: on, select: { fields.strokeField = 0 }) { typeWidth(s.width) }.frame(minWidth: 68).frame(height: 32).fixedSize(horizontal: true, vertical: false)
                            }
                            .frame(height: 34)
                            ruler(s.width, on).frame(height: 40)
                        }
                        .padding(.horizontal, 10).padding(.vertical, 8).background(cardBg).rounded(4)
                        HStack(spacing: 8) {
                            Choices(names: BorderShadowPanelKt.CapNames.map(\.int32Value), selected: Int(StylingKt.strokeCapIndex(cap: s.cap)), enabled: on, pick: { i in state.edit { l in l.withStrokeAttr(key: "cap", value: caps[i]) } }) { $0.capGlyph(cap: $1, lit: $2) }
                            Choices(names: BorderShadowPanelKt.JoinNames.map(\.int32Value), selected: max(joins.firstIndex(of: s.join) ?? 0, 0), enabled: on, pick: { i in state.edit { l in l.withStrokeAttr(key: "join", value: joins[i]) } }) { $0.joinGlyph(join: $1, lit: $2) }
                        }
                        .frame(height: 48)
                        HStack(spacing: 8) { ForEach(0..<2, id: \.self) { end(s, on, $0, 38) } }.frame(height: 48)
                    }
                    .padding(.horizontal, 10).dimmed(!on)
                }
                .padding(.bottom, 12)
            }
        } else {
            ZStack(alignment: .topLeading) {
                titleRow
                ZStack(alignment: .trailing) {
                    ruler(s.width, on).padding(.trailing, px(165))
                    ValueBox(text: fixed(s.width, 1), chosen: false, lit: fields.strokeField == 0, endPadding: 8, enabled: on, select: { fields.strokeField = 0 }) { typeWidth(s.width) }.frame(width: px(155), height: px(127))
                }
                .at(0, 119, 721, 160)
                Choices(names: BorderShadowPanelKt.CapNames.map(\.int32Value), selected: Int(StylingKt.strokeCapIndex(cap: s.cap)), enabled: on, pick: { i in state.edit { l in l.withStrokeAttr(key: "cap", value: caps[i]) } }) { $0.capGlyph(cap: $1, lit: $2) }.at(23, 302, 338, 84)
                Choices(names: BorderShadowPanelKt.JoinNames.map(\.int32Value), selected: max(joins.firstIndex(of: s.join) ?? 0, 0), enabled: on, pick: { i in state.edit { l in l.withStrokeAttr(key: "join", value: joins[i]) } }) { $0.joinGlyph(join: $1, lit: $2) }.at(383, 302, 338, 84)
                end(s, on, 0, 40).at(23, 409, 338, 84)
                end(s, on, 1, 40).at(383, 409, 338, 84)
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        }
    }

    private func ruler(_ width: Float, _ on: Bool) -> some View {
        EffectRuler(value: width, step: 0.1, min: 0, max: 10000, enabled: on, start: { fields.strokeField = 0 }, change: { state.setRow(ref: BorderShadowPanelKt.StrokeSize, text: "\($0)", gesture: true) }, end: { state.endGesture() }, defaultValue: 4, vibrate: state.settings.vibration).accessibilityLabel(tr(R.border_stroke))
    }

    private func typeWidth(_ width: Float) {
        fields.strokeField = 0
        state.type([field("", width, "", min: 0, max: 10000)]) { v in state.setRow(ref: BorderShadowPanelKt.StrokeSize, text: "\(max(v[0], 0))", gesture: false) }
    }

    private func end(_ s: LayerStrokeStyle, _ on: Bool, _ end: Int, _ glyph: CGFloat) -> some View {
        let style = end == 0 ? s.start : s.end, name = tr(end == 0 ? R.border_stroke_start : R.border_stroke_end)
        return Press(name, enabled: on, scale: 1, action: { fields.endPicker = Int32(end) }) {
            ZStack {
                if !rail { Drawing { $0.drawEndCorner(end: Int32(end)) } }
                if style == "none" { label(name, rail ? 15 : 16, Am.OnDark, rail ? .medium : .regular).lineLimit(1) } else { EndGlyph(style, Am.OnDark, glyph) }
            }
            .fill().background(buttonBg).rounded(4)
        }
        .opacity(1).allowsHitTesting(on)
    }
}

private struct Choices: View {
    let names: [Int32]
    let selected: Int
    let enabled: Bool
    let pick: (Int) -> Void
    let glyph: (DrawScope, Int32, Bool) -> Void

    var body: some View {
        HStack(spacing: px(3)) {
            ForEach(names.indices, id: \.self) { i in
                Press(tr(names[i]), enabled: enabled, scale: 1, action: { pick(i) }) {
                    Drawing { glyph($0, Int32(i), i == selected) }.fill().background(i == selected ? cardBg : buttonBg).rounded(4)
                }
                .opacity(1).allowsHitTesting(enabled)
            }
        }
        .background(buttonBg).rounded(4)
    }
}

private struct EndPicker: View {
    let state: EditorState
    let layer: Layer

    var body: some View {
        let s = layer.stroke, which = fields.endPicker, current = which == 0 ? s.start : s.end
        VStack(spacing: 0) {
            HStack(spacing: 8) {
                Press(tr(R.topbar_back), scale: 1, action: { fields.endPicker = -1 }) { Icon(PanelIcons.shared.Back, 24, Am.OnDark).box(32) }
                label(tr(which == 0 ? R.border_stroke_start : R.border_stroke_end), 15, Am.OnDark).wide(.leading)
            }
            .padding(.horizontal, 8).frame(height: 40)
            EffectNumbers(state: state, param: BorderShadowPanelKt.spinner(id: "Size", label: tr(R.panel_size), step: "0.1", max: nil, type: nil, default: "1"), raw: "\(s.endSize)", enabled: true, active: true) { text, gesture in
                state.edit(gesture ? "end-size" : nil) { $0.withStrokeAttr(key: "end-size", value: StylingKt.formatNumber(v: max(Float(text) ?? 1, 0))) }
            }
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 6) {
                    ForEach(StylePartsKt.StrokeEnds, id: \.self) { style in
                        let name = tr(BorderShadowPanelKt.endName(style: style)), on = style == current
                        Press(style == "none" ? nil : name, scale: 1, action: { state.edit { $0.withStrokeAttr(key: which == 0 ? "start" : "end", value: style) } }) {
                            Group {
                                if style == "none" { label(name, 11, on ? Am.Accent : Am.OnDark) } else { EndGlyph(style, on ? Am.Accent : Am.OnDark) }
                            }
                            .frame(width: 52, height: 50).background(on ? cardBg : buttonBg).rounded(4)
                        }
                    }
                }
                .padding(8)
            }
            .fill(.topLeading)
        }
    }
}

private struct BorderTab: View {
    let state: EditorState
    let layer: Layer
    @State private var reorder = RowReorder(pitch: Float(px(122)))

    var body: some View {
        let borders = layer.borders, opened = Int(fields.openBorder) < borders.count && fields.openBorder >= 0 ? Int(fields.openBorder) : -1
        ScrollView(showsIndicators: false) {
            VStack(spacing: 0) {
                ForEach(borders, id: \.index) { b in
                    let isOpen = opened == Int(b.index)
                    if opened < 0 || isOpen {
                        row(b, isOpen, borders.count).padding(.bottom, px(18)).reorderSlot(reorder, Int(b.index)).transition(.opacity)
                    }
                }
                .id(reorder.generation)
                if opened < 0 {
                    Press(action: { state.edit { $0.withBorderAdded() }; withAnimation(.enter) { fields.openBorder = Int32(borders.count); fields.borderField = 0 } }) {
                        HStack(spacing: px(18)) {
                            Icon(ChromeIcons.shared.Plus, 16, Am.OnDark)
                            label(tr(R.add_border), 16, Am.OnDark).lineLimit(1)
                        }
                        .wide().frame(height: px(104)).background(buttonBg).rounded(4)
                    }
                    .padding(.bottom, px(18)).transition(.opacity)
                }
            }
            .padding(.horizontal, px(18)).padding(.top, px(18)).coordinateSpace(name: "borders")
        }
    }

    private func row(_ b: Border, _ isOpen: Bool, _ count: Int) -> some View {
        let directions = BorderShadowPanelKt.Directions, labels = BorderShadowPanelKt.DirectionLabels.map(\.int32Value)
        let toggle = { withAnimation(.enter) { fields.openBorder = isOpen ? -1 : b.index; fields.borderField = 0 } }
        return VStack(spacing: 0) {
            HStack(spacing: 0) {
                Drawing { $0.triangle(down: false) }.box(px(51)).rotationEffect(.degrees(isOpen ? 90 : 0)).padding(.leading, px(36))
                if isOpen {
                    label(tr(R.border), 16, Am.OnDark).lineLimit(1).padding(.leading, px(30)).wide(.leading).spoken(tr(R.border), on: true, action: toggle)
                    Press(tr(R.delete), scale: 1, action: { state.edit { $0.withBorderRemoved(index: b.index) }; withAnimation(.enter) { fields.openBorder = -1 } }) { Icon(ChromeIcons.shared.Trash, 28, Am.OnDark).box(px(101)) }
                } else {
                    label(PanelPartsKt.formatPlain(value: b.size) + "px", 16, Am.OnDark).lineLimit(1).minimumScaleFactor(0.5).padding(.leading, px(28)).frame(width: px(78 + 28), alignment: .leading)
                        .spoken(tr(R.border), PanelPartsKt.formatPlain(value: b.size) + "px", action: toggle)
                    ColourSwatch(b.color, px(56), round: true).padding(.leading, px(28))
                    label(tr(labels[max(directions.firstIndex(of: b.direction) ?? 0, 0)]), 16, Am.OnDark).lineLimit(1).padding(.leading, px(28)).wide(.leading)
                    Drawing { $0.drawGrip() }.box(px(84)).accessibilityLabel(tr(R.effects_reorder))
                        .reorderGrip(reorder, Int(b.index), count, space: "borders") { from, to in state.edit { $0.withBorderMoved(from: Int32(from), to: Int32(to)) } }
                }
            }
            .frame(height: px(104)).background(isOpen ? Am.CardHeader : cardBg).contentShape(Rectangle())
            .onTapGesture(perform: toggle)
            if isOpen {
                VStack(spacing: 0) {
                    EvenRow(texts: directions.indices.map { tr(labels[$0]).uppercased() }, size: 15, inset: 6) { size in
                        HStack(spacing: px(3)) {
                            ForEach(directions.indices, id: \.self) { i in
                                let chosen = b.direction == directions[i]
                                Press(scale: 1, action: { state.edit { $0.withBorderDirection(index: b.index, direction: directions[i]) } }) {
                                    label(tr(labels[i]).uppercased(), size, chosen ? Am.Accent : Am.OnDark, .medium).lineLimit(1).minimumScaleFactor(0.5).padding(.horizontal, 2).fill().background(chosen ? Am.Chosen : Am.FieldHi)
                                }.accessibilityAddTraits(chosen ? .isSelected : [])
                            }
                        }
                    }
                    .padding(.horizontal, px(8)).padding(.top, px(15)).frame(height: px(77 + 15))
                    Color.clear.frame(height: px(15))
                    ColourRow(argb: b.color, active: fields.borderField == 0, select: { fields.borderField = 0 }) { editColour(b.colorRef, StyleColors.shared.White) }
                    EffectNumbers(state: state, param: sizeParam(b.direction == "centered" ? "4" : "6"), raw: "\(b.size)", enabled: true, active: fields.borderField == 1, select: { fields.borderField = 1 }) { text, gesture in state.setRow(ref: b.sizeRef, text: text, gesture: gesture) }
                }
                .padding(.bottom, px(8)).transition(.opacity)
            }
        }
        .background(cardBg).rounded(4)
    }
}

private struct ShadowTab: View {
    let state: EditorState
    let layer: Layer

    var body: some View {
        let s = layer.shadow, on = s.present && s.enabled, refs = BorderShadowPanelKt.ShadowRefs
        VStack(spacing: 0) {
            TitleRow(title: tr(R.shadow_title), on: on, swatch: nil, onSwatch: {}) { v in state.edit { $0.withShadowEnabled(on: v) } }
            ScrollView(showsIndicators: false) {
                VStack(spacing: 0) {
                    ColourRow(argb: s.color, active: fields.shadowField == 0, select: { fields.shadowField = 0 }) { if on { editColour(BorderShadowPanelKt.ShadowColour, StyleColors.shared.Black) } }
                    EffectNumbers(state: state, param: sizeParam("4"), raw: "\(s.size)", enabled: true, active: fields.shadowField == 1, select: { fields.shadowField = 1 }) { state.setRow(ref: refs[1], text: $0, gesture: $1) }
                    EffectNumbers(state: state, param: BorderShadowPanelKt.spinner(id: "Alpha", label: tr(R.panel_alpha), step: "0.01", max: "5", type: "percent", default: "1"), raw: "\(s.opacity)", enabled: true, active: fields.shadowField == 2, select: { fields.shadowField = 2 }) { state.setRow(ref: refs[2], text: $0, gesture: $1) }
                    EffectNumbers(state: state, param: BorderShadowPanelKt.positionParamOf(label: tr(R.panel_position)), raw: "\(s.x),\(s.y)", enabled: true, active: fields.shadowField == 3, select: { fields.shadowField = 3 }) { state.setRow(ref: refs[3], text: $0, gesture: $1) }
                }
                .allowsHitTesting(on)
            }
            .dimmed(!on)
        }
    }
}
