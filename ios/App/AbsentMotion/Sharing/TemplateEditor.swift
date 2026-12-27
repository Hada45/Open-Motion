import AmApp
import SwiftUI

private final class TemplateSurface: UIView {
    private let picture = MetalView()
    private let host: TemplateHost
    private var started = false

    init(_ host: TemplateHost) {
        self.host = host
        super.init(frame: .zero)
        clipsToBounds = true
        backgroundColor = UIColor(Am.PreviewBg)
        addSubview(picture)
    }

    required init?(coder: NSCoder) { nil }

    override func layoutSubviews() {
        super.layoutSubviews()
        picture.frame = bounds
        let scale = window?.screen.scale ?? UIScreen.main.scale
        guard bounds.width > 0, bounds.height > 0 else { return }
        picture.metal.contentsScale = scale
        picture.metal.drawableSize = CGSize(width: bounds.width * scale, height: bounds.height * scale)
        if !started {
            started = true
            host.start(layer: Int64(Int(bitPattern: Unmanaged.passUnretained(picture.metal).toOpaque())))
        }
        host.attach(width: Int32(bounds.width * scale), height: Int32(bounds.height * scale))
    }
}

private struct TemplatePicture: UIViewRepresentable {
    let host: TemplateHost
    func makeUIView(context: Context) -> UIView { TemplateSurface(host) }
    func updateUIView(_ view: UIView, context: Context) {}
}

struct TemplateEditor: View {
    let id: String
    let app: IosAppState
    var into: EditorState?
    let close: () -> Void

    var body: some View {
        Hosted(make: { TemplateHost(app: app, id: id, into: into) }, start: { $0.load() }, stop: { $0.stop() }) { host in
            if host.template_ == nil {
                Am.TopBar.ignoresSafeArea().contentShape(Rectangle()).onTapGesture {}.onChange(of: host.failed) { _, failed in if failed { close() } }
            } else { TemplateBody(host: host, close: close) }
        }
        .darkPage()
    }
}

private struct TemplateBody: View {
    let host: TemplateHost
    let close: () -> Void
    @Environment(\.scenePhase) private var phase
    private let round = RoundedRectangle(cornerRadius: 12, style: .continuous)

    var body: some View {
        GeometryReader { space in
            let wide = space.size.width >= 720 && space.size.width > space.size.height
            VStack(spacing: 0) {
                Color.clear.frame(height: 16)
                bar
                Color.clear.frame(height: 16)
                if wide {
                    HStack(spacing: 0) {
                        preview.frame(width: space.size.width * 0.6).frame(maxHeight: .infinity)
                        ScrollView { controls(wide: true) }.frame(maxWidth: .infinity)
                    }
                } else {
                    preview.frame(maxWidth: .infinity, maxHeight: .infinity)
                    controls(wide: false)
                }
            }
            .frame(maxWidth: .infinity)
        }
        .background(Am.TopBar.ignoresSafeArea())
        .contentShape(Rectangle()).onTapGesture {}
        .modifier(SwipeBack { host.back(close: close) })
        .onChange(of: phase) { _, now in if now != .active { host.pause() } }
        .layer(host.asking == 1) {
            ask(R.template_leave_title, R.template_leave_body, R.template_keep_editing, R.template_exit) { host.asking = 0; close() }
        }
        .layer(host.asking == 2) {
            ask(R.template_finish_title, R.template_finish_body, R.template_keep_editing_template, R.template_go_to_timeline) { host.proceed() }
        }
        .layer(host.frozen) {
            AppDialog(cancel: { host.frozen = false }, fill: Am.Field, title: { label(tr(R.video_frozen), 19, Am.OnDark, .semibold) }, content: { label(tr(R.your_video_ended_early_so_its), 15, Am.OnDark) }, buttons: {
                DialogPill(tr(R.ok)) { host.frozen = false }
            })
        }
    }

