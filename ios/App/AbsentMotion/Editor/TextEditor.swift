import AmApp
import SwiftUI
import UIKit

private let textSizes: [Int] = [5, 6, 7, 8, 9, 10, 11, 12, 14, 16, 18, 20, 24, 28, 32, 36, 40, 48, 56, 64, 72, 80, 96, 112, 144]

struct TextEditor: View {
    let state: EditorState
    var embedded = false
    var browser: Binding<Bool>?
    @State private var popup = ""
    @State private var ownBrowsing = false
    @State private var focused = false
    @State private var again = true
    @State private var held = false
    @State private var library: FontLibrary?
    @State private var room = CGSize.zero
    @Environment(\.tablet) private var tablet

    var body: some View {
        if let layer = state.selected {
            let library = library ?? makeLibrary()
            content(layer, library)
                .background(embedded ? Am.Panel : Am.TopBar)
                .onAppear { self.library = library; state.playing = false }
                .onDisappear { state.endGesture() }
                .onChange(of: state.keypad != nil || state.fullColor != nil) { _, modal in modalChanged(modal) }
                .onChange(of: browsing) { _, now in if !now { popup = "" } }
        }
    }

    private var browsing: Bool {
        get { browser?.wrappedValue ?? ownBrowsing }
        nonmutating set { if let browser { browser.wrappedValue = newValue } else { ownBrowsing = newValue } }
    }

    private var resting: CGFloat { room.height > room.width ? room.height - 88 - PhoneEditor.lower(room.height, tablet) : .infinity }

    private func makeLibrary() -> FontLibrary { state.engine.fonts ?? FontLibrary(context: Desk.shared.context) }

    private func modalChanged(_ modal: Bool) {
        if modal { if focused { held = true }; focused = false }
        else if held { held = false; if !browsing { focused = true } }
    }

    private func finish() {
        focused = false
        state.endGesture()
        Focus.drop()
        if embedded { animate { state.panel = .tools } } else { state.panel = .tools }
    }

    private func toggle(_ name: String) { popup = popup == name ? "" : name }

    @ViewBuilder private func content(_ layer: Layer, _ library: FontLibrary) -> some View {
        ZStack(alignment: .top) {
            if browsing && !embedded {
                TextFontBrowser(state: state, library: library) { browsing = false }.enterFade(rise: 12)
            } else {
                column(layer, library)
                if !popup.isEmpty && state.eyedropper == nil {
                    Color.clear.contentShape(Rectangle()).padding(.top, 42).onTapGesture { popup = "" }.accessibilityHidden(true).tutorialGuard()
                }
                popups(layer, library).id(popup).transition(.opacity.combined(with: .offset(y: -8)))
            }
            if let request = state.keypad { ValueKeypad(request: request) { state.keypad = nil }.transition(.opacity) }
        }
        .animation(.fast, value: popup)
    }

    private func column(_ layer: Layer, _ library: FontLibrary) -> some View {
        VStack(spacing: 0) {
            TextBar(state: state, layer: layer, library: library, popup: popup, toggle: toggle, done: { if popup.isEmpty { finish() } else { popup = "" } })
            let beside = !embedded && PhoneEditor.beside(room)
            let layout = beside ? AnyLayout(HStackLayout(spacing: 0)) : AnyLayout(VStackLayout(spacing: 0))
            layout {
                if !embedded {
                    Preview(state: state).frame(maxWidth: .infinity, maxHeight: resting).clipped().background(Am.PreviewBg).layoutPriority(beside ? 0 : 1)
                    if !beside { Spacer(minLength: 0) }
                }
                TextContent(state: state, layer: layer, focused: $focused, again: $again)
                    .frame(maxWidth: .infinity).frame(height: beside ? nil : embedded ? 132 : 60).tutorialSpot("text_field")
            }
        }
        .onGeometryChange(for: CGSize.self) { $0.size } action: { room = $0.width == room.width && $0.height < room.height ? room : $0 }
    }

