import AmApp
import SwiftUI

final class MetalView: UIView {
    override class var layerClass: AnyClass { CAMetalLayer.self }
    var metal: CAMetalLayer { layer as! CAMetalLayer }

    override init(frame: CGRect) {
        super.init(frame: frame)
        metal.device = MTLCreateSystemDefaultDevice()
        metal.pixelFormat = .bgra8Unorm
        metal.framebufferOnly = false
        metal.isOpaque = true
        metal.contentsGravity = .resizeAspect
        isUserInteractionEnabled = false
    }

    required init?(coder: NSCoder) { nil }
}

final class PreviewSurface: UIView {
    let host: PreviewHost
    private let picture = MetalView()
    private let still = CALayer()
    private let drawn = DrawnView()
    private var reserve: CGFloat = 0, wide = false, started = false
    private var place = CGRect.zero
    private static weak var latest: PreviewSurface?
    private static var left: (picture: UIView, of: CGRect, whole: CGRect)?

    init(_ host: PreviewHost) {
        self.host = host
        super.init(frame: .zero)
        clipsToBounds = true
        backgroundColor = UIColor(argb: AmApp.Am.shared.PreviewBg.argb)
        addSubview(picture)
        still.isHidden = true
        still.actions = ["contents": NSNull(), "bounds": NSNull(), "position": NSNull(), "hidden": NSNull()]
        layer.addSublayer(still)
        addSubview(drawn)
        drawn.pointer = host.pointer
        drawn.touching = { [host] in host.touching = $0 }
        drawn.paint = { [host] in host.draw(width: $0.width, height: $0.height) }
        drawn.takeWheel()
        drawn.wheel = { [host] by, at, keys in
            if keys.contains(.command) || keys.contains(.control) || keys.contains(.alternate) { host.glideZoom(amount: by.y * 0.01, x: at.x, y: at.y) } else { host.pan(dx: by.x, dy: by.y) }
        }
        drawn.pinched = { [host] by, at in host.zoom(factor: by, x: at.x, y: at.y) }
    }

    required init?(coder: NSCoder) { nil }

    func shape(reserve: CGFloat, wide: Bool) {
        guard reserve != self.reserve || wide != self.wide else { return }
        self.reserve = reserve
        self.wide = wide
        setNeedsLayout()
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        picture.frame = bounds
        drawn.frame = bounds
        guard bounds.width > 0, bounds.height > 0 else { return }
        host.resize(width: bounds.width, height: bounds.height, reserve: reserve, wide: wide)
        place = convert(bounds, to: nil)
        guard !started else { return }
        started = true
        Self.latest = self
        host.start(layer: Int64(Int(bitPattern: Unmanaged.passUnretained(picture.metal).toOpaque())))
        follow()
        keepOld()
    }

    private var whole: CGRect {
        let density = CGFloat(host.density), k = CGFloat(host.model.scale) / density
        return CGRect(x: CGFloat(host.model.dx) / density, y: CGFloat(host.model.dy) / density, width: CGFloat(host.state.scene.width) * k, height: CGFloat(host.state.scene.height) * k)
    }

    static func leave(_ window: UIWindow) {
        left = nil
        guard let old = latest, old.host.arrived else { return }
        let whole = old.whole, part = whole.intersection(CGRect(origin: .zero, size: old.place.size))
        guard !part.isEmpty, let picture = window.resizableSnapshotView(from: part.offsetBy(dx: old.place.minX, dy: old.place.minY), afterScreenUpdates: false, withCapInsets: .zero) else { return }
        left = (picture, part, whole)
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.5) { left = nil }
    }

    private func keepOld() {
        guard let (picture, part, old) = Self.left, old.width > 0 else { return }
        Self.left = nil
        let now = whole, k = now.width / old.width
        picture.frame = CGRect(x: now.minX + (part.minX - old.minX) * k, y: now.minY + (part.minY - old.minY) * k, width: part.width * k, height: part.height * k)
        insertSubview(picture, aboveSubview: self.picture)
        uncover(picture)
    }

    private func uncover(_ picture: UIView) {
        watching { if host.arrived { UIView.animate(withDuration: 0.12) { picture.alpha = 0 } completion: { _ in picture.removeFromSuperview() } } } changed: { [weak self, weak picture] in if let self, let picture, !self.host.arrived || picture.alpha > 0 { self.uncover(picture) } }
    }

    private func follow() {
        watching {
            let now = host.cached()
            still.isHidden = now == nil
            guard let now else { still.contents = nil; return }
            still.backgroundColor = backgroundColor?.cgColor
            still.frame = CGRect(x: now.x, y: now.y, width: now.width, height: now.height)
            still.contents = now.image.cgImage
        } changed: { [weak self] in if self?.started == true { self?.follow() } }
    }

    func stop() {
        started = false
        host.stop()
    }
}

