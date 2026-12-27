import AmApp
import SwiftUI

private struct BubbleKey: EnvironmentKey { static let defaultValue = false }

extension EnvironmentValues {
    var bubble: Bool { get { self[BubbleKey.self] } set { self[BubbleKey.self] = newValue } }
}

struct DoneKeyboard: ViewModifier {
    func body(content: Content) -> some View {
        content.submitLabel(.done).toolbar {
            ToolbarItemGroup(placement: .keyboard) {
                Spacer()
                Button(tr(R.done)) { UIApplication.shared.sendAction(#selector(UIResponder.resignFirstResponder), to: nil, from: nil, for: nil) }
            }
        }
    }
}

struct PrefDivider: View {
    var inset: CGFloat = 16
    @Environment(\.bubble) private var bubble

    var body: some View { (bubble ? Am.HomeLine.opacity(0.65) : Am.HomeLine).frame(height: 1).padding(.horizontal, bubble ? 18 : inset) }
}

struct PrefSwitch: View {
    let text: String
    let on: Bool
    var enabled = true
    let change: (Bool) -> Void
    @Environment(\.bubble) private var bubble

    init(_ text: String, _ on: Bool, enabled: Bool = true, change: @escaping (Bool) -> Void) {
        self.text = text
        self.on = on
        self.enabled = enabled
        self.change = change
    }

    var body: some View {
        HStack(spacing: 12) {
            label(text, bubble ? 15 : 12, Am.HomeInk, bubble ? .medium : .bold).wide(.leading).multilineTextAlignment(.leading)
            ThinSwitch(on, enabled: enabled, tint: Am.HomeAccent, change: change)
        }
        .padding(.horizontal, bubble ? 18 : 15).padding(.vertical, bubble ? 8 : 4).frame(minHeight: bubble ? 52 : 44)
        .contentShape(Rectangle()).onTapGesture { if enabled { Haptic.tap(); change(!on) } }
        .dimmed(!enabled).accessibilityElement(children: .combine)
    }
}

struct PrefAction: View {
    let text: String
    var value: String?
    var chevron = true
    var busy = false
    let action: () -> Void
    @Environment(\.bubble) private var bubble

    init(_ text: String, value: String? = nil, chevron: Bool = true, busy: Bool = false, action: @escaping () -> Void) {
        self.text = text
        self.value = value
        self.chevron = chevron
        self.busy = busy
        self.action = action
    }

    var body: some View {
        Press(scale: 0.98, action: action) {
            HStack(spacing: 0) {
                label(text, bubble ? 15 : 13, Am.HomeInk, bubble ? .medium : .regular).wide(.leading).multilineTextAlignment(.leading)
                if let value { label(value, bubble ? 14 : 13, Am.HomeMid).lineLimit(1) }
                if busy { Spinner(size: 16, color: Am.HomeMid).box(24) } else if chevron { Icon(HomeIcons.shared.ChevronRight, 22, Am.HomeMid) }
            }
            .padding(.leading, bubble ? 18 : 15).padding(.trailing, chevron ? 12 : bubble ? 18 : 15).padding(.vertical, bubble ? 8 : 4).frame(minHeight: bubble ? 52 : 44)
        }
        .accessibilityLabel(text).accessibilityValue(value ?? "")
    }
}

struct PrefNote: View {
    let text: String
    @Environment(\.bubble) private var bubble
    var body: some View { label(text, 12, Am.HomeMid).lineSpacing(1).padding(.horizontal, bubble ? 18 : 10).wide(.leading).multilineTextAlignment(.leading) }
}

struct PrefBlock<Content: View>: View {
    let title: String
    var note: String?
    @ViewBuilder let content: () -> Content
    @Environment(\.bubble) private var bubble

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            label(title, 13, Am.HomeMid).padding(.leading, bubble ? 18 : 10).padding(.top, 10).padding(.bottom, 10).wide(.leading).accessibilityAddTraits(.isHeader)
            content()
            if let note { PrefNote(text: note).padding(.top, 8) }
            Color.clear.frame(height: 10)
        }
    }
}

struct PrefChoices: View {
    let labels: [String]
    let chosen: Int
    let pick: (Int) -> Void
    @Environment(\.bubble) private var bubble

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: 6, style: .continuous)
        EvenRow(texts: labels.map { $0.uppercased() }, size: 14, inset: 4) { size in HStack(spacing: 0) {
            ForEach(Array(labels.enumerated()), id: \.offset) { i, text in
                let on = i == chosen
                Press(text, scale: 1, action: { if !on { Haptic.tick(); pick(i) } }) {
                    label(text.uppercased(), size, on ? Am.OnNavyAccent : Am.Navy, .medium).lineLimit(1).minimumScaleFactor(9.0 / 14).padding(.horizontal, 2).fill()
                        .background(on ? Am.Navy : .clear, in: shape).contentShape(shape)
                }
                .accessibilityAddTraits(on ? .isSelected : [])
            }
        } }
        .padding(3).frame(height: 38).background(Am.Card, in: shape).padding(.horizontal, bubble ? 15 : 10)
    }
}