    private func ask(_ title: Int32, _ body: Int32, _ stay: Int32, _ go: Int32, _ leave: @escaping () -> Void) -> some View {
        AppDialog(cancel: { host.asking = 0 }, fill: Am.Field, title: { label(tr(title), 19, Am.OnDark, .semibold) }, content: { label(tr(body), 15, Am.OnDark) }, buttons: {
            DialogPill(tr(stay), primary: false, editor: true) { host.asking = 0 }
            DialogPill(tr(go), action: leave)
        })
    }

    private var bar: some View {
        let clip = host.trimming != nil
        return ZStack {
            label(tr(clip ? R.template_drag_to_select : R.template_use_title), 22, Am.OnDark, .bold).lineLimit(1).minimumScaleFactor(0.5).padding(.horizontal, 92)
            HStack(spacing: 0) {
                Press(tr(clip ? R.action_close : R.home_back), action: { host.back(close: close) }) { Icon(clip ? HomeIcons.shared.Close : ExportIcons.shared.Back, 24).box(48) }
                Spacer()
                Press(action: { if clip { host.finishTrim() } else { host.next() } }) { label(tr(clip ? R.done : R.template_next), 18, Am.Accent).lineLimit(1).padding(.horizontal, 16).frame(height: 48) }
            }
        }
        .frame(height: 48)
    }

    private var preview: some View {
        ZStack {
            TemplatePicture(host: host)
            if host.trimming == nil && !host.playing {
                ZStack { Circle().fill(Color.black.opacity(0.4)); Icon(ChromeIcons.shared.Play, 32, .white) }.box(56).accessibilityHidden(true)
            }
        }
        .clipShape(round).contentShape(round)
        .onTapGesture { host.toggle() }
        .accessibilityElement().accessibilityLabel(tr(R.template_play)).accessibilityAddTraits(.isButton)
        .overlay(alignment: .bottom) { hint }
        .padding(.horizontal, 16)
    }

    @ViewBuilder private var hint: some View {
        if host.hintText != 0 {
            HStack(spacing: 0) {
                label(tr(host.hintText), 15, Am.OnDark).fixedSize(horizontal: false, vertical: true).padding(.leading, 16)
                DialogPill(tr(R.ok)) { host.hintDone() }.fixedSize().padding(6)
            }
            .background(Am.Field, in: round).padding(12)
        }
    }

    @ViewBuilder private func controls(wide: Bool) -> some View {
        VStack(spacing: 0) {
            Color.clear.frame(height: 12)
            if host.trimming != nil { trimControls(wide: wide) } else { slotControls }
        }
    }

    private var slotControls: some View {
        let total = CGFloat(host.total)
        return VStack(spacing: 0) {
            Group {
                TemplateTrack(name: host.timecode(ms: host.pos), progress: CGFloat(host.time) / total, lit: host.selected.map { (CGFloat($0.start) / total, CGFloat($0.end) / total) }, window: false) { host.seek(fraction: Float($0)) }
                HStack(spacing: 0) {
                    label(host.timecode(ms: host.pos), 13, Am.OnDarkDim).wide(.leading)
                    label(host.timecode(ms: host.total), 13, Am.OnDarkDim)
                }
            }
            .padding(.horizontal, 16).environment(\.layoutDirection, .leftToRight)
            Color.clear.frame(height: 16)
            label(tr(R.media_slots), 18, Am.OnDark, .bold).wide(.leading).padding(.horizontal, 16)
            Color.clear.frame(height: 12)
            ScrollView(.horizontal, showsIndicators: false) {
                LazyHStack(spacing: 12) { ForEach(host.slots, id: \.uri) { SlotCell(host: host, slot: $0) } }.padding(.horizontal, 16)
            }
            .frame(height: 96)
            label(tr(host.selected == nil ? R.template_tap_to_pick : R.template_tap_to_swap), 14, Am.OnDarkDim).multilineTextAlignment(.center).wide().padding(.vertical, 12)
        }
    }

