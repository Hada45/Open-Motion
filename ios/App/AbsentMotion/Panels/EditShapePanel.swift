import AmApp
import SwiftUI

struct EditShapePanel: View {
    let state: EditorState
    let layer: Layer
    @State private var open = false
    @State private var activeRow = 0

    var body: some View {
        let all = ShapeCatalog.shared.paramsFor(layer: layer)
        if !all.isEmpty {
            let basic = all.filter { !$0.advanced }, extras = all.filter(\.advanced)
            let params = basic + (open ? extras : [])
            let activeParam = params[safe: activeRow].flatMap { $0.kind == .toggle ? nil : $0 }
            ScrollView(showsIndicators: false) {
                VStack(spacing: 0) {
                    ForEach(Array(params.enumerated()), id: \.offset) { i, param in
                        if i == basic.count { AdvancedRow(open: true) { open = false; if activeRow >= basic.count { activeRow = 0 } } }
                        let edit = ShapeEdit(state: state, layer: layer, raw: param, label: tr(param.label))
                        switch param.kind {
                        case .toggle: ToggleRow(edit: edit)
                        case .count: CountRow(edit: edit, active: activeRow == i) { activeRow = i }
                        case .size, .point: PairRow(edit: edit, active: activeRow == i) { activeRow = i }
                        default: NumberRow(edit: edit, active: activeRow == i) { activeRow = i }
                        }
                    }
                    if !extras.isEmpty && !open { AdvancedRow(open: false) { open = true } }
                }
            }
            .onChange(of: "\(activeParam?.prop ?? "")|\(layer.id)", initial: true) {
                state.keyTarget = activeParam.map { KeyTarget(ref: PropRef.companion.shape(name: $0.prop), default: layer.propText(name: $0.prop) ?? $0.default_, type: $0.kind.type) }
            }
            .onChange(of: layer.id) { open = false; activeRow = 0 }
        }
    }
}

private struct AdvancedRow: View {
    let open: Bool
    let toggle: () -> Void

    var body: some View {
        Press(action: toggle) {
            HStack(spacing: 0) {
                label(tr(R.shape_param_advanced), 14.5, Am.OnDark).lineLimit(1).wide(.leading)
                Icon(open ? ChromeIcons.shared.ChevronDown : ChromeIcons.shared.ChevronRight, 22, Am.Caption)
            }
            .padding(.horizontal, px(23)).frame(height: px(104))
        }
    }
}

private struct LabelTile: View {
    let edit: ShapeEdit
    let active: Bool
    let top: CGFloat
    let activate: () -> Void

    var body: some View {
        Press(action: activate) {
            label(edit.label, 10.5, active ? Am.Accent : Am.OnDark).lineLimit(1).lineSpacing(0).multilineTextAlignment(.center).minimumScaleFactor(0.6).padding(.horizontal, 1)
                .frame(width: px(211), height: px(127)).background(active ? Am.PreviewBg : Am.Button).rounded(4)
        }
        .padding(.top, top)
    }
}

private struct ValueTile: View {
    let text: String
    let top: CGFloat
    let select: () -> Void
    let type: () -> Void

    var body: some View {
        label(text, 13.5, Am.OnDark).monospacedDigit().lineLimit(1).padding(.trailing, px(26)).frame(width: px(158), height: px(127), alignment: .trailing).background(Am.Well).rounded(4)
            .contentShape(Rectangle()).twoTaps(select: select, type: type).padding(.top, top)
    }
}

private struct RowDrag {
    let edit: ShapeEdit
    let drag: KotlinFloatArray

    func begin(_ box: Int32) { drag.set(index: 0, value: edit.live(box: box)); drag.set(index: 1, value: 0) }

    func move(_ box: Int32, _ dx: Float) {
        drag.set(index: 1, value: drag.get(index: 1) + dx)
        let kind = edit.param.kind, decimals = edit.param.decimals
        edit.change(box: box) { _ in KotlinFloat(value: edit.held(drag: drag, raw: EditShapePanelKt.step(kind: kind, base: drag.get(index: 0), travel: drag.get(index: 1), decimals: decimals))) }
    }
}

private struct NumberRow: View {
    let edit: ShapeEdit
    let active: Bool
    let activate: () -> Void
    @State private var drag = KotlinFloatArray(size: 2)

    var body: some View {
        let moves = RowDrag(edit: edit, drag: drag)
        HStack(alignment: .top, spacing: 0) {
            Color.clear.frame(width: px(8))
            LabelTile(edit: edit, active: active, top: px(16), activate: activate)
            Ruler(line: Am.AccentGlow, spacing: 5.33, start: { activate(); moves.begin(0) }, limit: { edit.atLimit(box: 0, travel: $0) }, drag: { moves.move(0, $0) }, end: { edit.state.endGesture() })
                .frame(height: px(158)).frame(maxWidth: .infinity)
            Color.clear.frame(width: px(3))
            ValueTile(text: edit.show(v: edit.values[0]), top: px(16), select: activate) { activate(); edit.openKeypad(box: 0) }
            Color.clear.frame(width: px(6))
        }
        .frame(height: px(160))
    }
}

