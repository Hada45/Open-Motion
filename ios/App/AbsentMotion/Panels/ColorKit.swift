import AmApp
import SwiftUI

func kInts(_ values: [Int32]) -> [KotlinInt] { values.map { KotlinInt(int: $0) } }

extension Array where Element == KotlinInt {
    var ints: [Int32] { map(\.int32Value) }
}

enum Colours {
    static let library = ColourHost.shared.library()
    static let opaque: Int32 = -0x1000000

    static func text(_ argb: Int32, _ separator: String = " ") -> String { ColorFillPanelKt.colourText(argb: argb, separator: separator) }
    static func on(_ argb: Int32) -> Color { Color(ColorFillPanelKt.textOn(argb: argb)) }
}

extension ColourPalette {
    var label: String { title != 0 ? tr(title) : name.trimmingCharacters(in: .whitespaces).isEmpty ? tr(R.palette_untitled) : name }
}

struct SheetChip: View {
    let text: String
    var enabled = true
    var trailing: ImageVector?
    let action: () -> Void

    init(_ text: String, enabled: Bool = true, trailing: ImageVector? = nil, action: @escaping () -> Void) {
        self.text = text
        self.enabled = enabled
        self.trailing = trailing
        self.action = action
    }

    var body: some View {
        Press(enabled: enabled, action: action) {
            HStack(spacing: 4) {
                label(text, 13, Am.OnDark).lineLimit(1)
                if let trailing { Icon(trailing, 16, Am.OnDark) }
            }
            .padding(.horizontal, 14).frame(height: 36).background(Am.Field, in: Capsule())
        }
        .accessibilityLabel(text)
    }
}

private struct MenuChip: View {
    let text: String
    let enabled: Bool
    @Binding var at: CGRect?
    @State private var frame = CGRect.zero

    var body: some View {
        SheetChip(text, enabled: enabled, trailing: ChromeIcons.shared.ChevronDown) { at = frame }
            .onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { frame = $0 }
    }
}

struct PaletteStrip: View {
    let colors: [Int32]

    var body: some View {
        Canvas { c, size in
            for (i, rgb) in colors.enumerated() {
                let left = (size.width * CGFloat(i) / CGFloat(colors.count)).rounded(), right = (size.width * CGFloat(i + 1) / CGFloat(colors.count)).rounded()
                if right > left { c.fill(Path(CGRect(x: left, y: 0, width: right - left, height: size.height)), with: .color(Color(argb: rgb | Colours.opaque))) }
            }
        }
    }
}

struct PaletteChip: View {
    let palette: ColourPalette
    let tint: Color
    var stacked = false
    var wide = false
    let action: () -> Void

    var body: some View {
        Press(tr(R.palettes), action: action) {
            Group {
                if stacked {
                    VStack(spacing: 0) {
                        label(palette.label, 12, tint).lineLimit(2).multilineTextAlignment(.center)
                        Icon(ChromeIcons.shared.ChevronDown, 14, tint)
                    }
                    .padding(4).background(Am.Panel)
                } else {
                    HStack(spacing: 2) {
                        label(palette.label, 12, tint).lineLimit(1)
                        Icon(ChromeIcons.shared.ChevronDown, 14, tint)
                    }
                    .padding(.horizontal, 8).frame(maxWidth: wide ? .infinity : nil, maxHeight: .infinity).background(Color.black.opacity(0.2))
                }
            }
            .rounded(4)
        }
    }
}

struct PaletteSheet: View {
    let current: Int32?
    let close: () -> Void
    @State private var editing: String?
    private let library = Colours.library

    var body: some View {
        MotionSheet(title: tr(R.palettes), close: close) {
            VStack(spacing: 0) {
                if let open = editing.flatMap({ library.get(id: $0) }) {
                    PaletteEditor(library: library, palette: open, current: current, open: { choose($0) }) { editing = nil }
                } else {
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 6) {
                            SheetChip(tr(R.palette_new)) { choose(library.create(name: tr(R.palette_new_name), colors: kInts(current.map { [$0 & 0xFFFFFF] } ?? []))) }
                            SheetChip(tr(R.palette_from_picture)) { importing(true) }
                            SheetChip(tr(R.palette_from_file)) { importing(false) }
                        }
                    }
                    .padding(.bottom, 8)
                    ScrollView {
                        VStack(spacing: 0) {
                            ForEach(library.all, id: \.id) { p in
                                PaletteRow(palette: p, chosen: p.id == library.chosenId, pick: { library.choose(id: p.id); close() }) { editing = p.id }
                            }
                        }
                    }
                    .capped(380)
                }
                Color.clear.frame(height: 16)
            }
        }
    }

    private func choose(_ palette: ColourPalette) {
        library.choose(id: palette.id)
        editing = palette.id
    }

    private func importing(_ picture: Bool) {
        ColourHost.shared.importPalette(picture: picture, pictureName: tr(R.palette_picture_name), library: library) { made in
            DispatchQueue.main.async { if let made { choose(made) } else { toast(tr(R.effect_palette_unreadable), long: true) } }
        }
    }
}

