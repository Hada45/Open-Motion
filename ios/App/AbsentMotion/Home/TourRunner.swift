import AmApp
import SwiftUI

private let red = Color(red: 1, green: 59.0 / 255, blue: 48.0 / 255)

struct TourRunner: View {
    let tour: Tour
    let editor: EditorState
    let settings: AppSettings
    let flow: TourFlow
    @State private var driver: TourDriver?
    @State private var insets = EdgeInsets()
    @State private var touches = TouchWatch()

    var body: some View {
        ZStack {
            Color.clear.allowsHitTesting(false).onGeometryChange(for: EdgeInsets.self) { $0.safeAreaInsets } action: { insets = $0 }
            if let driver { TourLayer(driver: driver, insets: insets, flow: flow).ignoresSafeArea() }
        }
        .onAppear(perform: start)
        .onDisappear {
            driver?.stop()
            touches.stop()
        }
    }

    private func start() {
        guard driver == nil else { return }
        let made = TourHostKt.tourDriver(tour: tour, editor: editor, settings: settings) { [flow] in flow.finish() }
        made.listen()
        touches.start()
        driver = made
    }
}

private struct TourLayer: View {
    let driver: TourDriver
    let insets: EdgeInsets
    let flow: TourFlow
    @State private var frame: Area?
    @State private var collapsed = false
    @Environment(\.accessibilityReduceMotion) private var reduced

    var body: some View {
        let view = driver.view
        let spot = TourMarks(view: view, frame: frame, desktop: false)
        Color.clear.allowsHitTesting(false)
        .onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { frame = tourArea($0) }
        .overlay(alignment: .topLeading) {
            if !view.free { InputGate(frame: frame, blocked: spot.blocked) }
            GuideCanvas(spot: spot, frame: frame, reduced: reduced)
            CardLayout(insets: insets, hole: spot.cardHole, origin: CGPoint(x: CGFloat(frame?.left ?? 0), y: CGFloat(frame?.top ?? 0)), centred: view.step.centred) { card(view).accessibilityElement(children: .contain).accessibilityAddTraits(!view.free && view.targets.isEmpty && view.allowed.isEmpty ? .isModal : []) }
        }
        .background { Feeder(driver: driver) }
        .onChange(of: spot.shut, initial: true) { _, now in Tutorial.shared.shut = now }
        .onChange(of: view.number) { collapsed = false }
    }

    @ViewBuilder private func card(_ view: TourView) -> some View {
        if collapsed { TourPill(view: view) { collapsed = false } } else { CoachCard(view: view, onCollapse: { collapsed = true }, onExit: flow.askExit, onNext: driver.next, onDoIt: driver.doIt) }
    }
}

private struct Feeder: View {
    let driver: TourDriver

    var body: some View { Color.clear.allowsHitTesting(false).onChange(of: driver.facts(), initial: true) { _, now in driver.feed(facts: now) } }
}

private struct InputGate: View {
    let frame: Area?
    let blocked: [Area]

    var body: some View {
        if let frame {
            ZStack(alignment: .topLeading) {
                ForEach(Array(blocked.enumerated()), id: \.offset) { _, a in
                    Color.clear.contentShape(Rectangle()).onTapGesture {}
                        .frame(width: max(0, CGFloat(a.width.rounded())), height: max(0, CGFloat(a.height.rounded())))
                        .offset(x: CGFloat((a.left - frame.left).rounded()), y: CGFloat((a.top - frame.top).rounded()))
                }
            }
            .fill(.topLeading)
        } else {
            Color.clear.contentShape(Rectangle()).onTapGesture {}
        }
    }
}

private final class Flyer {
    private var from = CGPoint.zero
    private var to = CGPoint.zero
    private var moved = Date.distantPast
    private var faded = Date.distantPast
    private var glide = false
    private var snapped = true
    private var low = 0.0
    private var high = 0.0
    private let omega = 320.0.squareRoot()
    private let curve = UnitCurve.bezier(startControlPoint: UnitPoint(x: 0.4, y: 0), endControlPoint: UnitPoint(x: 0.2, y: 1))

    func position(_ now: Date) -> CGPoint {
        guard glide else { return to }
        let dt = max(0, now.timeIntervalSince(moved))
        let k = (1 + omega * dt) * exp(-omega * dt)
        return CGPoint(x: to.x + (from.x - to.x) * k, y: to.y + (from.y - to.y) * k)
    }

    func alpha(_ now: Date) -> Double {
        if snapped { return high }
        return low + (high - low) * curve.value(at: min(1, max(0, now.timeIntervalSince(faded) / 0.18)))
    }

    func fly(to key: CGPoint?, reduced: Bool, now: Date) {
        let at = position(now)
        let kind = Pointer.shared.flight(alpha: Float(alpha(now)), at: at.kotlin, to: key?.kotlin, reduced: reduced)
        if kind == Flight.leave { return fade(0, reduced, now) }
        guard let key else { return }
        if kind == Flight.stay { return fade(1, reduced, now) }
        if kind == Flight.glide {
            fade(1, false, now)
            from = at
            to = key
            glide = true
            moved = now
        } else {
            to = key
            glide = false
            fade(1, reduced, now)
        }
    }

    private func fade(_ target: Double, _ reduced: Bool, _ now: Date) {
        low = alpha(now)
        high = target
        faded = now
        snapped = reduced
    }
}

private struct GuideCanvas: View {
    let spot: TourMarks
    let frame: Area?
    let reduced: Bool
    @State private var flyer = Flyer()
    @State private var settling = false
    @State private var settle: Task<Void, Never>?

