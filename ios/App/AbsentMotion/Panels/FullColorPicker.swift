import AmApp
import SwiftUI

private enum Full {
    static let wheel: CGFloat = 965, ringMid: CGFloat = 441, ringThick: CGFloat = 84, tickFrom: CGFloat = 347, tickTo: CGFloat = 373, hueKnob: CGFloat = 35
    static let sliderPad: CGFloat = 37, sliderSpan: CGFloat = 680
}

struct FullColorPicker: View {
    var state: EditorState?
    let settings: AppSettings
    let color: FullColor
    let close: () -> Void
    @State private var tab = 0
    @State private var argb: Int32 = 0
    @State private var held: Hsva?
    @State private var keypad: KeypadRequest?
    @State private var library = false
    @State private var ready = false
    @Environment(\.wide) private var wide
    private let palettes = Colours.library

    private var hsva: Hsva { held.flatMap { $0.toArgb() == argb ? $0 : nil } ?? Hsva.companion.from(argb: argb) }

    private func keep() { palettes.keep(rgb: argb & 0xFFFFFF, settings: settings) }

    private func setArgb(_ c: Int32, _ drag: Bool) {
        argb = c
        color.apply(KotlinInt(int: c), KotlinBoolean(bool: drag))
    }

    private func setHsva(_ h: Hsva) {
        held = h
        setArgb(h.toArgb(), true)
    }

    private func end() { state?.endGesture() }

    private func enterHex() {
        let shifts: [Int32] = [16, 8, 0, 24], names = ["R", "G", "B", "A"]
        keypad = KeypadRequest(fields: names.indices.map { field(names[$0], Float((argb >> shifts[$0]) & 255), "", min: 0, max: 255) }, active: 0, confirm: false) { v in
            var out: Int32 = 0
            for i in 0..<4 { out |= Int32(min(max(Int(v[i].floatValue.rounded()), 0), 255)) << shifts[i] }
            DispatchQueue.main.async { setArgb(out, false) }
        }
    }

    private func sample(_ state: EditorState) {
        let now = argb, request = color
        var picked = now
        state.endGesture()
        state.fullColor = nil
        state.pickColour(from: request.sampled, done: {
            state.eyedropper = nil
            state.fullColor = FullColor(start: picked, sampled: request.sampled, apply: request.apply)
        }) { rgb in
            picked = (now & -0x1000000) | (rgb.int32Value & 0xFFFFFF)
            request.apply(KotlinInt(int: picked), KotlinBoolean(bool: true))
        }
    }

    var body: some View {
        ZStack {
            Am.PreviewBg.ignoresSafeArea().contentShape(Rectangle()).onTapGesture {}
            PhoneFit {
                VStack(spacing: 0) {
                    topBar
                    if wide {
                        HStack(spacing: 24) {
                            wheelArea.frame(maxWidth: .infinity, maxHeight: .infinity)
                            VStack(spacing: 0) { Spacer(minLength: 0); sliders; palette; Spacer(minLength: 0) }.frame(maxWidth: .infinity, maxHeight: .infinity)
                        }
                        .padding(.horizontal, 24).fill()
                    } else {
                        wheelArea.fill()
                        sliders
                        palette
                    }
                }
            }
            if let keypad { ValueKeypad(request: keypad) { self.keypad = nil }.transition(.move(edge: .bottom)).zIndex(1) }
        }
        .onAppear { if !ready { ready = true; argb = color.start } }
        .layer(library) { PaletteSheet(current: argb) { library = false } }
    }