struct ScreenFade: UIViewRepresentable {
    let screen: Int

    final class Cover: UIView {
        private var screen: Int?

        func show(_ next: Int) {
            guard screen != next else { return }
            let first = screen == nil
            screen = next
            guard !first, let window, let old = window.snapshotView(afterScreenUpdates: false) else { return }
            PreviewSurface.leave(window)
            subviews.forEach { $0.removeFromSuperview() }
            old.frame = convert(window.bounds, from: window)
            addSubview(old)
            UIView.animate(withDuration: 0.26, delay: 0.04, options: .curveEaseInOut) { old.alpha = 0 } completion: { _ in old.removeFromSuperview() }
        }
    }

    func makeUIView(context: Context) -> Cover {
        let cover = Cover()
        cover.isUserInteractionEnabled = false
        return cover
    }

    func updateUIView(_ view: Cover, context: Context) { view.show(screen) }
}

private struct PreviewPicture: UIViewRepresentable {
    let host: PreviewHost
    let reserve: CGFloat
    @Environment(\.wide) private var wide

    func makeUIView(context: Context) -> PreviewSurface { PreviewSurface(host) }
    func updateUIView(_ view: PreviewSurface, context: Context) { view.shape(reserve: reserve, wide: wide) }
    static func dismantleUIView(_ view: PreviewSurface, coordinator: ()) { view.stop() }
}

private extension SpaceView {
    static func of(_ yaw: Float = 32, _ pitch: Float = 22, _ distance: Float = 1.6) -> SpaceView { SpaceView(yaw: yaw, pitch: pitch, distance: distance, panX: 0, panY: 0, panZ: 0) }
}

struct Preview: View {
    let state: EditorState
    var reserve: CGFloat = 0
    @State private var once: Once<PreviewHost>
    private var host: PreviewHost { once.value }
    @Environment(\.wide) private var wide

    init(state: EditorState, reserve: CGFloat = 0) {
        self.state = state
        self.reserve = reserve
        _once = State(initialValue: Once { PreviewHost(state: state, density: Float(UIScreen.main.scale), dropFocus: { Focus.drop() }) })
    }

    var body: some View {
        let typing = state.livePanel == .edittext
        ZStack {
            PreviewPicture(host: host, reserve: reserve)
            if host.loading { ZStack { Am.PreviewBg; Spinner(size: 28) }.transition(.opacity) }
            if state.countInRemaining > 0 { label("\(state.countInRemaining)", 96, .white, .bold).shadow(color: .black, radius: 4, x: 1, y: 1).allowsHitTesting(false) }
            if host.model.hint { SwipeHint(text: host.model.hintLabel).transition(.opacity.combined(with: .scale(scale: 0.96))) }
            ColliderDots(host: host)
            if state.eyedropper != nil { Drawing(pointer: host.pickerPointer) { [host] in host.drawPicker(scope: $0) }.accessibilityHidden(true) }
        }
        .overlay(alignment: .topLeading) {
            if state.drawing == nil { if state.spaceView != nil { VStack(alignment: .leading, spacing: 0) { SpaceHud(state: state); SpaceTools(state: state) } } else { ZoomHud(state: state) } }
        }
        .overlay(alignment: .top) { if state.drawing == nil && !typing { PreviewNotes(host: host) } }
        .overlay(alignment: .topTrailing) { if state.drawing == nil && !typing && host.cachedPlaying { CachedBadge() } }
        .overlay(alignment: .bottomTrailing) { if state.cameraTip && !wide { CameraTip(state: state).transition(.opacity) } }
        .animation(.enter, value: host.model.hint)
        .animation(.enter, value: host.loading)
        .environment(\.layoutDirection, .leftToRight)
        .clipped()
        .accessibilityElement(children: .contain)
    }
}