    var body: some View {
        let tap = Guide.shared.tapTarget(marks: spot.marked, limit: 140)
        let pulsing = !reduced && !(spot.marked.isEmpty && tap == nil)
        let pointer = Pointer.shared.key(to: Guide.shared.pointerAt(tap: tap, framed: frame != nil))?.point
        SwiftUI.TimelineView(.animation(paused: !(pulsing || settling))) { timeline in
            Canvas { context, size in paint(context, size, timeline.date, tap, pulsing) }
        }
        .allowsHitTesting(false)
        .onChange(of: pointer, initial: true) { _, key in
            flyer.fly(to: key, reduced: reduced, now: Date())
            settling = true
            settle?.cancel()
            settle = Task {
                try? await Task.sleep(for: .milliseconds(1600))
                if !Task.isCancelled { settling = false }
            }
        }
    }

    private func paint(_ context: GraphicsContext, _ size: CGSize, _ date: Date, _ tap: Mark?, _ pulsing: Bool) {
        let ox = CGFloat(frame?.left ?? 0), oy = CGFloat(frame?.top ?? 0)
        func rect(_ a: Area) -> CGRect { CGRect(x: CGFloat(a.left) - ox, y: CGFloat(a.top) - oy, width: CGFloat(a.width), height: CGFloat(a.height)) }
        if spot.dim {
            context.drawLayer { layer in
                layer.fill(Path(CGRect(origin: .zero, size: size)), with: .color(.black.opacity(spot.soft ? 0.3 : 0.55)))
                layer.blendMode = .destinationOut
                for hole in spot.holes { layer.fill(Path(roundedRect: rect(hole), cornerRadius: 6), with: .color(.black)) }
            }
            for area in spot.denied { context.fill(Path(rect(area)), with: .color(.black.opacity(0.55))) }
        }
        let t = pulsing ? (date.timeIntervalSinceReferenceDate / 1.6).truncatingRemainder(dividingBy: 1) : 0
        let glow = pulsing ? 0.05 + 0.2 * (0.5 - 0.5 * cos(2 * Double.pi * t)) : 0.16
        for (i, mark) in spot.marked.enumerated() {
            let shape = Path(roundedRect: rect(mark.area), cornerRadius: 6)
            context.fill(shape, with: .color(red.opacity(glow)))
            context.stroke(shape, with: .color(red.opacity(min(glow * 2.5, 0.7))), lineWidth: 1.5)
            if Guide.shared.accented(marks: spot.marked, index: Int32(i)) { context.stroke(shape, with: .color(Am.Accent), lineWidth: 2.5) }
        }
        if let tap, pulsing, Guide.shared.rings(tap: tap) {
            for lag in [0.0, 0.5] {
                let u = (t + lag).truncatingRemainder(dividingBy: 1)
                let grow = 4 + 16 * u
                let ring = Path(roundedRect: rect(tap.area).insetBy(dx: -grow, dy: -grow), cornerRadius: 8 + grow)
                context.stroke(ring, with: .color(red.opacity(0.9 * (1 - u))), lineWidth: 3)
            }
        }
        let seen = flyer.alpha(date)
        if seen > 0.01 {
            let at = flyer.position(date)
            let centre = CGPoint(x: at.x - ox, y: at.y - oy)
            func disc(_ radius: CGFloat) -> Path { Path(ellipseIn: CGRect(x: centre.x - radius, y: centre.y - radius, width: radius * 2, height: radius * 2)) }
            if pulsing {
                let press = (t * 1.5).truncatingRemainder(dividingBy: 1)
                let radius = 8 + 12 * press
                context.fill(disc(radius), with: .color(.white.opacity(0.35 * (1 - press) * seen)))
                context.stroke(disc(radius), with: .color(.white.opacity(0.8 * (1 - press) * seen)), lineWidth: 2)
            }
            context.fill(disc(5), with: .color(.white.opacity(0.9 * seen)))
        }
    }
}

private struct CardLayout: Layout {
    let insets: EdgeInsets
    let hole: Area?
    let origin: CGPoint
    let centred: Bool

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize { proposal.replacingUnspecifiedDimensions() }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        guard let card = subviews.first else { return }
        let width = Float(bounds.width), height = Float(bounds.height)
        let margin: Float = 12
        let area = Area(left: Float(insets.leading) + margin, top: Float(insets.top) + margin, right: width - Float(insets.trailing) - margin, bottom: height - Float(insets.bottom) - margin)
        let local = hole.map { Area(left: $0.left - Float(origin.x), top: $0.top - Float(origin.y), right: $0.right - Float(origin.x), bottom: $0.bottom - Float(origin.y)).grown(by: 6).clampedTo(outer: Area(left: 0, top: 0, right: width, bottom: height)) }
        let found = CardPlacement.shared.region(area: area, hole: local, gap: 8, minWidth: 260, minHeight: 150, preferBeside: false)
        guard let region = found.first, let side = found.second else { return }
        let cardWidth = max(0, min(region.width, 420)).rounded()
        let size = card.sizeThatFits(ProposedViewSize(width: CGFloat(cardWidth), height: CGFloat(max(0, region.height.rounded()))))
        let put = CardPlacement.shared.position(region: region, side: side, hole: local, width: Float(size.width), height: Float(size.height), centred: centred)
        let x = CGFloat((put.first?.floatValue ?? 0).rounded()), y = CGFloat((put.second?.floatValue ?? 0).rounded())
        card.place(at: CGPoint(x: bounds.minX + x, y: bounds.minY + y), anchor: .topLeading, proposal: ProposedViewSize(size))
    }
}