private struct PaletteRow: View {
    let palette: ColourPalette
    let chosen: Bool
    let pick: () -> Void
    let edit: () -> Void

    var body: some View {
        HStack(spacing: 0) {
            Press(action: pick) {
                HStack(spacing: 0) {
                    label(palette.label, 15, chosen ? Am.Accent : Am.OnDark).lineLimit(1).wide(.leading)
                    if palette.locked && !palette.builtIn { label(tr(R.palette_locked), 12, Am.OnDarkDim).lineLimit(1).padding(.horizontal, 6) }
                    PaletteStrip(colors: palette.colors.ints).frame(width: 88, height: 14).background(Am.Field).rounded(4)
                }
                .padding(.leading, 10).fill()
            }
            BarButton(ChromeIcons.shared.Pencil, tr(R.palette_edit), width: 44, height: 44, size: CGSize(width: 20, height: 20), action: edit)
        }
        .frame(height: 48).background(chosen ? Am.Accent.opacity(0.16) : Color.clear).rounded(14)
    }
}

private struct PaletteEditor: View {
    let library: PaletteLibrary
    let palette: ColourPalette
    let current: Int32?
    let open: (ColourPalette) -> Void
    let back: () -> Void
    @State private var selected: Int?
    @State private var name = ""
    @State private var sortMenu: CGRect?
    @State private var exportMenu: CGRect?
    @State private var askDelete = false
    @State private var loaded = ""
    private let columns = 8

    private var pick: Int? { selected.flatMap { $0 < palette.colors.count ? $0 : nil } }