    private var topBar: some View {
        let compact = wide
        return GeometryReader { g in
            let w = g.size.width, widths: [CGFloat] = compact ? [72, 72, 96] : [w * 469 / 1080, w * 470 / 1080, w * 141 / 1080]
            HStack(spacing: 0) {
                top(PanelIcons.shared.ColorWheel, tr(R.a11y_color_wheel), tab == 0) { tab = 0 }.frame(width: widths[0])
                top(PanelIcons.shared.RgbSliders, tr(R.a11y_color_sliders), tab == 1) { tab = 1 }.frame(width: widths[1])
                if compact { Spacer(minLength: 0) }
                Press(tr(R.done), scale: 1, action: close) { Icon(PanelIcons.shared.Check, 27, Am.OnDark).fill().background(Am.Panel, ignoresSafeAreaEdges: []) }.frame(width: widths[2])
            }
        }
        .frame(height: compact ? 56 : px(127))
    }

    private func top(_ icon: ImageVector, _ name: String, _ on: Bool, _ action: @escaping () -> Void) -> some View {
        Press(name, scale: 1, action: action) { Icon(icon, 27, on ? Am.Accent : Am.Faint).fill() }
    }

    private var wheelArea: some View {
        GeometryReader { g in
            let nominal = px(Full.wheel), fit = max(min(1, g.size.height / nominal, g.size.width / nominal), 0.4)
            Group {
                if tab == 0 {
                    Wheel(hsva: hsva, start: color.start, argb: argb, change: setHsva, end: end, hex: enterHex, save: keep, sample: state.map { state in { sample(state) } })
                        .frame(width: nominal, height: nominal).scaleEffect(fit).frame(width: nominal * fit, height: nominal * fit)
                } else {
                    VStack(spacing: px(14)) {
                        ColourCard(start: color.start, now: argb, save: keep).frame(width: px(394), height: px(197))
                        HexText(argb: argb, action: enterHex)
                    }
                }
            }
            .frame(width: g.size.width, height: g.size.height)
        }
    }

    private var sliders: some View {
        let h = hsva
        return VStack(spacing: 0) {
            if tab == 0 {
                row(tr(R.blend_saturation), h.s, [hueColor(h.h, 0, h.v), hueColor(h.h, 1, h.v)], false, "\(Int((h.s * 100).rounded()))%", 100, "%", { setHsva(h.doCopy(h: h.h, s: $0, v: h.v, a: h.a)) }) { Icon(PanelIcons.shared.Saturation, 19, Am.Faint) }
                row(tr(R.palette_sort_lightness), h.v, [.black, hueColor(h.h, h.s, 1)], false, "\(Int((h.v * 100).rounded()))%", 100, "%", { setHsva(h.doCopy(h: h.h, s: h.s, v: $0, a: h.a)) }) { Icon(PanelIcons.shared.Brightness, 19, Am.Faint) }
                row(tr(R.draw_opacity), h.a, alpha(Color(h.opaque())), true, "\(Int((h.a * 100).rounded()))%", 100, "%", { setHsva(h.doCopy(h: h.h, s: h.s, v: h.v, a: $0)) }) { Icon(PanelIcons.shared.Opacity, 19, Am.Faint) }
            } else {
                ForEach(0..<3, id: \.self) { i in
                    let shift = Int32(16 - 8 * i), value = (argb >> shift) & 255, low = (argb | -0x1000000) & ~(255 << shift)
                    row(["R", "G", "B"][i], Float(value) / 255, [Color(argb: low), Color(argb: low | (255 << shift))], false, "\(value)", 255, "", { setArgb((argb & ~(255 << shift)) | (Int32((($0 * 255).rounded())) << shift), true) }) { label(["R", "G", "B"][i], 20, Am.Faint) }
                }
                let a = Int32(bitPattern: UInt32(bitPattern: argb) >> 24)
                row(tr(R.draw_opacity), Float(a) / 255, alpha(Color(argb: argb | -0x1000000)), true, "\(a)", 255, "", { setArgb((argb & 0xFFFFFF) | (Int32(($0 * 255).rounded()) << 24), true) }) { Icon(PanelIcons.shared.Opacity, 19, Am.Faint) }
            }
        }
    }

    private func alpha(_ c: Color) -> [Color] { [c.opacity(0), c] }

