import AmApp
import SwiftUI

struct CameraPanel: View {
    let state: EditorState
    let layer: Layer
    @State private var tab: Int32 = 0
    @State private var active: Int32 = 0
    @State private var orbiting = false

    var body: some View {
        let size = max(state.scene.width, state.scene.height), perspective = layer.node.get(attr: "type") != "orthographic"
        let rows = CameraPanelKt.cameraRows(tab: tab)
        VStack(spacing: 0) {
            HStack(spacing: 0) {
                ForEach(Array(CameraPanelKt.CameraTabs.enumerated()), id: \.offset) { i, name in
                    Press(action: { tab = Int32(i); active = 0 }) {
                        label(tr(name.int32Value), 13, tab == i ? Am.Accent : Am.OnDark).lineLimit(1).minimumScaleFactor(0.6).padding(.horizontal, 3).fill().background(tab == i ? Am.PreviewBg : .clear)
                    }
                }
            }
            .frame(height: 34)
            ScrollView(showsIndicators: false) {
                VStack(spacing: 0) {
                    switch tab {
                    case 0: view(size, perspective)
                    case 1: focus(rows)
                    default: fog(rows)
                    }
                }
            }
            .id(tab).transition(.opacity)
        }
        .onChange(of: "\(tab)|\(active)|\(orbiting)|\(layer.orbits)|\(layer.id)", initial: true) {
            let target = CameraPanelKt.cameraTarget(layer: layer, tab: tab, active: active, orbiting: orbiting)
            if state.keyTarget != target { state.keyTarget = target }
        }
    }

    private func write(_ f: CameraField, _ gesture: Bool, _ value: @escaping (Float) -> Float) { CameraPanelKt.cameraWrite(state: state, f: f, gesture: gesture) { KotlinFloat(value: value($0.floatValue)) } }

    @ViewBuilder private func view(_ size: Int32, _ perspective: Bool) -> some View {
        let scene = state.scene, angle = layer.number(f: CameraPanelKt.CameraAngle), zoom = CameraRigKt.cameraZoomOf(fov: angle, size: size)
        let angleLabel = tr(CameraPanelKt.CameraAngle.label), zoomLabel = tr(CameraPanelKt.CameraZoom.label)
        SwitchRow(tr(R.depth_order), scene.depthOrder, home: false) { on in state.edit(key: nil, pivot: nil) { $0.withDepthOrder(on: on) } }.frame(height: 40).padding(.horizontal, 8)
        if scene.depthOrder {
            HStack(spacing: 6) {
                label(tr(R.depth_sort), 14, Am.OnDark).lineLimit(1).wide(.leading)
                Choice(text: tr(R.depth_sort_layer), selected: !scene.pieceOrder) { state.edit(key: nil, pivot: nil) { $0.withPieceOrder(on: false) } }.frame(width: 96)
                Choice(text: tr(R.depth_sort_piece), selected: scene.pieceOrder) { state.edit(key: nil, pivot: nil) { $0.withPieceOrder(on: true) } }.frame(width: 96)
            }
            .padding(.horizontal, 8).frame(height: 40)
        }
        HStack(spacing: 0) {
            Drawing { $0.drawViewCone(angle: angle, perspective: perspective) }.fill().padding(.leading, 8).padding(.trailing, 12).padding(.vertical, 6)
            VStack(spacing: 6) {
                Choice(text: tr(R.camerapanel_perspective), selected: perspective) { state.edit { $0.doCopy(node: $0.node.with(attr: "type", value: "perspective"), t: $0.t, snap: $0.snap) } }
                Choice(text: tr(R.camerapanel_orthographic), selected: !perspective) { state.edit { $0.doCopy(node: $0.node.with(attr: "type", value: "orthographic"), t: $0.t, snap: $0.snap) } }
            }
            .frame(width: 150)
        }
        .padding(.horizontal, 8).frame(height: 80)
        CameraRow(label: angleLabel, text: fixed(angle, 1) + "\u{BA}", active: active == 0 && !orbiting, enabled: perspective,
            drag: { d in active = 0; orbiting = false; write(CameraPanelKt.CameraAngle, true) { $0 + d * CameraPanelKt.CameraAngle.perDp } }, end: { state.endGesture() }, select: { active = 0; orbiting = false },
            type: { active = 0; orbiting = false; state.askNumber(label: angleLabel, value: angle, unit: CameraPanelKt.CameraAngle.unit, min: CameraPanelKt.CameraAngle.min, max: CameraPanelKt.CameraAngle.max, confirm: false) { v in write(CameraPanelKt.CameraAngle, false) { _ in v.floatValue } } })
        CameraRow(label: zoomLabel, text: "\(Int(zoom))", active: active == 1 && !orbiting, enabled: true,
            drag: { d in active = 1; orbiting = false; CameraPanelKt.cameraWriteZoom(state: state, size: size, gesture: true) { KotlinFloat(value: $0.floatValue + d * Float(size) / 200) } }, end: { state.endGesture() }, select: { active = 1; orbiting = false },
            type: {
                active = 1; orbiting = false
                state.askNumber(label: zoomLabel, value: zoom, unit: "", min: CameraRigKt.cameraZoomOf(fov: CameraPanelKt.CameraAngle.max, size: size), max: CameraRigKt.cameraZoomOf(fov: CameraPanelKt.CameraAngle.min, size: size), confirm: false) { v in
                    if v.floatValue != zoom { CameraPanelKt.cameraWriteZoom(state: state, size: size, gesture: false) { _ in v } }
                }
            })
        LookAtRows(state: state, layer: layer, active: orbiting) { orbiting = $0 }
        SwitchRow(tr(R.preview_3d_space), state.spaceView != nil, home: false) { _ in state.toggleSpaceView() }.frame(height: 40).padding(.horizontal, 8)
    }

