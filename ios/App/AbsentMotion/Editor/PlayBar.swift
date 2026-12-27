import AmApp
import SwiftUI

struct PlayBar: View {
    let state: EditorState
    var transportOnly = false
    @State private var copying = false
    @State private var copyAt = CGRect.zero

    var body: some View {
        HStack(spacing: 0) {
            if !transportOnly {
                cell(ChromeIcons.shared.Undo, R.play_undo, enabled: state.canUndo) { state.undo() }.tutorialSpot("undo")
                cell(ChromeIcons.shared.Redo, R.play_redo, enabled: state.canRedo) { state.redo() }.tutorialSpot("redo")
            }
            cell(ChromeIcons.shared.SkipBack, R.play_skip_back, long: { state.skipToStart() }) { state.skipBack() }.tutorialSpot("skip_back")
            PlayButton(state: state).tutorialSpot("play")
            cell(ChromeIcons.shared.SkipForward, R.play_skip_forward, long: { state.skipToEnd() }) { state.skipForward() }.tutorialSpot("skip_forward")
            cell(ChromeIcons.shared.CopyPaste, R.play_copy_paste) { copying = true }.onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { copyAt = $0 }
            if !transportOnly {
                cell(state.previewPanelOpen ? ChromeIcons.shared.PreviewModeOpen : ChromeIcons.shared.PreviewMode, R.play_preview_mode, size: CGSize(width: 24, height: 36)) { animate { state.previewPanelOpen.toggle() } }
                    .overlay { if state.cameraMode && !state.previewPanelOpen { Icon(ChromeIcons.shared.PreviewCamera, width: 20, height: 37, Am.Accent).allowsHitTesting(false).accessibilityHidden(true) } }
            }
        }
        .frame(maxHeight: .infinity)
        .background(Am.TimelineBg)
        .layer(copying) { CopyPasteMenu(state: state, at: copyAt) { copying = false } }
    }

    private func cell(_ icon: ImageVector, _ name: Int32, enabled: Bool = true, size: CGSize = CGSize(width: 24, height: 24), long: (() -> Void)? = nil, action: @escaping () -> Void) -> some View {
        Press(tr(name), enabled: enabled, long: long, action: action) { Icon(icon, width: size.width, height: size.height).fill() }
    }
}

struct PlayButton: View {
    let state: EditorState
    var loops = true
    @State private var options = false
    @State private var frame = CGRect.zero

    var body: some View {
        let settings = state.settings, active = state.playing || state.countInRemaining > 0
        return Press(tr(active ? R.play_pause : R.play_play), long: { options = true }, action: { state.togglePlayback() }) { Icon(active ? ChromeIcons.shared.Pause : settings.loopingPlay && loops ? ChromeIcons.shared.PlayRepeat : ChromeIcons.shared.Play, 24).fill() }
            .overlay(alignment: .topTrailing) { if settings.countIn != 0 || settings.playbackSpeed != 4 { Circle().fill(Am.Accent).box(6).padding(3) } }
            .onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { frame = $0 }
            .layer(options) {
                Popup(at: frame) { options = false } content: {
                    MenuTitle(tr(R.play_count_in))
                    ForEach([(0, R.play_count_off), (1, R.play_count_one), (2, R.play_count_two), (3, R.play_count_three)] as [(Int32, Int32)], id: \.0) { value, name in
                        PopupItem(tr(name), checked: settings.countIn == value) { settings.countIn = value; options = false }
                    }
                    MenuTitle(tr(R.a11y_speed))
                    ForEach([(1, R.play_speed_quarter), (2, R.play_speed_half), (4, R.play_speed_normal)] as [(Int32, Int32)], id: \.0) { value, name in
                        PopupItem(tr(name), checked: settings.playbackSpeed == value) { settings.playbackSpeed = value; options = false }
                    }
                    PopupItem(tr(R.desk_loop), checked: settings.loopingPlay) { settings.loopingPlay.toggle(); options = false }
                }
            }
    }
}

struct MenuTitle: View {
    let text: String
    init(_ text: String) { self.text = text }
    var body: some View { label(text, 12, Am.OnDarkDim).padding(.horizontal, 16).padding(.top, 8).padding(.bottom, 2).accessibilityAddTraits(.isHeader) }
}

struct LevelMeter: UIViewRepresentable {
    let host: EditorHost

    func makeUIView(context: Context) -> DrawnView {
        let view = DrawnView()
        view.isUserInteractionEnabled = false
        view.paint = { [host] in host.drawLevels(width: $0.width, height: $0.height) }
        return view
    }

    func updateUIView(_ view: DrawnView, context: Context) {}
}

private struct RailLook: ViewModifier {
    let flat: Bool
    private let shape = UnevenRoundedRectangle(topLeadingRadius: 20, bottomLeadingRadius: 20, style: .continuous)

    func body(content: Content) -> some View {
        if flat { content } else { content.background(Am.TopBar.opacity(0.7)).glass(shape).clipShape(shape) }
    }
}

struct PreviewModePanel: View {
    let state: EditorState
    @Environment(\.rail) private var rail

