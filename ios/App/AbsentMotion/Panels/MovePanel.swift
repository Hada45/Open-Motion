import AmApp
import SwiftUI

enum MoveTab { static let move: Int32 = 0, rotate: Int32 = 1, size: Int32 = 2, tilt: Int32 = 3, skew: Int32 = 4, pivot: Int32 = 5 }

struct MovePanel: View {
    let state: EditorState
    let layer: Layer
    let plan: PanelPlan
    @Binding var pad: MovePadState
    let flip: (() -> Void)?

    var body: some View {
        ZStack {
            switch plan.tab {
            case MoveTab.move: PositionTab(state: state, layer: layer, turn: plan.moveTurn, pad: $pad, flip: flip)
            case MoveTab.rotate:
                if let turn = plan.turn { if state.settings.rotateFree { TurnTab(state: state, layer: layer, turn: turn) } else { AxesTab(state: state, layer: layer, turn: turn) } }
                else { RotationTab(state: state, layer: layer) }
            case MoveTab.size: if layer.kind == "camera" { CameraSizeTab(state: state, layer: layer) } else { SizeTab(state: state, layer: layer) }
            case MoveTab.tilt: TiltTab(state: state, layer: layer, turn: plan.turn)
            case MoveTab.skew: SkewTab(state: state, layer: layer)
            default: PivotTab(state: state, layer: layer, flip: flip)
            }
        }
        .id(plan.tab).transition(.opacity)
    }
}

private struct PositionTab: View {
    let state: EditorState
    let layer: Layer
    let turn: Turn?
    @Binding var pad: MovePadState
    let flip: (() -> Void)?
    @State private var depth = false

    private var plain: Bool { turn == nil ? !depth : pad.group == .position && pad.x && pad.y }
    private var canTilt: Bool { layer.kind != "camera" || state.scene.depthOrder }

    var body: some View {
        let at = layer.spot, sign = layer.orbits ? "\u{BA}" : ""
        ZStack(alignment: .top) {
            PadSurface(make: { PositionPad(state: state, layer: layer, density: $0) }) { p in
                p.drag.padNow = pad
                p.drag.turnNow = turn
                p.drag.canTiltNow = canTilt
                p.drag.deep = depth
                p.onTwice(action: turn == nil || plain ? flip : nil)
            }
            hint.fill().padding(.top, turn == nil ? 0 : px(200)).allowsHitTesting(false)
            if let turn { free(at, sign, turn.values(layer: layer)) } else { simple(at, sign) }
        }
        .onChange(of: layer.id) { depth = false }
    }

    private var hint: some View {
        let guide = turn == nil ? MovePadAxisGuide.none : MoveTransformPanelKt.movePadAxisGuide(pad: pad)
        let text = turn == nil ? (depth ? R.drag_to_move_along_z : R.drag_here_to_move_the_layer)
            : pad.group == .position && pad.z ? R.drag_to_move_along_z
            : guide == .horizontal ? R.drag_left_or_right : guide == .vertical ? R.drag_up_or_down
            : pad.group == .rotation ? R.drag_here_to_rotate_in_3d : R.drag_here_to_move_the_layer
        return VStack(spacing: 0) {
            if guide != .none { Drawing { $0.drawMovePadGuide(guide: guide) }.box(guide == .horizontal ? 104 : 16, guide == .horizontal ? 16 : 44).padding(.bottom, 6) }
            PadHint(tr(text))
            if flip != nil && plain { PadHint(tr(DeskLayoutKt.deskLayout ? R.transform_double_click_pivot : R.transform_double_tap_pivot), size: 11).opacity(0.7).padding(.top, 4) }
        }
    }

    private func simple(_ at: KotlinFloatArray, _ sign: String) -> some View {
        VStack(spacing: 0) {
            HStack(spacing: px(20)) {
                HStack(spacing: 0) {
                    ValueCell(text: fixed(at[0], 2) + sign, color: depth ? Am.OnDark : Am.Accent, name: "X", select: { depth = false }) { depth = false; typePlace(0) }
                    ValueCell(text: fixed(at[1], 2) + sign, color: depth ? Am.OnDark : Am.Accent, name: "Y", select: { depth = false }) { depth = false; typePlace(1) }
                }
                .box(px(354), px(70)).fieldBack()
                ValueCell(text: fixed(at[2], 2), color: depth ? Am.Accent : Am.OnDark, name: "Z", select: { depth = true }) { depth = true; typePlace(2) }.box(px(177), px(70)).fieldBack()
            }
            captions(["X", "Y", "Z"], px(23))
        }
        .padding(.top, px(17))
    }

