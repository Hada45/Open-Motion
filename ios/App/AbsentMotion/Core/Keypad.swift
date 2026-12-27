import AmApp
import SwiftUI

struct ValueKeypad: View {
    let request: KeypadRequest
    let close: () -> Void
    @State private var active = 0
    @State private var texts: [String] = []
    @State private var selected = true

    var body: some View {
        ZStack(alignment: .bottom) {
            Scrim(dim: 0.35, close: close)
            VStack(spacing: 12) {
                HStack(spacing: 6) { ForEach(texts.indices, id: \.self) { box($0) } }.frame(height: 46)
                grid
            }
            .padding(12).frame(maxWidth: 460)
            .pane(30, Am.TimelineBg.opacity(0.7))
            .padding(8)
            .transition(.move(edge: .bottom))
        }
        .onAppear {
            active = min(max(Int(request.active), 0), request.fields.count - 1)
            texts = request.fields.map { PanelPartsKt.formatPlain(value: $0.value) }
        }
        .modifier(HardwareKeys { key in type(key) })
        .accessibilityAddTraits(.isModal).accessibilityAction(.escape, close)
    }

    private func box(_ i: Int) -> some View {
        let field = request.fields[i]
        let range = request.fields.count <= 2 ? NumberTextKt.keypadRange(min: field.min, max: field.max, unit: field.unit) : nil
        let on = i == active
        return VStack(alignment: .leading, spacing: 0) {
            label([field.label, range ?? ""].filter { !$0.isEmpty }.joined(separator: "  "), 10.5, [Am.AccentGlow, Am.OnDark, Am.Cool][i % 3]).lineLimit(1).minimumScaleFactor(0.7)
            label(texts[i] + field.unit, 18, NumberTextKt.keypadOutside(text: texts[i], min: field.min, max: field.max) ? Am.Gold : Am.OnDark).monospacedDigit().lineLimit(1).minimumScaleFactor(0.6)
                .background(on && selected ? Am.CoolDeep : .clear).wide(.trailing)
        }
        .padding(.horizontal, 8).padding(.vertical, 4).fill()
        .background(on ? Am.PreviewBg : Am.PanelInset, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
        .overlay { if on { RoundedRectangle(cornerRadius: 12, style: .continuous).stroke(Am.AccentGlow, lineWidth: 1) } }
        .contentShape(Rectangle()).onTapGesture { active = i; selected = true }
        .spoken(field.label, texts[i] + field.unit, on: on) { active = i; selected = true }
    }

    private var grid: some View {
        GlassGroup(spacing: 6) {
            HStack(spacing: 6) {
                VStack(spacing: 6) {
                    ForEach(["789", "456", "123"], id: \.self) { row in HStack(spacing: 6) { ForEach(Array(row), id: \.self) { c in cap { type(c) } label: { digit(String(c)) } } } }
                    HStack(spacing: 6) {
                        cap(Am.KeySymbol) { type("-") } label: { digit("\u{B1}") }
                        cap { type("0") } label: { digit("0") }
                        cap(Am.KeySymbol) { type(".") } label: { digit(".") }
                    }
                }
                VStack(spacing: 6) {
                    cap(Am.KeySymbol) { type("\u{8}") } label: { Icon(PanelIcons.shared.Backspace) }.accessibilityLabel(tr(R.a11y_backspace))
                    cap(Am.Accent, height: 146) { done() } label: { Icon(PanelIcons.shared.Check, 30, Am.OnAccent) }.accessibilityLabel(tr(R.done))
                }
                .frame(width: 78)
            }
        }
        .frame(height: 196)
    }

    private func digit(_ text: String) -> Text { label(text, 21, Am.OnDark, .medium) }

    private func cap<L: View>(_ tint: Color? = nil, height: CGFloat = 44, action: @escaping () -> Void, @ViewBuilder label: @escaping () -> L) -> some View {
        Press(scale: 0.95) { Haptic.tap(); action() } label: { label().frame(maxWidth: .infinity).frame(height: height).glass(RoundedRectangle(cornerRadius: 14, style: .continuous), tint: tint ?? Am.KeyDigit, interactive: true) }
    }

    private func type(_ c: Character) {
        guard texts.indices.contains(active) else { return }
        let t = texts[active]
        switch c {
        case "\r": return done()
        case "\t": active = (active + 1) % texts.count; selected = true; return
        case "\u{8}": texts[active] = selected ? "" : String(t.dropLast())
        case "-": texts[active] = t.hasPrefix("-") ? String(t.dropFirst()) : "-" + t
        case ".", ",": texts[active] = selected ? "0." : t.contains(".") ? t : t.isEmpty || t == "-" ? t + "0." : t + "."
        case _ where c.isNumber: texts[active] = selected ? String(c) : t == "0" ? String(c) : t == "-0" ? "-\(c)" : t.count >= 12 ? t : t + String(c)
        default: return
        }
        selected = false
    }

    private func done() {
        request.onDone(InlineValueKt.typedValues(fields: request.fields, texts: texts))
        close()
    }
}