    var body: some View {
        VStack(spacing: 0) {
            HStack(spacing: 6) {
                BarButton(ChromeIcons.shared.Back, tr(R.topbar_back), width: 40, height: 40, action: back)
                if palette.editable {
                    TextField("", text: $name).foregroundStyle(Am.OnDark).font(UiType.font(15)).padding(.horizontal, 10).padding(.vertical, 8).background(Am.Field).rounded(4)
                        .onChange(of: name) { _, now in if now.count > Int(ColourPalette.companion.MAX_NAME) { name = String(now.prefix(Int(ColourPalette.companion.MAX_NAME))) } }
                } else {
                    label(palette.label, 16, Am.OnDark).lineLimit(1).wide(.leading).padding(.leading, 6)
                }
                if library.chosenId == palette.id { label(tr(R.palette_in_use), 13, Am.Accent).lineLimit(1).padding(.horizontal, 6) }
                else { SheetChip(tr(R.palette_use)) { library.choose(id: palette.id) } }
            }
            .frame(height: 48)
            Color.clear.frame(height: 6)
            if palette.colors.isEmpty {
                label(tr(R.palette_empty), 13, Am.OnDarkDim).multilineTextAlignment(.center).wide().padding(.vertical, 18)
            } else {
                ScrollView {
                    VStack(spacing: 4) {
                        ForEach(0..<(palette.colors.count + columns - 1) / columns, id: \.self) { row in
                            HStack(spacing: 4) {
                                ForEach(0..<columns, id: \.self) { column in
                                    let index = row * columns + column
                                    if index < palette.colors.count { swatch(index) } else { Color.clear.aspectRatio(1, contentMode: .fit) }
                                }
                            }
                        }
                    }
                }
                .capped(172)
            }
            if let note = palette.builtIn ? R.palette_built_in : palette.locked ? R.palette_locked_note : nil {
                label(tr(note), 12, Am.OnDarkDim).wide(.leading).padding(.top, 8)
            }
            Color.clear.frame(height: 10)
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 6) {
                    if let current { SheetChip(tr(R.palette_add), enabled: palette.open && palette.colors.count < Int(Palettes.shared.MAX_COLORS)) { change(palette.added(rgb: current)); selected = palette.colors.count } }
                    SheetChip(tr(R.palette_duplicate), enabled: palette.open && pick != nil) { if let pick { change(palette.duplicated(index: Int32(pick))); selected = pick + 1 } }
                    SheetChip(tr(R.delete), enabled: palette.open && pick != nil) { if let pick { change(palette.deleted(index: Int32(pick))); selected = nil } }
                    MenuChip(text: tr(R.palette_sort), enabled: palette.editable && palette.colors.count > 1, at: $sortMenu)
                }
            }
            Color.clear.frame(height: 8)
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 6) {
                    MenuChip(text: tr(R.export), enabled: !palette.colors.isEmpty, at: $exportMenu)
                    SheetChip(tr(R.palette_copy)) { open(library.create(name: tr(R.palette_copy_name, palette.label), colors: palette.colors)) }
                    if palette.editable { SheetChip(tr(R.palette_delete), enabled: palette.removable) { askDelete = true } }
                }
            }
            if palette.editable {
                HStack {
                    label(tr(R.palette_lock), 14, Am.OnDark).lineLimit(1).wide(.leading)
                    ThinSwitch(palette.locked, name: tr(R.palette_lock)) { change(palette.locking(on: $0)) }
                }
                .frame(height: 48).padding(.top, 8)
            }
        }
        .onAppear { name = palette.name; loaded = palette.id }
        .onChange(of: palette.id) { name = palette.name; selected = nil }
        .task(id: name) {
            guard name != palette.name else { return }
            try? await Task.sleep(for: .milliseconds(500))
            if !Task.isCancelled { flush() }
        }
        .onDisappear { flush() }
        .layer(sortMenu) { at in
            Popup(at: at, close: { sortMenu = nil }) {
                ForEach(PaletteSort.entries, id: \.name) { by in
                    PopupItem(tr(by == .hue ? R.palette_sort_hue : by == .lightness ? R.palette_sort_lightness : R.palette_sort_saturation)) { change(palette.sorted(by: by)); selected = nil; sortMenu = nil }
                }
            }
        }
        .layer(exportMenu) { at in
            Popup(at: at, close: { exportMenu = nil }) {
                ForEach(ColourHost.shared.exports(), id: \.name) { kind in PopupItem(tr(kind.label)) { exportMenu = nil; export(kind) } }
            }
        }
        .layer(askDelete) {
            AppDialog(cancel: { askDelete = false }, title: { Text(verbatim: tr(R.palette_delete_ask)) }, content: { EmptyView() }) {
                DialogPill(tr(R.cancel), primary: false, editor: true) { askDelete = false }
                DialogPill(tr(R.delete)) { askDelete = false; if library.remove(id: palette.id) { back() } }
            }
        }
    }

    private func flush() {
        if let now = library.get(id: palette.id), name != now.name { _ = library.put(palette: now.renamed(text: name)) }
    }

    private func change(_ next: ColourPalette) { _ = library.put(palette: next) }

    private func export(_ kind: PaletteExport) {
        ColourHost.shared.export(name: palette.label, colors: palette.colors, kind: kind) { where_ in
            DispatchQueue.main.async { toast(where_.map { tr(R.compress_saved_to, $0) } ?? tr(R.palette_export_failed), long: true) }
        }
    }

    private func swatch(_ index: Int) -> some View {
        let rgb = palette.colors[index].int32Value | Colours.opaque, on = index == pick
        return Press(Colours.text(rgb)) { selected = on ? nil : index } label: {
            Color(argb: rgb).aspectRatio(1, contentMode: .fit).rounded(5)
                .overlay { if on { RoundedRectangle(cornerRadius: 5, style: .continuous).strokeBorder(Am.Accent, lineWidth: 3).overlay { RoundedRectangle(cornerRadius: 3, style: .continuous).strokeBorder(.white, lineWidth: 1.5).padding(3) } } }
        }
    }
}

struct DragArea: View {
    var accept: (CGPoint) -> Bool = { _ in true }
    let point: (CGPoint) -> Void
    let end: () -> Void
    @State private var live = false

    var body: some View {
        Color.clear.contentShape(Rectangle()).gesture(DragGesture(minimumDistance: 0).onChanged { drag in
            if !live {
                guard accept(CGPoint(x: drag.startLocation.x * 2.8125, y: drag.startLocation.y * 2.8125)) else { return }
                live = true
            }
            point(CGPoint(x: drag.location.x * 2.8125, y: drag.location.y * 2.8125))
        }.onEnded { _ in if live { live = false; end() } })
    }
}

