import AmApp
import CoreText
import SwiftUI

enum Typefaces {
    private static var descriptors: [String: [CTFontDescriptor]] = [:]
    private static let lock = NSLock()

    static func font(_ path: String, index: Int = 0, weight: CGFloat = 400, size: CGFloat) -> CTFont {
        lock.lock()
        let found = descriptors[path] ?? (CTFontManagerCreateFontDescriptorsFromURL(URL(fileURLWithPath: path) as CFURL) as? [CTFontDescriptor] ?? [])
        descriptors[path] = found
        lock.unlock()
        guard let base = found[safe: index] ?? found.first else { return CTFontCreateUIFontForLanguage(.system, size, nil)! }
        let axis = 0x77676874
        let varied = CTFontDescriptorCreateCopyWithVariation(base, NSNumber(value: axis), weight)
        return CTFontCreateWithFontDescriptor(varied, size, nil)
    }
}

enum UiType {
    private static var key: String?
    private static var files: [(path: String, bold: Bool)] = []

    private static func load(_ name: String?) {
        guard key != (name ?? "") else { return }
        key = name ?? ""
        files = name.map { UiFontFiles.shared.paths(name: $0).map { (path: $0, bold: $0 != UiFontFiles.shared.paths(name: name ?? "").first) } } ?? []
    }

    static func font(_ size: CGFloat, _ weight: Font.Weight = .regular) -> Font {
        load(IosHost.shared.state?.settings.uiFont)
        let scaled = UIFontMetrics.default.scaledValue(for: size)
        guard let regular = files.first else { return .system(size: scaled, weight: weight) }
        let heavy = weight == .bold || weight == .semibold || weight == .heavy
        if heavy, let bold = files.first(where: \.bold) { return Font(Typefaces.font(bold.path, weight: 700, size: scaled)) }
        return Font(Typefaces.font(regular.path, size: scaled)).weight(weight)
    }

    static func ui(_ size: CGFloat, _ weight: UIFont.Weight = .regular) -> UIFont {
        load(IosHost.shared.state?.settings.uiFont)
        let scaled = UIFontMetrics.default.scaledValue(for: size)
        guard let regular = files.first else { return .systemFont(ofSize: scaled, weight: weight) }
        let heavy = weight.rawValue >= UIFont.Weight.semibold.rawValue
        return Typefaces.font((heavy ? files.first(where: \.bold) : nil)?.path ?? regular.path, weight: heavy ? 700 : 400, size: scaled) as UIFont
    }
}

func label(_ text: String, _ size: CGFloat, _ color: Color, _ weight: Font.Weight = .regular) -> Text {
    Text(verbatim: text).font(UiType.font(size, weight)).foregroundStyle(color)
}

func tileLines(_ text: String) -> Int {
    text.contains(" ") || text.unicodeScalars.contains { $0.value >= 0x2E80 || (0x0E00...0x0EFF).contains($0.value) } ? 2 : 1
}

struct EvenRow<Content: View>: View {
    let texts: [String]
    let size: CGFloat
    var inset: CGFloat = 6
    var bold = false
    @ViewBuilder let content: (CGFloat) -> Content

    var body: some View {
        GeometryReader { space in
            let font = UiType.ui(size, bold ? .bold : .medium), widest = texts.map { ($0 as NSString).size(withAttributes: [.font: font]).width }.max() ?? 0
            let room = space.size.width / CGFloat(max(texts.count, 1)) - inset - 1
            content(size * min(1, max(0.62, room / max(widest, 1))))
        }
    }
}
