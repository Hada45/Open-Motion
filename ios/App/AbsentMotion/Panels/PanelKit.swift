import AmApp
import SwiftUI

func px(_ v: CGFloat) -> CGFloat { v / 2.8125 }

extension KotlinFloatArray {
    subscript(i: Int) -> Float { self.get(index: Int32(i)) }
    var list: [Float] { (0..<size).map { self.get(index: $0) } }
    convenience init(_ values: [Float]) { self.init(size: Int32(values.count)) { KotlinFloat(value: values[$0.intValue]) } }
}

func fixed(_ value: Float, _ decimals: Int32) -> String { PanelPartsKt.formatFixed(value: value, decimals: decimals) }

func field(_ label: String, _ value: Float, _ unit: String = "", min: Float = -.greatestFiniteMagnitude, max: Float = .greatestFiniteMagnitude) -> KeypadField {
    KeypadField(label: label, value: value, unit: unit, min: min, max: max)
}

func numberKeys(_ fields: [KeypadField], _ active: Int = 0, done: @escaping ([Float]) -> Void) -> KeypadRequest {
    KeypadRequest(fields: fields, active: Int32(active), confirm: false) { done($0.map(\.floatValue)) }
}

extension View {
    func keypad(_ request: Binding<KeypadRequest?>) -> some View {
        layer(request.wrappedValue, order: 1) { open in ValueKeypad(request: open) { request.wrappedValue = nil } }
    }
}

extension EditorState {
    func type(_ fields: [KeypadField], _ active: Int = 0, done: @escaping ([Float]) -> Void) { keypad = numberKeys(fields, active, done: done) }

    func edit(_ key: String? = nil, _ change: @escaping (Layer) -> Layer) { editSelected(key: key, change: change) }
}

struct Hosted<Host: AnyObject, Inside: View>: View {
    let make: () -> Host
    var start: (Host) -> Void = { _ in }
    var stop: (Host) -> Void = { _ in }
    @ViewBuilder let inside: (Host) -> Inside
    @State private var host: Host?

    var body: some View {
        ZStack { if let host { inside(host) } else { Color.clear } }
            .onAppear {
                guard host == nil else { return }
                let made = make()
                start(made)
                host = made
            }
            .onDisappear {
                if let host { stop(host) }
                host = nil
            }
    }
}

struct PadSurface<P: Pad>: UIViewRepresentable {
    let make: (Float) -> P
    var update: (P) -> Void = { _ in }

    final class Holder {
        var pad: P?
        deinit { pad?.close() }
    }

    func makeCoordinator() -> Holder { Holder() }

    func makeUIView(context: Context) -> DrawnView {
        let view = DrawnView(), scale = Float(context.environment.displayScale), pad = make(scale)
        context.coordinator.pad = pad
        update(pad)
        pad.start()
        view.pointer = pad.pointer
        view.paint = { size in Drawn.shared.paint(width: size.width, height: size.height, density: scale) { pad.draw(scope: $0) } }
        view.resized = { size in pad.pointer.size = IntSize(width: Int32(size.width * CGFloat(scale)), height: Int32(size.height * CGFloat(scale))) }
        return view
    }

    func updateUIView(_ view: DrawnView, context: Context) { context.coordinator.pad.map(update) }

    static func dismantleUIView(_ view: DrawnView, coordinator: Holder) {
        coordinator.pad?.close()
        coordinator.pad = nil
    }
}

struct Caption: View {
    let text: String
    var width: CGFloat?

    init(_ text: String, width: CGFloat? = nil) {
        self.text = text
        self.width = width
    }

    var body: some View { label(text, 7.5, Am.Caption).lineLimit(1).fixedSize(horizontal: false, vertical: true).frame(width: width).accessibilityHidden(true) }
}

struct ValueCell: View {
    let text: String
    let color: Color
    var name: String?
    var size: CGFloat = 10.5
    var select: () -> Void = {}
    let type: () -> Void

    var body: some View {
        label(text, size, color).monospacedDigit().lineLimit(1).minimumScaleFactor(0.6).fill().contentShape(Rectangle()).twoTaps(select: select, type: type)
            .accessibilityLabel(name.map { "\($0), \(text)" } ?? text)
    }
}

private struct TwoTaps: ViewModifier {
    let select: () -> Void
    let type: () -> Void
    @State private var last = Date.distantPast

    func body(content: Content) -> some View {
        content.onTapGesture {
            if Date().timeIntervalSince(last) < 0.35 { last = .distantPast; type() } else { last = Date(); select() }
        }
        .accessibilityAddTraits(.isButton).accessibilityAction(.default, type)
    }
}

extension View {
    func twoTaps(select: @escaping () -> Void = {}, type: @escaping () -> Void) -> some View { modifier(TwoTaps(select: select, type: type)) }
    func fieldBack() -> some View { background(Am.Field, in: RoundedRectangle(cornerRadius: 8, style: .continuous)) }
}

struct PadHint: View {
    let text: String
    var size: CGFloat = 15
    init(_ text: String, size: CGFloat = 15) { self.text = text; self.size = size }
    var body: some View { label(text, size, Am.Caption).multilineTextAlignment(.center).lineLimit(2).minimumScaleFactor(0.6).padding(.horizontal, 8).allowsHitTesting(false) }
}
