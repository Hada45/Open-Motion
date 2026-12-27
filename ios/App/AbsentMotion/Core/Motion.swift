import SwiftUI

extension Animation {
    static let fast = Animation.timingCurve(0, 0, 0.2, 1, duration: 0.15)
    static let enter = Animation.timingCurve(0, 0, 0.2, 1, duration: 0.21)
    static let leave = Animation.timingCurve(0.4, 0, 1, 1, duration: 0.15)
    static let slide = Animation.timingCurve(0, 0, 0.2, 1, duration: 0.32)
}

struct GlassGroup<Content: View>: View {
    var spacing: CGFloat = 12
    @ViewBuilder let content: () -> Content

    var body: some View {
        if #available(iOS 26, *) { GlassEffectContainer(spacing: spacing, content: content) } else { content() }
    }
}

extension View {
    @ViewBuilder func glass(_ shape: some Shape = Capsule(), tint: Color? = nil, interactive: Bool = false) -> some View {
        if #available(iOS 26, *) {
            glassEffect(interactive ? .regular.tint(tint).interactive() : .regular.tint(tint), in: shape)
        } else {
            background { ZStack { shape.fill(.ultraThinMaterial); shape.fill(tint ?? .clear); shape.stroke(.white.opacity(0.14), lineWidth: 0.5) } }
        }
    }

    func darkGlass(_ shape: some Shape = Capsule(), interactive: Bool = false) -> some View { background(Color.black.opacity(0.45), in: shape).glass(shape, interactive: interactive) }

    func pane(_ radius: CGFloat, _ fill: Color = .clear) -> some View {
        let shape = RoundedRectangle(cornerRadius: radius, style: .continuous)
        return background { shape.fill(fill).glass(shape) }.contentShape(shape)
    }

    func dimmed(_ on: Bool = true, _ level: Double = 0.35) -> some View { modifier(Dimmed(on: on, level: level)) }

    func box(_ width: CGFloat, _ height: CGFloat? = nil, _ alignment: Alignment = .center) -> some View { frame(width: width, height: height ?? width, alignment: alignment) }

    func fill(_ alignment: Alignment = .center) -> some View { frame(maxWidth: .infinity, maxHeight: .infinity, alignment: alignment) }

    func spoken(_ name: String, _ value: String = "", on: Bool = false, action: @escaping () -> Void) -> some View {
        accessibilityElement(children: .ignore).accessibilityLabel(name).accessibilityValue(value).accessibilityAddTraits(on ? [.isButton, .isSelected] : .isButton).accessibilityAction(.default, action)
    }
    func wide(_ alignment: Alignment = .center) -> some View { frame(maxWidth: .infinity, alignment: alignment) }

    func tall(_ alignment: Alignment = .center) -> some View { frame(maxHeight: .infinity, alignment: alignment) }

    func rounded(_ radius: CGFloat) -> some View { clipShape(RoundedRectangle(cornerRadius: radius, style: .continuous)) }

    @ViewBuilder func when<T: View>(_ on: Bool, _ change: (Self) -> T) -> some View { if on { change(self) } else { self } }
}

struct Appear: ViewModifier {
    let rise: CGFloat
    let delay: Double
    @State private var shown = false

    func body(content: Content) -> some View {
        content.opacity(shown ? 1 : 0).offset(y: shown ? 0 : rise).onAppear { withAnimation(.enter.delay(delay)) { shown = true } }
    }
}

extension View {
    func enterFade(rise: CGFloat = 0, delay: Double = 0) -> some View { modifier(Appear(rise: rise, delay: delay)) }
}

private struct DimmedKey: EnvironmentKey { static let defaultValue = false }

private extension EnvironmentValues {
    var dimmed: Bool { get { self[DimmedKey.self] } set { self[DimmedKey.self] = newValue } }
}

private struct Dimmed: ViewModifier {
    let on: Bool
    let level: Double
    @Environment(\.dimmed) private var already

    func body(content: Content) -> some View { content.transformEnvironment(\.dimmed) { $0 = $0 || on }.opacity(on && !already ? level : 1) }
}
