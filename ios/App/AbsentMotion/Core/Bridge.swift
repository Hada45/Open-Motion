import AmApp
import Observation
import SwiftUI

typealias Scene = AmApp.Scene

final class Cell: NSObject, ReadCell, Observable {
    private let registrar = ObservationRegistrar()
    private var value: Int { 0 }

    func touched() { registrar.access(self, keyPath: \.value) }
    func changed() { registrar.withMutation(of: self, keyPath: \.value) {} }
}

func tr(_ id: Int32, _ args: Any...) -> String {
    let list = KotlinArray<AnyObject>(size: Int32(args.count)) { args[$0.intValue] as AnyObject }
    return Strings.shared.get(id: id, args: list)
}

func trn(_ id: Int32, _ count: Int32, _ args: Any...) -> String {
    let all: [Any] = args.isEmpty ? [count] : args
    return Strings.shared.plural(id: id, count: count, args: KotlinArray<AnyObject>(size: Int32(all.count)) { all[$0.intValue] as AnyObject })
}

func quietly(_ block: @escaping () -> Void) { Reads.shared.quietly(block: block) }

func animate(_ animation: Animation? = .enter, _ block: () -> Void) {
    withAnimation(animation) {
        block()
        Reads.shared.flush()
    }
}

func watching(_ read: () -> Void, changed: @escaping () -> Void) {
    withObservationTracking(read) { DispatchQueue.main.async(execute: changed) }
}

extension Color {
    init(argb: Int32) {
        let v = UInt32(bitPattern: argb)
        self.init(.sRGB, red: Double(v >> 16 & 255) / 255, green: Double(v >> 8 & 255) / 255, blue: Double(v & 255) / 255, opacity: Double(v >> 24) / 255)
    }

    init(_ kotlin: KColor) { self.init(argb: kotlin.argb) }
}

extension UIColor {
    convenience init(argb: Int32) {
        let v = UInt32(bitPattern: argb)
        self.init(red: CGFloat(v >> 16 & 255) / 255, green: CGFloat(v >> 8 & 255) / 255, blue: CGFloat(v & 255) / 255, alpha: CGFloat(v >> 24) / 255)
    }

    convenience init(_ kotlin: KColor) { self.init(argb: kotlin.argb) }

    var argb: Int32 {
        var r: CGFloat = 0, g: CGFloat = 0, b: CGFloat = 0, a: CGFloat = 0
        getRed(&r, green: &g, blue: &b, alpha: &a)
        func byte(_ x: CGFloat) -> UInt32 { UInt32((min(max(x, 0), 1) * 255).rounded()) }
        return Int32(bitPattern: byte(a) << 24 | byte(r) << 16 | byte(g) << 8 | byte(b))
    }
}

extension CGPoint {
    var kotlin: Offset { Offset(x: Float(x), y: Float(y)) }
}

extension Offset {
    var point: CGPoint { CGPoint(x: CGFloat(x), y: CGFloat(y)) }
}

extension KRect {
    var cg: CGRect { CGRect(x: CGFloat(left), y: CGFloat(top), width: CGFloat(right - left), height: CGFloat(bottom - top)) }
}

extension Array {
    subscript(safe index: Int) -> Element? { indices.contains(index) ? self[index] : nil }
}

final class Once<T> {
    private let make: () -> T
    private(set) lazy var value = make()
    init(_ make: @escaping () -> T) { self.make = make }
}

enum Haptic {
    private static let light = UIImpactFeedbackGenerator(style: .light)
    private static let medium = UIImpactFeedbackGenerator(style: .medium)
    private static let selection = UISelectionFeedbackGenerator()
    static var on: Bool { IosHost.shared.state?.settings.vibration ?? true }

    static func tick() { if on { selection.selectionChanged() } }
    static func tap() { if on { light.impactOccurred() } }
    static func hold() { if on { medium.impactOccurred() } }
}

func toast(_ text: String, long: Bool = false) { Toast.companion.makeText(context: nil, text: text, duration: long ? 1 : 0).show() }

extension Layer {
    var shown: String { shownName { tr($0.int32Value) } }
}