    private func free(_ at: KotlinFloatArray, _ sign: String, _ rot: KotlinFloatArray) -> some View {
        VStack(spacing: 0) {
            row([(fixed(at[0], 2) + sign, "X", pad.x), (fixed(at[1], 2) + sign, "Y", pad.y), (fixed(at[2], 2), "Z", pad.z)], .position, usable: [true, true, true], typePlace)
            captions(["X", "Y", "Z"], px(20))
            row((0..<3).map { (fixed(rot[$0], 1) + "\u{BA}", ["ROT X", "ROT Y", "ROT Z"][$0], [pad.x, pad.y, pad.z][$0]) }, .rotation, usable: [canTilt, canTilt, true], typeTurn).padding(.top, px(8))
            captions(["ROT X", "ROT Y", "ROT Z"], px(20))
        }
        .padding(.top, px(14))
    }

    private func row(_ cells: [(String, String, Bool)], _ group: MovePadGroup, usable: [Bool], _ typed: @escaping (Int) -> Void) -> some View {
        func cell(_ i: Int) -> some View {
            let lit = pad.group == group && cells[i].2 && usable[i]
            return ValueCell(text: cells[i].0, color: lit ? Am.Accent : Am.OnDark, name: cells[i].1, select: { toggle(group, i) }) { pad = MovePadState(group: group, x: i == 0, y: i == 1, z: i == 2); typed(i) }
                .dimmed(!usable[i]).allowsHitTesting(usable[i])
        }
        return HStack(spacing: px(20)) {
            HStack(spacing: 0) { cell(0); cell(1) }.box(px(354), px(64)).fieldBack()
            cell(2).box(px(177), px(64)).fieldBack()
        }
    }

    private func captions(_ names: [String], _ height: CGFloat) -> some View {
        HStack(spacing: 0) { Caption(names[0], width: px(177)); Caption(names[1], width: px(177)); Caption(names[2], width: px(177)).padding(.leading, px(20)) }.frame(height: height)
    }

    private func toggle(_ group: MovePadGroup, _ axis: Int) { pad = MoveTransformPanelKt.toggleMovePadAxis(current: pad, group: group, axis: Int32(axis)) }

    private func typePlace(_ active: Int) {
        let at = layer.spot, sign = layer.orbits ? "\u{BA}" : ""
        state.type([field("X", at[0], sign), field("Y", at[1], sign), field("Z", at[2])], active) { v in state.edit { $0.withSpot(x: v[0], y: v[1], z: v[2]) } }
    }

    private func typeTurn(_ active: Int) {
        guard let turn else { return }
        let rot = turn.values(layer: layer)
        if canTilt {
            state.type((0..<3).map { field(["ROT X", "ROT Y", "ROT Z"][$0], rot[$0], "°") }, active) { v in state.edit { turn.withValues(layer: $0, next: KotlinFloatArray(v)) } }
        } else {
            state.type([field("ROT Z", rot[2], "°")]) { v in state.edit { l in let now = turn.values(layer: l); return turn.withValues(layer: l, next: KotlinFloatArray([now[0], now[1], v[0]])) } }
        }
    }
}

private struct RotationTab: View {
    let state: EditorState
    let layer: Layer

    var body: some View {
        let legacy = state.settings.legacyRotationDial, angle = layer.rotation, turns = Int(angle / 360), rest = angle - Float(turns) * 360
        ZStack {
            PadSurface(make: { DialPad(state: state, layer: layer, density: $0) })
            label(fixed(legacy ? angle : abs(rest) < 0.05 ? 0 : rest, 1).replacingOccurrences(of: ".0", with: "") + "°", 32.5, Am.Accent).monospacedDigit().lineLimit(1)
                .padding(.horizontal, px(24)).frame(minWidth: px(267)).frame(height: px(140)).fieldBack().contentShape(Rectangle())
                .twoTaps { state.type([field("", angle, "°")]) { v in state.edit { $0.withRotation(degrees: v[0]) } } }
                .overlay(alignment: .top) { if !legacy && turns != 0 { label("\(turns)×", 15, Am.OnDarkDim).fixedSize().offset(y: -24) } }
        }
    }
}