    private func trimControls(wide: Bool) -> some View {
        let duration = CGFloat(host.duration), start = CGFloat(host.trimStart), needed = CGFloat(host.needed)
        return VStack(spacing: 0) {
            TemplateTrack(name: host.timecode(ms: host.trimStart), progress: (start + needed / 2) / duration, lit: (start / duration, (start + needed) / duration), window: true) { host.drag(fraction: Float($0)) }
                .padding(.horizontal, 16).environment(\.layoutDirection, .leftToRight)
            label("\(host.timecode(ms: host.trimStart)) - \(host.timecode(ms: host.trimStart + host.needed))", 14, Am.OnDarkDim).multilineTextAlignment(.center).wide().padding(.vertical, 12)
            if !wide { Color.clear.frame(height: 166) }
        }
    }
}

private struct TemplateTrack: View {
    let name: String
    let progress: CGFloat
    let lit: (CGFloat, CGFloat)?
    let window: Bool
    let seek: (CGFloat) -> Void

    var body: some View {
        GeometryReader { space in
            let width = max(space.size.width, 1)
            Canvas { c, size in
                c.fill(Path(roundedRect: CGRect(origin: .zero, size: size), cornerRadius: 6), with: .color(Am.Button))
                if let lit {
                    let box = CGRect(x: lit.0 * size.width, y: 0, width: max((lit.1 - lit.0) * size.width, 2), height: size.height)
                    c.fill(Path(roundedRect: box, cornerRadius: 6), with: .color(Am.Accent.opacity(window ? 0.5 : 0.35)))
                }
                if !window { c.stroke(Path { $0.move(to: CGPoint(x: progress * size.width, y: 0)); $0.addLine(to: CGPoint(x: progress * size.width, y: size.height)) }, with: .color(Am.OnDark), lineWidth: 2) }
            }
            .contentShape(Rectangle())
            .gesture(DragGesture(minimumDistance: 6).onChanged { seek(min(max($0.location.x / width, 0), 1)) })
            .simultaneousGesture(SpatialTapGesture().onEnded { seek(min(max($0.location.x / width, 0), 1)) })
        }
        .frame(height: 32)
        .accessibilityElement().accessibilityLabel(name).accessibilityAdjustableAction { direction in
            seek(min(max(progress + (direction == .increment ? 0.05 : -0.05), 0), 1))
        }
    }
}

private struct SlotCell: View {
    let host: TemplateHost
    let slot: Slot
    @State private var shown: UIImage?

    var body: some View {
        let selected = slot === host.selected
        let source = host.sourceOf(slot: slot), video = host.videoOf(slot: slot)
        let round = RoundedRectangle(cornerRadius: 12, style: .continuous)
        ZStack {
            Color.black
            if let shown { Image(uiImage: shown).resizable().scaledToFill() }
            if selected { Circle().fill(Color.black.opacity(0.6)).box(40).overlay { Icon(HomeIcons.shared.Replace, 24, .white) }.accessibilityHidden(true) }
        }
        .box(96).clipShape(round).contentShape(round)
        .overlay { if selected { round.stroke(Am.Accent, lineWidth: 2) } }
        .onTapGesture { host.tap(slot: slot) }
        .accessibilityElement().accessibilityLabel(tr(selected ? R.template_replace : R.template_tap_to_pick)).accessibilityAddTraits(.isButton)
        .overlay(alignment: .topTrailing) {
            Press(tr(R.template_scale), action: { host.scale(slot: slot) }) {
                Circle().fill(Color.black.opacity(0.6)).box(28).overlay { Icon(icon, 20, .white) }.box(44)
            }
        }
        .task(id: "\(source)-\(video)") { shown = try? await host.picture(uri: source, video: video) }
    }

    private var icon: ImageVector {
        switch host.modeOf(slot: slot) {
        case .fill: HomeIcons.shared.CropFill
        case .fit: HomeIcons.shared.CropFit
        default: HomeIcons.shared.CropStretch
        }
    }
}
