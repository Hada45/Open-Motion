import AmApp
import SwiftUI

struct PointOverlay: View {
    let state: EditorState
    let mode: PointMode
    var reserve: CGFloat = 0

    var body: some View {
        PadSurface(make: { PointPad(state: state, mode: mode, density: $0) }) { $0.reserve = Float(reserve) }
    }
}

struct PointTopBar: View {
    let state: EditorState
    let mode: PointMode
    @State private var key = 0

    var body: some View {
        let layer = state.scene.layer(id: mode.layerId)
        let first = layer.map { state.scene.firstShownFrame(start: $0.startTime) } ?? 0
        let last = layer.map { state.scene.lastShownFrame(end: $0.endTime) } ?? 0
        let keys = state.shapeKeyFrames(mode: mode).map(\.int32Value)
        let on = keys.contains(state.frame)
        HStack(spacing: 0) {
            BarButton(ChromeIcons.shared.Back, tr(R.draw_back), width: 40) { state.leaveDrawing() }
            label(tr(mode.vector ? R.add_quick_pen_tool : R.draw_title_edit_points), 15, Am.OnDark).lineLimit(1).wide(.leading)
            BarButton(ChromeIcons.shared.SkipBack, tr(R.draw_previous_shape_keyframe), width: 40, enabled: keys.contains { $0 < state.frame }) {
                if let k = keys.last(where: { $0 < state.frame }), first <= last { state.frame = min(max(k, first), last) }
            }
            BarButton(ChromeIcons.shared.SkipForward, tr(R.draw_next_shape_keyframe), width: 40, enabled: keys.contains { $0 > state.frame }) {
                if let k = keys.first(where: { $0 > state.frame }), first <= last { state.frame = min(max(k, first), last) }
            }
            BarButton(on ? PanelIcons.shared.KeyframeRemove : PanelIcons.shared.Keyframe, tr(on ? R.draw_remove_shape_keyframe : R.draw_add_shape_keyframe), width: 40, size: CGSize(width: 26, height: 26), tint: keys.isEmpty ? Am.OnDark : Am.Accent) { state.toggleShapeKey(mode: mode) }
            BarButton(PanelIcons.shared.Easing, tr(R.a11y_easing), width: 40, size: CGSize(width: 22, height: 22), tint: state.easingOpen ? Am.Accent : Am.OnDark) {
                if state.easingOpen { state.easingOpen = false } else if let selected = state.selected { state.openEasing(layer: selected, ref: VectorPathsKt.PathRef, elsewhere: nil) }
            }
        }
        .frame(maxHeight: .infinity).background(Am.Button)
    }
}

struct PointPanel: View {
    let state: EditorState
    let mode: PointMode

    var body: some View {
        let contours = state.pointContours(mode: mode)
        let contour = contours.indices.contains(Int(mode.contour)) ? contours[Int(mode.contour)] : nil
        let knot = contour.flatMap { $0.knots.indices.contains(Int(mode.point)) ? $0.knots[Int(mode.point)] : nil }
        HStack(spacing: 0) {
            actions(contour, knot)
            Am.PreviewBg.frame(width: 1)
            Trackpad(state: state, mode: mode, contour: contour).wide()
            Am.PreviewBg.frame(width: 1)
            PointList(state: state, mode: mode, contour: contour).frame(width: 59)
        }
        .onAppear { state.keyTarget = KeyTarget(ref: VectorPathsKt.PathRef, default: "", type: "path") }
    }

