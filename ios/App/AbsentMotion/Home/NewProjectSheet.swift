import AmApp
import SwiftUI

struct NewProjectSheet: View {
    let app: IosAppState
    let close: () -> Void
    let open: (String) -> Void
    @State private var form: ProjectForm
    @State private var page = 0
    @State private var creating = false
    @State private var naming: (SavedSize?, String)?

    init(app: IosAppState, titles: [String], element: Bool, close: @escaping () -> Void, open: @escaping (String) -> Void) {
        self.app = app
        self.close = close
        self.open = open
        _form = State(initialValue: HomeHostKt.projectForm(app: app, titles: titles, element: element))
    }

    var body: some View {
        BottomSheet(close: close) {
            VStack(spacing: 0) {
                kind.padding(.horizontal, 28).padding(.top, 14)
                name.padding(.horizontal, 28).padding(.top, 24)
                shapes.padding(.top, 14)
                VStack(spacing: 14) {
                    size
                    if custom { strip.transition(.opacity.combined(with: .move(edge: .top))) }
                    row(tr(R.newproject_frame_rate)) { rates }
                    row(tr(R.newproject_background)) { backgrounds }
                }
                .padding(.top, 6)
                BigButton(tr(form.element ? R.newproject_create_asset : R.newproject_create_project), action: create).padding(.horizontal, 28).padding(.top, 22)
                ZStack {
                    timeline.wide(.leading)
                    GlassButton(HomeIcons.shared.Close, tr(R.cancel), size: 48, ink: Am.Navy, action: close)
                }
                .padding(.horizontal, 28).padding(.vertical, 14)
            }
            .animation(.enter, value: custom)
        }
        .layer(naming != nil) { if let naming { prompt(naming.0, naming.1) } }
    }

    private var custom: Bool { form.aspect == NewProjectSheetKt.CUSTOM }

    private func create() {
        guard !creating else { return }
        creating = true
        form.commitSides()
        Task {
            let id = try? await HomeHostKt.createProject(app: app, form: form)
            creating = false
            if let id { close(); open(id) }
        }
    }

    private var kind: some View {
        Picker("", selection: Binding(get: { form.element }, set: { form.switchType(on: $0) })) {
            Text(verbatim: tr(R.newproject_segment_project)).tag(false)
            Text(verbatim: tr(R.newproject_segment_asset)).tag(true)
        }
        .pickerStyle(.segmented).controlSize(.large)
    }