    private func row<L: View>(_ name: String, _ value: Float, _ track: [Color], _ checkered: Bool, _ text: String, _ scale: Float, _ unit: String, _ change: @escaping (Float) -> Void, @ViewBuilder _ icon: () -> L) -> some View {
        ZStack(alignment: .topLeading) {
            icon().frame(width: px(140), height: px(124)).accessibilityHidden(true)
            ZStack {
                Canvas { c, size in
                    let u = px(1), left = Full.sliderPad * u, top = (size.height - 34 * u) / 2, bar = CGRect(x: left, y: top, width: Full.sliderSpan * u, height: 34 * u)
                    c.drawLayer { l in
                        l.clip(to: Path(roundedRect: bar, cornerRadius: 17 * u))
                        if checkered { checkerboard(&l, bar, 17 * u) }
                        l.fill(Path(bar), with: .linearGradient(Gradient(colors: track), startPoint: CGPoint(x: bar.minX, y: 0), endPoint: CGPoint(x: bar.maxX, y: 0)))
                    }
                    let at = CGPoint(x: left + CGFloat(min(max(value, 0), 1)) * bar.width, y: size.height / 2)
                    c.fill(Path(ellipseIn: CGRect(x: at.x - 35 * u, y: at.y - 35 * u, width: 70 * u, height: 70 * u)), with: .color(.white))
                }
                DragArea(point: { change(Float(min(max(($0.x - Full.sliderPad) / Full.sliderSpan, 0), 1))) }, end: end)
            }
            .frame(width: px(754), height: px(124)).offset(x: px(163)).accessibilityElement().accessibilityLabel(name).accessibilityValue(text)
            .accessibilityAdjustableAction { d in change(min(max(value + (d == .increment ? 0.05 : -0.05), 0), 1)); end() }
            label(text, 16, Am.OnDark).lineLimit(1).padding(.trailing, px(9)).frame(width: px(138), height: px(124), alignment: .trailing).offset(x: px(932)).accessibilityHidden(true)
        }
        .frame(maxWidth: .infinity, alignment: .leading).frame(height: px(124))
    }

    private var palette: some View {
        let saved = settings.savedColours, swatches = palettes.swatches(saved: saved).ints, rows = stride(from: 0, to: swatches.count, by: 7).map { Array(swatches[$0..<min($0 + 7, swatches.count)]) }
        let gap: CGFloat = 0
        return ZStack(alignment: .topLeading) {
            Am.Deepest
            PaletteChip(palette: palettes.chosen, tint: Am.OnDark, stacked: true) { library = true }.frame(width: px(190), height: px(150)).offset(x: px(12), y: px(16) + gap / 2)
            ScrollView(showsIndicators: false) {
                VStack(alignment: .leading, spacing: px(11)) {
                    ForEach(rows.indices, id: \.self) { r in
                        HStack(spacing: px(10)) {
                            ForEach(rows[r], id: \.self) { swatch in
                                Press(Colours.text(swatch | Colours.opaque), scale: 1) { setArgb((argb & -0x1000000) | swatch, false) } label: { Color(argb: swatch | Colours.opaque).frame(width: px(84), height: px(84)).rounded(5) }
                            }
                        }
                        .frame(height: px(84))
                    }
                }
                .padding(.horizontal, px(5)).padding(.vertical, px(11)).frame(width: px(658), alignment: .leading)
            }
            .frame(width: px(658), height: px(304)).offset(x: px(211), y: px(5) + gap / 2)
        }
        .frame(maxWidth: .infinity, alignment: .leading).frame(height: px(315) + gap)
    }
}

private struct Wheel: View {
    let hsva: Hsva
    let start: Int32
    let argb: Int32
    let change: (Hsva) -> Void
    let end: () -> Void
    let hex: () -> Void
    let save: () -> Void
    let sample: (() -> Void)?

