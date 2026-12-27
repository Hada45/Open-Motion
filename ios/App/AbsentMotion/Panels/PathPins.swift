import AmApp
import SwiftUI

struct TextPathHint: View {
    let state: EditorState
    let layer: Layer
    let effect: XmlNode

    var body: some View {
        if state.scene.missesPathBelow(layer: state.selected ?? layer, instance: effect) { panelHint(tr(R.textpath_nothing_below)) }
    }
}

struct PuppetSection: View {
    let state: EditorState
    let host: EffectsHost
    let layer: Layer
    let index: Int
    let effect: XmlNode

    var body: some View {
        let t = state.selected?.t ?? 0, view = host.view
        let all = effect.allPuppetPins(t: t), pins = Array(all.prefix(Int(PuppetKt.MAX_PINS))), adding = view.adding
        VStack(spacing: 0) {
            addRow(adding)
            if pins.isEmpty || adding { panelHint(tr(R.puppet_pins_hint)) }
            if all.count > pins.count { panelHint(tr(R.puppet_pins_full, "\(PuppetKt.MAX_PINS)")) }
            ForEach(pins, id: \.number) { p in
                let chosen = p.name == view.pin
                PinRow(state: state, host: host, index: index, pin: p, chosen: chosen)
                if chosen { details(p, view.pinField, t) }
            }
        }
    }

    private func addRow(_ adding: Bool) -> some View {
        Press(tr(R.puppet_add_pins), scale: 1, action: { host.view.adding.toggle() }) {
            HStack(spacing: 6) {
                Icon(PanelIcons.shared.Pin, 18, adding ? Am.Accent : Am.OnDark)
                label(tr(R.puppet_add_pins), 13, adding ? Am.Accent : Am.OnDark).lineLimit(1)
            }
            .fill().background(adding ? Am.PreviewBg : Am.Button).rounded(4)
        }
        .accessibilityAddTraits(adding ? .isSelected : []).padding(.horizontal, 6).padding(.vertical, 4).frame(height: 56)
    }

    @ViewBuilder private func details(_ p: PuppetPin, _ field: String, _ t: Float) -> some View {
        let modes = [tr(R.puppet_position), tr(R.puppet_bend), tr(R.puppet_stiff)]
        HStack(spacing: 0) {
            label(tr(R.puppet_mode), 12, Am.OnDark).frame(width: 75, alignment: .leading)
            ForEach(modes.indices, id: \.self) { mode in
                BoneChoice(text: modes[mode], on: Int(p.mode) == mode) {
                    state.edit { current in current.withEffect(index: Int32(index)) { $0.withEffectProperty(name: "pinMode\(p.number)", type: "float", value: "\(mode)", t: current.t, snap: current.snap) } }
                    host.puppetField(name: "position")
                }
            }
        }
        .padding(.horizontal, 5).frame(height: 44)
        if p.mode == 1 { bend(p, field, t) }
        sway(p, t)
    }

    @ViewBuilder private func bend(_ p: PuppetPin, _ field: String, _ t: Float) -> some View {
        let numbers = [EffectsHostKt.numberParam(id: "pinRotation\(p.number)", label: tr(R.puppet_rotation), kind: "angle", default: "0", min: -3600, max: 3600, step: 0.1, percent: false),
                       EffectsHostKt.numberParam(id: "pinScale\(p.number)", label: tr(R.puppet_scale), kind: "float", default: "1", min: 0.05, max: 10, step: 0.01, percent: true)]
        ForEach(numbers.indices, id: \.self) { i in
            let param = numbers[i], name = i == 0 ? "rotation" : "scale"
            EffectNumbers(state: state, param: param, raw: effect.effectProperty(name: param.id)?.valueAt(time: t) ?? param.default_, enabled: true, active: field == name, select: { host.puppetField(name: name) }) { value, gesture in
                host.puppetField(name: name)
                state.edit(gesture ? "puppet-\(index)-\(param.id)" : nil) { current in current.withEffect(index: Int32(index)) { $0.withEffectProperty(name: param.id, type: "float", value: value, t: current.t, snap: current.snap) } }
            }
        }
    }

    private func sway(_ p: PuppetPin, _ t: Float) -> some View {
        let name = "swayPin\(p.number)"
        let on = (Float(effect.effectProperty(name: name)?.valueAt(time: t) ?? "").flatMap { $0.isFinite ? $0 : nil } ?? 0) >= 0.5
        return Press(tr(R.puppet_sway_pin), scale: 1, action: {
            state.edit { current in current.withEffect(index: Int32(index)) { $0.withEffectProperty(name: name, type: "float", value: on ? "0" : "1", t: current.t, snap: current.snap) } }
        }) {
            HStack(spacing: 0) {
                label(tr(R.puppet_sway_pin), 13, on ? Am.Accent : Am.OnDark)
                Spacer(minLength: 0)
                label(tr(on ? R.puppet_sway_on : R.puppet_sway_off), 13, on ? Am.Accent : Am.Caption)
            }
            .padding(.horizontal, 12).frame(height: 48)
        }
        .accessibilityAddTraits(on ? .isSelected : [])
    }
}

private struct PinRow: View {
    let state: EditorState
    let host: EffectsHost
    let index: Int
    let pin: PuppetPin
    let chosen: Bool

    private func keypad(_ which: Int) {
        host.choosePin(name: pin.name)
        state.type([field("X", pin.at.x), field("Y", pin.at.y)], which) { v in state.movePin(index: Int32(index), pin: pin, to: Pt(x: v[0], y: v[1]), key: nil) }
    }

    var body: some View {
        let name = tr(R.puppet_pin_name, "\(pin.number)")
        HStack(spacing: 0) {
            PropertyLabel(name, chosen) { host.choosePin(name: chosen ? nil : pin.name) }.frame(width: 75).frame(maxHeight: .infinity)
            Color.clear.frame(width: 4)
            ValueBox(text: fixed(pin.at.x, 1), chosen: false, lit: chosen, endPadding: 5.5, select: { host.choosePin(name: pin.name) }) { keypad(0) }.frame(maxWidth: .infinity).frame(maxHeight: .infinity)
            Color.clear.frame(width: 3)
            ValueBox(text: fixed(pin.at.y, 1), chosen: false, lit: chosen, endPadding: 5.5, select: { host.choosePin(name: pin.name) }) { keypad(1) }.frame(maxWidth: .infinity).frame(maxHeight: .infinity)
            Press("\(name), \(tr(R.puppet_reset_pin))", scale: 1, action: { state.movePin(index: Int32(index), pin: pin, to: pin.rest, key: nil) }) { Icon(ChromeIcons.shared.Undo, 20, Am.OnDark).box(48) }
            Press("\(name), \(tr(R.puppet_delete_pin))", scale: 1, action: {
                if chosen { host.choosePin(name: nil) }
                state.edit { current in current.withEffect(index: Int32(index)) { $0.withoutPuppetPin(number: pin.number) } }
            }) { Icon(ChromeIcons.shared.Trash, 20, Am.OnDark).box(48) }
        }
        .padding(.horizontal, 3).padding(.vertical, 2).frame(height: 52)
    }
}