    private func actions(_ contour: Contour?, _ knot: Knot?) -> some View {
        let closable = contour?.canToggleClosed == true
        let curvable = knot != nil && mode.handle != .add
        let adding = mode.handle == .add
        let usable = adding ? contour != nil && (contour!.endsAt(point: mode.point) || contour!.knots.count > 1) : knot != nil
        let closed = contour?.closed == true, sharp = knot?.sharp != false
        return VStack(spacing: 0) {
            Press(tr(R.topbar_back), action: { state.leaveDrawing() }) { Icon(ChromeIcons.shared.Back, 24).fill() }
            Press(tr(closed ? R.a11y_open_path : R.a11y_close_path), enabled: closable, action: { state.toggleClosed(mode: mode) }) { Icon(closed ? DrawingIcons.shared.PathOpen : DrawingIcons.shared.PathClosed, 24).fill() }
            Press(tr(sharp ? R.a11y_curved_point : R.a11y_sharp_point), enabled: curvable, action: { state.toggleCurve(mode: mode) }) { Icon(sharp ? DrawingIcons.shared.VertexCurved : DrawingIcons.shared.VertexSharp, 28).fill() }
            Press(tr(adding ? R.a11y_add_point : R.a11y_delete_point), enabled: usable, action: { if adding { state.placePoint(mode: mode, at: nil, pull: nil) } else { state.deletePoint(mode: mode) } }) {
                Icon(adding ? DrawingIcons.shared.AddPoint : DrawingIcons.shared.DeletePoint, 24).fill()
            }
        }
        .frame(width: 60)
    }
}

private struct Trackpad: View {
    let state: EditorState
    let mode: PointMode
    let contour: Contour?

    var body: some View {
        let adding = mode.handle == .add
        let atEnd = contour == nil || contour!.endsAt(point: mode.point)
        let both = contour.flatMap { $0.knots.indices.contains(Int(mode.point)) ? $0.knots[Int(mode.point)] : nil }.map { $0.inHandle != nil && $0.outHandle != nil } == true && (mode.handle == .in || mode.handle == .out)
        let hint: Int32 = !adding ? R.point_drag_to_move : state.ghostClosesPath(mode: mode, radius: Float(22 * UIScreen.main.scale)) ? R.point_tap_to_close : atEnd ? R.point_aim_next : R.point_drag_to_add
        ZStack {
            Am.PanelInset
            PadSurface(make: { TrackpadPad(state: state, mode: mode, density: $0) })
            label(tr(hint), 13, Am.Caption).multilineTextAlignment(.center).padding(.horizontal, 20).allowsHitTesting(false)
            HStack(spacing: 14) {
                LockButton(name: tr(R.point_angle), on: mode.angleLock, visible: both) { mode.angleLock.toggle() }
                LockButton(name: tr(R.point_distance), on: mode.distanceLock && mode.angleLock, visible: both && mode.angleLock) { mode.distanceLock.toggle() }
            }
            .padding(.top, 8).fill(.top)
            HStack {
                ContourArrow(icon: DrawingIcons.shared.Prev, name: tr(R.point_contour, "\(mode.contour)"), enabled: mode.contour > 0) { state.gotoContour(mode: mode, step: -1) }
                label(tr(R.point_contour, "\(mode.contour + 1)"), 13, Am.Caption).multilineTextAlignment(.center).wide().allowsHitTesting(false)
                ContourArrow(icon: DrawingIcons.shared.Next, name: tr(R.point_contour, "\(mode.contour + 2)"), enabled: true) { state.gotoContour(mode: mode, step: 1) }
            }
            .padding(.horizontal, 30).padding(.bottom, 4).fill(.bottom)
        }
    }
}

private struct LockButton: View {
    let name: String
    let on: Bool
    let visible: Bool
    let action: () -> Void

    var body: some View {
        Press(name, enabled: visible, action: action) {
            label(name, 11, on ? Am.Accent : Am.Caption).lineLimit(1).frame(width: 66, height: 28).background(on ? Am.FieldHi : .clear, in: RoundedRectangle(cornerRadius: 4)).animation(.fast, value: on)
        }
        .opacity(visible ? 1 : 0).accessibilityHidden(!visible).accessibilityAddTraits(on ? .isSelected : [])
    }
}

private struct ContourArrow: View {
    let icon: ImageVector
    let name: String
    let enabled: Bool
    let action: () -> Void

    var body: some View {
        Press(name, action: { if enabled { action() } }) {
            Icon(icon, 22, Am.Faint).dimmed(!enabled, 0.4).frame(width: 35, height: 30).background(Am.OnDark.opacity(0.13)).background(Am.PanelInset).rounded(5)
        }
    }
}

