import AmApp
import SwiftUI

struct BoneChoice: View {
    let text: String
    let on: Bool
    var toggles = false
    var size: CGFloat = 12
    let action: () -> Void

    var body: some View {
        Press(text, scale: 1, action: action) {
            label(text, size, on ? Am.Accent : Am.OnDark).lineLimit(1).minimumScaleFactor(0.65).padding(.horizontal, 4).fill().background(on ? Am.PreviewBg : Am.Button).rounded(4).padding(2)
        }
        .frame(maxWidth: .infinity).accessibilityAddTraits(on ? .isSelected : [])
    }
}

struct BoneRow<Content: View>: View {
    let text: String
    @ViewBuilder let content: () -> Content

    var body: some View {
        HStack(spacing: 0) {
            label(text, 12, Am.OnDark).lineLimit(2).frame(width: 75, alignment: .leading)
            content()
        }
        .padding(.horizontal, 5).frame(height: 44)
    }
}

struct BonesSection: View {
    let state: EditorState
    let host: EffectsHost
    let layer: Layer
    let index: Int
    let effect: XmlNode

    var body: some View {
        let t = state.selected?.t ?? 0, view = host.view
        let joints = effect.boneJoints(t: t), joint = view.pin.flatMap { Int32($0) }, editing = view.adding, field = view.pinField
        let swings = Float(effect.effectProperty(name: "physics")?.valueAt(time: t) ?? "").flatMap { $0.isFinite ? $0 : nil } ?? 0
        VStack(spacing: 0) {
            HStack(spacing: 0) {
                BoneChoice(text: tr(R.bones_edit), on: editing, toggles: true) { view.adding.toggle() }
                if joints.isEmpty { BoneChoice(text: tr(R.bones_first), on: false) { Task { try? await state.placeFirstBones(layer: layer, index: Int32(index)) } } }
                else { BoneChoice(text: tr(R.bones_reset), on: false) { state.editBones(index: Int32(index), key: nil) { l, e in e.withoutPose(t: l.t, snap: l.snap) } } }
            }
            .padding(.horizontal, 5).padding(.vertical, 2).frame(height: 48)
            if !editing && joints.count > 2 {
                BoneRow(text: tr(R.bones_drag)) {
                    let all = BonesKt.MAX_JOINTS
                    let names = [(Int32(1), tr(R.bones_drag_one)), (Int32(2), tr(R.bones_drag_two)), (all, tr(R.bones_drag_all))]
                    EvenRow(texts: names.map(\.1), size: 12, inset: 12) { size in
                        HStack(spacing: 0) {
                            ForEach(names, id: \.0) { n, name in
                                BoneChoice(text: name, on: BonesSectionKt.bonesPulled == n, size: size) { BonesSectionKt.bonesPulled = n }
                            }
                        }
                    }
                }
            }
            if editing || joints.isEmpty { hint(tr(editing ? R.bones_edit_hint : R.bones_hint)) }
            rows(joints, joint, field, swings, t)
        }
    }

    @ViewBuilder private func rows(_ joints: [BoneJoint], _ chosen: Int32?, _ field: String, _ swings: Float, _ t: Float) -> some View {
        let names = Dictionary(uniqueKeysWithValues: joints.filter { $0.parent != nil }.enumerated().map { ($1.number, $0 + 1) })
        ForEach(joints, id: \.number) { j in
            let on = j.number == chosen
            JointRow(state: state, host: host, index: index, joint: j, name: j.parent == nil ? tr(R.bones_start) : tr(R.bones_name, "\(names[j.number] ?? 0)"), chosen: on, focus: field, t: t)
            if on && j.parent != nil { details(j, field, swings, t) }
        }
    }

    @ViewBuilder private func details(_ j: BoneJoint, _ field: String, _ swings: Float, _ t: Float) -> some View {
        let stretch = EffectsHostKt.numberParam(id: "stretch\(j.number)", label: tr(R.bones_stretch), kind: "float", default: "1", min: 0.01, max: 20, step: 0.01, percent: true)
        EffectNumbers(state: state, param: stretch, raw: effect.effectProperty(name: stretch.id)?.valueAt(time: t) ?? stretch.default_, enabled: true, active: field == "stretch", select: { host.boneField(name: "stretch") }) { value, gesture in
            host.boneField(name: "stretch")
            state.setJoint(index: Int32(index), name: stretch.id, type: "float", value: value, key: gesture ? "bones-\(index)-\(stretch.id)" : nil)
        }
        BoneRow(text: tr(R.bones_order)) {
            ForEach([(Int32(-1), R.bones_order_behind), (Int32(0), R.bones_order_normal), (Int32(1), R.bones_order_front)], id: \.0) { order, name in
                BoneChoice(text: tr(name), on: j.order == order) { state.setJoint(index: Int32(index), name: "order\(j.number)", type: "float", value: "\(order)", key: nil) }
            }
        }
        if swings >= 0.5 && swings < 1.5 {
            BoneRow(text: tr(R.bones_swing)) {
                ForEach([(false, R.puppet_sway_off), (true, R.puppet_sway_on)], id: \.0) { on, name in
                    BoneChoice(text: tr(name), on: j.loose == on) { state.setJoint(index: Int32(index), name: "loose\(j.number)", type: "float", value: on ? "1" : "0", key: nil) }
                }
            }
        }
    }
}