struct RingDrag: View {
    let centre: CGPoint
    let hue: () -> Float
    var accept: (CGPoint) -> Bool = { _ in true }
    var minRadius: Float = 8
    let change: (Float) -> Void
    let end: () -> Void
    @State private var current: Float?
    @State private var last = CGPoint.zero
    @State private var moved = false

    var body: some View {
        Color.clear.contentShape(Rectangle()).gesture(DragGesture(minimumDistance: 0).onChanged { drag in
            let pos = CGPoint(x: drag.location.x * 2.8125, y: drag.location.y * 2.8125)
            if current == nil {
                let start = CGPoint(x: drag.startLocation.x * 2.8125, y: drag.startLocation.y * 2.8125)
                guard accept(start) else { return }
                current = hue()
                last = start
                moved = false
            }
            guard let from = current else { return }
            let next = WheelDrag.shared.stepRing(hue: from, from: Offset(x: Float(last.x), y: Float(last.y)), to: Offset(x: Float(pos.x), y: Float(pos.y)), centre: Offset(x: Float(centre.x), y: Float(centre.y)), minRadius: minRadius)
            last = pos
            if next != from { current = next; moved = true; change(next) }
        }.onEnded { _ in
            if current != nil { current = nil; if moved { end() } }
        })
    }
}

private enum Mini {
    static let svLeft: CGFloat = 23, svTop: CGFloat = 22, svWidth: CGFloat = 243, barHeight: CGFloat = 314
    static let ringX: CGFloat = 434, ringY: CGFloat = 179, ringRadius: CGFloat = 129.5, ringWidth: CGFloat = 33.5, discRadius: CGFloat = 95
    static let alphaLeft: CGFloat = 614, alphaWidth: CGFloat = 34, knob: CGFloat = 23
}

func hueColor(_ h: Float, _ s: Float = 1, _ v: Float = 1) -> Color { Color(hue: Double(h.truncatingRemainder(dividingBy: 360) / 360), saturation: Double(s), brightness: Double(v)) }

func checkerboard(_ c: inout GraphicsContext, _ rect: CGRect, _ cell: CGFloat) {
    c.fill(Path(rect), with: .color(Color(argb: -0x333334)))
    let rows = Int((rect.height / cell).rounded(.up)), cols = Int((rect.width / cell).rounded(.up))
    for r in 0..<rows { for k in 0..<cols where (r + k) % 2 == 1 { c.fill(Path(CGRect(x: rect.minX + CGFloat(k) * cell, y: rect.minY + CGFloat(r) * cell, width: cell, height: cell).intersection(rect)), with: .color(Color(argb: -0x777778))) } }
}

struct MiniPicker: View {
    let hsva: Hsva
    let change: ((Hsva) -> Hsva) -> Void
    let end: () -> Void

