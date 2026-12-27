import AmApp
import SwiftUI

struct LayerPanel: View {
    let state: EditorState
    @State private var pad = MovePadState(group: .position, x: true, y: true, z: false)
    @State private var fillMedia = false
    @State private var moreAt = CGRect.zero
    @State private var menu = false
    @Environment(\.rail) private var rail

    var body: some View {
        if let layer = state.selected {
            ZStack {
                if state.panel == .effects { EffectsPanel(state: state).id(layer.id) }
                else if state.panel == .crop { CropPanel(state: state) }
                else { framed(layer) }
            }
            .modifier(BorderShadowLifetime(state: state, id: layer.id, panel: state.panel))
            .onChange(of: layer.id) { fillMedia = false; pad = MovePadState(group: .position, x: true, y: true, z: false) }
            .onChange(of: state.panel) { fillMedia = false }
        }
    }

    private func framed(_ layer: Layer) -> some View {
        let catalog = ClockKt.live(flow: state.engine.effects) as! EffectCatalog
        let plan = LayerToolsKt.panelPlan(state: state, layer: layer, catalog: catalog, movePad: pad, fillMedia: fillMedia, desk: DeskLayoutKt.deskLayout)
        let move = state.panel == .movetransform
        return ZStack {
            if state.easingOpen && !rail { EasingPanel(state: state) }
            else if rail && move { side(layer, plan) }
            else if rail { inside(layer, plan).background(Am.Panel).tutorialGuard() }
            else {
                HStack(spacing: 0) {
                    VStack(spacing: 0) { buttons(layer, plan) }.frame(width: px(168)).tutorialGuard()
                    inside(layer, plan).fill().background(move ? Am.PanelInset : Am.Panel).tutorialGuard()
                    if move { VStack(spacing: 0) { tabs(layer, plan) }.frame(width: px(168)).tutorialGuard() }
                    if state.panel == .bordershadow { BorderShadowTabs().frame(width: px(168)).background(Am.Panel).tutorialGuard() }
                }
            }
        }
        .background(Am.Panel)
        .onChange(of: plan.tab, initial: true) { _, now in if now != state.transformTab { state.transformTab = now } }
        .onChange(of: plan.movePad, initial: true) { _, now in if now != pad { pad = now } }
        .onChange(of: plan.known, initial: true) { _, now in if plan.named && state.keyTarget != now { state.keyTarget = now } }
        .onChange(of: plan.named) { _, now in if now && state.keyTarget != plan.known { state.keyTarget = plan.known } }
    }

    private func side(_ layer: Layer, _ plan: PanelPlan) -> some View {
        GeometryReader { space in
            let beside = space.size.width >= 584, width = min(384, space.size.width), pad: CGFloat = 384 - px(336)
            let scale = min(width / pad, (space.size.height - 98 - (beside ? 0 : 150)) / 200)
            if scale >= 0.85 {
                let layout = beside ? AnyLayout(HStackLayout(alignment: .bottom, spacing: 0)) : AnyLayout(VStackLayout(spacing: 0))
                layout {
                    TransformSummary(state: state, layer: layer).fill(.top)
                    VStack(spacing: 0) {
                        more(layer, plan).frame(width: 56, height: 40).wide(.trailing)
                        inside(layer, plan).frame(width: pad, height: 200).tutorialGuard().scaleEffect(scale).frame(width: width, height: 200 * scale).background(Am.PanelInset)
                        HStack(spacing: 0) { tabs(layer, plan) }.frame(height: 52)
                    }
                    .frame(width: width)
                }
            } else {
                let fit = min(max(space.size.height / 240, 0.3), 1)
                VStack(spacing: 0) {
                    HStack(spacing: 0) {
                        inside(layer, plan).background(Am.PanelInset).tutorialGuard()
                        VStack(spacing: 0) { tabs(layer, plan) }.frame(width: px(168)).tutorialGuard()
                    }
                    .frame(height: 200)
                    more(layer, plan).frame(width: px(168), height: 40).wide(.trailing)
                }
                .frame(width: space.size.width / fit).scaleEffect(fit, anchor: .topLeading)
            }
        }
    }