struct PrefRadio: View {
    let text: String
    let on: Bool
    let action: () -> Void
    @Environment(\.bubble) private var bubble

    var body: some View {
        Press(scale: 0.98, action: { Haptic.tick(); action() }) {
            HStack(spacing: 6) {
                Image(systemName: on ? "largecircle.fill.circle" : "circle").font(.system(size: 20)).foregroundStyle(on ? Am.HomeAccent : Am.HomeMid).box(24)
                label(text, 13, Am.HomeInk).multilineTextAlignment(.leading).wide(.leading)
            }
            .padding(.horizontal, bubble ? 18 : 10).frame(minHeight: 44)
        }
        .accessibilityLabel(text).accessibilityAddTraits(on ? .isSelected : [])
    }
}

struct PrefMenu<Items: View>: View {
    let text: String
    var swatch: Color?
    var wide = false
    var width: CGFloat = 150
    var size: CGFloat = 14
    @ViewBuilder let items: () -> Items

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: 10, style: .continuous)
        Menu(content: items) {
            HStack(spacing: 0) {
                if let swatch { Circle().fill(swatch).box(16).padding(.trailing, 8) }
                label(text, size, Am.Navy).lineLimit(1).wide(.leading)
                Icon(HomeIcons.shared.ChevronDown, 24, Am.Navy)
            }
            .padding(.leading, 10).padding(.trailing, 4).frame(width: wide ? nil : width, height: 37).frame(maxWidth: wide ? .infinity : nil).background(Am.Card, in: shape).contentShape(shape)
        }
        .accessibilityLabel(text)
    }
}

struct PrefPickerRow<Picker: View>: View {
    let title: String
    @ViewBuilder let picker: (Bool) -> Picker

    var body: some View {
        ViewThatFits(in: .horizontal) {
            HStack(spacing: 0) {
                label(title, 12, Am.HomeInk, .bold).padding(.trailing, 8).wide(.leading).multilineTextAlignment(.leading)
                picker(false)
            }
            .padding(.horizontal, 15).frame(minHeight: 44).frame(minWidth: 330)
            VStack(alignment: .leading, spacing: 6) {
                label(title, 12, Am.HomeInk, .bold).padding(.trailing, 8).multilineTextAlignment(.leading)
                picker(true)
            }
            .padding(.horizontal, 15).padding(.vertical, 8).wide(.leading)
        }
    }
}

enum Dots {
    static func image(_ argb: Int32?) -> UIImage {
        let size = CGSize(width: 18, height: 18)
        return UIGraphicsImageRenderer(size: size).image { _ in
            let rect = CGRect(origin: .zero, size: size).insetBy(dx: 1, dy: 1)
            if let argb { UIColor(argb: argb).setFill(); UIBezierPath(ovalIn: rect).fill() } else { UIColor.label.withAlphaComponent(0.5).setStroke(); UIBezierPath(ovalIn: rect).stroke() }
        }
        .withRenderingMode(.alwaysOriginal)
    }
}

struct PrefChoice: View {
    let text: String
    var dot: Int32?
    var showsDot = false
    let on: Bool
    let action: () -> Void

    var body: some View {
        Toggle(isOn: Binding(get: { on }, set: { _ in action() })) {
            if showsDot { Label { Text(verbatim: text) } icon: { Image(uiImage: Dots.image(dot)) } } else { Text(verbatim: text) }
        }
    }
}

struct Pill: View {
    let text: String
    let fill: Color
    let ink: Color
    var padding: CGFloat = 14
    var busy = false
    var tall = false
    var action: (() -> Void)?

    var body: some View {
        let face = ZStack {
            label(text, 13, ink).lineSpacing(0).multilineTextAlignment(.center).lineLimit(2).opacity(busy ? 0 : 1)
            if busy { Spinner(size: 16, color: ink) }
        }
        .padding(.horizontal, padding).padding(.vertical, 6).frame(minHeight: 38).frame(maxWidth: tall ? .infinity : nil, maxHeight: tall ? .infinity : nil).background(fill, in: Capsule())
        if let action { Press(text, scale: 0.97, action: action) { face } } else { face }
    }
}

struct LinkRow: View {
    let text: String
    var value: String?
    let action: () -> Void

    init(_ text: String, value: String? = nil, action: @escaping () -> Void) {
        self.text = text
        self.value = value
        self.action = action
    }

    var body: some View { PrefAction(text, value: value, action: action).background(Am.HomePanel, in: RoundedRectangle(cornerRadius: 7, style: .continuous)).padding(.horizontal, 6) }
}

struct FreshLinks: ViewModifier {
    @Binding var links: ReportLinks

    func body(content: Content) -> some View { content.task { links = (try? await HomeHostKt.freshLinks()) ?? links } }
}

func openLink(_ url: String, _ open: OpenURLAction) { if let link = URL(string: url) { open(link) } }

extension UiText { var shown: String { resolve(context: nil) } }

func shownBytes(_ bytes: Int64) -> String { ExportOptionsKt.formatBytes(bytes: bytes) }
