import AmApp
import SwiftUI

extension Color {
    var argb: Int32 { UIColor(self).argb }
}

extension View {
    func at(_ x: CGFloat, _ y: CGFloat, _ w: CGFloat, _ h: CGFloat) -> some View { frame(width: px(w), height: px(h)).offset(x: px(x), y: px(y)) }

    func keyframeMark(_ keyed: Bool?) -> some View {
        overlay(alignment: .topLeading) {
            if let keyed {
                Canvas { c, _ in
                    let r: CGFloat = 2.2, y = 2.5 + r
                    for i in 0..<2 {
                        let x = 3 + r + CGFloat(i) * r * 1.35
                        c.fill(Path { $0.move(to: CGPoint(x: x, y: y - r)); $0.addLine(to: CGPoint(x: x + r, y: y)); $0.addLine(to: CGPoint(x: x, y: y + r)); $0.addLine(to: CGPoint(x: x - r, y: y)); $0.closeSubpath() }, with: .color(keyed ? Am.Accent : Am.Caption))
                    }
                }
                .allowsHitTesting(false)
            }
        }
    }
}

struct ColourSwatch: View {
    let argb: Int32
    var size: CGFloat = 28
    var round = false
    var action: (() -> Void)?

    init(_ argb: Int32, _ size: CGFloat = 28, round: Bool = false, action: (() -> Void)? = nil) {
        self.argb = argb
        self.size = size
        self.round = round
        self.action = action
    }

    var body: some View {
        let picture = Drawing { $0.drawColourSwatch(argb: argb, round: round) }.box(size).allowsHitTesting(false)
        if let action { Press(ColorFillPanelKt.colourText(argb: argb, separator: " "), action: action) { picture } } else { picture }
    }
}

struct EndGlyph: View {
    let style: String
    var tint: Color
    var size: CGFloat = 30

    init(_ style: String, _ tint: Color, _ size: CGFloat = 30) {
        self.style = style
        self.tint = tint
        self.size = size
    }

    var body: some View { Drawing { $0.drawEndGlyph(style: style, tint: tint.argb) }.box(size).allowsHitTesting(false) }
}

struct PropertyLabel: View {
    let text: String
    let active: Bool
    var enabled = true
    let action: () -> Void
    @Environment(\.rail) private var rail

    init(_ text: String, _ active: Bool, enabled: Bool = true, action: @escaping () -> Void) {
        self.text = text
        self.active = active
        self.enabled = enabled
        self.action = action
    }

    var body: some View {
        Press(enabled: enabled, action: action) {
            label(text, rail ? 14 : text.count <= 11 ? 12 : 10, active ? Am.Accent : Am.OnDark).lineLimit(rail ? 1 : 2).lineSpacing(0).multilineTextAlignment(rail ? .leading : .center)
                .minimumScaleFactor(0.6).padding(.horizontal, rail ? 10 : 3).padding(.vertical, 3).fill(rail ? .leading : .center)
                .background(active ? Am.PreviewBg : Am.FieldHi.opacity(0.3)).rounded(4)
        }
        .accessibilityLabel(text).accessibilityAddTraits(active ? .isSelected : [])
    }
}

struct ValueBox: View {
    let text: String
    let chosen: Bool
    let lit: Bool
    let endPadding: CGFloat
    var enabled = true
    var select: () -> Void = {}
    let type: () -> Void

    var body: some View {
        label(text, 14, chosen ? Am.AccentGlow : Am.OnDark).monospacedDigit().lineLimit(1).minimumScaleFactor(0.6).padding(.leading, 2).padding(.trailing, endPadding).fill(.trailing)
            .background(lit ? Am.PreviewBg : Color.black.opacity(0.2)).rounded(4).contentShape(Rectangle()).twoTaps(select: select, type: type).allowsHitTesting(enabled)
            .accessibilityLabel(text)
    }
}

struct EffectRuler: UIViewRepresentable {
    let value: Float
    let step: Float
    let min: Float
    let max: Float
    var enabled = true
    var start: () -> Void = {}
    let change: (Float) -> Void
    var end: () -> Void = {}
    var defaultValue: Float?
    var vibrate = true
    var between = false

    func makeUIView(context: Context) -> EffectRulerView { EffectRulerView() }

