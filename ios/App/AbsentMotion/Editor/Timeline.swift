import AmApp
import SwiftUI

struct TimelineStrip: UIViewRepresentable {
    let host: TimelineHost
    var covered: CGFloat = 0
    @Environment(\.wide) private var wide
    @Environment(\.rail) private var rail

    func makeUIView(context: Context) -> TimelineSurface { TimelineSurface(host) }
    func updateUIView(_ view: TimelineSurface, context: Context) { view.covered = covered; view.shape(wide: wide, rail: rail) }
}

final class TimelineSurface: DrawnView {
    let host: TimelineHost
    var covered: CGFloat = 0
    private var wide = false, rail = false

    init(_ host: TimelineHost) {
        self.host = host
        super.init(frame: .zero)
        pointer = host.pointer
        paint = { [host] in host.draw(width: $0.width, height: $0.height) }
        resized = { [weak self] in self?.resize($0) }
        takeWheel()
        wheel = { [host] by, at, keys in
            let zoom = keys.contains(.command) || keys.contains(.control)
            let k = zoom ? 0.02 : CGFloat(host.density) / 18
            host.wheel(dx: Float(-by.x * k), dy: Float(-by.y * k), x: Float(at.x) * host.density, y: Float(at.y) * host.density, zoom: zoom, shift: keys.contains(.shift))
        }
        pinched = { [host] by, at in host.pinch(by: Float(by), x: Float(at.x) * host.density) }
        addGestureRecognizer(UIHoverGestureRecognizer(target: self, action: #selector(hovered)))
        isAccessibilityElement = false
    }

    required init?(coder: NSCoder) { nil }

    @objc private func hovered(_ g: UIHoverGestureRecognizer) {
        let at = g.location(in: self), k = CGFloat(host.density)
        host.hover(at: g.state == .began || g.state == .changed ? Offset(x: Float(at.x * k), y: Float(at.y * k)) : nil)
    }

    func shape(wide: Bool, rail: Bool) {
        guard wide != self.wide || rail != self.rail else { return }
        self.wide = wide
        self.rail = rail
        resize(bounds.size)
        setNeedsDisplay()
    }

    private func resize(_ size: CGSize) {
        guard size.width > 0, size.height > 0 else { return }
        host.resize(width: size.width, height: size.height, wide: wide, rail: rail)
    }

    private var spots: [String: TimelineSpotElement] = [:]

    override var accessibilityElements: [Any]? {
        get {
            let scale = CGFloat(host.density), open = CGRect(x: 0, y: 0, width: bounds.width, height: max(bounds.height - covered, 0))
            let before = spots
            spots = [:]
            return host.spots().compactMap { spot in
                let r = spot.rect.cg, seen = CGRect(x: r.minX / scale, y: r.minY / scale, width: r.width / scale, height: r.height / scale).intersection(open)
                guard !seen.isEmpty else { return nil }
                let key = "\(spot.row) \(spot.layer?.id ?? -1)"
                let item = before[key] ?? TimelineSpotElement(accessibilityContainer: self)
                spots[key] = item
                item.accessibilityFrameInContainerSpace = seen
                item.accessibilityLabel = spot.name
                item.accessibilityTraits = spot.chosen ? [.button, .selected] : .button
                let notes = [spot.hidden ? tr(R.a11y_layer_hidden) : nil, spot.lock == "all" ? tr(R.a11y_layer_locked) : spot.lock != nil ? tr(R.a11y_layer_timing_locked) : nil].compactMap { $0 }
                item.accessibilityValue = notes.isEmpty ? nil : notes.joined(separator: ", ")
                item.choose = { [host] in host.choose(spot: spot) }
                if !host.state.lookOnly {
                    item.accessibilityCustomActions = [
                        UIAccessibilityCustomAction(name: tr(spot.hidden ? R.a11y_show_layer : R.a11y_hide_layer)) { [host] _ in host.hide(spot: spot); return true },
                        UIAccessibilityCustomAction(name: tr(spot.lock == nil ? R.layer_lock : R.layer_unlock)) { [host] _ in host.lock(spot: spot); return true },
                    ]
                }
                return item
            }
        }
        set {}
    }
}

private final class TimelineSpotElement: UIAccessibilityElement {
    var choose: () -> Void = {}
    override func accessibilityActivate() -> Bool { choose(); return true }
}

struct Timeline: View {
    let state: EditorState
    let covered: CGFloat
    @State private var once: Once<TimelineHost>
    private var host: TimelineHost { once.value }
    @State private var frame = CGRect.zero

    init(state: EditorState, covered: CGFloat = 0) {
        self.state = state
        self.covered = covered
        _once = State(initialValue: Once { TimelineHost(state: state, density: Float(UIScreen.main.scale), dropFocus: { Focus.drop() }) })
    }

    var body: some View {
        TimelineStrip(host: host, covered: covered)
            .background(GeometryReader { space in Color.clear.onChange(of: space.frame(in: .global), initial: true) { _, now in frame = now } })
            .onGeometryChange(for: CGPoint.self) { $0.frame(in: .named(DeskEditor.space)).origin } action: { host.moved(x: Float($0.x) * host.density, y: Float($0.y) * host.density) }
            .overlay(alignment: .top) { TimingStrip(host: host) }
            .layer(host.view.lockMenu) { menu in LockMenu(host: host, ids: Array(menu.first as? Set<KotlinLong> ?? []), at: spot(menu.second as? Offset)) }
            .layer(host.view.markEdit) { t in MarkSheet(host: host, t: t.int32Value).id(t) }
            .modifier(TimelineMenus(host: host, spot: spot))
            .tutorialRegion("ruler") { [points(KRect(left: 0, top: 0, right: Float(host.view.size.width), bottom: host.view.rulerH))] }
            .tutorialRegion("clip") { host.view.clipRows(media: false).map(points) }
            .tutorialRegion("clip_media") { host.view.clipRows(media: true).map(points) }
            .onAppear { host.start(); KeyView.escape = { [weak host] in host?.escape() ?? false } }
            .onDisappear { host.stop() }
            .onChange(of: "\(state.selectedId?.int64Value ?? 0) \(state.revealCount)", initial: true) { host.reveal() }
            .environment(\.layoutDirection, .leftToRight)
    }

    private func points(_ r: KRect) -> CGRect {
        let scale = CGFloat(host.density)
        return CGRect(x: CGFloat(r.left) / scale, y: CGFloat(r.top) / scale, width: CGFloat(r.right - r.left) / scale, height: CGFloat(r.bottom - r.top) / scale)
    }

    private func spot(_ at: Offset?) -> CGRect {
        let scale = CGFloat(host.density), p = at?.point ?? .zero
        return CGRect(x: frame.minX + p.x / scale, y: frame.minY + p.y / scale, width: 1, height: 1)
    }
}

private struct TimingStrip: View {
    let host: TimelineHost

    var body: some View {
        let cells = host.timing()
        if cells.count == 6 {
            HStack(spacing: 0) {
                ForEach(0..<3, id: \.self) { column in
                    VStack(alignment: .leading, spacing: 0) {
                        ForEach(0..<2, id: \.self) { line in
                            let cell = cells[line * 3 + column]
                            HStack(spacing: 8) {
                                label(cell.first as? String ?? "", 12, Am.OnDarkDim)
                                label(cell.second as? String ?? "", 12, Am.OnDark).monospacedDigit()
                            }
                            .lineLimit(1).minimumScaleFactor(0.7)
                        }
                    }
                    .wide()
                }
            }
            .padding(.horizontal, 12).frame(height: CGFloat(host.view.rulerH / host.density)).background(Am.TimelineBg)
        }
    }
}

private struct LockMenu: View {
    let host: TimelineHost
    let ids: [KotlinLong]
    let at: CGRect

    var body: some View {
        let locks = Set(ids.map { host.state.scene.layer(id: $0.int64Value)?.node.get(attr: "lock") ?? "" })
        let choices: [(String?, Int32)] = [("all", R.layer_lock), ("timing", R.layer_lock_timing), (nil, R.layer_unlock)]
        Popup(at: at, close: { host.view.lockMenu = nil }) {
            ForEach(0..<3, id: \.self) { i in
                PopupItem(tr(choices[i].1), checked: locks.count == 1 && locks.first == (choices[i].0 ?? "")) { host.pickLock(lock: choices[i].0) }
            }
        }
    }
}

private struct MarkSheet: View {
    let host: TimelineHost
    let t: Int32
    @State private var name = ""
    @State private var colour: String?
    @FocusState private var focused: Bool

    var body: some View {
        AppDialog(cancel: close, title: { Text(verbatim: tr(R.timeline_marker)) }) {
            VStack(alignment: .leading, spacing: 16) {
                DialogField(text: $name, hint: tr(R.timeline_marker_name), limit: 40, done: save).focused($focused)
                HStack(spacing: 10) {
                    ForEach([nil] + host.colours().map(Optional.some), id: \.self) { choice in
                        Button { colour = choice } label: {
                            Circle().fill(Color(argb: host.markColour(colour: choice))).frame(width: 30, height: 30)
                                .overlay(Circle().strokeBorder(choice == colour ? Am.Navy : Am.Navy.opacity(0.2), lineWidth: choice == colour ? 3 : 1))
                        }
                        .accessibilityLabel(UIColor(Color(argb: host.markColour(colour: choice))).accessibilityName).accessibilityAddTraits(choice == colour ? .isSelected : [])
                    }
                }
            }
        } buttons: {
            DialogPill(tr(R.delete), primary: false, editor: true) { host.dropMark(t: t) }
            DialogPill(tr(R.ok), action: save)
        }
        .onAppear {
            guard let mark = host.mark(t: t) else { return close() }
            name = mark.name
            colour = mark.colour
            focused = true
        }
    }

    private func close() { host.view.markEdit = nil }
    private func save() { host.saveMark(t: t, name: name, colour: colour) }
}
