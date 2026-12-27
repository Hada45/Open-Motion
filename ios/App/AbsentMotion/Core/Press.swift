import AmApp
import SwiftUI

struct PressStyle: ButtonStyle {
    var scale: CGFloat = 0.93
    var tint: Color = .clear
    var hold: ((Bool) -> Void)?

    func makeBody(configuration: Configuration) -> some View { Held(configuration: configuration, scale: scale, tint: tint, hold: hold) }

    private struct Held: View {
        let configuration: ButtonStyle.Configuration
        let scale: CGFloat
        let tint: Color
        let hold: ((Bool) -> Void)?
        @State private var timer: Task<Void, Never>?

        var body: some View {
            configuration.label
                .background(tint.opacity(configuration.isPressed ? 1 : 0))
                .scaleEffect(configuration.isPressed ? scale : 1)
                .animation(.fast, value: configuration.isPressed)
                .onChange(of: configuration.isPressed) { _, down in
                    guard let hold else { return }
                    timer?.cancel()
                    if down {
                        timer = Task {
                            try? await Task.sleep(for: .milliseconds(450))
                            if !Task.isCancelled { hold(true) }
                        }
                    } else { hold(false) }
                }
        }
    }
}

struct Press<Label: View>: View {
    var name: String?
    var enabled = true
    var scale: CGFloat = 0.93
    var dim = 0.35
    var tint: Color = .clear
    var long: (() -> Void)?
    let action: () -> Void
    @ViewBuilder let label: () -> Label
    @State private var held = false
    @State private var naming = false

    init(_ name: String? = nil, enabled: Bool = true, scale: CGFloat = 0.93, dim: Double = 0.35, tint: Color = .clear, long: (() -> Void)? = nil, action: @escaping () -> Void, @ViewBuilder label: @escaping () -> Label) {
        self.name = name
        self.enabled = enabled
        self.scale = scale
        self.dim = dim
        self.tint = tint
        self.long = long
        self.action = action
        self.label = label
    }

    var body: some View {
        Button { if held { held = false } else { action() } } label: { label().contentShape(Rectangle()) }
            .buttonStyle(PressStyle(scale: scale, tint: tint, hold: name == nil && long == nil ? nil : hold))
            .when(long != nil && DeskLayoutKt.deskLayout) { $0.overlay { RightClick { _ in if enabled { long?() } } } }
            .disabled(!enabled)
            .dimmed(!enabled && dim < 1, dim)
            .when(name != nil) { $0.accessibilityLabel(name ?? "") }
            .accessibilityHidden(false)
            .hoverEffect(.highlight)
            .nameTag(naming ? name : nil)
    }

    private func hold(_ on: Bool) {
        if on {
            held = true
            Haptic.hold()
            if let long { long() } else { naming = true }
        } else if naming {
            Task { try? await Task.sleep(for: .seconds(1)); naming = false }
            Task { try? await Task.sleep(for: .milliseconds(80)); held = false }
        } else if long != nil {
            Task { try? await Task.sleep(for: .milliseconds(80)); held = false }
        }
    }
}

struct NameTag: Equatable {
    let text: String
    let bounds: Anchor<CGRect>
    static func == (a: NameTag, b: NameTag) -> Bool { a.text == b.text }
}

struct NameTagKey: PreferenceKey {
    static var defaultValue: NameTag? { nil }
    static func reduce(value: inout NameTag?, nextValue: () -> NameTag?) { value = value ?? nextValue() }
}

extension View {
    func nameTag(_ text: String?) -> some View {
        anchorPreference(key: NameTagKey.self, value: .bounds) { bounds in text.flatMap { $0.isEmpty ? nil : NameTag(text: $0, bounds: bounds) } }
    }
}

struct NameTagView: View {
    let tag: NameTag
    @State private var size = CGSize.zero

    var body: some View {
        GeometryReader { space in
            let anchor = space[tag.bounds]
            let above = anchor.minY - 8 - size.height
            let x = min(max(anchor.midX - size.width / 2, 8), max(space.size.width - size.width - 8, 8))
            label(tag.text, 13, .white).multilineTextAlignment(.center).padding(.horizontal, 12).padding(.vertical, 6).frame(maxWidth: 240)
                .fixedSize(horizontal: false, vertical: true)
                .background(Color.black.opacity(0.75), in: RoundedRectangle(cornerRadius: 16)).glass(RoundedRectangle(cornerRadius: 16))
                .onGeometryChange(for: CGSize.self) { $0.size } action: { size = $0 }
                .fixedSize()
                .offset(x: x, y: above >= 8 ? above : anchor.maxY + 8)
        }
        .allowsHitTesting(false)
        .transition(.opacity)
    }
}

struct BarButton: View {
    let icon: ImageVector
    let name: String
    var width: CGFloat = 44
    var height: CGFloat = 42
    var enabled = true
    var size = CGSize(width: 24, height: 24)
    var tint: Color?
    var long: (() -> Void)?
    let action: () -> Void

    init(_ icon: ImageVector, _ name: String, width: CGFloat = 44, height: CGFloat = 42, enabled: Bool = true, size: CGSize = CGSize(width: 24, height: 24), tint: Color? = nil, long: (() -> Void)? = nil, action: @escaping () -> Void) {
        self.icon = icon
        self.name = name
        self.width = width
        self.height = height
        self.enabled = enabled
        self.size = size
        self.tint = tint
        self.long = long
        self.action = action
    }

    var body: some View {
        Press(name, enabled: enabled, long: long, action: action) {
            Icon(icon, width: size.width, height: size.height, tint ?? Am.OnDark).frame(width: width, height: height)
        }
    }
}

struct GlassButton: View {
    let icon: ImageVector
    let name: String
    var size: CGFloat = 40
    var tint: Color?
    var ink: Color?
    var enabled = true
    var long: (() -> Void)?
    let action: () -> Void

    init(_ icon: ImageVector, _ name: String, size: CGFloat = 40, tint: Color? = nil, ink: Color? = nil, enabled: Bool = true, long: (() -> Void)? = nil, action: @escaping () -> Void) {
        self.icon = icon
        self.name = name
        self.size = size
        self.tint = tint
        self.ink = ink
        self.enabled = enabled
        self.long = long
        self.action = action
    }

    var body: some View {
        Press(name, enabled: enabled, long: long, action: action) {
            Icon(icon, size * 0.55, ink ?? Am.OnDark).frame(width: size, height: size).glass(Circle(), tint: tint, interactive: true)
        }
    }
}