    @ViewBuilder private func focus(_ rows: [CameraField]) -> some View {
        let on = layer.blockOn(name: "focus-blur"), plane = state.scene.place(layer: layer, timeMs: state.sampleMs, depth: 0).z + layer.number(f: CameraPanelKt.CameraFocusDistance)
        SwitchRow(tr(R.camerapanel_focus_blur), on, home: false) { on in state.edit { $0.withBlock(name: "focus-blur", on: on) } }.frame(height: 40).padding(.horizontal, 8)
        fields(rows, on) { $0 === CameraPanelKt.CameraFocusDistance ? tr(R.camerapanel_focus_plane, fixed(plane, 0)) : nil }
    }

    @ViewBuilder private func fog(_ rows: [CameraField]) -> some View {
        let on = layer.blockOn(name: "fog")
        let colour = SceneKt.parseColor(text: layer.element(ref: CameraPanelKt.CameraFogColor)?.valueAt(time: layer.t)).map(\.int32Value) ?? Int32(bitPattern: 0xFFFFFFFF)
        SwitchRow(tr(R.camerapanel_fog), on, home: false) { on in state.edit { $0.withBlock(name: "fog", on: on) } }.frame(height: 40).padding(.horizontal, 8)
        HStack(spacing: 0) {
            label(tr(R.color), 14, Am.OnDark).lineLimit(1).frame(width: 96, alignment: .leading)
            ForEach(CameraPanelKt.CameraFogSwatches, id: \.int64Value) { value in
                let c = Int32(truncatingIfNeeded: value.int64Value)
                Press(ColorFillPanelKt.colourText(argb: c, separator: " "), enabled: on, dim: 1, action: { state.setColour(ref: CameraPanelKt.CameraFogColor, argb: c, key: nil) }) {
                    Color(argb: c).frame(width: 22, height: 22).rounded(4).overlay { if c == colour { Color(ColorFillPanelKt.textOn(argb: c)).frame(width: 8, height: 8).rounded(4) } }
                }
                .padding(.trailing, 4)
            }
            Spacer(minLength: 0)
        }
        .padding(.horizontal, 8).frame(height: 40).dimmed(!on)
        fields(rows, on) { _ in nil }
    }

    private func fields(_ rows: [CameraField], _ on: Bool, note: @escaping (CameraField) -> String?) -> some View {
        ForEach(Array(rows.enumerated()), id: \.offset) { i, f in
            let v = layer.number(f: f), name = tr(f.label)
            CameraRow(label: name, text: fixed(v, f.decimals), active: active == Int32(i), enabled: on, note: note(f),
                drag: { d in active = Int32(i); write(f, true) { $0 + d * f.perDp } }, end: { state.endGesture() }, select: { active = Int32(i) },
                type: { active = Int32(i); state.askNumber(label: name, value: v, unit: f.unit, min: f.min, max: f.max, confirm: false) { typed in write(f, false) { _ in typed.floatValue } } })
        }
    }
}

private struct CameraRow: View {
    let label: String
    let text: String
    let active: Bool
    let enabled: Bool
    var note: String?
    let drag: (Float) -> Void
    let end: () -> Void
    let select: () -> Void
    let type: () -> Void