private struct SizeTab: View {
    let state: EditorState
    let layer: Layer
    @State private var active = 0
    @State private var ruler = SizeRuler()

    var body: some View {
        Hosted(make: { LayerBoxHost(state: state) }, start: { $0.start() }, stop: { $0.stop() }) { host in content(host) }
    }

    private func content(_ host: LayerBoxHost) -> some View {
        let linked = layer.scaleLinked, sides = host.measured?.sides, percent = MoveTransformPanelKt.boxless(kind: layer.kind, sides: sides)
        let upright = !percent && sides?.upright == true, w = host.width?.floatValue ?? 0, h = host.height?.floatValue ?? 0
        let names = percent ? ["X", "Y"] : [tr(R.transform_width), tr(R.transform_height)]
        let texts = percent ? [MoveTransformPanelKt.percentText(scale: layer.scale[0]), MoveTransformPanelKt.percentText(scale: layer.scale[1])] : [fixed(w, 1), fixed(h, 1)]
        func ink(_ i: Int) -> Color { linked || active == i ? Am.Accent : Am.OnDark }
        func typed(_ i: Int) {
            active = i
            if percent {
                state.type([field(names[i], layer.scale[i] * 100, "%")]) { v in
                    state.edit { l in let s = MoveTransformPanelKt.typedScale(scale: l.scale, x: i == 0, value: v[0] / 100, linked: linked); return l.withTransform(name: "scale", values: KotlinFloatArray([s[0], s[1]])) }
                }
                return
            }
            let old = i == 0 ? w : h
            guard host.width != nil, old > 0 else { return }
            state.type([field(names[i], old)]) { v in
                guard v[0] > 0 else { return }
                let factor = v[0] / old, first = (i == 0) != upright
                state.edit { l in l.withTransform(name: "scale", values: KotlinFloatArray([first || linked ? l.scale[0] * factor : l.scale[0], !first || linked ? l.scale[1] * factor : l.scale[1]])) }
            }
        }
        func spinner(_ i: Int, _ top: CGFloat, _ height: CGFloat) -> some View {
            Ruler(line: ink(i), start: { active = i; ruler.begin(layer: state.selected) }, reset: {
                state.edit { l in l.withTransform(name: "scale", values: KotlinFloatArray([linked || i == 0 ? 1 : l.scale[0], linked || i == 1 ? 1 : l.scale[1]])) }
            }, drag: { by in
                ruler.travel += by
                state.edit("size-\(i)") { ruler.resized(layer: $0, first: (i == 0) != upright, linked: linked) }
            }, end: { state.endGesture() })
            .accessibilityLabel(names[i]).accessibilityValue(texts[i]).frame(height: height).padding(.top, top)
        }
        return ZStack(alignment: .top) {
            if linked { spinner(0, px(160), px(378)) } else { spinner(0, px(137), px(194)); spinner(1, px(345), px(193)) }
            VStack(spacing: 0) {
                HStack(spacing: px(14)) {
                    NumberBox(texts[0], ink(0), select: { active = 0 }) { typed(0) }.box(px(177), px(70))
                    Press(tr(R.a11y_keep_proportions), action: { state.edit { $0.withScaleLinked(linked: !$0.scaleLinked) } }) {
                        Icon(linked ? PanelIcons.shared.Link : PanelIcons.shared.Unlink, px(58)).box(px(70)).background(Am.Inactive, in: RoundedRectangle(cornerRadius: 8, style: .continuous))
                    }
                    .accessibilityAddTraits(linked ? .isSelected : [])
                    NumberBox(texts[1], ink(1), select: { active = 1 }) { typed(1) }.box(px(177), px(70))
                }
                HStack(spacing: px(98)) { Caption(names[0], width: px(177)); Caption(names[1], width: px(177)) }.frame(height: px(23))
            }
            .padding(.top, px(42))
        }
    }
}