    @ViewBuilder private func inside(_ layer: Layer, _ plan: PanelPlan) -> some View {
        ZStack {
            switch state.panel {
            case .movetransform: MovePanel(state: state, layer: layer, plan: plan, pad: $pad, flip: layer.kind == "camera" || !basic ? nil : { flip(plan) }).tutorialSpot("pad")
            case .colorfill: ColorFillPanel(state: state, layer: layer, media: $fillMedia)
            case .editshape: EditShapePanel(state: state, layer: layer)
            case .speed: SpeedPanel(state: state, layer: layer)
            case .bordershadow: BorderShadowPanel(state: state, layer: layer)
            case .blending: BlendingPanel(state: state, layer: layer)
            case .camera: CameraPanel(state: state, layer: layer)
            case .model: ModelPanel(state: state, layer: layer)
            case .light: LightPanel(state: state, layer: layer)
            case .edge: EdgePanel(state: state, layer: layer)
            case .frame: FramePanel(state: state, layer: layer)
            case .textures: TexturesPanel(state: state, layer: layer)
            case .pose: PosePanel(state: state, layer: layer)
            case .spritecontroller: SpriteControllerPanel(state: state, layer: layer)
            case .adjusttext: AdjustTextPanel(state: state, layer: layer)
            default: EmptyView()
            }
        }
        .fill()
        .overlay(alignment: .leading) { Am.PreviewBg.frame(width: px(2)).allowsHitTesting(false) }
        .overlay(alignment: .trailing) { if state.panel == .movetransform { Am.PreviewBg.frame(width: px(2)).allowsHitTesting(false) } }
    }

    private var basic: Bool { !DeskLayoutKt.deskLayout || state.settings.basicTransform }

    private func flip(_ plan: PanelPlan) { animate { state.transformTab = plan.tab == MoveTab.pivot ? MoveTab.move : MoveTab.pivot } }

    @ViewBuilder private func buttons(_ layer: Layer, _ plan: PanelPlan) -> some View {
        let target = plan.named ? plan.known : state.keyTarget
        PanelButton(PanelIcons.shared.Back, R.topbar_back) { animate { _ = state.stepBack() } }
        if let target {
            let on = (target.ref == VideoTimingKt.SpeedRef ? layer.atVideoTime(timeMs: state.sampleMs, fps: state.scene.fps) : layer).onKeyframe(ref: target.ref)
            RecordingKeyframeButton(state: state, name: tr(on ? R.a11y_remove_keyframe : R.a11y_add_keyframe), icon: on ? PanelIcons.shared.KeyframeRemove : PanelIcons.shared.Keyframe) { state.toggleKeyframe() }.tutorialSpot("keyframe")
            PanelButton(PanelIcons.shared.Easing, R.a11y_easing) { animate { state.openEasing(layer: layer, ref: target.ref, elsewhere: elsewhere(layer, target)) } }.tutorialSpot("easing")
        } else {
            PanelButton(PanelIcons.shared.Keyframe, R.a11y_add_keyframe, enabled: false) {}
            PanelButton(PanelIcons.shared.Easing, R.a11y_easing, enabled: false) {}
        }
        if state.panel == .movetransform { more(layer, plan) } else { Color.clear.accessibilityHidden(true) }
    }

    private func elsewhere(_ layer: Layer, _ target: KeyTarget) -> KotlinInt? {
        guard state.panel == .movetransform, layer.keyframes(ref: target.ref).count < 2, let i = LayerToolsKt.TransformTargets.firstIndex(where: { layer.keyframes(ref: $0.ref).count >= 2 }) else { return nil }
        return LayerToolsKt.TransformTabNames[i]
    }

    private func more(_ layer: Layer, _ plan: PanelPlan) -> some View {
        PanelButton(PanelIcons.shared.More, R.effects_more) { menu = true }
            .onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { moreAt = $0 }
            .layer(menu) { Popup(at: moreAt) { menu = false } content: { items(layer, plan) } }
    }

    @ViewBuilder private func items(_ layer: Layer, _ plan: PanelPlan) -> some View {
        let settings = state.settings, tab = plan.tab
        if tab == MoveTab.move || tab == MoveTab.pivot {
            PopupItem(tr(R.transform_own_axes), checked: settings.moveOwnAxes) { menu = false; settings.moveOwnAxes.toggle() }
            if layer.kind != "camera" && basic { PopupItem(tr(R.a11y_tab_pivot), checked: tab == MoveTab.pivot) { menu = false; flip(plan) } }
            PopupItem(tr(R.transform_enable_xyz_rotation), checked: settings.moveXyzRotation) {
                menu = false
                settings.moveXyzRotation.toggle()
                if settings.moveXyzRotation && tab == MoveTab.pivot { state.transformTab = MoveTab.move }
            }
        }
        if !DeskLayoutKt.deskLayout && tab == MoveTab.rotate && (layer.kind != "camera" || state.scene.depthOrder) {
            PopupItem(tr(R.transform_3d_rotation), checked: settings.rotate3d || plan.turn != nil, enabled: !layer.hasTilt() && (plan.turn?.effect ?? -1) < 0) { menu = false; settings.rotate3d.toggle() }
            if plan.turn != nil { PopupItem(tr(R.transform_free_rotate), checked: settings.rotateFree) { menu = false; settings.rotateFree.toggle() } }
        }
        let at = plan.menuTab, turn = plan.menuTurn
        let names = [R.menu_reset_location, R.menu_reset_rotation, R.menu_reset_scale, R.menu_reset_3d_rotation, R.menu_reset_skew, R.menu_reset_pivot]
        PopupItem(tr(at == MoveTab.rotate && turn != nil ? R.menu_reset_3d_rotation : names[Int(at)])) {
            menu = false
            if at == MoveTab.rotate, let turn { state.edit { turn.reset(layer: $0) } } else { state.resetTransform(tabs: [KotlinInt(int: at)]) }
        }
        PopupItem(tr(R.menu_reset_transform)) { menu = false; state.resetTransform(tabs: (0..<6).map { KotlinInt(int: $0) }) }
        if DeskLayoutKt.deskLayout {
            PopupItem(tr(basic ? R.transform_advanced_controls : R.transform_basic_controls)) {
                menu = false
                let plain = !basic
                settings.basicTransform = plain
                if plain && state.transformTab == MoveTab.tilt { state.transformTab = MoveTab.move }
            }
        }
    }