    var body: some View {
        let u = px(1), hue = Int(hsva.h.rounded()) % 360
        ZStack(alignment: .topLeading) {
            Canvas { c, size in
                let centre = CGPoint(x: size.width / 2, y: size.height / 2)
                let hues = (0..<13).map { hueColor(Float($0 * 30)) }
                c.stroke(Path(ellipseIn: CGRect(x: centre.x - Full.ringMid * u, y: centre.y - Full.ringMid * u, width: Full.ringMid * 2 * u, height: Full.ringMid * 2 * u)), with: .conicGradient(Gradient(colors: hues), center: centre, angle: .zero), lineWidth: Full.ringThick * u)
                for i in 0..<12 {
                    let a = Double(i) * .pi / 6, dir = CGPoint(x: cos(a), y: sin(a))
                    c.stroke(Path { $0.move(to: CGPoint(x: centre.x + dir.x * Full.tickFrom * u, y: centre.y + dir.y * Full.tickFrom * u)); $0.addLine(to: CGPoint(x: centre.x + dir.x * Full.tickTo * u, y: centre.y + dir.y * Full.tickTo * u)) }, with: .color(hues[i]), lineWidth: 3 * u)
                }
                let a = Double(hsva.h) * .pi / 180, knob = CGPoint(x: centre.x + CGFloat(cos(a)) * Full.ringMid * u, y: centre.y + CGFloat(sin(a)) * Full.ringMid * u)
                c.fill(Path(ellipseIn: CGRect(x: knob.x - Full.hueKnob * u, y: knob.y - Full.hueKnob * u, width: Full.hueKnob * 2 * u, height: Full.hueKnob * 2 * u)), with: .color(.white))
                let r = (Full.hueKnob - 8) * u
                c.fill(Path(ellipseIn: CGRect(x: knob.x - r, y: knob.y - r, width: r * 2, height: r * 2)), with: .color(hueColor(hsva.h)))
            }
            .allowsHitTesting(false)
            RingDrag(centre: CGPoint(x: Full.wheel / 2, y: Full.wheel / 2), hue: { hsva.h }, accept: { hypot($0.x - Full.wheel / 2, $0.y - Full.wheel / 2) >= 380 }, minRadius: 8, change: { change(hsva.doCopy(h: $0, s: hsva.s, v: hsva.v, a: hsva.a)) }, end: end)
            label("\(hue)\u{B0}", 30, Am.OnDark).frame(width: px(Full.wheel)).offset(y: px(189)).allowsHitTesting(false)
                .accessibilityElement().accessibilityLabel(tr(R.blend_hue)).accessibilityValue("\(hue)\u{B0}").accessibilityAdjustableAction { d in
                    change(hsva.doCopy(h: (hsva.h + (d == .increment ? 5 : 355)).truncatingRemainder(dividingBy: 360), s: hsva.s, v: hsva.v, a: hsva.a)); end()
                }
            ColourCard(start: start, now: argb, save: save).frame(width: px(197), height: px(141)).offset(x: px((Full.wheel - 197) / 2), y: px(405))
            HexText(argb: argb, action: hex).frame(width: px(Full.wheel)).offset(y: px(560))
            if let sample { Press(tr(R.a11y_eyedropper), scale: 1, action: sample) { Icon(PanelIcons.shared.Eyedropper, 27, Am.OnDark).box(px(150)).background(Am.PanelInset).rounded(px(30)) } }
        }
        .frame(width: px(Full.wheel), height: px(Full.wheel), alignment: .topLeading)
    }
}

private struct ColourCard: View {
    let start: Int32
    let now: Int32
    let save: () -> Void

    var body: some View {
        Press(tr(R.palette_add), scale: 1, action: save) { Drawing { $0.drawColourCardHere(start: start, now: now) }.rounded(px(20)) }
    }
}

private struct HexText: View {
    let argb: Int32
    let action: () -> Void

    var body: some View { label(Colours.text(argb), 15, Am.OnDark).lineLimit(1).wide().frame(height: px(57)).contentShape(Rectangle()).twoTaps(type: action) }
}