private struct PairTab: View {
    let state: EditorState
    let names: [String]
    let values: KotlinFloatArray
    let step: Float
    let key: String
    let change: (Layer, [Float]) -> Layer
    let read: (Layer) -> KotlinFloatArray
    @State private var active = 0

    var body: some View {
        ZStack(alignment: .top) {
            ForEach(0..<2, id: \.self) { i in
                Ruler(line: ink(i), start: { active = i }, reset: { put(i) { _ in 0 } }, drag: { by in put(i, "\(key)-\(i)") { $0 + by * step } }, end: { state.endGesture() })
                    .accessibilityLabel(names[i]).accessibilityValue(fixed(values[i], 1) + "°")
                    .frame(height: px(i == 0 ? 194 : 193)).padding(.top, px(i == 0 ? 137 : 345))
            }
            VStack(spacing: 0) {
                HStack(spacing: px(14)) {
                    ForEach(0..<2, id: \.self) { i in
                        NumberBox(fixed(values[i], 1) + "\u{BA}", ink(i), select: { active = i }) {
                            active = i
                            state.type((0..<2).map { field(names[$0], values[$0], "°") }, i) { v in state.edit { change($0, v) } }
                        }
                        .box(px(177), px(70))
                    }
                }
                HStack(spacing: px(14)) { ForEach(0..<2, id: \.self) { Caption(names[$0], width: px(177)) } }.frame(height: px(23))
            }
            .padding(.top, px(42))
        }
    }

    private func ink(_ i: Int) -> Color { active == i ? Am.Accent : Am.OnDark }

    private func put(_ i: Int, _ key: String? = nil, _ next: @escaping (Float) -> Float) {
        state.edit(key) { l in
            var now = read(l).list
            now[i] = next(now[i])
            return change(l, now)
        }
    }
}

private struct SkewTab: View {
    let state: EditorState
    let layer: Layer

    var body: some View {
        PairTab(state: state, names: [tr(R.transform_x_skew), tr(R.transform_y_skew)], values: layer.skew, step: 0.25, key: "skew", change: { $0.withSkew(x: $1[0], y: $1[1]) }, read: { $0.skew })
    }
}

private struct TiltTab: View {
    let state: EditorState
    let layer: Layer
    let turn: Turn?

    var body: some View {
        PairTab(state: state, names: [tr(R.tilt_x_rotation), tr(R.tilt_y_rotation)], values: layer.tilt, step: 0.5, key: "tilt", change: { $0.withTilt(x: $1[0], y: $1[1]) }, read: { $0.tilt })
            .modifier(TurnHook(state: state, turn: turn))
    }
}

struct TurnHook: ViewModifier {
    let state: EditorState
    let turn: Turn?
    @State private var host: TurnHookHost?

    func body(content: Content) -> some View {
        content.onChange(of: turn, initial: true) { _, now in
            guard let now else { stop(); return }
            if let host { host.turn = now } else { host = TurnHookHost(state: state, turn: now); host?.start() }
        }
        .onDisappear(perform: stop)
    }

    private func stop() {
        host?.stop()
        host = nil
    }
}

private struct AxesTab: View {
    let state: EditorState
    let layer: Layer
    let turn: Turn
    @State private var axis = 2

    var body: some View {
        let values = turn.values(layer: layer), names = [tr(R.tilt_x_rotation), tr(R.tilt_y_rotation), tr(R.tilt_z_rotation)]
        ZStack(alignment: .top) {
            ForEach(0..<3, id: \.self) { i in
                Ruler(line: ink(i), start: { axis = i }, reset: { put(i) { _ in turn.default(axis: Int32(i)) } }, drag: { by in put(i, "axis-\(i)") { $0 + by * 0.5 } }, end: { state.endGesture() })
                    .accessibilityLabel(names[i]).accessibilityValue(fixed(values[i], 1) + "°")
                    .overlay(alignment: .leading) { label(["X", "Y", "Z"][i], 13, turn.linked(a: Int32(i), b: Int32(axis)) ? Am.Accent : Am.Caption).padding(.leading, px(22)).allowsHitTesting(false).accessibilityHidden(true) }
                    .frame(height: px(137)).padding(.top, px(122 + CGFloat(i) * 139))
            }
            TurnBoxes(state: state, turn: turn, values: values, names: names, axis: $axis)
        }
        .modifier(TurnHook(state: state, turn: turn))
        .onChange(of: layer.id) { axis = 2 }
        .onChange(of: turn.target(axis: Int32(axis)), initial: true) { _, now in state.keyTarget = now }
    }