    @ViewBuilder private func tabs(_ layer: Layer, _ plan: PanelPlan) -> some View {
        let icons = [PanelIcons.shared.TabMove, PanelIcons.shared.TabRotate, PanelIcons.shared.TabSize, PanelIcons.shared.TabTilt, PanelIcons.shared.TabSkew, PanelIcons.shared.TabPivot]
        ForEach(LayerToolsKt.transformTabs(basic: basic, desktop: DeskLayoutKt.deskLayout).map(\.int32Value), id: \.self) { i in
            let pivot = i == MoveTab.move && basic && layer.kind != "camera" && plan.tab == MoveTab.pivot, on = plan.tab == i || pivot, shown = pivot ? MoveTab.pivot : i
            let name = tr(LayerToolsKt.TransformTabNames[Int(shown)].int32Value), ink = on ? Am.Accent : Am.OnDark
            Press(name, enabled: LayerToolsKt.transformTabUsable(state: state, layer: layer, tab: i), action: { if !pivot { Haptic.tick(); animate { state.transformTab = i } } }) {
                VStack(spacing: 0) { Icon(icons[Int(shown)], 17, ink); label(name, 9, ink).lineLimit(1).minimumScaleFactor(0.65).padding(.horizontal, 2) }
                    .fill().background(on ? Am.PreviewBg : .clear, in: RoundedRectangle(cornerRadius: 8, style: .continuous)).padding(.horizontal, px(10)).padding(.vertical, px(5))
            }
            .accessibilityAddTraits(on ? .isSelected : [])
        }
    }
}

private struct TransformSummary: View {
    let state: EditorState
    let layer: Layer

    var body: some View {
        Hosted(make: { LayerBoxHost(state: state) }, start: { $0.start() }, stop: { $0.stop() }) { host in
            let rows = MoveTransformPanelKt.transformSummary(layer: layer, sides: host.measured?.sides, width: host.width, height: host.height)
            VStack(spacing: 0) {
                ForEach(rows.indices, id: \.self) { i in
                    HStack(spacing: 8) {
                        label(tr(rows[i].first?.int32Value ?? 0), 13, Am.OnDarkDim).lineLimit(1)
                        label(rows[i].second as String? ?? "", 13, Am.OnDark).lineLimit(1).monospacedDigit().minimumScaleFactor(0.8).wide(.trailing)
                    }
                    .frame(height: 26).accessibilityElement(children: .combine)
                }
            }
            .padding(.horizontal, 16).padding(.vertical, 10)
        }
        .clipped()
    }
}

struct PanelButton: View {
    let icon: ImageVector
    let name: Int32
    var enabled = true
    let action: () -> Void

    init(_ icon: ImageVector, _ name: Int32, enabled: Bool = true, action: @escaping () -> Void) {
        self.icon = icon
        self.name = name
        self.enabled = enabled
        self.action = action
    }

    var body: some View { Press(tr(name), enabled: enabled, action: action) { Icon(icon, 24).fill() }.tutorialGuard() }
}

struct RecordingKeyframeButton: View {
    let state: EditorState
    let name: String
    let icon: ImageVector
    var tint = Am.OnDark
    var enabled = true
    var canDelete: Bool?
    var deleteAll: (() -> Void)?
    let action: () -> Void
    @State private var open = false
    @State private var at = CGRect.zero

    var body: some View {
        Press(name, enabled: enabled, long: { open = true }, action: action) { Icon(icon, 24, tint).fill() }
            .onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { at = $0 }
            .layer(open) {
                Popup(at: at) { open = false } content: {
                    PopupItem(tr(R.record_overwrite), checked: state.settings.overwriteRecording) { state.settings.overwriteRecording.toggle(); open = false }
                    PopupItem(tr(R.delete_all_keyframes), enabled: canDelete ?? state.hasKeyframes, destructive: true) { open = false; if let deleteAll { deleteAll() } else { state.deleteAllKeyframes() } }
                }
            }
            .tutorialGuard()
    }
}