enum Focus {
    static func drop() { UIApplication.shared.sendAction(#selector(UIResponder.resignFirstResponder), to: nil, from: nil, for: nil) }
}

private struct SwipeHint: View {
    let text: String

    var body: some View {
        ZStack {
            Drawing { $0.drawSwipeArrows() }
            VStack(spacing: 2) {
                label(tr(R.drag_to_adjust), 11, .white)
                label(text, 15, Am.Accent, .bold)
            }
            .lineLimit(1)
        }
        .frame(width: 175, height: 110).darkGlass(RoundedRectangle(cornerRadius: 20, style: .continuous)).allowsHitTesting(false)
    }
}

private struct SpaceBar<Tools: View>: View {
    @ViewBuilder let tools: () -> Tools

    var body: some View {
        ViewThatFits(in: .horizontal) {
            row
            ScrollView(.horizontal, showsIndicators: false) { row }
        }
        .fixedSize(horizontal: false, vertical: true).darkGlass(Capsule())
    }

    private var row: some View { HStack(spacing: 0, content: tools).padding(.horizontal, 6) }
}

private struct SpaceHud: View {
    let state: EditorState

    var body: some View {
        SpaceBar {
            view(R.preview_3d_front, SpaceView.of(0, 0))
            view(R.preview_3d_top, SpaceView.of(0, 84, 1.85))
            view(R.preview_3d_side, SpaceView.of(90, 0))
            view(R.crop_reset, SpaceView.of())
            BarButton(ChromeIcons.shared.Close, tr(R.action_close), width: 36, height: 36, size: CGSize(width: 18, height: 18), tint: .white) { state.toggleSpaceView() }
        }
        .padding(8)
    }

    private func view(_ name: Int32, _ to: SpaceView) -> some View {
        Press(tr(name), action: { state.turnSpace { _ in to } }) {
            label(tr(name), 12, state.spaceView == to ? Am.Accent : .white).lineLimit(1).padding(.horizontal, 8).frame(height: 36)
        }
    }
}

private struct SpaceTools: View {
    let state: EditorState

    var body: some View {
        SpaceBar {
            tool(PanelIcons.shared.TabMove, R.a11y_tab_move, .move)
            tool(PanelIcons.shared.TabRotate, R.a11y_tab_rotate, .turn)
            tool(PanelIcons.shared.TabSize, R.panel_size, .size)
            button(PanelIcons.shared.Magnet, R.preview_3d_snap, on: state.settings.spaceSnap) { state.settings.spaceSnap.toggle() }
            button(PanelIcons.shared.Floor, R.preview_3d_floor, enabled: state.standsInSpace) { Task { try? await state.placeOnFloor() } }
            button(PanelIcons.shared.Camera, R.preview_3d_from_camera, enabled: state.hasSpaceCamera) { state.seeFromCamera() }
            label(state.spaceDragText ?? "", 12, .white).lineLimit(1).frame(width: 64)
        }
        .padding(.horizontal, 8)
    }

    private func tool(_ icon: ImageVector, _ name: Int32, _ tool: SpaceTool) -> some View {
        button(icon, name, on: state.spaceTool == tool) { state.spaceTool = tool }
    }

    private func button(_ icon: ImageVector, _ name: Int32, on: Bool = false, enabled: Bool = true, _ action: @escaping () -> Void) -> some View {
        BarButton(icon, tr(name), width: 36, height: 36, enabled: enabled, size: CGSize(width: 18, height: 18), tint: on ? Am.Accent : .white, action: action)
    }
}

private struct ZoomHud: View {
    let state: EditorState
    @State private var shown = 0.0

    var body: some View {
        let chosen = state.selectedId != nil || !MultiSelect.shared.ids.isEmpty
        VStack(spacing: 0) {
            Press(chosen ? tr(R.camerapanel_zoom) : nil, enabled: chosen, action: { state.panZoomMode.toggle() }) {
                Drawing { $0.drawCanvasZoom(on: state.panZoomMode, guide: !chosen) }.box(28).box(40)
            }
            .opacity(chosen ? 1 : shown * 2.8).allowsHitTesting(chosen).accessibilityHidden(!chosen)
            label("\(Int(state.canvasZoom * 100))%", 12, Am.Caption.opacity(0.6), .bold).lineLimit(1).shadow(color: .black.opacity(0.5), radius: 1.5).opacity(shown).allowsHitTesting(false).accessibilityHidden(true)
        }
        .frame(width: 50).padding(.leading, 10).padding(.top, 10)
        .onChange(of: state.zoomShown) {
            shown = 1
            withAnimation(.linear(duration: 2).delay(0.1)) { shown = 0 }
        }
    }
}

private struct PreviewNotes: View {
    let host: PreviewHost

    var body: some View {
        let rendering = PreviewCache.shared.phase == .rendering
        ZStack {
            if host.stale && !rendering {
                note {
                    label(tr(R.prerender_outdated), 13, Am.OnDark).lineLimit(2).wide(.leading)
                    DialogPill(tr(R.prerender_again), editor: true) { host.hideStale(); host.preRender() }
                }
            }
            if rendering {
                note {
                    VStack(alignment: .leading, spacing: 6) {
                        label(tr(R.prerender_progress, Int32((PreviewCache.shared.progress * 100).rounded())), 13, Am.OnDark).lineLimit(1).monospacedDigit()
                        ProgressLine(value: Double(PreviewCache.shared.progress))
                    }
                    .wide(.leading)
                    DialogPill(tr(R.cancel), primary: false, editor: true) { PreviewCache.shared.cancel() }
                }
            }
        }
        .padding(.top, 10).padding(.horizontal, 16)
        .animation(.enter, value: rendering)
        .animation(.enter, value: host.stale)
    }

    private func note<Inside: View>(@ViewBuilder _ inside: () -> Inside) -> some View {
        HStack(spacing: 8, content: inside).padding(EdgeInsets(top: 6, leading: 14, bottom: 6, trailing: 6)).frame(maxWidth: 300)
            .darkGlass(RoundedRectangle(cornerRadius: 20, style: .continuous)).transition(.move(edge: .top).combined(with: .opacity))
    }
}

private struct CachedBadge: View {
    var body: some View {
        HStack(spacing: 5) {
            Circle().fill(Am.Accent).box(6)
            label(tr(R.prerender_playing), 11, Am.OnDark).lineLimit(1)
        }
        .padding(.horizontal, 10).padding(.vertical, 5).darkGlass(Capsule()).padding(10).allowsHitTesting(false)
    }
}

private struct CameraTip: View {
    let state: EditorState

    var body: some View {
        VStack(alignment: .trailing, spacing: 0) {
            VStack(spacing: 6) {
                HStack(spacing: 8) {
                    Icon(ChromeIcons.shared.PreviewMode, width: 16, height: 24)
                    label("›", 18, Am.OnDarkDim)
                    Icon(ChromeIcons.shared.PreviewCamera, width: 13, height: 24, Am.Accent)
                }
                label(tr(R.camera_tip), 13, Am.OnDark).multilineTextAlignment(.center)
            }
            .padding(.horizontal, 14).padding(.vertical, 10).wide().darkGlass(RoundedRectangle(cornerRadius: 20, style: .continuous))
        }
        .frame(width: 236).padding(.trailing, 6).padding(.bottom, 8)
        .onTapGesture { state.cameraTip = false }
        .task(id: state.previewPanelOpen) {
            if !state.previewPanelOpen { try? await Task.sleep(for: .seconds(8)) }
            if !Task.isCancelled { state.cameraTip = false }
        }
    }
}

private struct ColliderDots: View {
    let host: PreviewHost
    @State private var start: CGPoint?

    var body: some View {
        let scale = CGFloat(host.density)
        ZStack(alignment: .topLeading) {
            Color.clear.allowsHitTesting(false)
            ForEach(host.colliders().map(\.intValue), id: \.self) { index in
                let corners = host.corners(index: Int32(index))
                ForEach(corners.indices, id: \.self) { corner in
                    let at = CGPoint(x: corners[corner].point.x / scale, y: corners[corner].point.y / scale)
                    Circle().fill(Am.Gold).box(8).padding(1.5).background(.black.opacity(0.55), in: Circle()).box(28).contentShape(Rectangle())
                        .gesture(DragGesture(minimumDistance: 4).onChanged { g in
                            let from = start ?? at
                            start = from
                            host.drag(index: Int32(index), corner: Int32(corner), x: from.x + g.translation.width, y: from.y + g.translation.height)
                        }.onEnded { _ in start = nil; host.dropped() })
                        .position(at)
                }
            }
        }
    }
}
