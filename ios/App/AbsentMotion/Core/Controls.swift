import AmApp
import SwiftUI

struct ThinSwitch: View {
    let on: Bool
    var enabled = true
    var tint: Color?
    var name = ""
    let change: (Bool) -> Void

    init(_ on: Bool, enabled: Bool = true, tint: Color? = nil, name: String = "", change: @escaping (Bool) -> Void) {
        self.on = on
        self.enabled = enabled
        self.tint = tint
        self.name = name
        self.change = change
    }

    var body: some View {
        Toggle(name, isOn: Binding(get: { on }, set: { Haptic.tap(); change($0) })).labelsHidden().padding(.trailing, 2).tint(tint ?? Am.AccentLit).disabled(!enabled)
    }
}

struct SwitchRow: View {
    let text: String
    let on: Bool
    var enabled = true
    var home = true
    let change: (Bool) -> Void

    init(_ text: String, _ on: Bool, enabled: Bool = true, home: Bool = true, change: @escaping (Bool) -> Void) {
        self.text = text
        self.on = on
        self.enabled = enabled
        self.home = home
        self.change = change
    }

    var body: some View {
        HStack(spacing: 12) {
            label(text, home ? 15 : 14, home ? Am.HomeInk : Am.OnDark, home ? .medium : .regular).wide(.leading).multilineTextAlignment(.leading)
            ThinSwitch(on, enabled: enabled, tint: home ? Am.HomeAccent : nil, change: change)
        }
        .padding(.horizontal, home ? 18 : 8).padding(.vertical, home ? 8 : 0).frame(minHeight: home ? 52 : 40)
        .contentShape(Rectangle()).onTapGesture { if enabled { Haptic.tap(); change(!on) } }
        .dimmed(!enabled)
        .accessibilityElement(children: .combine)
    }
}

struct ThinSlider: View {
    let value: Float
    var range: ClosedRange<Float> = 0...1
    var enabled = true
    var tint: Color?
    var track: Color?
    var thumb: Color?
    var glass = false
    var done: () -> Void = {}
    let change: (Float) -> Void

    init(_ value: Float, range: ClosedRange<Float> = 0...1, enabled: Bool = true, tint: Color? = nil, track: Color? = nil, thumb: Color? = nil, glass: Bool = false, done: @escaping () -> Void = {}, change: @escaping (Float) -> Void) {
        self.value = value
        self.range = range
        self.enabled = enabled
        self.tint = tint
        self.track = track
        self.thumb = thumb
        self.glass = glass
        self.done = done
        self.change = change
    }

    var body: some View {
        Group { if glass { slider } else { line.accessibilityRepresentation { slider } } }
            .disabled(!enabled).dimmed(!enabled).frame(height: 32)
    }

    private var held: Float { min(max(value, range.lowerBound), range.upperBound) }

    private var slider: some View {
        Slider(value: Binding(get: { held }, set: { change($0) }), in: range) { editing in if !editing { done() } }.tint(tint ?? Am.AccentLit)
    }

    private var line: some View {
        GeometryReader { space in
            let r: CGFloat = 6.4, width = max(space.size.width - 2 * r, 1), y = space.size.height / 2
            let span = range.upperBound - range.lowerBound, x = r + CGFloat((held - range.lowerBound) / (span > 0 ? span : 1)) * width
            let put: (CGFloat) -> Void = { change(range.lowerBound + Float(min(max(($0 - r) / width, 0), 1)) * span) }
            let stroke = StrokeStyle(lineWidth: 2.1, lineCap: .round)
            ZStack {
                Path { $0.move(to: CGPoint(x: r, y: y)); $0.addLine(to: CGPoint(x: r + width, y: y)) }.stroke(track ?? Am.Well, style: stroke)
                Path { $0.move(to: CGPoint(x: r, y: y)); $0.addLine(to: CGPoint(x: x, y: y)) }.stroke(tint ?? Am.AccentLit, style: stroke)
                Circle().fill(thumb ?? tint ?? Am.AccentLit).frame(width: 2 * r, height: 2 * r).position(x: x, y: y)
            }
            .contentShape(Rectangle())
            .onTapGesture { place in put(place.x); done() }
            .sideDrag(enabled, changed: { put($0.at.x) }, ended: { _ in done() })
        }
        .environment(\.layoutDirection, .leftToRight)
    }
}

private struct Capped: Layout {
    let height: CGFloat

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let size = subviews[0].sizeThatFits(ProposedViewSize(width: proposal.width, height: nil))
        return CGSize(width: size.width, height: min(size.height, height, proposal.height ?? .infinity))
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        subviews[0].place(at: bounds.origin, proposal: ProposedViewSize(bounds.size))
    }
}

extension View {
    func capped(_ height: CGFloat) -> some View { Capped(height: height) { self } }
}

struct FlowLayout: Layout {
    var spacing: CGFloat = 8