    private var name: some View {
        HStack(spacing: 0) {
            TextField("", text: Binding(get: { form.name }, set: { form.name = $0 })).font(UiType.font(16)).foregroundStyle(Am.HomeInk).tint(Am.HomeAccent).submitLabel(.done)
            Press(tr(R.newproject_clear_title), action: { form.name = "" }) { Icon(HomeIcons.shared.ClearCircle, 24, Am.HomeInk).box(44) }
        }
        .padding(.leading, 16).frame(height: 46).background(Am.Card, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
    }

    private var shapes: some View {
        let sizes = app.settings.savedSizes
        return VStack(spacing: 0) {
            TabView(selection: $page) {
                aspects.tag(0)
                ForEach(Array(pages(sizes).enumerated()), id: \.offset) { i, part in saved(part).tag(i + 1) }
            }
            .tabViewStyle(.page(indexDisplayMode: .never)).frame(height: 60)
            HStack(spacing: 5) { if !sizes.isEmpty { ForEach(0...pages(sizes).count, id: \.self) { Circle().fill(page == $0 ? Am.Navy : Am.HomeFaint).box(5) } } }.frame(height: 14).accessibilityHidden(true)
        }
    }

    private func pages(_ sizes: [SavedSize]) -> [[SavedSize]] { stride(from: 0, to: sizes.count, by: 2).map { Array(sizes[$0..<min($0 + 2, sizes.count)]) } }

    private var aspects: some View {
        HStack(spacing: 0) {
            ForEach(NewProjectSheetKt.Aspects, id: \.key) { a in
                let on = form.aspect == a.key
                Press(action: { Haptic.tick(); form.aspect = a.key }) { frame(CGFloat(a.boxW.value), CGFloat(a.boxH.value), on) { label(a.key, 10, on ? Am.OnAccent : Am.Navy, .medium).fixedSize() }.padding(.horizontal, 4).frame(maxHeight: .infinity) }.accessibilityLabel(a.key).accessibilityAddTraits(on ? .isSelected : [])
                Spacer(minLength: 0)
            }
            Press(tr(R.newproject_custom_aspect), action: { Haptic.tick(); form.aspect = NewProjectSheetKt.CUSTOM }) { frame(31, 31, custom) { Icon(HomeIcons.shared.Pencil, 16, custom ? Am.OnAccent : Am.HomeDim) }.padding(.horizontal, 4).frame(maxHeight: .infinity) }.accessibilityAddTraits(custom ? .isSelected : [])
        }
        .padding(.horizontal, 24)
    }

    private func frame(_ width: CGFloat, _ height: CGFloat, _ on: Bool, @ViewBuilder _ inside: () -> some View) -> some View {
        let shape = RoundedRectangle(cornerRadius: 7, style: .continuous)
        return inside().frame(width: width, height: height).background(on ? Am.Accent : Am.Card, in: shape).overlay { shape.strokeBorder(Am.Navy.opacity(on ? 1 : 0.55), lineWidth: 1.2) }
    }

    private func saved(_ part: [SavedSize]) -> some View {
        HStack(spacing: 4) {
            ForEach(part, id: \.self) { size in
                let on = form.shows(size: size), shape = NewProjectSheetKt.tileFrame(width: size.width, height: size.height)
                HStack(spacing: 8) {
                    frame(CGFloat(shape.first!.floatValue), CGFloat(shape.second!.floatValue), on) { Color.clear }
                    VStack(alignment: .leading, spacing: 1) {
                        label(size.name, 14, Am.Navy, .medium).lineLimit(1)
                        label(size.label, 11, Am.HomeDim).lineLimit(1)
                    }
                }
                .padding(.horizontal, 8).fill(.leading).contentShape(Rectangle())
                .onTapGesture { Haptic.tick(); form.pick(size: size) }
                .spoken(size.name, size.label, on: on) { form.pick(size: size) }
                .contextMenu {
                    Button { naming = (size, size.name) } label: { Label(tr(R.rename), systemImage: "pencil") }
                    Button(role: .destructive) { app.settings.savedSizes = SavedSizes.shared.without(list: app.settings.savedSizes, size: size); page = min(page, pages(app.settings.savedSizes).count) } label: { Label(tr(R.delete), systemImage: "trash") }
                }
                .accessibilityElement(children: .combine).accessibilityAddTraits(on ? [.isButton, .isSelected] : .isButton)
            }
        }
        .padding(.horizontal, 20)
    }

    private func row(_ name: String, details: [String] = [], @ViewBuilder _ field: () -> some View) -> some View {
        HStack(spacing: 12) {
            VStack(alignment: .leading, spacing: 1) {
                label(name, 16, Am.Navy).lineLimit(2).fixedSize(horizontal: false, vertical: true)
                ForEach(details, id: \.self) { label($0, 10, Am.HomeDim).fixedSize(horizontal: false, vertical: true) }
            }
            .wide(.leading)
            field().frame(width: 184, height: 46)
        }
        .padding(.horizontal, 28)
    }

    private var size: some View {
        let now = form.size
        return row(tr(R.newproject_resolution), details: [tr(R.newproject_canvas_size), "\(now.first!) \u{2A09} \(now.second!)"]) { if custom { sides } else { resolutions } }
    }

    private func dropdown(_ text: String, swatch: Int32? = nil, @ViewBuilder _ options: () -> some View) -> some View {
        Menu(content: options) {
            HStack(spacing: 8) {
                if let swatch { Swatch(swatch, size: 22) }
                label(text, 16, Am.HomeInk).lineLimit(1).minimumScaleFactor(0.8).wide(.leading)
                Icon(HomeIcons.shared.ChevronDown, 22, Am.HomeInk)
            }
            .padding(.leading, 14).padding(.trailing, 10).fill().background(Am.Card, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
        }
    }

    private var resolutions: some View {
        let all = NewProjectSheetKt.Resolutions
        return dropdown((all.first { $0.first!.int32Value == form.resolution }?.second as String?) ?? "\(form.resolution)p") {
            Picker("", selection: Binding(get: { form.resolution }, set: { form.resolution = $0 })) { ForEach(all, id: \.self) { Text(verbatim: ($0.second as String?) ?? "").tag($0.first!.int32Value) } }
        }
    }

    private var rates: some View {
        dropdown("\(form.fps) fps") { Picker("", selection: Binding(get: { form.fps }, set: { form.fps = $0 })) { ForEach(NewProjectSheetKt.FrameRates.map(\.int32Value), id: \.self) { Text(verbatim: "\($0) fps").tag($0) } } }
    }

    private var backgrounds: some View {
        let all = NewProjectSheetKt.Backgrounds, shown = form.element ? all.last! : all.first { $0.argb == form.background } ?? all.last!
        return dropdown(tr(shown.name), swatch: shown.argb) {
            Picker("", selection: Binding(get: { form.background }, set: { form.background = $0 })) { ForEach(all, id: \.argb) { Label(tr($0.name), image: UIImage.dot($0.argb)).tag($0.argb) } }
        }
        .disabled(form.element).dimmed(form.element)
    }

    private var sides: some View {
        HStack(spacing: 0) {
            Side(text: form.customW, change: form.editWidth, leave: form.commitSides)
            Press(tr(R.newproject_link), action: form.toggleLink) { Icon(HomeIcons.shared.Link, 20, form.linked ? Am.OnAccent : Am.HomeDim).box(30).background(form.linked ? Am.Accent : .clear, in: Circle()).box(44) }.accessibilityAddTraits(form.linked ? .isSelected : [])
            Side(text: form.customH, change: form.editHeight, leave: form.commitSides)
        }
    }

    private var strip: some View {
        ScrollView(.horizontal) {
            HStack(spacing: 8) {
                AccentPill(tr(R.newproject_save_size_chip), primary: false, ink: Am.Navy) { form.commitSides(); naming = (nil, "") }
                AccentPill(tr(R.newproject_from_image), primary: false, ink: Am.Navy) { HomeHostKt.pickFormImage(form: form) }
                if form.image != nil && !form.element { Chip(tr(R.newproject_add_image), form.addImage) { form.addImage.toggle() } }
            }
            .padding(.horizontal, 28)
        }
        .scrollIndicators(.hidden)
    }

    private var timeline: some View {
        VStack(alignment: .leading, spacing: 3) {
            label(tr(R.timeline_style), 10, Am.HomeDim).lineLimit(1)
            Picker("", selection: Binding(get: { form.tracks }, set: { form.tracks = $0 })) {
                Text(verbatim: tr(R.timeline_style_layers)).tag(false)
                Text(verbatim: tr(R.timeline_style_tracks)).tag(true)
            }
            .pickerStyle(.segmented)
        }
        .frame(width: 126)
    }

    private func prompt(_ target: SavedSize?, _ start: String) -> some View {
        let now = form.size
        return NamePrompt(title: tr(target == nil ? R.newproject_save_size_title : R.rename), start: start, hint: target == nil ? tr(R.newproject_save_size_hint, "\(now.first!) \u{00D7} \(now.second!)") : "", limit: Int(SavedSizes.shared.MAX_NAME), close: { naming = nil }) { typed in
            naming = nil
            let old = app.settings.savedSizes
            if let target {
                let list = SavedSizes.shared.renamed(list: old, size: target, name: typed)
                if let picked = form.picked, picked == target, let i = old.firstIndex(of: target) { form.picked = list[i] }
                app.settings.savedSizes = list
            } else {
                let list = SavedSizes.shared.with(list: old, name: typed, width: now.first!.int32Value, height: now.second!.int32Value)
                form.picked = list.first
                app.settings.savedSizes = list
                withAnimation(.enter) { page = 1 }
            }
        }
    }
}

private struct Side: View {
    let text: String
    let change: (String) -> Void
    let leave: () -> Void
    @FocusState private var focused: Bool

    var body: some View {
        TextField("", text: Binding(get: { text }, set: { if $0 != text { change($0) } })).font(UiType.font(16)).monospacedDigit().foregroundStyle(Am.HomeInk).tint(Am.HomeAccent).multilineTextAlignment(.center)
            .keyboardType(.numberPad).focused($focused).fill().background(Am.Card, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
            .onChange(of: focused) { _, now in if !now { leave() } }
            .toolbar { if focused { ToolbarItemGroup(placement: .keyboard) { Spacer(); Button(tr(R.done)) { focused = false } } } }
    }
}

extension UIImage {
    static func dot(_ argb: Int32) -> UIImage {
        UIGraphicsImageRenderer(size: CGSize(width: 22, height: 22)).image { c in
            let area = CGRect(x: 1, y: 1, width: 20, height: 20), shape = UIBezierPath(ovalIn: area)
            UIColor(Color(argb: argb)).setFill()
            shape.fill()
            UIColor.gray.setStroke()
            shape.lineWidth = 1
            shape.stroke()
        }
        .withRenderingMode(.alwaysOriginal)
    }
}

extension Label where Title == Text, Icon == Image {
    init(_ text: String, image: UIImage) { self.init { Text(verbatim: text) } icon: { Image(uiImage: image) } }
}