private struct PairRow: View {
    let edit: ShapeEdit
    let active: Bool
    let activate: () -> Void
    @State private var drag = KotlinFloatArray(size: 2)
    @State private var box: Int32 = 0

    var body: some View {
        let moves = RowDrag(edit: edit, drag: drag)
        HStack(alignment: .top, spacing: 0) {
            Color.clear.frame(width: px(8))
            LabelTile(edit: edit, active: active, top: px(16), activate: activate)
            Ruler(line: Am.AccentGlow, spacing: 5.33, start: { activate(); moves.begin(box) }, limit: { edit.atLimit(box: box, travel: $0) }, drag: { moves.move(box, $0) }, end: { edit.state.endGesture() })
                .frame(height: px(158)).frame(maxWidth: .infinity)
            VStack(spacing: px(6)) {
                ForEach(["X:", "Y:"], id: \.self) { name in label(name, 10, Am.Caption).lineLimit(1).frame(height: px(57), alignment: .leading) }
            }
            .padding(.top, px(19)).frame(width: px(37), alignment: .topLeading)
            VStack(spacing: px(6)) {
                ForEach(0..<2, id: \.self) { i in
                    let on = box == Int32(i)
                    label(edit.show(v: edit.values[i]), 13.5, on ? Am.AccentGlow : Am.OnDark).monospacedDigit().lineLimit(1).padding(.trailing, px(19))
                        .frame(maxWidth: .infinity, alignment: .trailing).frame(height: px(57)).background(on ? Am.PreviewBg : Am.PanelInset).rounded(4)
                        .contentShape(Rectangle()).twoTaps(select: { box = Int32(i); activate() }) { box = Int32(i); activate(); edit.openKeypad(box: Int32(i)) }
                }
            }
            .padding(.top, px(19)).frame(width: px(155), alignment: .topLeading)
            Color.clear.frame(width: px(6))
        }
        .frame(height: px(160))
        .onChange(of: edit.layer.id) { box = 0 }
    }
}

private struct CountRow: View {
    let edit: ShapeEdit
    let active: Bool
    let activate: () -> Void

    var body: some View {
        let low = edit.param.countMin, high = edit.param.countMax, value = min(max(Int32(edit.values[0].rounded()), low), high)
        HStack(spacing: 0) {
            Color.clear.frame(width: px(8))
            LabelTile(edit: edit, active: active, top: px(8), activate: activate)
            Color.clear.frame(width: px(23))
            PadSurface(make: { CountPad(low: low, high: high, density: $0) }) { pad in
                pad.value = value
                pad.onValue = { n in activate(); edit.change(box: 0) { _ in KotlinFloat(value: Float(n.int32Value)) } }
                pad.onEnd = { edit.state.endGesture() }
            }
            .frame(width: px(483)).frame(maxHeight: .infinity)
            Color.clear.frame(width: px(23))
            ValueTile(text: edit.show(v: edit.values[0]), top: px(8), select: activate) { activate(); edit.openKeypad(box: 0) }
            Color.clear.frame(width: px(6))
        }
        .frame(height: px(144))
    }
}

private struct ToggleRow: View {
    let edit: ShapeEdit

    var body: some View {
        let on = edit.isOn
        HStack(spacing: 0) {
            label(edit.label, 14.5, Am.OnDark).lineLimit(1).wide(.leading)
            Canvas { c, size in
                let u = px(1), midY = size.height / 2, track = CGSize(width: 90 * u, height: 39 * u)
                c.fill(Path(roundedRect: CGRect(x: 31 * u, y: midY - track.height / 2, width: track.width, height: track.height), cornerRadius: track.height / 2), with: .color(on ? Am.AccentDeep : Am.Inactive))
                let x = (on ? 121 - 28 : 31 + 28) * u
                c.fill(Path(ellipseIn: CGRect(x: x - 28 * u, y: midY - 28 * u, width: 56 * u, height: 56 * u)), with: .color(on ? Am.AccentLit : Am.Caption))
            }
            .frame(width: px(132), height: px(68)).contentShape(Capsule()).onTapGesture { edit.flip() }
            .accessibilityElement().accessibilityLabel(edit.label).accessibilityValue(on ? "1" : "0").accessibilityAddTraits(.isButton).accessibilityAction { edit.flip() }
        }
        .padding(.horizontal, px(23)).frame(height: px(104))
    }
}