    private func rows(_ width: CGFloat, _ subviews: Subviews) -> [(frame: CGRect, index: Int)] {
        var out: [(CGRect, Int)] = [], x: CGFloat = 0, y: CGFloat = 0, height: CGFloat = 0
        for (i, view) in subviews.enumerated() {
            var size = view.sizeThatFits(.unspecified)
            if size.width > width { size = view.sizeThatFits(ProposedViewSize(width: width, height: nil)) }
            if x > 0, x + size.width > width + 0.5 { x = 0; y += height + spacing; height = 0 }
            out.append((CGRect(x: x, y: y, width: size.width, height: size.height), i))
            x += size.width + spacing
            height = max(height, size.height)
        }
        return out
    }

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let placed = rows(proposal.width ?? .greatestFiniteMagnitude, subviews)
        return CGSize(width: proposal.width ?? placed.map(\.frame.maxX).max() ?? 0, height: placed.map(\.frame.maxY).max() ?? 0)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        for (frame, i) in rows(bounds.width, subviews) { subviews[i].place(at: CGPoint(x: bounds.minX + frame.minX, y: bounds.minY + frame.minY), proposal: ProposedViewSize(frame.size)) }
    }
}

struct Chip: View {
    let text: String
    let on: Bool
    var enabled = true
    var home = true
    var large = false
    let action: () -> Void

    init(_ text: String, _ on: Bool, enabled: Bool = true, home: Bool = true, large: Bool = false, action: @escaping () -> Void) {
        self.text = text
        self.on = on
        self.enabled = enabled
        self.home = home
        self.large = large
        self.action = action
    }

    var body: some View {
        Press(enabled: enabled, action: action) {
            label(text, large ? 17 : 15, on ? (large ? Am.OnNavy : home ? Am.OnNavyAccent : Am.OnAccent) : home ? (large ? Am.HomeDim : Am.Navy) : Am.OnDark, .medium).lineLimit(1).minimumScaleFactor(0.65).padding(.horizontal, large ? 16 : 14).frame(minHeight: large ? 40 : 36)
                .glass(Capsule(), tint: on ? (home ? Am.Navy : Am.Accent) : home ? Am.Card : nil, interactive: true)
        }
        .accessibilityLabel(text).accessibilityAddTraits(on ? .isSelected : [])
    }
}

struct Chips: View {
    let options: [String]
    let selected: Int
    var enabled = true
    var home = true
    let pick: (Int) -> Void

    init(_ options: [String], _ selected: Int, enabled: Bool = true, home: Bool = true, pick: @escaping (Int) -> Void) {
        self.options = options
        self.selected = selected
        self.enabled = enabled
        self.home = home
        self.pick = pick
    }

    var body: some View { FlowLayout { ForEach(options.indices, id: \.self) { i in Chip(options[i], i == selected, enabled: enabled, home: home) { pick(i) } } } }
}

struct Segments: View {
    let options: [String]
    let selected: Int
    var enabled = true
    var height: CGFloat = 32
    let pick: (Int) -> Void
    @Namespace private var space

    init(_ options: [String], _ selected: Int, enabled: Bool = true, height: CGFloat = 32, pick: @escaping (Int) -> Void) {
        self.options = options
        self.selected = selected
        self.enabled = enabled
        self.height = height
        self.pick = pick
    }

    var body: some View {
        EvenRow(texts: options, size: 13, inset: 12) { size in HStack(spacing: 0) {
            ForEach(options.indices, id: \.self) { i in
                Button { if i != selected { Haptic.tick(); withAnimation(.fast) { pick(i) } } } label: {
                    label(options[i], size, i == selected ? Am.OnAccent : Am.OnDark, .medium).lineLimit(1).minimumScaleFactor(0.65).padding(.horizontal, 6).fill()
                        .background { if i == selected { Capsule().fill(Am.Accent).matchedGeometryEffect(id: "on", in: space) } }.contentShape(Capsule())
                }
                .buttonStyle(.plain).accessibilityAddTraits(i == selected ? .isSelected : [])
            }
        } }
        .padding(2).frame(height: height).background(Am.PanelInset, in: Capsule()).disabled(!enabled).dimmed(!enabled)
    }
}

struct SearchField: View {
    @Binding var text: String
    var hint: String
    var home: Bool
    var focusNow: Bool
    var close: (() -> Void)?
    @FocusState private var focused: Bool

    init(_ text: Binding<String>, hint: String? = nil, home: Bool = false, focusNow: Bool = false, close: (() -> Void)? = nil) {
        _text = text
        self.hint = hint ?? tr(R.search_hint)
        self.home = home
        self.focusNow = focusNow
        self.close = close
    }

    var body: some View {
        let ink = home ? Am.Navy : Am.OnDark, faint = home ? Am.HomeDim : Am.OnDarkDim
        HStack(spacing: 6) {
            Icon(TextIcons.shared.Search, 16, faint)
            TextField("", text: $text, prompt: label(hint, 14, faint)).font(UiType.font(14)).foregroundStyle(ink).tint(Am.Accent)
                .focused($focused).submitLabel(.search).autocorrectionDisabled().textInputAutocapitalization(.never).onSubmit { focused = false }
            if !text.isEmpty || close != nil {
                Press(tr(R.search_clear)) { text = ""; if let close { close() } else { focused = true } } label: { Icon(ChromeIcons.shared.CloseThick, 14, ink).frame(width: 30, height: 30) }
            }
        }
        .padding(.leading, 12).padding(.trailing, 4).frame(minHeight: 32, maxHeight: 38).glass(Capsule(), tint: home ? Am.Card : nil)
        .onAppear { if focusNow { focused = true } }
    }
}