func panelHint(_ text: String) -> some View { hint(text) }

private func hint(_ text: String) -> some View { label(text, 12, Am.Caption).lineSpacing(0.7).padding(.horizontal, 10).padding(.vertical, 4).wide(.leading) }

private struct JointRow: View {
    let state: EditorState
    let host: EffectsHost
    let index: Int
    let joint: BoneJoint
    let name: String
    let chosen: Bool
    let focus: String
    let t: Float

    private func pick(_ field: String) {
        if !chosen { host.chooseJoint(to: KotlinInt(int: joint.number)) }
        host.boneField(name: field)
    }

    private func moveKeypad(_ which: Int) {
        pick("position")
        state.type([field("X", joint.move.x), field("Y", joint.move.y)], which) { v in state.setJoint(index: Int32(index), name: "move\(joint.number)", type: "vec2", value: SceneKt.formatFloats(values: KotlinFloatArray([v[0], v[1]])), key: nil) }
    }

    private func turnKeypad() {
        pick("turn")
        state.type([field(name, joint.turn)]) { v in state.setJoint(index: Int32(index), name: "turn\(joint.number)", type: "float", value: SceneKt.formatFloats(values: KotlinFloatArray([v[0]])), key: nil) }
    }

    var body: some View {
        HStack(spacing: 0) {
            PropertyLabel(name, chosen) { host.chooseJoint(to: chosen ? nil : KotlinInt(int: joint.number)) }.frame(width: 75).frame(maxHeight: .infinity)
            Color.clear.frame(width: 4)
            if joint.parent == nil {
                ForEach(0..<2, id: \.self) { axis in
                    ValueBox(text: fixed(axis == 0 ? joint.move.x : joint.move.y, 1), chosen: false, lit: chosen && focus == "position", endPadding: 5.5, select: { pick("position") }) { moveKeypad(axis) }.frame(maxWidth: .infinity).frame(maxHeight: .infinity)
                    Color.clear.frame(width: 3)
                }
            }
            ValueBox(text: fixed(joint.turn, 1) + "\u{B0}", chosen: false, lit: chosen && focus != "stretch" && (joint.parent != nil || focus == "turn"), endPadding: 5.5, select: { pick("turn") }) { turnKeypad() }.frame(maxWidth: .infinity).frame(maxHeight: .infinity)
            let reset = "\(name), \(tr(R.bones_reset_one))", delete = "\(name), \(tr(R.bones_delete))"
            Press(reset, scale: 1, action: { state.resetJoint(index: Int32(index), number: joint.number) }) { Icon(ChromeIcons.shared.Undo, 20, Am.OnDark).box(48) }
            Press(delete, scale: 1, action: {
                if chosen { host.chooseJoint(to: joint.parent) }
                state.editBones(index: Int32(index), key: nil) { _, e in e.withoutJoint(number: joint.number) }
            }) { Icon(ChromeIcons.shared.Trash, 20, Am.OnDark).box(48) }
        }
        .padding(.horizontal, 3).padding(.vertical, 2).frame(height: 52)
    }
}

private struct DynamicsChip: View {
    let text: String
    var enabled = true
    let active: Bool
    let action: () -> Void

    var body: some View {
        Press(text, enabled: enabled, scale: 1, action: action) {
            label(text, 12, active ? Am.OnAccent : Am.OnDark).lineLimit(1).minimumScaleFactor(8.0 / 12).padding(.horizontal, 10).frame(maxWidth: .infinity, maxHeight: .infinity)
                .background(active ? Am.Accent : Am.Button, in: RoundedRectangle(cornerRadius: 4, style: .continuous))
        }
        .accessibilityAddTraits(active ? .isSelected : [])
    }
}

private struct DynamicsAction: View {
    let text: String
    var primary = false
    let action: () -> Void

    var body: some View {
        Press(text, scale: 1, action: action) {
            label(text, 15, primary ? Am.OnAccent : Am.OnDark, .bold).multilineTextAlignment(.center).padding(.horizontal, 8).frame(maxWidth: .infinity, minHeight: 40)
                .background(primary ? Am.Accent : Am.Button, in: RoundedRectangle(cornerRadius: 6, style: .continuous))
        }
    }
}