    @ViewBuilder private func popups(_ layer: Layer, _ library: FontLibrary) -> some View {
        switch popup {
        case "size": SizeRow(state: state, layer: layer).padding(.top, 42).frame(maxHeight: .infinity, alignment: .top)
        case "font":
            ScrollView {
                VStack(spacing: 0) {
                    FontStrip(state: state, library: library, current: layer.font) {
                        again = focused
                        focused = false
                        browsing = true
                    }
                    FontStyleRows(state: state, layer: layer, library: library)
                }
                .background(Am.Button)
            }
            .padding(.top, 42).frame(maxHeight: .infinity, alignment: .top)
        case "color": ColourPicker(state: state, layer: layer).frame(width: 304, height: 128).background(Am.Panel).frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topTrailing).padding(.top, 42)
        default: Color.clear.allowsHitTesting(false)
        }
    }
}

private struct TextBar: View {
    let state: EditorState
    let layer: Layer
    let library: FontLibrary
    let popup: String
    let toggle: (String) -> Void
    let done: () -> Void

    var body: some View {
        HStack(spacing: 0) {
            align
            fontButton
            sizeButton
            Press(tr(R.color), action: { toggle("color") }) { ColourSwatch(layer.fillColor, 24).frame(width: 38).tall().background(Am.Button) }.padding(1.5).tutorialGuard()
            BarButton(TextIcons.shared.Tick, tr(R.done), width: 42, tint: Am.Accent, action: done).tutorialSpot("text_done")
        }
        .frame(height: 42).background(Am.Deepest)
    }

    private var align: some View {
        let icon: ImageVector = switch layer.textAlign { case "center": TextIcons.shared.Centre; case "right": TextIcons.shared.Right; case "justify": TextIcons.shared.Justify; default: TextIcons.shared.Left }
        return Press(tr(R.text_alignment), action: {
            let all = ["left", "center", "right", "justify"]
            state.edit { $0.withTextAlign(value: all[((all.firstIndex(of: $0.textAlign) ?? 0) + 1) % all.count]) }
        }) { Icon(icon, 24).frame(width: 38).tall().background(Am.Button).rounded(2) }
        .padding(1.5).tutorialGuard()
    }

    private var fontButton: some View {
        let on = popup == "font"
        return Press(FontName.companion.parse(value: layer.font).label, action: { toggle("font") }) {
            HStack(spacing: 0) {
                FontLabel(library: library, name: layer.font, text: FontName.companion.parse(value: layer.font).label, size: 16, color: on ? Am.Accent : Am.OnDark).padding(.leading, 6).wide(.leading)
                Icon(on ? TextIcons.shared.Up : TextIcons.shared.Down, 16, on ? Am.Accent : Am.OnDark).padding(.horizontal, 6)
            }
            .fill().background(Am.Button)
        }
        .padding(1.5).tutorialGuard()
    }

    private var sizeButton: some View {
        let on = popup == "size"
        return Press("\(Int(layer.textSize.rounded()))pt", action: { toggle("size") }) {
            HStack(spacing: 0) {
                label("\(Int(layer.textSize.rounded()))pt", 16, on ? Am.Accent : Am.OnDark).lineLimit(1).padding(.leading, 6).wide(.leading)
                Icon(on ? TextIcons.shared.DownOutline : TextIcons.shared.Down, 16, on ? Am.Accent : Am.OnDark).padding(.horizontal, 6)
            }
            .frame(width: 80).tall().background(Am.Button)
        }
        .padding(1.5).tutorialGuard()
    }
}

struct FontLabel: View {
    let library: FontLibrary
    let name: String
    let text: String
    let size: CGFloat
    let color: Color
    @State private var face: CTFont?

    var body: some View {
        Text(verbatim: text).font(face.map { Font($0) } ?? UiType.font(size)).foregroundStyle(color).lineLimit(1)
            .task(id: name) {
                _ = try? await library.resolve(name: name, download: false)
                guard let file = library.renderFile(name: name) else { face = nil; return }
                face = Typefaces.font(file.path, index: Int(library.fontIndex(name: name)), size: size)
            }
    }
}

private struct SizeRow: View {
    let state: EditorState
    let layer: Layer