    var body: some View {
        let u = px(1), argb = hsva.toArgb(), colour = Color(hsva.opaque()), pure = hueColor(hsva.h)
        ZStack(alignment: .topLeading) {
            Canvas { c, _ in
                let sv = CGRect(x: Mini.svLeft * u, y: Mini.svTop * u, width: Mini.svWidth * u, height: Mini.barHeight * u), corner = 3 * u
                let box = Path(roundedRect: sv, cornerRadius: corner)
                c.fill(box, with: .linearGradient(Gradient(colors: [.white, pure]), startPoint: CGPoint(x: sv.minX, y: 0), endPoint: CGPoint(x: sv.maxX, y: 0)))
                c.fill(box, with: .linearGradient(Gradient(colors: [.clear, .black]), startPoint: CGPoint(x: 0, y: sv.minY), endPoint: CGPoint(x: 0, y: sv.maxY)))
                knob(&c, CGPoint(x: sv.minX + CGFloat(hsva.s) * sv.width, y: sv.minY + CGFloat(1 - hsva.v) * sv.height), colour)
                let centre = CGPoint(x: Mini.ringX * u, y: Mini.ringY * u)
                let ring = Path(ellipseIn: CGRect(x: centre.x - Mini.ringRadius * u, y: centre.y - Mini.ringRadius * u, width: Mini.ringRadius * 2 * u, height: Mini.ringRadius * 2 * u))
                c.stroke(ring, with: .conicGradient(Gradient(colors: (0..<13).map { hueColor(Float($0 * 30)) }), center: centre, angle: .zero), lineWidth: Mini.ringWidth * u)
                c.fill(Path(ellipseIn: CGRect(x: centre.x - Mini.discRadius * u, y: centre.y - Mini.discRadius * u, width: Mini.discRadius * 2 * u, height: Mini.discRadius * 2 * u)), with: .color(colour))
                let angle = Double(hsva.h) * .pi / 180
                knob(&c, CGPoint(x: centre.x + Mini.ringRadius * u * CGFloat(cos(angle)), y: centre.y + Mini.ringRadius * u * CGFloat(sin(angle))), pure)
                let bar = CGRect(x: Mini.alphaLeft * u, y: sv.minY, width: Mini.alphaWidth * u, height: sv.height)
                c.drawLayer { layer in
                    layer.clip(to: Path(roundedRect: bar, cornerRadius: corner))
                    checkerboard(&layer, bar, 11 * u)
                    layer.fill(Path(bar), with: .linearGradient(Gradient(colors: [colour, colour.opacity(0)]), startPoint: CGPoint(x: 0, y: bar.minY), endPoint: CGPoint(x: 0, y: bar.maxY)))
                }
                knob(&c, CGPoint(x: bar.midX, y: bar.minY + CGFloat(1 - hsva.a) * bar.height), colour)
            }
            .allowsHitTesting(false)
            label(Colours.text(argb, "\n"), 11, Colours.on(argb)).multilineTextAlignment(.center).lineSpacing(0).frame(width: Mini.discRadius * 2 * u, height: Mini.discRadius * 2 * u)
                .offset(x: (Mini.ringX - Mini.discRadius) * u, y: (Mini.ringY - Mini.discRadius) * u).allowsHitTesting(false)
            DragArea(point: { p in
                change { $0.doCopy(h: $0.h, s: Float(min(max((p.x - Mini.svLeft) / Mini.svWidth, 0), 1)), v: 1 - Float(min(max((p.y - Mini.svTop) / Mini.barHeight, 0), 1)), a: $0.a) }
            }, end: end).at(0, 0, 282, 359)
            RingDrag(centre: CGPoint(x: Mini.ringX - 282, y: Mini.ringY), hue: { hsva.h }, accept: { hypot($0.x - (Mini.ringX - 282), $0.y - Mini.ringY) >= 100 }, minRadius: 8, change: { hue in
                change { $0.doCopy(h: hue, s: $0.s, v: $0.v, a: $0.a) }
            }, end: end).at(282, 0, 304, 359)
            DragArea(point: { p in
                change { $0.doCopy(h: $0.h, s: $0.s, v: $0.v, a: 1 - Float(min(max((p.y - Mini.svTop) / Mini.barHeight, 0), 1))) }
            }, end: end).at(586, 0, 90, 359)
        }
        .frame(width: px(676), height: px(359), alignment: .topLeading)
    }

    private func knob(_ c: inout GraphicsContext, _ at: CGPoint, _ fill: Color) {
        let u = px(1)
        c.fill(Path(ellipseIn: CGRect(x: at.x - Mini.knob * u, y: at.y - Mini.knob * u, width: Mini.knob * 2 * u, height: Mini.knob * 2 * u)), with: .color(.black))
        let r = (Mini.knob - 1.5) * u
        c.fill(Path(ellipseIn: CGRect(x: at.x - r, y: at.y - r, width: r * 2, height: r * 2)), with: .color(fill))
    }
}

final class PickLatest {
    var argb: Int32 = 0
    var apply: (Int32, Bool) -> Void = { _, _ in }
}

struct ColourPicker: View {
    let state: EditorState
    let layer: Layer
    var argb: Int32
    var onColor: ((Int32, String?) -> Void)?
    @State private var mini = false
    @State private var held: Hsva?
    @State private var picking = false
    @State private var library = false
    @State private var latest = PickLatest()

    init(state: EditorState, layer: Layer, argb: Int32? = nil, onColor: ((Int32, String?) -> Void)? = nil) {
        self.state = state
        self.layer = layer
        self.argb = argb ?? layer.fillColor
        self.onColor = onColor
    }

    private var hsva: Hsva { held.flatMap { $0.toArgb() == argb ? $0 : nil } ?? Hsva.companion.from(argb: argb) }

    private func apply(_ c: Int32, _ drag: Bool) {
        if let onColor { onColor(c, drag ? "style-colour" : nil) } else { state.edit(drag ? "fill-colour" : nil) { $0.withFill(type: "color", color: KotlinInt(int: c)) } }
    }

    private func change(_ f: (Hsva) -> Hsva) {
        let next = f(hsva)
        held = next
        apply(next.toArgb(), true)
    }