    func updateUIView(_ view: EffectRulerView, context: Context) { view.configure(self) }

    static func dismantleUIView(_ view: EffectRulerView, coordinator: ()) { view.stop() }
}

final class EffectRulerView: UIView, UIGestureRecognizerDelegate {
    private let spacing: CGFloat = 5.5
    private var ruler: EffectRuler?
    private var position: CGFloat = 0
    private var lastTick = 0
    private var low = 0
    private var high = 0
    private var ready = false
    private var tracking = false
    private var fine = false
    private var speed: CGFloat = 0
    private var link: CADisplayLink?
    private var lastTap = Date.distantPast
    private var fineFrom: CGFloat = 0
    private var parted: CGFloat?

    init() {
        super.init(frame: .zero)
        backgroundColor = .clear
        isOpaque = false
        contentMode = .redraw
        let pan = UIPanGestureRecognizer(target: self, action: #selector(panned))
        pan.delegate = self
        pan.maximumNumberOfTouches = 1
        let hold = UILongPressGestureRecognizer(target: self, action: #selector(held))
        hold.minimumPressDuration = 0.4
        let tap = UITapGestureRecognizer(target: self, action: #selector(tapped))
        for g in [pan, hold, tap] { addGestureRecognizer(g) }
        isAccessibilityElement = true
        accessibilityTraits = .adjustable
    }

    required init?(coder: NSCoder) { fatalError() }

    private var step: Float { ruler.map { $0.step > 0 ? $0.step : 1 } ?? 1 }

    private func tick(_ value: Float) -> Int {
        let ticks = Double(value / step).rounded()
        return ticks.isNaN ? 0 : Int(min(max(ticks, -1e9), 1e9))
    }

    func configure(_ next: EffectRuler) {
        ruler = next
        low = tick(next.min)
        high = tick(next.max)
        isUserInteractionEnabled = next.enabled
        let external = tick(next.value)
        if next.between {
            if !tracking {
                let at = CGFloat(next.value / step)
                parted = abs(at - CGFloat(external)) > 0.001 ? at : nil
                position = at * spacing
                lastTick = external
                ready = true
            }
        } else if !ready || (!tracking && external != lastTick) {
            position = CGFloat(external) * spacing
            lastTick = external
            ready = true
        }
        if !next.enabled { stop() }
        accessibilityValue = fixed(Float(lastTick) * step, 2)
        setNeedsDisplay()
    }

    override func gestureRecognizerShouldBegin(_ g: UIGestureRecognizer) -> Bool {
        guard let pan = g as? UIPanGestureRecognizer, pan.view === self else { return true }
        let v = pan.velocity(in: self)
        return abs(v.x) > abs(v.y)
    }

    func gestureRecognizer(_ g: UIGestureRecognizer, shouldRecognizeSimultaneouslyWith other: UIGestureRecognizer) -> Bool { g is UILongPressGestureRecognizer || other is UILongPressGestureRecognizer }

    override func touchesBegan(_ touches: Set<UITouch>, with event: UIEvent?) {
        super.touchesBegan(touches, with: event)
        if link != nil { stop() }
    }

    override func accessibilityIncrement() { nudge(1) }
    override func accessibilityDecrement() { nudge(-1) }

    private func nudge(_ direction: Int) {
        let target = min(max(lastTick + direction * Swift.min(Swift.max(1, (high - low) / 20), 50), low), high)
        begin()
        position = CGFloat(target) * spacing
        lastTick = target
        parted = nil
        ruler?.change(Float(target) * step)
        finish()
        setNeedsDisplay()
    }

    private func begin() {
        if tracking { return }
        tracking = true
        ruler?.start()
    }

    private func finish() {
        if tracking { tracking = false; ruler?.end() }
    }

    func stop() {
        link?.invalidate()
        link = nil
        speed = 0
        finish()
    }

    private func move(_ pixels: CGFloat) {
        position = min(max(pixels, CGFloat(low) * spacing), CGFloat(high) * spacing)
        let next = Swift.min(Swift.max(Int((position / spacing).rounded()), low), high)
        if fine && ruler?.between == true {
            let at = position / spacing
            parted = at
            lastTick = next
            begin()
            ruler?.change(Float(at) * step)
            Reads.shared.flush()
        } else if next != lastTick {
            parted = nil
            lastTick = next
            begin()
            ruler?.change(Float(next) * step)
            Reads.shared.flush()
        }
        setNeedsDisplay()
    }

    private func settle() {
        if let parted {
            position = parted * spacing
            setNeedsDisplay()
            return
        }
        move((position / spacing).rounded() * spacing)
    }

    @objc private func panned(_ g: UIPanGestureRecognizer) {
        if fine { return }
        switch g.state {
        case .began: stop(); begin(); g.setTranslation(.zero, in: self)
        case .changed: move(position - g.translation(in: self).x); g.setTranslation(.zero, in: self)
        case .ended:
            let v = g.velocity(in: self).x
            if abs(v) > 120 {
                speed = -Swift.min(Swift.max(v, -8000), 8000)
                let link = CADisplayLink(target: self, selector: #selector(glide))
                link.add(to: .main, forMode: .common)
                self.link = link
            } else { settle(); finish() }
            RulerTip.show()
        case .cancelled, .failed: settle(); finish()
        default: break
        }
    }

    @objc private func glide(_ link: CADisplayLink) {
        let dt = CGFloat(link.targetTimestamp - link.timestamp)
        speed *= pow(0.996, dt * 1000)
        let before = position
        move(position + speed * dt)
        if abs(speed) < 12 || position == before || position <= CGFloat(low) * spacing || position >= CGFloat(high) * spacing { settle(); stop() }
    }

    @objc private func held(_ g: UILongPressGestureRecognizer) {
        let at = g.location(in: self).x
        switch g.state {
        case .began:
            fine = true
            fineFrom = at
            begin()
            if ruler?.vibrate == true { Haptic.hold() }
            setNeedsDisplay()
        case .changed:
            move(position + (fineFrom - at) * 0.1)
            fineFrom = at
        default:
            fine = false
            settle()
            finish()
            RulerTip.show()
            setNeedsDisplay()
        }
    }

    @objc private func tapped(_ g: UITapGestureRecognizer) {
        let now = Date()
        defer { lastTap = now }
        guard let ruler, let value = ruler.defaultValue, now.timeIntervalSince(lastTap) < 0.3 else { return }
        lastTap = .distantPast
        stop()
        ruler.start()
        ruler.change(Swift.min(Swift.max(value, Float(low) * step), Float(high) * step))
        ruler.end()
        if ruler.vibrate { Haptic.tap() }
    }

    private func phase(_ period: CGFloat) -> CGFloat {
        let offset = (position + spacing / 2).truncatingRemainder(dividingBy: period)
        return offset < 0 ? offset + period : offset
    }

    override func draw(_ rect: CGRect) {
        guard bounds.width > 0, let c = UIGraphicsGetCurrentContext() else { return }
        let half = bounds.width / 2, centerTick = Int(bounds.width / spacing / 2), shift = -phase(spacing * 5)
        let first = Int(((position + shift) / spacing).rounded()) - centerTick
        let scale = UIScreen.main.scale
        c.setLineCap(.round)
        c.setLineWidth(Swift.max(1, (0.5 * scale).rounded(.down)) / scale)
        for i in -5...(Int(bounds.width / spacing) + 5) {
            let index = first + i
            if index < low || index > high { continue }
            let x = shift + CGFloat(i) * spacing
            let alpha = Swift.min(Swift.max(1 - abs(x - half) / half, 0), 1)
            c.setStrokeColor(UIColor(index % 5 == 0 ? Am.OnDark : Am.Caption).withAlphaComponent(alpha).cgColor)
            c.move(to: CGPoint(x: x, y: 8))
            c.addLine(to: CGPoint(x: x, y: bounds.height - 8))
            c.strokePath()
        }
        let needle = CGFloat(centerTick) * spacing - phase(spacing)
        c.setStrokeColor(UIColor(fine ? Am.Gold : Am.AccentGlow).cgColor)
        c.setLineWidth(Swift.max(1, (1.5 * scale).rounded(.down)) / scale * (fine ? 2 : 1))
        c.move(to: CGPoint(x: needle, y: 0))
        c.addLine(to: CGPoint(x: needle, y: bounds.height))
        c.strokePath()
    }
}

struct EffectSlider: View {
    let value: Float
    let low: Float
    let high: Float
    var defaultValue: Float?
    var enabled = true
    let start: () -> Void
    let change: (Float) -> Void
    let end: () -> Void
    @State private var from: Float?

    var body: some View {
        GeometryReader { space in
            let inset: CGFloat = 12, width = Swift.max(space.size.width - 2 * inset, 1), y = space.size.height / 2
            let line = enabled ? Am.OnDarkDim : Am.Inactive
            let x: (Float) -> CGFloat = { v in inset + CGFloat((Swift.min(Swift.max(v, low), high) - low) / (high - low)) * width }
            Canvas { c, _ in
                c.stroke(Path { $0.move(to: CGPoint(x: inset, y: y)); $0.addLine(to: CGPoint(x: inset + width, y: y)) }, with: .color(line), style: StrokeStyle(lineWidth: 2, lineCap: .round))
                c.stroke(Path { $0.move(to: CGPoint(x: x(0), y: y)); $0.addLine(to: CGPoint(x: x(value), y: y)) }, with: .color(enabled ? Am.Accent : Am.Inactive), style: StrokeStyle(lineWidth: 3, lineCap: .round))
                if let defaultValue {
                    let d = x(defaultValue)
                    for side: CGFloat in [-1, 1] { for k in 0..<2 {
                        let a = y + side * (10 + CGFloat(k) * 4)
                        c.stroke(Path { $0.move(to: CGPoint(x: d, y: a)); $0.addLine(to: CGPoint(x: d, y: a + side * 2.5)) }, with: .color(line), lineWidth: 1)
                    } }
                }
                c.fill(Path(ellipseIn: CGRect(x: x(value) - 8, y: y - 8, width: 16, height: 16)), with: .color(enabled ? Am.OnDark : Am.Inactive))
            }
            .contentShape(Rectangle())
            .sideDrag(enabled, changed: { drag in
                if from == nil { from = Swift.min(Swift.max(value, low), high); start() }
                change(Swift.min(Swift.max((from ?? value) + Float(drag.by.width / width) * (high - low), low), high))
            }, ended: { _ in
                if from != nil { from = nil; end() }
            })
            .onTapGesture(count: 2) { if enabled, let defaultValue { start(); change(Swift.min(Swift.max(defaultValue, low), high)); end() } }
            .accessibilityElement().accessibilityValue(fixed(value, 2)).accessibilityAdjustableAction { direction in
                guard enabled else { return }
                let by = (high - low) / 20 * (direction == .increment ? 1 : -1)
                start(); change(Swift.min(Swift.max(value + by, low), high)); end()
            }
        }
    }
}

struct EffectNumbers: View {
    let state: EditorState
    let param: EffectParam
    let raw: String
    var enabled = true
    var active = false
    var select: () -> Void = {}
    var keyframed: Bool?
    var cut: CGFloat = 0
    let set: (String, Bool) -> Void
    @State private var component = 0
    @Environment(\.rail) private var rail

    private var count: Int { param.kind == "point" ? 2 : 1 }
    private var values: [Float] {
        let parsed = raw.split(separator: ",", omittingEmptySubsequences: false).map { Float($0.trimmingCharacters(in: .whitespaces)).flatMap { $0.isFinite ? $0 : nil } ?? 0 }
        return (0..<count).map { parsed[safe: $0] ?? 0 }
    }
    private var defaults: [Float?] { param.default_.split(separator: ",", omittingEmptySubsequences: false).map { Float($0.trimmingCharacters(in: .whitespaces)).flatMap { $0.isFinite ? $0 : nil } } }
    private var factor: Float { param.percent ? 100 : 1 }
    private var unit: String { param.percent ? "%" : param.kind == "angle" ? "\u{BA}" : param.unit }
    private var decimals: Int32 {
        let text = String(param.step), parts = text.lowercased().split(separator: "e")
        let fraction = (parts[0].split(separator: ".").dropFirst().first.map(String.init) ?? "").replacingOccurrences(of: "0+$", with: "", options: .regularExpression).count
        let scale = Swift.max(fraction - (parts.count > 1 ? Int(parts[1]) ?? 0 : 0), 0)
        return Int32(param.percent ? Swift.max(scale - 2, 0) : scale)
    }

    var body: some View {
        let values = values, scalar = count == 1, index = scalar ? 0 : component
        Group {
            if rail { railLayout(values, scalar, index) } else { phoneLayout(values, scalar, index) }
        }
        .onChange(of: param.id) { component = 0 }
    }

    private func store(_ v: [Float]) -> String { v.map { String($0) }.joined(separator: ",") }

    private func adjust(_ value: Float, _ gesture: Bool) {
        let now = values, rounded = param.step > 0 ? (value / param.step).rounded() * param.step : value
        var changed = now
        changed[component] = Swift.min(Swift.max(rounded, param.min), param.max)
        if gesture && changed == now { return }
        set(store(changed), gesture)
    }

    private func type(_ index: Int) {
        component = index
        select()
        let now = values
        state.type(now.indices.map { field(count == 1 ? param.label : ["X", "Y"][$0], now[$0] * factor, unit, min: param.min * factor, max: param.max * factor) }, index) { next in
            set(store(next.map { Swift.min(Swift.max($0 / factor, param.min), param.max) }), false)
        }
    }

    private func tap(_ index: Int) { component = index; select() }

    private func slider(_ values: [Float]) -> some View {
        let range = param.slider
        return EffectSlider(value: values[0], low: range?.first?.floatValue ?? 0, high: range?.second?.floatValue ?? 1, defaultValue: defaults.first ?? nil, enabled: enabled, start: select, change: { adjust($0, true) }, end: { state.endGesture() })
    }

    private func ruler(_ values: [Float], _ index: Int) -> some View {
        EffectRuler(value: values[index], step: param.rulerStep, min: param.min, max: param.max, enabled: enabled, start: select, change: { adjust($0, true) }, end: { state.endGesture() }, defaultValue: defaults[safe: index] ?? nil, vibrate: state.settings.vibration)
            .id("\(param.id)-\(index)").accessibilityLabel(param.label)
    }

    private func railLayout(_ values: [Float], _ scalar: Bool, _ index: Int) -> some View {
        VStack(spacing: 5) {
            HStack(spacing: 6) {
                PropertyLabel(param.label, active, enabled: enabled, action: select).fill().keyframeMark(keyframed)
                if scalar {
                    ValueBox(text: fixed(values[0] * factor, decimals) + unit, chosen: false, lit: active, endPadding: 8, enabled: enabled, select: { type(0) }) { type(0) }.frame(minWidth: 68).frame(height: 32).fixedSize(horizontal: true, vertical: false)
                } else {
                    ForEach(0..<values.count, id: \.self) { i in
                        HStack(spacing: 3) {
                            label(i == 0 ? "X" : "Y", 12, i == component && active ? Am.Accent : Am.Caption)
                            ValueBox(text: fixed(values[i] * factor, decimals), chosen: i == component, lit: active && i == component, endPadding: 6, enabled: enabled, select: { type(i) }) { type(i) }.frame(minWidth: 58).frame(height: 32).fixedSize(horizontal: true, vertical: false)
                        }
                    }
                }
            }
            .frame(height: 34)
            Group { if scalar && param.slider != nil { slider(values) } else { ruler(values, index) } }.frame(height: 38).background(Color.black.opacity(0.13)).rounded(4)
        }
        .padding(.horizontal, 10).padding(.vertical, 6).dimmed(!enabled)
    }

    private func phoneLayout(_ values: [Float], _ scalar: Bool, _ index: Int) -> some View {
        HStack(spacing: 0) {
            PropertyLabel(param.label, active, enabled: enabled, action: select).frame(width: 75, height: 45).keyframeMark(keyframed)
            if scalar {
                ZStack(alignment: .trailing) {
                    Group { if param.slider != nil { slider(values) } else { ruler(values, 0).padding(.vertical, 0.5) } }.padding(.trailing, 60)
                    ValueBox(text: fixed(values[0] * factor, decimals) + unit, chosen: false, lit: false, endPadding: 8, enabled: enabled, select: { type(0) }) { type(0) }.frame(width: 56, height: 45).padding(.trailing, 2)
                }
                .fill()
            } else {
                ruler(values, index).fill()
                VStack(spacing: 2) {
                    ForEach(0..<values.count, id: \.self) { i in
                        HStack(spacing: 0) {
                            label(i == 0 ? "X:" : "Y:", 10, Am.Caption).padding(.trailing, 5)
                            ValueBox(text: fixed(values[i] * factor, decimals), chosen: i == component, lit: active && i == component, endPadding: 5.5, enabled: enabled, select: { type(i) }) { type(i) }.frame(width: 55).tall()
                        }
                        .tall()
                    }
                }
                .padding(.horizontal, 2).padding(.vertical, 4)
            }
        }
        .padding(scalar ? EdgeInsets(top: 0, leading: 3, bottom: 0, trailing: 0) : EdgeInsets(top: 3, leading: 3, bottom: 3, trailing: 3))
        .frame(height: 57 - cut).dimmed(!enabled)
    }
}

@Observable final class RowReorder {
    var held = -1
    var target = -1
    var lift: CGFloat = 0
    var generation = 0
    private var grab: Float = 0
    private var anchor: Float = 0
    private var count = 0
    let pitch: Float

    init(pitch: Float) { self.pitch = pitch }

    var offset: CGFloat { held < 0 ? 0 : CGFloat(RowDrag.shared.follow(finger: anchor, grab: grab, held: Int32(held), count: Int32(count), pitch: pitch)) }

    func pick(_ index: Int, _ y: CGFloat, _ size: Int) {
        guard held < 0, size > 1, index >= 0, index < size else { return }
        count = size
        grab = Float(y)
        anchor = Float(y)
        held = index
        target = index
        Haptic.tap()
        withAnimation(.easeOut(duration: 0.1)) { lift = 1 }
    }

    func move(_ y: CGFloat) {
        guard held >= 0 else { return }
        anchor = Float(y)
        let to = Int(RowDrag.shared.target(held: Int32(held), offset: Float(offset), pitch: pitch, count: Int32(count)))
        if to != target { target = to; Haptic.tick() }
    }

    func drop(_ commit: (Int, Int) -> Void, apply: Bool = true) {
        guard held >= 0 else { return }
        let from = held, to = target
        withAnimation(.easeOut(duration: 0.15)) { lift = 0 }
        held = -1
        target = -1
        generation += 1
        if apply && to != from { commit(from, to) }
    }

    func shift(_ index: Int) -> CGFloat { held < 0 || index == held ? 0 : CGFloat(RowDrag.shared.shift(row: Int32(index), from: Int32(held), to: Int32(target))) * CGFloat(pitch) }
}

struct ReorderSlot: ViewModifier {
    let reorder: RowReorder
    let index: Int

    func body(content: Content) -> some View {
        let held = reorder.held == index
        content.scaleEffect(held ? 1 + 0.03 * reorder.lift : 1).offset(y: held ? reorder.offset : reorder.shift(index)).zIndex(held ? 1 : 0)
            .shadow(color: .black.opacity(held ? 0.55 * reorder.lift : 0), radius: 14 * reorder.lift, y: 5 * reorder.lift)
            .overlay { if held { RoundedRectangle(cornerRadius: 4, style: .continuous).strokeBorder(Am.Accent, lineWidth: 1.5).opacity(reorder.lift).offset(y: reorder.offset).allowsHitTesting(false) } }
            .animation(.easeOut(duration: 0.12), value: reorder.held < 0 ? 0 : reorder.shift(index))
    }
}

extension View {
    func reorderSlot(_ reorder: RowReorder, _ index: Int) -> some View { modifier(ReorderSlot(reorder: reorder, index: index)) }

    func reorderGrip(_ reorder: RowReorder, _ index: Int, _ count: Int, space: String, commit: @escaping (Int, Int) -> Void) -> some View {
        gesture(LongPressGesture(minimumDuration: 0.4).sequenced(before: DragGesture(minimumDistance: 0, coordinateSpace: .named(space))).onChanged { value in
            switch value {
            case .second(true, let drag?):
                if reorder.held < 0 { reorder.pick(index, drag.startLocation.y, count) }
                reorder.move(drag.location.y)
            default: break
            }
        }.onEnded { value in
            if case .second(true, _) = value { reorder.drop(commit) } else { reorder.drop(commit, apply: false) }
        })
    }
}

extension View {
    func trackFrame(_ frame: Binding<CGRect>) -> some View {
        background(GeometryReader { g in
            Color.clear.onAppear { frame.wrappedValue = g.frame(in: .global) }.onChange(of: g.frame(in: .global)) { _, now in frame.wrappedValue = now }
        })
    }
}