    var body: some View {
        let size = Int(layer.textSize.rounded())
        let index = textSizes.firstIndex { $0 >= size } ?? textSizes.count - 1
        HStack(spacing: 0) {
            label(PanelPartsKt.formatPlain(value: layer.textSize), 14, Am.Accent).lineLimit(1).frame(width: 54, height: 30).background(Am.Field, in: RoundedRectangle(cornerRadius: 4))
                .twoTaps { state.askNumber(label: "", value: layer.textSize, unit: "", min: 1, max: 1000, confirm: false) { v in state.edit { $0.withTextSize(value: v.floatValue) } } }
                .padding(.leading, 6).tutorialGuard()
            ThinSlider(Float(index), range: 0...Float(textSizes.count - 1), done: { state.endGesture() }) { v in
                state.edit("text-size") { $0.withTextSize(value: Float(textSizes[min(max(Int(v.rounded()), 0), textSizes.count - 1)])) }
            }
            .accessibilityLabel(tr(R.panel_size)).accessibilityValue(PanelPartsKt.formatPlain(value: layer.textSize))
            .padding(.horizontal, 9)
        }
        .frame(height: 40).background(Am.Button)
    }
}

private struct FontStrip: View {
    let state: EditorState
    let library: FontLibrary
    let current: String
    let viewAll: () -> Void
    @State private var texts: TextFonts?

    var body: some View {
        let lists = texts?.strip(current: current) ?? [[], []]
        let recent = lists[0], favourites = lists[1]
        VStack(spacing: 0) {
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 0) {
                    ForEach(Array((recent + favourites).enumerated()), id: \.offset) { index, name in
                        let header: ImageVector? = index == 0 && !recent.isEmpty ? TextIcons.shared.Recent : index == recent.count ? TextIcons.shared.FilledStar : nil
                        HStack(spacing: 0) {
                            if let header { Icon(header, 16, header === TextIcons.shared.FilledStar ? Am.Favorite : Am.OnDark).frame(width: 20).tall() }
                            tile(name)
                        }
                        .frame(width: header == nil ? 65 : 85, height: 68)
                        .background { if header != nil { LinearGradient(colors: [Am.Chosen.opacity(0.69), Am.Chosen.opacity(0)], startPoint: .leading, endPoint: .trailing).clipShape(UnevenRoundedRectangle(topLeadingRadius: 5, bottomLeadingRadius: 5)) } }
                    }
                }
            }
            .frame(height: 68).background(Am.Button)
            Press(tr(R.show_all_fonts), action: viewAll) {
                HStack(spacing: 5) { Icon(TextIcons.shared.ViewAll, 20); label(tr(R.show_all_fonts), 16, Am.OnDark) }.padding(.horizontal, 8).frame(height: 33).wide(.leading).background(Am.Button)
            }
            .tutorialGuard()
        }
        .onAppear { texts = TextFonts(state: state, library: library, failed: { toast(tr(R.font_load_failed_body), long: true) }) }
        .onDisappear { texts?.close() }
    }

    private func tile(_ name: String) -> some View {
        let active = name == current
        return Press(FontName.companion.parse(value: name).label, action: { texts?.pick(name: name) }) {
            VStack(spacing: 0) {
                FontPreview(library: library, name: name, content: "Abc", size: 20).frame(height: 35)
                label(FontName.companion.parse(value: name).label, 9, active ? Am.Accent : Am.OnDark).lineLimit(2).multilineTextAlignment(.center).truncationMode(.middle)
            }
            .padding(.horizontal, 2).frame(width: 59).tall()
            .overlay { RoundedRectangle(cornerRadius: 5).strokeBorder(active ? Am.Accent : .clear, lineWidth: 1) }.padding(3)
        }
        .tutorialGuard().accessibilityAddTraits(active ? .isSelected : [])
    }
}

private struct FontStyleRows: View {
    let state: EditorState
    let layer: Layer
    let library: FontLibrary
    @State private var found: FontChoices?
    @State private var advanced = false
    @State private var texts: TextFonts?