private struct PointList: View {
    let state: EditorState
    let mode: PointMode
    let contour: Contour?

    var body: some View {
        let knots = contour?.knots ?? []
        ScrollView {
            LazyVStack(spacing: 0) {
                if knots.isEmpty { PlusCell(selected: mode.handle == .add) { state.selectAdd(mode: mode, contour: mode.contour, point: -1) } }
                ForEach(Array(knots.enumerated()), id: \.offset) { i, k in
                    let here = Int32(i) == mode.point, number = "\(i + 1)"
                    HStack {
                        HandleChip(present: k.inHandle != nil, selected: here && mode.handle == .in, name: tr(R.a11y_point_handle_in, number)) { mode.point = Int32(i); mode.handle = .in }
                        Press(tr(R.a11y_point_number, number), action: { mode.point = Int32(i); mode.handle = .main }) {
                            label(number, 11, here && mode.handle == .main ? Am.OnAccent : Am.OnDark).lineLimit(1).frame(width: 26, height: 26).background(here && mode.handle == .main ? Am.Accent : Am.Field, in: Circle())
                        }
                        .accessibilityAddTraits(here && mode.handle == .main ? .isSelected : [])
                        HandleChip(present: k.outHandle != nil, selected: here && mode.handle == .out, name: tr(R.a11y_point_handle_out, number)) { mode.point = Int32(i); mode.handle = .out }
                    }
                    .frame(height: 34)
                    if i < knots.count - 1 || contour?.closed == true || contour?.endsAt(point: Int32(i)) == true {
                        PlusCell(selected: here && mode.handle == .add) { state.selectAdd(mode: mode, contour: mode.contour, point: Int32(i)) }
                    }
                }
            }
            .padding(.horizontal, 4)
        }
    }
}

private struct HandleChip: View {
    let present: Bool
    let selected: Bool
    let name: String
    let action: () -> Void

    var body: some View {
        Press(name, enabled: present, action: action) { Rectangle().fill(selected ? Am.Accent : Am.Faint).frame(width: 12, height: 12).frame(width: 12, height: 34) }
            .opacity(present ? 1 : 0).accessibilityHidden(!present).accessibilityAddTraits(selected ? .isSelected : [])
    }
}

private struct PlusCell: View {
    let selected: Bool
    let action: () -> Void

    var body: some View {
        Press(tr(R.a11y_add_point), action: action) { Icon(DrawingIcons.shared.AddPoint, 18, selected ? Am.Accent : Am.Faint).animation(.fast, value: selected).wide().frame(height: 26) }
    }
}

struct PosePanel: View {
    let state: EditorState
    let layer: Layer

    var body: some View {
        Hosted(make: { PoseHost(state: state, layerId: layer.id) }, start: { $0.start() }, stop: { $0.stop() }) { host in
            PoseBody(state: state, layer: layer, host: host)
        }
        .id(layer.id)
    }
}

private struct PoseBody: View {
    let state: EditorState
    let layer: Layer
    let host: PoseHost
    @State private var dynamics = false

    var body: some View {
        let bones = host.bones
        let names = [tr(R.model_turn_x), tr(R.model_turn_y), tr(R.model_turn_z)]
        ScrollView {
            VStack(spacing: 4) {
                if DeskLayoutKt.deskLayout { tree(bones) } else { FlowLayout {
                    ForEach(Array(bones.enumerated()), id: \.offset) { i, bone in
                        let on = Int32(i) == host.chosen
                        Press(boneName(bone, i), action: { host.chosen = Int32(i) }) {
                            label(boneName(bone, i), 12, on ? Am.Accent : Am.OnDark).lineLimit(1).padding(.horizontal, 10).frame(height: 28)
                                .background(on ? Am.Field : Am.Button, in: Capsule()).overlay { if on { Capsule().strokeBorder(Am.Accent, lineWidth: 1) } }
                        }
                        .accessibilityAddTraits(on ? .isSelected : [])
                    }
                } }
                if host.boneNode != nil {
                    ForEach(0..<3, id: \.self) { a in PoseRow(state: state, layer: layer, host: host, axis: a, name: names[a]) }
                }
                if host.keyRef != nil {
                    AccentPill(tr(R.bone_dynamics), primary: layer.liveBoneDynamicsSettings() != nil, wide: true) { dynamics = true }.frame(height: 36).padding(.top, 4)
                }
                AccentPill(tr(R.model_reset_pose), primary: false, enabled: layer.posed, wide: true) { state.edit { $0.withoutPose() } }.frame(height: 40).padding(.top, 4)
            }
            .padding(.horizontal, 6).padding(.vertical, 6)
        }
        .layer(dynamics && host.keyRef != nil) {
            if let ref = host.keyRef, let node = host.boneNode {
                BoneDynamicsSheet(state: state, layer: layer, ref: ref, boneNode: Int32(node.intValue), boneName: host.bones.indices.contains(Int(host.chosen)) ? boneName(host.bones[Int(host.chosen)], Int(host.chosen)) : "") { dynamics = false }
            }
        }
    }

