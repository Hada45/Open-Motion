import AmApp
import SwiftUI

struct Ruler: UIViewRepresentable {
    var line: Color = Am.OnDark
    var spacing: CGFloat = 5
    var inset: CGFloat = 8.5
    var fling = true
    var enabled = true
    var start: () -> Void = {}
    var reset: (() -> Void)?
    var limit: ((Float) -> Bool)?
    let drag: (Float) -> Void
    let end: () -> Void

    func makeUIView(context: Context) -> RulerView { RulerView() }

    func updateUIView(_ view: RulerView, context: Context) {
        view.ruler = self
        view.isUserInteractionEnabled = enabled
        view.setNeedsDisplay()
    }

    static func dismantleUIView(_ view: RulerView, coordinator: ()) { view.finish() }
}

final class RulerView: UIView, UIGestureRecognizerDelegate {
    var ruler: Ruler?
    private var shift: CGFloat = 0
    private var fine = false
    private var running = false
    private var speed: CGFloat = 0
    private var link: CADisplayLink?
    private var last = CGPoint.zero

    init() {
        super.init(frame: .zero)
        backgroundColor = .clear
        isOpaque = false
        contentMode = .redraw
        let pan = UIPanGestureRecognizer(target: self, action: #selector(panned))
        pan.delegate = self
        pan.maximumNumberOfTouches = 1
        pan.allowedScrollTypesMask = .all
        let hold = UILongPressGestureRecognizer(target: self, action: #selector(held))
        hold.minimumPressDuration = 0.4
        let twice = UITapGestureRecognizer(target: self, action: #selector(tappedTwice))
        twice.numberOfTapsRequired = 2
        for g in [pan, hold, twice] { addGestureRecognizer(g) }
        isAccessibilityElement = true
        accessibilityTraits = .adjustable
    }

    required init?(coder: NSCoder) { fatalError() }

    override func gestureRecognizerShouldBegin(_ g: UIGestureRecognizer) -> Bool {
        guard let pan = g as? UIPanGestureRecognizer, pan.view === self else { return true }
        let v = pan.velocity(in: self)
        return abs(v.x) > abs(v.y)
    }

    override func touchesBegan(_ touches: Set<UITouch>, with event: UIEvent?) {
        super.touchesBegan(touches, with: event)
        stopFling()
    }

    override func accessibilityIncrement() { nudge(20) }
    override func accessibilityDecrement() { nudge(-20) }

    private func nudge(_ by: Float) {
        begin()
        ruler?.drag(by)
        finish()
    }

    private func begin() {
        if running { return }
        running = true
        ruler?.start()
    }

    func finish() {
        link?.invalidate()
        link = nil
        speed = 0
        if fine { fine = false; setNeedsDisplay() }
        if running { running = false; ruler?.end() }
    }

    private func move(_ dx: CGFloat) {
        let travel = Float(-dx)
        if ruler?.limit?(travel) == true { speed = 0; return }
        shift += dx
        ruler?.drag(travel)
        Reads.shared.flush()
        setNeedsDisplay()
    }

    @objc private func panned(_ g: UIPanGestureRecognizer) {
        switch g.state {
        case .began: stopFling(); begin(); g.setTranslation(.zero, in: self)
        case .changed: move(g.translation(in: self).x); g.setTranslation(.zero, in: self)
        case .ended:
            let v = g.velocity(in: self).x
            if ruler?.fling == true, abs(v) > 60 {
                speed = min(max(v, -8000), 8000)
                let link = CADisplayLink(target: self, selector: #selector(glide))
                link.add(to: .main, forMode: .common)
                self.link = link
            } else { finish() }
            RulerTip.show()
        case .cancelled, .failed: finish()
        default: break
        }
    }

    @objc private func glide(_ link: CADisplayLink) {
        let dt = CGFloat(link.targetTimestamp - link.timestamp)
        speed *= pow(0.998, dt * 1000)
        if abs(speed) < 12 { return finish() }
        move(speed * dt)
        if speed == 0 { finish() }
    }

    private func stopFling() { if link != nil { finish() } }

    @objc private func held(_ g: UILongPressGestureRecognizer) {
        let at = g.location(in: self)
        switch g.state {
        case .began: fine = true; Haptic.hold(); begin(); last = at; setNeedsDisplay()
        case .changed: move((at.x - last.x) * 0.1); last = at
        default: finish(); RulerTip.show()
        }
    }

    @objc private func tappedTwice() {
        guard let reset = ruler?.reset else { return }
        begin()
        reset()
        Haptic.tap()
        finish()
    }

    override func draw(_ rect: CGRect) {
        guard let c = UIGraphicsGetCurrentContext(), let ruler else { return }
        let step = ruler.spacing, half = bounds.width / 2
        let whole = (shift / step).rounded(.down), part = shift - whole * step
        let ticks = Int(half / step) + 2
        let ink = UIColor(Am.OnDark)
        c.setLineWidth(1)
        for i in -ticks...ticks {
            let x = half + part + CGFloat(i) * step
            let far = abs(x - half)
            if far >= half { continue }
            let major: CGFloat = (((i - Int(whole)) % 5) + 5) % 5 == 0 ? 0.06 : 0
            c.setStrokeColor(ink.withAlphaComponent(min(max(0.36 * (1 - far / half) + major, 0), 1)).cgColor)
            c.move(to: CGPoint(x: x, y: ruler.inset))
            c.addLine(to: CGPoint(x: x, y: bounds.height - ruler.inset))
            c.strokePath()
        }
        c.setStrokeColor(UIColor(fine ? Am.Gold : ruler.line).cgColor)
        c.setLineWidth(fine ? 2.5 : 1.5)
        c.move(to: CGPoint(x: half, y: 0))
        c.addLine(to: CGPoint(x: half, y: bounds.height))
        c.strokePath()
    }
}

enum RulerTip {
    static func show() { PanelPartsKt.rulerTip(context: Desk.shared.context) }
}