    var body: some View {
        VStack(spacing: 0) {
            if let found {
                let weight = found.axes.first { $0.tag == "wght" }
                let others = found.axes.filter { $0.tag != "wght" }
                if let weight { AxisRow(state: state, layer: layer, spec: TextEditorKt.weightAxis(layer: layer, weight: weight, label: tr(R.font_weight))) }
                else if !found.weights.isEmpty { steps(found) }
                if !others.isEmpty {
                    Press(tr(R.shape_param_advanced), action: { advanced.toggle() }) {
                        HStack(spacing: 0) {
                            label(tr(R.shape_param_advanced), 14, advanced ? Am.Accent : Am.OnDark).lineLimit(1).wide(.leading)
                            Icon(advanced ? TextIcons.shared.Up : TextIcons.shared.Down, 16, advanced ? Am.Accent : Am.OnDark).padding(.horizontal, 6)
                        }
                        .padding(.horizontal, 8).frame(height: 34)
                    }
                    .tutorialGuard()
                    if advanced { ForEach(others, id: \.tag) { axis in AxisRow(state: state, layer: layer, spec: TextEditorKt.otherAxis(layer: layer, axis: axis, label: axisLabel(axis))) } }
                }
            }
        }
        .background(Am.Button)
        .task(id: layer.font) {
            _ = try? await library.resolve(name: layer.font, download: false)
            found = library.choices(name: layer.font)
        }
        .onAppear { texts = TextFonts(state: state, library: library, failed: { toast(tr(R.font_load_failed_body), long: true) }) }
        .onDisappear { texts?.close() }
    }

    private func steps(_ found: FontChoices) -> some View {
        let stops = TextEditorKt.weightStops(found: found, font: layer.font)
        return HStack(spacing: 0) {
            AxisName(text: tr(R.font_weight))
            AxisValue(text: "\(stops.stops[Int(stops.at)])") {}
            ThinSlider(Float(stops.at), range: 0...Float(max(stops.stops.count - 1, 0)), done: { state.endGesture() }) { v in
                texts?.weight(pick: stops.fontAt(index: Int32(v.rounded())), current: layer.font)
            }
            .accessibilityLabel(tr(R.font_weight)).accessibilityValue("\(stops.stops[Int(stops.at)])")
            .padding(.horizontal, 9)
            Color.clear.frame(width: 36)
        }
        .frame(height: 40)
    }

    private func axisLabel(_ axis: FontAxis) -> String {
        switch axis.tag {
        case "wdth": tr(R.font_axis_width)
        case "slnt": tr(R.font_axis_slant)
        case "ital": tr(R.font_axis_italic)
        case "opsz": tr(R.font_axis_optical_size)
        default: axis.name ?? axis.tag.trimmingCharacters(in: .whitespaces)
        }
    }
}

private struct AxisName: View {
    let text: String
    var body: some View { label(text, 13, Am.OnDark).lineLimit(1).truncationMode(.tail).frame(width: 76, alignment: .leading).padding(.leading, 8) }
}

private struct AxisValue: View {
    let text: String
    let type: () -> Void
    var body: some View { label(text, 14, Am.Accent).lineLimit(1).frame(width: 54, height: 30).background(Am.Field, in: RoundedRectangle(cornerRadius: 4)).twoTaps(type: type).tutorialGuard() }
}

private struct AxisRow: View {
    let state: EditorState
    let layer: Layer
    let spec: AxisSpec

    var body: some View {
        let shown = spec.shown
        let keyed = layer.onKeyframe(ref: spec.ref)
        HStack(spacing: 0) {
            AxisName(text: spec.label)
            AxisValue(text: PanelPartsKt.formatPlain(value: spec.step(v: shown))) {
                state.askNumber(label: spec.label, value: spec.step(v: shown), unit: "", min: spec.min, max: spec.max, confirm: false) { v in spec.type(state: state, v: v.floatValue) }
            }
            ThinSlider(shown, range: spec.min...max(spec.max, spec.min + 0.001), done: { state.endGesture() }) { v in spec.slide(state: state, v: v) }.accessibilityLabel(spec.label).accessibilityValue(PanelPartsKt.formatPlain(value: spec.step(v: shown))).padding(.horizontal, 9)
            Press(tr(keyed ? R.a11y_remove_keyframe : R.a11y_add_keyframe), action: { spec.toggleKey(state: state) }) {
                Icon(keyed ? PanelIcons.shared.KeyframeRemove : PanelIcons.shared.Keyframe, 20, spec.hasKeys(layer: layer) ? Am.Accent : Am.OnDark).box(36)
            }
            .tutorialGuard()
        }
        .frame(height: 40)
    }
}