    private func refresh() {
        latest.argb = argb
        latest.apply = { c, d in apply(c, d) }
    }

    var body: some View {
        let dark = Am.PreviewBg, _ = refresh()
        ZStack(alignment: .topLeading) {
            if mini { MiniPicker(hsva: hsva, change: change) { state.endGesture() } } else { PaletteView(state: state, argb: argb, onColor: onColor, library: $library) }
            VStack(spacing: px(3)) {
                button(tr(R.a11y_eyedropper), picking ? Am.Accent : Am.PanelInset) { picking.toggle() } icon: {
                    if picking { Icon(PanelIcons.shared.CheckCircle, 30, dark) } else { Icon(PanelIcons.shared.Eyedropper, 24, Am.Caption) }
                }
                button(tr(R.a11y_color_sliders), mini ? dark : Am.PanelInset) { mini.toggle() } icon: { Drawing { $0.drawMiniPickerIcon(active: mini) }.box(px(67), px(55)) }
                button(tr(R.a11y_full_color_picker), Am.PanelInset) {
                    picking = false
                    let l = latest
                    state.fullColor = FullColor(start: argb, sampled: nil) { c, drag in l.apply(c.int32Value, drag.boolValue) }
                } icon: { Icon(PanelIcons.shared.Palette, 24, Am.Caption) }
            }
            .frame(width: px(180), height: px(359)).background(dark).offset(x: px(676))
        }
        .frame(width: px(856), height: px(359), alignment: .topLeading).background(dark).rounded(4)
        .onChange(of: picking) { _, on in
            if on {
                let l = latest
                state.eyedropper = { rgb in l.apply((l.argb & -0x1000000) | (rgb.int32Value & 0xFFFFFF), true) }
            } else { state.eyedropper = nil }
        }
        .onDisappear { if picking { state.eyedropper = nil } }
        .layer(library) { PaletteSheet(current: argb) { library = false } }
    }

    private func button<Icon: View>(_ name: String, _ background: Color, action: @escaping () -> Void, @ViewBuilder icon: @escaping () -> Icon) -> some View {
        Press(name, scale: 1, action: action) { icon().fill().background(background) }.fill()
    }
}

private struct PaletteView: View {
    let state: EditorState
    let argb: Int32
    let onColor: ((Int32, String?) -> Void)?
    @Binding var library: Bool
    private let palettes = Colours.library

    var body: some View {
        let saved = state.settings.savedColours, swatches = palettes.swatches(saved: saved).ints, rgb = argb & 0xFFFFFF
        let rows = (swatches.count + 6) / 7, tint = Colours.on(argb)
        ZStack(alignment: .topLeading) {
            HStack(spacing: 0) {
                PaletteChip(palette: palettes.chosen, tint: tint) { library = true }.frame(height: px(55)).padding(.trailing, px(12))
                Spacer(minLength: 0)
                label(Colours.text(argb), 15, tint).lineLimit(1).fixedSize()
            }
            .padding(.leading, px(8)).padding(.trailing, px(81)).frame(width: px(676), height: px(73)).background(Color(argb: argb | Colours.opaque))
            if palettes.canKeep(rgb: rgb, saved: kInts(saved.ints)) {
                Press(tr(R.palette_add), scale: 1) { palettes.keep(rgb: rgb, settings: state.settings) } label: { Icon(PanelIcons.shared.AddColor, 26, tint.opacity(0.6)).box(px(73)) }.offset(x: px(603))
            }
            ScrollView(showsIndicators: false) {
                ZStack(alignment: .topLeading) {
                    ForEach(swatches.indices, id: \.self) { i in
                        let swatch = swatches[i]
                        Press(Colours.text(swatch | Colours.opaque), scale: 1) {
                            if let onColor { onColor((argb & -0x1000000) | swatch, nil) } else { state.edit { $0.withFill(type: "color", color: KotlinInt(int: ($0.fillColor & -0x1000000) | swatch)) } }
                        } label: { Color(argb: swatch | Colours.opaque).frame(width: px(76), height: px(76)).rounded(5) }
                        .offset(x: px(4 + CGFloat(i % 7) * 84.33), y: px(CGFloat(8 + (i / 7) * 84)))
                    }
                }
                .frame(width: px(591), height: px(CGFloat(rows * 84 + 8)), alignment: .topLeading)
            }
            .frame(width: px(591), height: px(270)).offset(x: px(47), y: px(81))
        }
        .frame(width: px(676), height: px(359), alignment: .topLeading)
    }
}