    var body: some View {
        HStack(spacing: 0) {
            VStack(alignment: .leading, spacing: 0) {
                AmApp_label(label, 14, Am.OnDark).lineLimit(1).minimumScaleFactor(0.65)
                if let note { AmApp_label(note, 10, Am.OnDarkDim).lineLimit(1).minimumScaleFactor(0.6) }
            }
            .frame(width: 96, alignment: .leading)
            NumberBox(text, active ? Am.Accent : Am.OnDark, select: select, type: enabled ? type : nil).frame(width: 76, height: 32)
            ZStack { if enabled { Ruler(line: active ? Am.Accent : Am.OnDarkDim, inset: 6, drag: drag, end: end) } }.fill().padding(.leading, 8)
        }
        .padding(.horizontal, 8).frame(height: 40).dimmed(!enabled)
    }
}

private func AmApp_label(_ text: String, _ size: CGFloat, _ color: Color) -> Text { label(text, size, color) }

private struct Choice: View {
    let text: String
    let selected: Bool
    let action: () -> Void

    var body: some View {
        Press(action: action) { label(text, 13, selected ? Am.Accent : Am.OnDark).lineLimit(1).minimumScaleFactor(0.6).fill().frame(height: 32).background(selected ? Am.PreviewBg : Am.Field).rounded(4) }
    }
}

private struct LookAtRows: View {
    let state: EditorState
    let layer: Layer
    let active: Bool
    let choose: (Bool) -> Void
    @State private var open = false

    var body: some View {
        let target = state.scene.lookTarget(camera: layer), none = tr(R.none)
        HStack(spacing: 0) {
            label(tr(R.camera_look_at), 14, Am.OnDark).lineLimit(1).frame(width: 96, alignment: .leading)
            Choice(text: target?.label ?? none, selected: target != nil) { open.toggle() }.frame(maxWidth: .infinity)
        }
        .padding(.horizontal, 8).frame(height: 40)
        if open {
            let choices: [Layer?] = [nil] + state.scene.lookTargets(camera: layer)
            ForEach(Array(choices.enumerated()), id: \.offset) { _, choice in
                Press(action: {
                    open = false
                    state.edit(key: nil, pivot: nil) { scene in scene.update(id: layer.id, timeMs: nil, drawn: false) { $0.doCopy(node: $0.node.with(attr: "lookAt", value: choice.map { "\($0.id)" }), t: $0.t, snap: $0.snap) } }
                }) {
                    label(choice?.label ?? none, 14, choice?.id == target?.id ? Am.Accent : Am.OnDark).lineLimit(1).wide(.leading).padding(.leading, 112).padding(.trailing, 8).frame(height: 36)
                }
            }
        }
        if target != nil {
            SwitchRow(tr(R.camera_orbit), layer.orbits, home: false) { on in
                choose(on)
                state.edit(key: nil, pivot: nil) { scene in on ? scene.withOrbitFromHere(id: layer.id, timeMs: state.sampleMs) : scene.update(id: layer.id, timeMs: nil, drawn: false) { $0.withOrbit(on: false) } }
            }
            .frame(height: 40).padding(.horizontal, 8)
            if layer.orbits {
                let at = layer.orbitPlace
                ForEach(0..<3, id: \.self) { part in
                    let name = tr([R.camera_orbit_angle, R.camera_orbit_height, R.camera_orbit_distance][part]), unit = part == 2 ? "" : "\u{BA}"
                    CameraRow(label: name, text: fixed(at[part], part == 2 ? 0 : 1) + unit, active: active, enabled: true,
                        drag: { d in choose(true); put(true, part) { part == 2 ? min(max($0 * exp(d * 0.004), 1), 100000) : $0 + d * 0.5 } }, end: { state.endGesture() }, select: { choose(true) },
                        type: { choose(true); state.askNumber(label: name, value: at[part], unit: unit, min: part == 2 ? 1 : -36000, max: part == 2 ? 100000 : 36000, confirm: false) { v in put(false, part) { _ in v.floatValue } } })
                }
                SwitchRow(tr(R.camera_orbit_turn), layer.orbitTurns, home: false) { on in state.edit(key: nil, pivot: nil) { $0.withOrbitTurning(id: layer.id, on: on, timeMs: state.sampleMs) } }.frame(height: 40).padding(.horizontal, 8)
            }
        }
    }

    private func put(_ gesture: Bool, _ part: Int, _ change: @escaping (Float) -> Float) {
        state.edit(gesture ? "camera-orbit" : nil) { l in
            let at = l.orbitPlace.list
            var next = at
            next[part] = change(at[part])
            return l.withSpot(x: next[0], y: next[1], z: next[2])
        }
    }
}