    @ViewBuilder private func tree(_ bones: [ModelBone]) -> some View {
        let depth = bones.enumerated().reduce(into: [Int]()) { list, item in list.append((0..<item.offset).contains(Int(item.element.parent)) ? list[Int(item.element.parent)] + 1 : 0) }
        label(tr(R.model_bones), 12, Am.Caption).wide(.leading)
        ForEach(Array(bones.enumerated()), id: \.offset) { i, bone in
            let on = Int32(i) == host.chosen
            Press(boneName(bone, i), scale: 1, action: { host.chosen = Int32(i) }) {
                HStack(spacing: 7) {
                    Icon(PanelIcons.shared.Bone, 14, on ? Am.Accent : Am.Caption)
                    label(boneName(bone, i), 13, on ? Am.Accent : Am.OnDark).lineLimit(1).wide(.leading)
                }
                .padding(.leading, 8 + 16 * CGFloat(min(depth[i], 12))).padding(.trailing, 8).frame(height: 32).background(on ? Am.PreviewBg : .clear, in: RoundedRectangle(cornerRadius: 6, style: .continuous))
            }
            .accessibilityAddTraits(on ? .isSelected : [])
        }
    }

    private func boneName(_ bone: ModelBone, _ index: Int) -> String { bone.name.isEmpty ? tr(R.model_bone_number, "\(index + 1)") : bone.name }
}

private struct PoseRow: View {
    let state: EditorState
    let layer: Layer
    let host: PoseHost
    let axis: Int
    let name: String

    var body: some View {
        let value = Float(host.value(layer: layer, a: Int32(axis))) ?? 0
        let active = Int32(axis) == host.axis
        let step = host.param(a: Int32(axis), label: name)?.rulerStep ?? 1
        HStack(spacing: 6) {
            Press(name, action: { host.axis = Int32(axis) }) { label(name, 13, active ? Am.Accent : Am.OnDark).lineLimit(1).frame(width: 75, height: 45, alignment: .leading) }.accessibilityAddTraits(active ? .isSelected : [])
            NumberBox(fixed(value, 0) + "\u{BA}", active ? Am.Accent : Am.OnDark, select: { host.axis = Int32(axis) }) {
                host.axis = Int32(axis)
                state.type([field(name, value, "\u{BA}", min: -3600, max: 3600)]) { host.set(a: Int32(axis), text: SceneKt.formatFloats(values: KotlinFloatArray([min(max($0[0], -3600), 3600)])), gesture: false) }
            }
            Ruler(line: active ? Am.Accent : Am.OnDark, start: { host.axis = Int32(axis) }, reset: { host.set(a: Int32(axis), text: "0", gesture: false) }, drag: { by in
                host.set(a: Int32(axis), text: SceneKt.formatFloats(values: KotlinFloatArray([min(max(value + by * step, -3600), 3600)])), gesture: true)
            }, end: { state.endGesture() })
            .frame(height: 45).accessibilityLabel(name).accessibilityValue(fixed(value, 0) + "\u{BA}")
        }
        .frame(height: 57)
    }
}
