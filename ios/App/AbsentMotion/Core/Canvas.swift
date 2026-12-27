import AmApp
import SwiftUI

class DrawnView: UIView, UIGestureRecognizerDelegate {
    var paint: ((CGSize) -> Void)?
    var pointer: PointerSource?
    var wheel: ((CGPoint, CGPoint, UIKeyModifierFlags) -> Void)?
    var pinched: ((CGFloat, CGPoint) -> Void)?
    var resized: ((CGSize) -> Void)?
    var touching: ((Bool) -> Void)?
    private var ids: [ObjectIdentifier: Int64] = [:]
    private var down: [ObjectIdentifier: UITouch] = [:]
    private var count: Int64 = 0
    private var last = CGSize.zero

    override init(frame: CGRect) {
        super.init(frame: frame)
        backgroundColor = .clear
        isOpaque = false
        isMultipleTouchEnabled = true
        contentMode = .redraw
    }

    required init?(coder: NSCoder) { nil }

    func takeWheel() {
        let pan = UIPanGestureRecognizer(target: self, action: #selector(scrolled))
        pan.allowedScrollTypesMask = .all
        pan.allowedTouchTypes = []
        pan.delegate = self
        addGestureRecognizer(pan)
        let pinch = UIPinchGestureRecognizer(target: self, action: #selector(pinching))
        pinch.allowedTouchTypes = []
        pinch.delegate = self
        addGestureRecognizer(pinch)
    }

    @objc private func scrolled(_ g: UIPanGestureRecognizer) {
        let by = g.translation(in: self)
        g.setTranslation(.zero, in: self)
        if by != .zero { wheel?(by, g.location(in: self), g.modifierFlags) }
    }

    @objc private func pinching(_ g: UIPinchGestureRecognizer) {
        if g.state == .changed { pinched?(g.scale, g.location(in: self)) }
        g.scale = 1
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        guard bounds.size != last else { return }
        last = bounds.size
        resized?(last)
        setNeedsDisplay()
    }

    override func draw(_ rect: CGRect) {
        watching { paint?(bounds.size) } changed: { [weak self] in self?.setNeedsDisplay() }
    }

    private func send(_ type: PointerEventType, _ touches: Set<UITouch>, _ event: UIEvent?, ended: Bool = false) {
        guard let pointer, let first = touches.first else { return }
        for t in touches where ids[ObjectIdentifier(t)] == nil { ids[ObjectIdentifier(t)] = count; down[ObjectIdentifier(t)] = t; count += 1 }
        let scale = CGFloat(pointer.density)
        let fingers = down.map { key, t in
            let at = t.preciseLocation(in: self)
            let force = t.type == .pencil && t.maximumPossibleForce > 0 ? Float(t.force / t.maximumPossibleForce * 2) : 1
            let earlier = type == .move && touches.contains(t) ? Array((event?.coalescedTouches(for: t) ?? []).dropLast()) : []
            let history = KotlinFloatArray(size: Int32(earlier.count * 3))
            for (n, c) in earlier.enumerated() {
                let p = c.preciseLocation(in: self)
                history.set(index: Int32(n * 3), value: Float(p.x * scale))
                history.set(index: Int32(n * 3 + 1), value: Float(p.y * scale))
                history.set(index: Int32(n * 3 + 2), value: Float(c.timestamp * 1000))
            }
            return PointerSource.Finger(id: ids[key]!, x: Float(at.x * scale), y: Float(at.y * scale), pressed: !(ended && touches.contains(t)), pressure: force, history: history)
        }
        if ended { for t in touches { ids[ObjectIdentifier(t)] = nil; down[ObjectIdentifier(t)] = nil } }
        if type != .move { touching?(!down.isEmpty) }
        PreviewCache.shared.interaction()
        let kind: PointerType = first.type == .pencil ? .stylus : first.type == .indirectPointer ? .mouse : .touch
        let buttons = first.type == .indirectPointer ? Int32(event?.buttonMask.rawValue ?? 1) : 1
        Reads.shared.together { _ = pointer.send(type: type, fingers: fingers, atMs: Int64(first.timestamp * 1000), kind: kind, buttons: ended ? 0 : buttons, modifiers: Keys.mask(event?.modifierFlags ?? []), scroll: Offset(x: 0, y: 0)) }
    }

    override func touchesBegan(_ touches: Set<UITouch>, with event: UIEvent?) { send(.press, touches, event) }
    override func touchesMoved(_ touches: Set<UITouch>, with event: UIEvent?) { send(.move, touches, event) }
    override func touchesEnded(_ touches: Set<UITouch>, with event: UIEvent?) { send(.release_, touches, event, ended: true) }

    override func touchesCancelled(_ touches: Set<UITouch>, with event: UIEvent?) {
        ids = [:]
        down = [:]
        touching?(false)
        Reads.shared.together { self.pointer?.cancel(atMs: Int64((touches.first?.timestamp ?? 0) * 1000)) }
    }

    func gestureRecognizer(_ g: UIGestureRecognizer, shouldRecognizeSimultaneouslyWith other: UIGestureRecognizer) -> Bool { false }
}

enum Keys {
    static func mask(_ flags: UIKeyModifierFlags) -> Int32 {
        (flags.contains(.shift) ? 1 : 0) | (flags.contains(.control) ? 2 : 0) | (flags.contains(.alternate) ? 4 : 0) | (flags.contains(.command) ? 8 : 0)
    }
}

struct Drawing: UIViewRepresentable {
    var pointer: PointerSource?
    let paint: (DrawScope) -> Void

    func makeUIView(context: Context) -> DrawnView { DrawnView() }

    func updateUIView(_ view: DrawnView, context: Context) {
        view.pointer = pointer
        view.isUserInteractionEnabled = pointer != nil
        let paint = paint
        let scale = Float(context.environment.displayScale)
        view.paint = { size in Drawn.shared.paint(width: size.width, height: size.height, density: scale, block: paint) }
        view.resized = { size in pointer?.size = IntSize(width: Int32(size.width * CGFloat(scale)), height: Int32(size.height * CGFloat(scale))) }
        view.setNeedsDisplay()
    }
}

final class Parts: NSObject, DrawnParts {
    func font(size: Double, weight: Int32, digits: Bool) -> UIFont {
        let scale = UIScreen.main.scale
        let shown = UiType.ui(size / scale, weight >= 700 ? .bold : weight >= 600 ? .semibold : weight >= 500 ? .medium : .regular)
        let font = shown.withSize(shown.pointSize * scale)
        guard digits else { return font }
        return UIFont(descriptor: font.fontDescriptor.addingAttributes([.featureSettings: [[UIFontDescriptor.FeatureKey.type: kNumberSpacingType, .selector: kMonospacedNumbersSelector]]]), size: font.pointSize)
    }

    func path(data: String) -> UIBezierPath { UIBezierPath(cgPath: VectorPathParser.path(data)) }

    func icon(vector: ImageVector, width: Double, height: Double) -> UIImage {
        let scale = UIScreen.main.scale
        return Vectors.image(vector, CGSize(width: width / scale, height: height / scale))
    }

    func buzz(type: HapticFeedbackType) {
        switch type {
        case .longpress, .confirm: Haptic.hold()
        case .gesturethresholdactivate, .contextclick: Haptic.tap()
        default: Haptic.tick()
        }
    }
}
