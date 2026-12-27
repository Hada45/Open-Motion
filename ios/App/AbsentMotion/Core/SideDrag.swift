import SwiftUI
import UIKit.UIGestureRecognizerSubclass

struct SideDrag {
    let start: CGPoint
    let at: CGPoint
    let by: CGSize
    let velocity: CGFloat
}

extension View {
    @ViewBuilder func sideDrag(_ on: Bool = true, changed: @escaping (SideDrag) -> Void, ended: @escaping (SideDrag) -> Void) -> some View {
        if #available(iOS 18, *) {
            gesture(SidePan(on: on, changed: changed, ended: ended))
        } else {
            modifier(OldSideDrag(on: on, changed: changed, ended: ended))
        }
    }

    @ViewBuilder func touchSpot(_ found: @escaping (CGPoint) -> Void) -> some View {
        if #available(iOS 18, *) {
            gesture(TouchSpot(found: found))
        } else {
            simultaneousGesture(DragGesture(minimumDistance: 0).onChanged { found($0.location) })
        }
    }
}

@available(iOS 18, *)
private struct TouchSpot: UIGestureRecognizerRepresentable {
    let found: (CGPoint) -> Void

    final class Glance: UIGestureRecognizer {
        var found: ((CGPoint) -> Void)?

        override func touchesBegan(_ touches: Set<UITouch>, with event: UIEvent) {
            if let touch = touches.first { found?(touch.location(in: nil)) }
            state = .failed
        }
    }

    func makeUIGestureRecognizer(context: Context) -> Glance { Glance() }

    func updateUIGestureRecognizer(_ glance: Glance, context: Context) {
        let converter = context.converter
        glance.found = { found(converter.convert(globalPoint: $0)) }
    }
}

@available(iOS 18, *)
private struct SidePan: UIGestureRecognizerRepresentable {
    let on: Bool
    let changed: (SideDrag) -> Void
    let ended: (SideDrag) -> Void

    final class Coordinator: NSObject, UIGestureRecognizerDelegate {
        func gestureRecognizerShouldBegin(_ gesture: UIGestureRecognizer) -> Bool {
            guard let pan = gesture as? UIPanGestureRecognizer else { return true }
            let speed = pan.velocity(in: pan.view)
            return abs(speed.x) > abs(speed.y)
        }
    }

    func makeCoordinator(converter: CoordinateSpaceConverter) -> Coordinator { Coordinator() }

    func makeUIGestureRecognizer(context: Context) -> UIPanGestureRecognizer {
        let pan = UIPanGestureRecognizer()
        pan.maximumNumberOfTouches = 1
        pan.delegate = context.coordinator
        pan.isEnabled = on
        return pan
    }

    func updateUIGestureRecognizer(_ pan: UIPanGestureRecognizer, context: Context) { if pan.isEnabled != on { pan.isEnabled = on } }

    func handleUIGestureRecognizerAction(_ pan: UIPanGestureRecognizer, context: Context) {
        let place = pan.location(in: pan.view?.window), by = pan.translation(in: pan.view)
        let now = SideDrag(start: CGPoint(x: place.x - by.x, y: place.y - by.y), at: context.converter.localLocation, by: CGSize(width: by.x, height: by.y), velocity: pan.velocity(in: pan.view).x)
        switch pan.state {
        case .began, .changed: changed(now)
        case .ended, .cancelled, .failed: ended(now)
        default: break
        }
    }
}

private struct OldSideDrag: ViewModifier {
    let on: Bool
    let changed: (SideDrag) -> Void
    let ended: (SideDrag) -> Void
    @State private var side: Bool?
    @State private var origin = CGPoint.zero

    func body(content: Content) -> some View {
        content.background { GeometryReader { space in Color.clear.onChange(of: space.frame(in: .global).origin, initial: true) { _, now in origin = now } } }
            .simultaneousGesture(DragGesture(minimumDistance: 10, coordinateSpace: .global).onChanged { drag in
                if side == nil { side = abs(drag.translation.width) > abs(drag.translation.height) }
                if side == true { changed(value(drag)) }
            }.onEnded { drag in
                if side == true { ended(value(drag)) }
                side = nil
            }, including: on ? .all : .subviews)
    }

    private func value(_ drag: DragGesture.Value) -> SideDrag {
        SideDrag(start: drag.startLocation, at: CGPoint(x: drag.location.x - origin.x, y: drag.location.y - origin.y), by: drag.translation, velocity: drag.velocity.width)
    }
}
