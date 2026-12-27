import AmApp
import Observation
import SwiftUI
import UIKit.UIGestureRecognizerSubclass

@Observable final class TourLive {
    static let shared = TourLive()
    var on = false
}

@Observable private final class Origin {
    var at: CGPoint?
}

func tourArea(_ r: CGRect) -> Area { Area(left: Float(r.minX), top: Float(r.minY), right: Float(r.maxX), bottom: Float(r.maxY)) }

private struct TourSpot: ViewModifier {
    let id: String?

    func body(content: Content) -> some View {
        content.background { if TourLive.shared.on, let id { SpotProbe(id: id) } }
    }
}

private struct SpotProbe: View {
    let id: String
    @State private var owner = NSObject()
    @State private var rect = CGRect.zero

    var body: some View {
        Color.clear.allowsHitTesting(false)
            .onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { rect = $0; place() }
            .onChange(of: id) { old, _ in Tutorial.shared.forget(id: old, owner: owner); place() }
            .onDisappear { Tutorial.shared.forget(id: id, owner: owner) }
    }

    private func place() { Tutorial.shared.place(id: id, owner: owner, bounds: KRect(left: Float(rect.minX), top: Float(rect.minY), right: Float(rect.maxX), bottom: Float(rect.maxY))) }
}

private struct TourRegion: ViewModifier {
    let id: String
    let local: () -> [CGRect]

    func body(content: Content) -> some View {
        content.background { if TourLive.shared.on { RegionProbe(id: id, local: local) } }
    }
}

private struct RegionProbe: View {
    let id: String
    let local: () -> [CGRect]
    @State private var owner = NSObject()
    @State private var origin = Origin()

    var body: some View {
        Color.clear.allowsHitTesting(false)
            .onGeometryChange(for: CGPoint.self) { $0.frame(in: .global).origin } action: { origin.at = $0 }
            .onAppear { publish() }
            .onDisappear { Tutorial.shared.forget(id: id, owner: owner) }
    }

    private func publish() {
        let origin = origin, local = local
        Tutorial.shared.region(id: id, owner: owner) {
            guard let at = origin.at else { return [] }
            return local().map { KRect(left: Float(at.x + $0.minX), top: Float(at.y + $0.minY), right: Float(at.x + $0.maxX), bottom: Float(at.y + $0.maxY)) }
        }
    }
}

private struct TourGuard: ViewModifier {
    let any: Bool
    @State private var rect = CGRect.zero

    func body(content: Content) -> some View {
        let live = TourLive.shared.on
        content
            .background { if live { Color.clear.allowsHitTesting(false).onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { rect = $0 } } }
            .accessibilityHidden(live && shut)
    }

    private var shut: Bool {
        guard let areas = Tutorial.shared.shut else { return false }
        return GateMath.shared.shut(rect: tourArea(rect), blocked: areas, any: any)
    }
}

extension View {
    func tutorialSpot(_ id: String?) -> some View { modifier(TourSpot(id: id)) }
    func tutorialRegion(_ id: String, _ local: @escaping () -> [CGRect]) -> some View { modifier(TourRegion(id: id, local: local)) }
    func tutorialGuard(any: Bool = false) -> some View { modifier(TourGuard(any: any)) }
}

private final class Grip: UIGestureRecognizer, UIGestureRecognizerDelegate {
    var changed: (Bool) -> Void = { _ in }
    private var down = Set<UITouch>()

    override init(target: Any?, action: Selector?) {
        super.init(target: target, action: action)
        delegate = self
        cancelsTouchesInView = false
        delaysTouchesBegan = false
        delaysTouchesEnded = false
    }

    override func touchesBegan(_ touches: Set<UITouch>, with event: UIEvent) {
        down.formUnion(touches)
        changed(true)
    }

    override func touchesEnded(_ touches: Set<UITouch>, with event: UIEvent) { lift(touches) }

    override func touchesCancelled(_ touches: Set<UITouch>, with event: UIEvent) { lift(touches) }

    override func canPrevent(_ other: UIGestureRecognizer) -> Bool { false }

    override func canBePrevented(by other: UIGestureRecognizer) -> Bool { false }

    func gestureRecognizer(_ g: UIGestureRecognizer, shouldRecognizeSimultaneouslyWith other: UIGestureRecognizer) -> Bool { true }

    private func lift(_ touches: Set<UITouch>) {
        down.subtract(touches)
        if down.isEmpty { changed(false) }
    }
}

final class TouchWatch {
    private var grip: Grip?
    private weak var window: UIWindow?

    func start() {
        guard grip == nil, let window = Room.window else { return }
        let grip = Grip(target: nil, action: nil)
        grip.changed = { held in if Tutorial.shared.pointerHeld != held { Tutorial.shared.pointerHeld = held } }
        window.addGestureRecognizer(grip)
        self.grip = grip
        self.window = window
    }

    func stop() {
        if let grip { window?.removeGestureRecognizer(grip) }
        grip = nil
        if Tutorial.shared.pointerHeld { Tutorial.shared.pointerHeld = false }
    }
}