    var body: some View {
        let solo = state.selectedId != nil || !MultiSelect.shared.ids.isEmpty || state.soloMode != 0
        let camera = state.cameraMode || state.scene.layers.contains { $0.kind == "camera" }
        let settings = state.settings
        GeometryReader { space in
            let tight = space.size.height < 127 + 36 * 8
            ScrollView(showsIndicators: false) {
                VStack(spacing: 0) {
                    Group {
                        mode(R.a11y_pixel_preview, { state.pixelMode.toggle() }) { Drawing { $0.drawPixelMode(on: state.pixelMode) }.box(24) }
                        mode(R.camera_grid, { state.gridMode.toggle() }) { Drawing { $0.drawGridMode(on: state.gridMode) }.box(24) }
                        mode(R.a11y_solo, enabled: solo, { state.soloMode = (state.soloMode + 1) % 3 }) { Drawing { $0.drawSoloMode(mode: state.soloMode) }.box(25, 22) }
                        mode(R.camerapanel_tab_camera_view, enabled: camera, dim: 1, { if state.spaceView != nil { state.toggleSpaceView() } else { state.cameraMode.toggle() } }) {
                            Drawing { $0.drawCameraMode(on: state.cameraMode, enabled: camera) }.box(27, 23)
                        }
                        mode(nil, { settings.previewQuality = PreviewQuality.entries[(Int(settings.previewQuality.ordinal) + 1) % PreviewQuality.entries.count] }) {
                            word(settings.previewQuality.label, settings.previewQuality != .full)
                        }
                        mode(R.preview_use_proxies, { settings.useProxies.toggle() }) { word(settings.useProxies ? R.preview_proxy : R.preview_original, settings.useProxies) }
                        mode(nil, { settings.fullMotionBlur.toggle() }) { word(settings.fullMotionBlur ? R.preview_full_blur : R.preview_fast_blur, settings.fullMotionBlur) }
                        PreRenderCell(state: state)
                    }
                    .frame(maxWidth: .infinity, minHeight: 36, maxHeight: tight ? 36 : .infinity)
                    zoom
                }
                .frame(minHeight: space.size.height)
            }
            .scrollDisabled(!tight)
        }
        .frame(width: 55).tall()
        .modifier(RailLook(flat: rail))
    }

    private var zoom: some View {
        VStack(spacing: 0) {
            Press(tr(R.a11y_zoom_in), action: { state.zoomStep(up: true) }) { Image(systemName: "plus").font(.system(size: 11, weight: .bold)).foregroundStyle(.white).fill() }
            label("\(Int(state.canvasZoom * 100))%", 10, .white).monospacedDigit().lineLimit(1).frame(height: 20)
            Press(tr(R.a11y_zoom_out), action: { state.zoomStep(up: false) }) { Image(systemName: "minus").font(.system(size: 11, weight: .bold)).foregroundStyle(.white).fill() }
        }
        .frame(height: 117).background(Am.PanelInset, in: RoundedRectangle(cornerRadius: 14, style: .continuous)).padding(5)
    }

    private func word(_ id: Int32, _ on: Bool) -> some View {
        label(tr(id), 10, on ? Am.Accent : .white).lineLimit(2).multilineTextAlignment(.center).minimumScaleFactor(0.8)
    }

    private func mode<Inside: View>(_ name: Int32?, enabled: Bool = true, dim: Double = 0.35, _ action: @escaping () -> Void, @ViewBuilder _ inside: @escaping () -> Inside) -> some View {
        Press(name.map { tr($0) }, enabled: enabled, dim: dim, action: action) { inside().fill() }
    }
}

private struct PreRenderCell: View {
    let state: EditorState
    @Environment(\.editorScope) private var scope

    var body: some View {
        let status = PreviewCache.shared.preRender(state: state, resources: (ClockKt.live(flow: state.engine.mediaRevision) as? KotlinLong)?.int64Value ?? 0)
        let running = status == .rendering
        Press(tr(running ? R.preview_cache_cancel_render : R.prerender), long: { remove(status) }, action: {
            switch status {
            case .rendering: PreviewCache.shared.cancel()
            case .ready: PreviewCache.shared.pause()
            case .outdated: PreviewCache.shared.forget()
            default: PreviewCache.shared.render(state: state, context: Desk.shared.context, scope: scope ?? ClockKt.screenScope())
            }
        }) {
            label(running ? "\(Int((PreviewCache.shared.progress * 100).rounded()))%" : tr(R.prerender), 10, running || status == .ready ? Am.Accent : status == .outdated ? Am.Warning : .white)
                .lineLimit(2).multilineTextAlignment(.center).minimumScaleFactor(0.7).padding(.horizontal, 3).fill()
        }
        .accessibilityValue(status == .ready ? tr(R.preview_cache_state_ready) : status == .outdated ? tr(R.preview_cache_state_outdated) : "")
    }

    private func remove(_ status: PreviewCache.PreRender) {
        guard status == .ready else { return }
        PreviewCache.shared.remove()
        toast(tr(R.preview_cache_removed))
    }
}