struct NoMatches: View {
    let text: String
    var color: Color?

    init(_ query: String, _ message: Int32, color: Color? = nil) {
        text = tr(message, query.trimmingCharacters(in: .whitespaces))
        self.color = color
    }

    var body: some View { label(text, 13, color ?? Am.OnDarkDim).multilineTextAlignment(.center).lineLimit(3).padding(.horizontal, 12).fill() }
}

func sectionTitle(_ text: String) -> some View { label(text, 17, Am.Navy, .bold).wide(.leading).padding(.top, 20).padding(.bottom, 10).accessibilityAddTraits(.isHeader) }

struct Swatch: View {
    let argb: Int32
    var size: CGFloat = 28
    var round = false

    init(_ argb: Int32, size: CGFloat = 28, round: Bool = false) {
        self.argb = argb
        self.size = size
        self.round = round
    }

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: round ? size / 2 : size * 0.18, style: round ? .circular : .continuous)
        ZStack {
            Canvas { c, area in
                let cell = area.width / 4
                for r in 0..<4 { for col in 0..<4 { c.fill(Path(CGRect(x: CGFloat(col) * cell, y: CGFloat(r) * cell, width: cell, height: cell)), with: .color(Color(argb: (r + col) % 2 == 0 ? -0x333334 : -0x777778))) } }
            }
            Color(argb: argb)
        }
        .frame(width: size, height: size).clipShape(shape).overlay { if !round { shape.stroke(.white, lineWidth: size * 0.06) } }
    }
}

struct NumberBox: View {
    let text: String
    var color: Color
    var size: CGFloat = 15.5
    var select: (() -> Void)?
    var type: (() -> Void)?

    init(_ text: String, _ color: Color? = nil, size: CGFloat = 15.5, select: (() -> Void)? = nil, type: (() -> Void)? = nil) {
        self.text = text
        self.color = color ?? Am.OnDark
        self.size = size
        self.select = select
        self.type = type
    }

    var body: some View {
        label(text, size, color).monospacedDigit().lineLimit(1).minimumScaleFactor(0.6).fill().fieldBack().contentShape(Rectangle())
            .modifier(TypeTaps(select: select, type: type))
    }
}

private struct TypeTaps: ViewModifier {
    let select: (() -> Void)?
    let type: (() -> Void)?

    func body(content: Content) -> some View { if let type { content.twoTaps(select: select ?? {}, type: type) } else { content } }
}

struct MenuItem: View {
    let text: String
    var icon: ImageVector?
    var sub: String?
    var enabled = true
    var destructive = false
    let action: () -> Void

    init(_ text: String, icon: ImageVector? = nil, sub: String? = nil, enabled: Bool = true, destructive: Bool = false, action: @escaping () -> Void) {
        self.text = text
        self.icon = icon
        self.sub = sub
        self.enabled = enabled
        self.destructive = destructive
        self.action = action
    }

    var body: some View {
        Button(role: destructive ? .destructive : nil, action: action) {
            Text(verbatim: text)
            if let sub { Text(verbatim: sub) }
            if let icon { Image(uiImage: Vectors.image(icon, CGSize(width: 20, height: 20)).withRenderingMode(.alwaysTemplate)) }
        }
        .disabled(!enabled)
    }
}

struct Spinner: View {
    var size: CGFloat = 24
    var color: Color?

    var body: some View { ProgressView().tint(color ?? Am.Accent).scaleEffect(size / 24).frame(width: size, height: size) }
}

struct ProgressLine: View {
    let value: Double
    var color: Color?

    var body: some View { ProgressView(value: min(max(value, 0), 1)).tint(color ?? Am.Accent).animation(.fast, value: value) }
}

struct ToastHost: View {
    var bottom: CGFloat

    var body: some View {
        let toast = Toast.companion.current.value as? Toast
        ZStack {
            if let toast {
                label("\(toast.text)", 14, Am.OnDark).multilineTextAlignment(.center).padding(.horizontal, 18).padding(.vertical, 11).frame(maxWidth: 520)
                    .fixedSize(horizontal: false, vertical: true).pane(22, Am.Field.opacity(0.88)).environment(\.colorScheme, .dark)
                    .padding(.horizontal, 24).id(toast.serial).transition(.move(edge: .bottom).combined(with: .opacity))
                    .task(id: toast.serial) {
                        UIAccessibility.post(notification: .announcement, argument: "\(toast.text)")
                        try? await Task.sleep(for: .milliseconds(toast.duration == 1 ? 3500 : 2000))
                        if !Task.isCancelled { Toast.companion.done(toast: toast) }
                    }
            }
        }
        .animation(.enter, value: toast?.serial).fill(.bottom).allowsHitTesting(false).padding(.bottom, bottom)
    }
}
