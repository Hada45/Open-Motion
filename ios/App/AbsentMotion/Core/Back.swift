import SwiftUI

final class BackEntry {
    var back: () -> Void = {}
    var covers = true
}

@Observable final class BackStack {
    static let shared = BackStack()
    private(set) var moving: BackEntry?
    private(set) var moved: CGFloat = 0
    @ObservationIgnored private var entries: [BackEntry] = []

    var empty: Bool { !entries.contains(where: \.covers) }
    var leads: Bool { !entries.isEmpty }

    func push(_ entry: BackEntry) { entries.append(entry) }

    func drop(_ entry: BackEntry) {
        entries.removeAll { $0 === entry }
        KeyView.regain()
    }

    func back() -> Bool {
        entries.last?.back()
        return !entries.isEmpty
    }

    func pan(_ gesture: UIScreenEdgePanGestureRecognizer) {
        let side: CGFloat = gesture.edges == .left ? 1 : -1
        let far = gesture.translation(in: gesture.view).x * side, speed = gesture.velocity(in: gesture.view).x * side
        switch gesture.state {
        case .began: moving = entries.last
        case .changed: moved = max(0, far) * side
        case .ended:
            if far > 90 || far + speed * 0.2 > 260 { moving?.back() }
            rest()
        default: rest()
        }
    }

    private func rest() { withAnimation(.fast) { moved = 0 } completion: { [self] in if moved == 0 { moving = nil } } }
}

struct BackEntryHolder: ViewModifier {
    let entry: BackEntry
    let back: () -> Void

    func body(content: Content) -> some View {
        let _ = entry.back = back
        content.onAppear { BackStack.shared.push(entry) }.onDisappear { BackStack.shared.drop(entry) }
    }
}

struct FolderBack: View {
    let back: () -> Void
    @State private var entry = BackEntry()

    var body: some View {
        let _ = entry.covers = false
        Color.clear.modifier(BackEntryHolder(entry: entry, back: back))
    }
}

extension View {
    @ViewBuilder func unread(_ covered: Bool) -> some View {
        if #available(iOS 18, *) { accessibilityHidden(true, isEnabled: covered) } else { accessibilityHidden(covered) }
    }

    func modalPage(_ on: Bool = true) -> some View { accessibilityElement(children: on ? .contain : .ignore).accessibilityAddTraits(!on || TourLive.shared.on ? [] : .isModal) }
}

struct SwipeBack: ViewModifier {
    let back: () -> Void
    @State private var entry = BackEntry()

    func body(content: Content) -> some View {
        let stack = BackStack.shared
        content.offset(x: stack.moving === entry ? stack.moved : 0).modifier(BackEntryHolder(entry: entry, back: back)).modalPage()
    }
}

struct EdgeBack: UIViewRepresentable {
    let right: Bool

    func makeUIView(context: Context) -> Probe { Probe() }

    func updateUIView(_ view: Probe, context: Context) { view.pan.edges = right ? .right : .left }

    static func dismantleUIView(_ view: Probe, coordinator: ()) { view.pan.view?.removeGestureRecognizer(view.pan) }

    final class Probe: UIView, UIGestureRecognizerDelegate {
        private(set) lazy var pan = UIScreenEdgePanGestureRecognizer(target: self, action: #selector(panned))

        override func didMoveToWindow() {
            super.didMoveToWindow()
            isUserInteractionEnabled = false
            pan.delegate = self
            window?.addGestureRecognizer(pan)
        }

        @objc private func panned() { BackStack.shared.pan(pan) }

        func gestureRecognizer(_ gesture: UIGestureRecognizer, shouldReceive touch: UITouch) -> Bool { BackStack.shared.leads && window?.rootViewController?.presentedViewController == nil }

        func gestureRecognizer(_ gesture: UIGestureRecognizer, shouldBeRequiredToFailBy other: UIGestureRecognizer) -> Bool { true }
    }
}