    private func ink(_ i: Int) -> Color { turn.linked(a: Int32(i), b: Int32(axis)) ? Am.Accent : Am.OnDark }

    private func put(_ i: Int, _ key: String? = nil, _ next: @escaping (Float) -> Float) {
        state.edit(key) { l in
            var now = turn.values(layer: l).list
            now[i] = next(now[i])
            return turn.withValues(layer: l, next: KotlinFloatArray(now))
        }
    }
}

private struct TurnBoxes: View {
    let state: EditorState
    let turn: Turn
    let values: KotlinFloatArray
    let names: [String]
    @Binding var axis: Int

    var body: some View {
        VStack(spacing: 0) {
            HStack(spacing: px(20)) {
                ForEach(0..<3, id: \.self) { i in
                    NumberBox(fixed(values[i], 1) + "\u{BA}", turn.linked(a: Int32(i), b: Int32(axis)) ? Am.Accent : Am.OnDark, size: 13.5, select: { axis = i }) {
                        axis = i
                        state.type((0..<3).map { field(names[$0], values[$0], "°") }, i) { v in state.edit { turn.withValues(layer: $0, next: KotlinFloatArray(v)) } }
                    }
                    .box(px(177), px(70))
                }
            }
            HStack(spacing: px(20)) { ForEach(0..<3, id: \.self) { Caption(names[$0], width: px(177)) } }.frame(height: px(23))
        }
        .padding(.top, px(17))
    }
}

private struct TurnTab: View {
    let state: EditorState
    let layer: Layer
    let turn: Turn
    @State private var axis = 0

    var body: some View {
        ZStack(alignment: .top) {
            PadSurface(make: { TurnPad(state: state, density: $0) })
            PadHint(tr(R.drag_here_to_rotate_in_3d)).fill()
            TurnBoxes(state: state, turn: turn, values: turn.values(layer: layer), names: [tr(R.tilt_x_rotation), tr(R.tilt_y_rotation), tr(R.tilt_z_rotation)], axis: $axis)
        }
        .modifier(TurnHook(state: state, turn: turn))
        .onChange(of: layer.id) { axis = 0 }
        .onChange(of: turn.target(axis: Int32(axis)), initial: true) { _, now in state.keyTarget = now }
    }
}

private struct PivotTab: View {
    let state: EditorState
    let layer: Layer
    let flip: (() -> Void)?
    @State private var frame: PivotPad?

    private static let cells = [R.a11y_pivot_top_left, R.a11y_pivot_top, R.a11y_pivot_top_right, R.a11y_pivot_left, R.a11y_pivot_center, R.a11y_pivot_right, R.a11y_pivot_bottom_left, R.a11y_pivot_bottom, R.a11y_pivot_bottom_right]

    var body: some View {
        let at = layer.pivot
        ZStack(alignment: .top) {
            PadSurface(make: { density in
                let pad = PivotPad(state: state, layer: layer, density: density)
                Task { frame = pad }
                return pad
            }) { $0.onTwice(action: flip) }
            VStack(spacing: 4) {
                PadHint(tr(R.drag_here_to_move_the_pivot))
                if flip != nil { PadHint(tr(DeskLayoutKt.deskLayout ? R.transform_double_click_layer : R.transform_double_tap_layer), size: 11).opacity(0.7) }
            }
            .fill().padding(.bottom, px(150)).allowsHitTesting(false)
            VStack(spacing: 0) {
                HStack(spacing: 0) {
                    ValueCell(text: fixed(at[0], 2), color: Am.Accent, name: "X") { typed(0) }
                    ValueCell(text: fixed(at[1], 2), color: Am.Accent, name: "Y") { typed(1) }
                }
                .box(px(354), px(70)).fieldBack()
                HStack(spacing: 0) { Caption("X", width: px(177)); Caption("Y", width: px(177)) }.frame(height: px(23))
            }
            .padding(.top, px(17))
            grid(at).frame(maxHeight: .infinity, alignment: .bottom).padding(.bottom, px(40))
        }
    }