struct BoneDynamicsSheet: View {
    let state: EditorState
    let layer: Layer
    let ref: PropRef
    let boneNode: Int32
    let boneName: String
    let close: () -> Void
    @Environment(\.wide) private var wide
    @State private var stiffness: Int
    @State private var damping: Int
    @State private var delay: Int
    @State private var live: Bool
    private let stiffnessValues: [Float] = [40, 80, 120, 160]
    private let dampingValues: [Float] = [4, 8, 12, 20]
    private let delayValues: [Int32] = [0, 50, 100, 200]

    init(state: EditorState, layer: Layer, ref: PropRef, boneNode: Int32, boneName: String, close: @escaping () -> Void) {
        self.state = state
        self.layer = layer
        self.ref = ref
        self.boneNode = boneNode
        self.boneName = boneName
        self.close = close
        let saved = layer.liveBoneDynamicsSettings(), canBake = !layer.boneBakeRefs(node: boneNode, active: ref).isEmpty
        func nearest<T: BinaryFloatingPoint>(_ values: [T], _ target: T?) -> Int { target.map { t in values.indices.min { abs(values[$0] - t) < abs(values[$1] - t) } ?? 1 } ?? 1 }
        _stiffness = State(initialValue: nearest([Float(40), 80, 120, 160], saved?.stiffness))
        _damping = State(initialValue: nearest([Float(4), 8, 12, 20], saved?.damping))
        _delay = State(initialValue: nearest([Float(0), 50, 100, 200], saved.map { Float($0.delayMs) }))
        _live = State(initialValue: saved != nil || !canBake)
    }

    var body: some View {
        let saved = layer.liveBoneDynamicsSettings(), bakeRefs = layer.boneBakeRefs(node: boneNode, active: ref), canBake = !bakeRefs.isEmpty
        SheetStage(centred: wide, width: 520, close: close) {
            VStack(alignment: .leading, spacing: 0) {
                label(tr(R.bone_dynamics), 17, Am.OnDark, .bold).lineLimit(1).accessibilityAddTraits(.isHeader)
                label("\(layer.shown) \u{B7} \(boneName.isEmpty ? ref.name : boneName)", 13, Am.OnDarkDim).lineLimit(1).padding(.top, 4)
                group(tr(R.bone_stiffness), 12, stiffnessValues.indices.map { i in ("\(Int(stiffnessValues[i]))", true, i == stiffness, { stiffness = i }) })
                group(tr(R.bone_damping), 10, dampingValues.indices.map { i in ("\(Int(dampingValues[i]))", true, i == damping, { damping = i }) })
                group(tr(R.bone_delay), 10, delayValues.indices.map { i in (delayValues[i] == 0 ? "0" : "\(delayValues[i]) ms", true, i == delay, { delay = i }) })
                HStack(spacing: 6) {
                    DynamicsChip(text: tr(R.bone_bake), enabled: canBake, active: !live) { live = false }
                    DynamicsChip(text: tr(R.bone_live), active: live) { live = true }
                    DynamicsChip(text: tr(R.audio_choice_off), enabled: saved != nil, active: false) {
                        state.edit(key: nil, pivot: nil) { scene in scene.update(id: layer.id, timeMs: nil, drawn: false) { $0.withoutLiveBoneDynamics() } }
                        close()
                    }
                }
                .frame(height: 34).padding(.top, 10)
                HStack(spacing: 10) {
                    DynamicsAction(text: tr(R.cancel), action: close)
                    DynamicsAction(text: tr(R.apply), primary: true) { apply(bakeRefs) }
                }
                .padding(.top, 16)
            }
            .padding(.horizontal, 16).padding(.top, 6).padding(.bottom, 4)
        }
    }

    private func group(_ title: String, _ top: CGFloat, _ chips: [(String, Bool, Bool, () -> Void)]) -> some View {
        VStack(alignment: .leading, spacing: 0) {
            label(title, 12, Am.OnDarkDim).lineLimit(1).padding(.top, top)
            HStack(spacing: 6) { ForEach(chips.indices, id: \.self) { i in DynamicsChip(text: chips[i].0, enabled: chips[i].1, active: chips[i].2, action: chips[i].3) } }.frame(height: 34).padding(.top, 4)
        }
    }

    private func apply(_ refs: [PropRef]) {
        let chosen = BoneDynamicsSettings(stiffness: stiffnessValues[stiffness], damping: dampingValues[damping], delayMs: delayValues[delay])
        if live {
            state.edit(key: nil, pivot: nil) { scene in scene.update(id: layer.id, timeMs: nil, drawn: false) { $0.withLiveBoneDynamics(settings: chosen) } }
        } else {
            state.edit(key: nil, pivot: nil) { scene in scene.update(id: layer.id, timeMs: nil, drawn: false) { current in refs.reduce(current) { $0.withBoneDynamics(ref: $1, settings: chosen) ?? $0 }.withoutLiveBoneDynamics() } }
        }
        close()
    }
}