private struct TextContent: View {
    let state: EditorState
    let layer: Layer
    @Binding var focused: Bool
    @Binding var again: Bool

    var body: some View {
        ZStack(alignment: .leading) {
            if layer.content.isEmpty { label(tr(R.enter_your_text_here), 18, Am.OnDark.opacity(0.19)).padding(.horizontal, 10).allowsHitTesting(false) }
            NativeText(text: layer.content, focused: $focused) { value in
                state.edit("text-content") { $0.withContent(value: value) }
            }
            .padding(.horizontal, 6).padding(.vertical, 2)
        }
        .tall().contentShape(Rectangle()).onTapGesture { focused = true }
        .padding(4).background(Am.TimelineBg)
        .overlay { RoundedRectangle(cornerRadius: 2).strokeBorder(Am.Accent.opacity(0.5), lineWidth: 1).padding(4) }
        .id(layer.id)
        .onAppear { if again { focused = true }; again = true }
    }
}

private struct NativeText: UIViewRepresentable {
    let text: String
    @Binding var focused: Bool
    let change: (String) -> Void

    final class Coordinator: NSObject, UITextViewDelegate {
        var parent: NativeText
        var sent: String
        init(_ parent: NativeText) { self.parent = parent; sent = parent.text }

        func textViewDidChange(_ view: UITextView) {
            let plain = TextKt.withPlainLineBreaks(view.text)
            if plain != view.text { view.text = plain }
            guard plain != sent else { return }
            sent = plain
            parent.change(plain)
        }

        func textViewDidBeginEditing(_ view: UITextView) { DispatchQueue.main.async { self.parent.focused = true } }
        func textViewDidEndEditing(_ view: UITextView) { DispatchQueue.main.async { self.parent.focused = false } }
    }

    func makeCoordinator() -> Coordinator { Coordinator(self) }

    func makeUIView(context: Context) -> UITextView {
        let view = UITextView()
        view.delegate = context.coordinator
        view.backgroundColor = .clear
        view.font = UiType.ui(18)
        view.textColor = UIColor(Am.OnDark)
        view.tintColor = UIColor(Am.Accent)
        view.textContainerInset = .zero
        view.textContainer.lineFragmentPadding = 0
        view.text = text
        view.selectedRange = NSRange(location: (text as NSString).length, length: 0)
        view.textAlignment = .natural
        view.accessibilityLabel = tr(R.enter_your_text_here)
        return view
    }

    func sizeThatFits(_ proposal: ProposedViewSize, uiView: UITextView, context: Context) -> CGSize? {
        guard let width = proposal.width, width.isFinite else { return nil }
        let need = uiView.sizeThatFits(CGSize(width: width, height: .greatestFiniteMagnitude)).height
        return CGSize(width: width, height: min(need, proposal.height ?? need))
    }

    func updateUIView(_ view: UITextView, context: Context) {
        context.coordinator.parent = self
        if text != context.coordinator.sent {
            context.coordinator.sent = text
            view.text = text
            view.selectedRange = NSRange(location: (text as NSString).length, length: 0)
        }
        if focused && !view.isFirstResponder { view.becomeFirstResponder() }
        else if !focused && view.isFirstResponder { view.resignFirstResponder() }
    }
}

struct TextFontBrowser: View {
    let state: EditorState
    let library: FontLibrary
    let close: () -> Void
    @State private var texts: TextFonts?

    var body: some View {
        FontBrowser(library: library, sample: state.selected.flatMap { $0.kind == "text" ? $0.content : nil }, select: { name in
            texts?.chosen(name: name)
            close()
        }, close: close)
        .onAppear { texts = TextFonts(state: state, library: library, failed: {}) }
        .onDisappear { texts?.close() }
    }
}