    private func grid(_ at: KotlinFloatArray) -> some View {
        let box = frame?.frame?.box
        return VStack(spacing: 0) {
            ForEach(0..<3, id: \.self) { row in
                HStack(spacing: 0) {
                    ForEach(0..<3, id: \.self) { col in
                        let x = box.map { $0[0] + ($0[2] - $0[0]) * Float(col) / 2 } ?? 0, y = box.map { $0[1] + ($0[3] - $0[1]) * Float(row) / 2 } ?? 0
                        let here = box != nil && abs(x - at[0]) < 0.01 && abs(y - at[1]) < 0.01
                        Press(tr(Self.cells[row * 3 + col]), enabled: box != nil, action: { state.setPivot(x: x, y: y, key: nil) }) {
                            Circle().fill(here ? Am.Accent : Am.OnDark).box(px(14)).fill().background(here ? Am.PreviewBg : Am.Field, in: RoundedRectangle(cornerRadius: 6, style: .continuous)).padding(px(5)).box(px(72))
                        }
                        .accessibilityAddTraits(here ? .isSelected : [])
                    }
                }
            }
        }
    }

    private func typed(_ active: Int) {
        let limit = PivotActionsKt.PIVOT_LIMIT
        state.type([field("X", layer.pivot[0], min: -limit, max: limit), field("Y", layer.pivot[1], min: -limit, max: limit)], active) { v in state.setPivot(x: v[0], y: v[1], key: nil) }
    }
}

private struct CameraSizeTab: View {
    let state: EditorState
    let layer: Layer
    @State private var from: Float = 60
    @State private var travel: Float = 0

    var body: some View {
        let scene = state.scene, frame = layer.cameraFrame(width: scene.width, height: scene.height), fov = layer.cameraFov
        let sizes = [frame.first?.floatValue ?? 0, frame.second?.floatValue ?? 0], names = [tr(R.transform_width), tr(R.transform_height)]
        func typed(_ i: Int) {
            let old = sizes[i]
            guard old > 0 else { return }
            state.type([field(names[i], old)]) { v in if v[0] > 0 { state.edit { $0.withCameraFrameScaled(factor: v[0] / old) } } }
        }
        return ZStack(alignment: .top) {
            Ruler(line: Am.Accent, fling: false, start: { from = state.selected?.cameraFov ?? fov; travel = 0 }, drag: { by in
                travel += by
                state.edit("camera-frame") { $0.withCameraFov(fov: CameraRigKt.cameraFovScaled(fov: from, factor: RulerMath.shared.scale(base: 1, travel: travel))) }
            }, end: { state.endGesture() })
            .accessibilityLabel(names[0]).accessibilityValue(fixed(sizes[0], 1)).frame(height: px(323)).padding(.top, px(215))
            VStack(spacing: 0) {
                HStack(spacing: px(14)) {
                    NumberBox(fixed(sizes[0], 1), Am.Accent, type: { typed(0) }).box(px(177), px(70))
                    Icon(PanelIcons.shared.Link, px(58)).box(px(70)).background(Am.Inactive, in: RoundedRectangle(cornerRadius: 8, style: .continuous)).accessibilityHidden(true)
                    NumberBox(fixed(sizes[1], 1), Am.Accent, type: { typed(1) }).box(px(177), px(70))
                }
                HStack(spacing: px(98)) { Caption(names[0], width: px(177)); Caption(names[1], width: px(177)) }.frame(height: px(23))
                label(tr(R.camera_frame_caption, fixed(CameraRigKt.cameraZoomOf(fov: fov, size: max(scene.width, scene.height)), 1), fixed(fov, 1) + "\u{BA}"), 11, Am.Caption).lineLimit(1).padding(.top, px(8))
            }
            .padding(.top, px(42))
        }
    }
}
