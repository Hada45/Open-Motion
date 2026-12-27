import AmApp
import SwiftUI

struct RailTab { let name: Int32; let icon: ImageVector }

private let addTabs = [
    RailTab(name: R.add_tab_shape, icon: ChromeIcons.shared.ShapeTab), RailTab(name: R.add_tab_media, icon: ChromeIcons.shared.MediaTab), RailTab(name: R.add_tab_audio, icon: ChromeIcons.shared.AudioTab),
    RailTab(name: R.add_tab_object_asset, icon: ChromeIcons.shared.ObjectTab), RailTab(name: R.add_tab_template, icon: ChromeIcons.shared.TemplateTab),
    RailTab(name: R.add_tab_tools, icon: HomeIcons.shared.ToolsTab),
]

struct AddPopup: View {
    let state: EditorState
    let library: AddLibrary
    var side: ((AnyView, AnyView) -> AnyView)?
    @State private var tab = 0

    init(state: EditorState, library: AddLibrary, side: ((AnyView, AnyView) -> AnyView)? = nil) {
        self.state = state
        self.library = library
        self.side = side
    }

    var body: some View {
        if let side { side(AnyView(sideContent), AnyView(SideRail(state: state, tab: $tab))) } else { popup }
    }

    private var sideContent: some View {
        VStack(spacing: 0) {
            ZStack {
                Am.Button
                label(tr(addTabs[tab].name), 15, Am.OnDark).lineLimit(1)
                if tab == 1 { MediaPickBar(state: state, library: library) }
            }
            .frame(height: 42)
            AddPage(state: state, library: library, tab: tab, tall: true).id(tab).transition(.opacity)
        }
        .animation(.enter, value: tab)
    }

    private var popup: some View {
        HStack(spacing: 0) {
            VStack(spacing: 0) {
                GeometryReader { space in
                    let width = min(64, (space.size.width - 6) / CGFloat(addTabs.count - 1))
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 0) {
                            ForEach(addTabs.indices, id: \.self) { i in
                                TabButton(tab: addTabs[i], active: i == tab, rail: false) { tab = i }.frame(width: width)
                                    .tutorialSpot(i == 1 ? "add_tab_media" : i == 2 ? "add_tab_audio" : nil)
                            }
                        }
                        .padding(.leading, 6)
                    }
                    .scrollShade(vertical: false, depth: 36)
                    .overlay { if tab == 1 { MediaPickBar(state: state, library: library) } }
                }
                .frame(height: 58)
                AddPage(state: state, library: library, tab: tab, tall: false).id(tab).transition(.opacity).fill().background(Am.Panel).clipped()
                    .tutorialSpot(tab == 1 ? "add_media" : tab == 2 ? "add_audio" : nil)
            }
            .frame(maxWidth: .infinity)
            QuickBar(state: state, close: true).frame(width: 64)
        }
        .animation(.enter, value: tab)
        .background(Am.Button)
        .clipShape(UnevenRoundedRectangle(topLeadingRadius: 16, topTrailingRadius: 16, style: .continuous))
        .frame(height: 244)
    }
}

struct TabButton: View {
    let tab: RailTab
    let active: Bool
    let rail: Bool
    let action: () -> Void

    var body: some View {
        let tint = active ? Am.Accent : Am.OnDark
        Press(enabled: true, scale: rail ? 0.96 : 1, action: action) {
            VStack(spacing: 0) {
                Color.clear.frame(height: 6.5)
                Icon(tab.icon, 24, tint)
                Color.clear.frame(height: 5)
                label(tr(tab.name), 9, tint, .bold).multilineTextAlignment(.center).lineLimit(tileLines(tr(tab.name))).minimumScaleFactor(0.7).fixedSize(horizontal: false, vertical: true).padding(.horizontal, 2).frame(maxWidth: .infinity)
                Spacer(minLength: 0)
            }
            .frame(maxWidth: .infinity).frame(maxHeight: .infinity)
        }
        .animation(.fast, value: active)
        .accessibilityLabel(tr(tab.name)).accessibilityAddTraits(active ? .isSelected : [])
        .tutorialGuard()
    }
}

private struct SideRail: View {
    let state: EditorState
    @Binding var tab: Int
    @State private var armed = false
    @State private var arm: Task<Void, Never>?
    @State private var origin = CGPoint.zero

    var body: some View {
        GeometryReader { space in
            ScrollView(showsIndicators: false) {
                VStack(spacing: 0) {
                    VStack(spacing: 0) {
                        ForEach(addTabs.indices, id: \.self) { i in
                            TabButton(tab: addTabs[i], active: i == tab, rail: true) { tab = i }.frame(height: 58)
                        }
                    }
                    .padding(.top, 4)
                    .simultaneousGesture(slide)
                    Spacer(minLength: 0)
                    QuickBar(state: state, close: false)
                }
                .frame(minHeight: space.size.height)
            }
            .scrollDisabled(armed).scrollShade()
        }
        .background(Am.Button)
    }

    private var slide: some Gesture {
        DragGesture(minimumDistance: 0).onChanged { g in
            if armed { return pick(g.location.y) }
            if arm == nil {
                origin = g.startLocation
                arm = Task {
                    try? await Task.sleep(for: .milliseconds(500))
                    if !Task.isCancelled { armed = true; pick(origin.y) }
                }
            } else if hypot(g.location.x - origin.x, g.location.y - origin.y) > 10 { arm?.cancel() }
        }
        .onEnded { _ in arm?.cancel(); arm = nil; armed = false }
    }

    private func pick(_ y: CGFloat) {
        let i = min(max(Int(y / 58), 0), addTabs.count - 1)
        if i != tab { tab = i; Haptic.tick() }
    }
}

struct AddPage: View {
    let state: EditorState
    let library: AddLibrary
    let tab: Int
    let tall: Bool

    var body: some View {
        switch tab {
        case 0: ShapePages(state: state)
        case 1: MediaTab(state: state, library: library, tall: tall)
        case 3: ObjectPage(state: state)
        case 4: TemplatePage(state: state)
        case 5: ProjectToolsGrid(state: state)
        default: AudioTab(state: state, library: library, tall: tall)
        }
    }
}

private struct ShapePages: View {
    let state: EditorState
    @State private var page: Int? = 0

    var body: some View {
        Hosted(make: { ShapeIcons(engine: state.engine) }, start: { $0.start() }, stop: { $0.stop() }) { icons in
            GeometryReader { space in
                let rows = max(3, Int((space.size.height - 20) / 61)), columns = max(6, Int((space.size.width - 9.6) / 50.84))
                let cell = min(50.84, (space.size.width - 9.6) / CGFloat(columns))
                let pages = ShapeCatalog.shared.all.chunks(rows * columns)
                let current = page ?? 0
                ZStack(alignment: .bottom) {
                    ScrollView(.horizontal, showsIndicators: false) {
                        LazyHStack(spacing: 0) {
                            ForEach(pages.indices, id: \.self) { p in
                                VStack(alignment: .leading, spacing: 0) {
                                    ForEach(pages[p].chunks(columns).indices, id: \.self) { r in
                                        HStack(spacing: 0) {
                                            ForEach(Array(pages[p].chunks(columns)[r].enumerated()), id: \.offset) { _, def in ShapeCell(state: state, def: def, picture: icons.pictures[def], width: cell) }
                                        }
                                    }
                                }
                                .padding(.leading, 9.6).padding(.top, 8.9)
                                .frame(width: space.size.width, height: space.size.height, alignment: .topLeading).id(p)
                            }
                        }
                        .scrollTargetLayout()
                    }
                    .scrollTargetBehavior(.paging).scrollPosition(id: $page)
                    HStack(spacing: 6) { ForEach(pages.count > 1 ? pages.indices : 0..<0, id: \.self) { Circle().fill(current == $0 ? Am.OnDark : Am.Caption).frame(width: 4, height: 4) } }
                        .padding(.bottom, 3).allowsHitTesting(false).accessibilityHidden(true)
                }
                .onChange(of: current, initial: true) { _, now in
                    let all = ShapeCatalog.shared.all, per = rows * columns
                    icons.wanted = Array(all[min(max(now - 1, 0) * per, all.count)..<min((now + 2) * per, all.count)])
                }
            }
        }
    }
}

private struct ShapeCell: View {
    let state: EditorState
    let def: ShapeDef
    let picture: ImageBitmap?
    let width: CGFloat

    var body: some View {
        Press(tr(def.title), scale: 0.96, action: { state.addShape(def: def); animate { state.addOpen = false } }) {
            ZStack {
                if let image = picture?.picture() { Image(uiImage: image).resizable().scaledToFit().frame(width: 40.2, height: 40.2) }
            }
            .frame(width: width, height: 61, alignment: .top)
        }
        .deskDrag(tr(def.title)) { state.addShape(def: def) }
        .tutorialGuard()
    }
}

private struct ProjectToolsGrid: View {
    let state: EditorState
    @State private var users: [InstalledTool] = []

    var body: some View {
        let tools = ToolsTabKt.projectTools(settings: state.settings, importer: false)
        ScrollView(showsIndicators: false) {
            LazyVGrid(columns: [GridItem(.adaptive(minimum: 80), spacing: 0)], spacing: 0) {
                ForEach(tools, id: \.self) { id in
                    let info = ToolsTabKt.toolInfo(id: id)
                    ToolCell(icon: info.icon, text: tr(info.title)) { state.openTool(id: id, importLink: nil) }
                }
                ForEach(users, id: \.key) { tool in
                    ToolCell(icon: UserToolsKt.toolLogo(tool: tool) ?? HomeIcons.shared.ToolsTab, text: tool.manifest.name) { state.openUserTool(key: tool.key, panel: tool.manifest.panel) }
                }
            }
        }
        .scrollShade().clipped()
        .task(id: ToolsChanged.shared.revision) {
            users = await Task.detached { ToolStore(context: Droid.context).list().filter { ($0.manifest.where as NSSet).contains("editor") && $0.usable } }.value
        }
    }
}

struct ToolCell: View {
    let icon: ImageVector
    let text: String
    let action: () -> Void

    var body: some View {
        Press(scale: 0.96, action: action) {
            VStack(spacing: 0) {
                Icon(icon, 28, Am.OnDark)
                label(text, 12, Am.OnDark).multilineTextAlignment(.center).lineLimit(3).padding(.top, 6).padding(.horizontal, 4)
            }
            .frame(maxWidth: .infinity).frame(height: 96)
        }
        .accessibilityLabel(text).tutorialGuard()
    }
}

private struct TemplatePage: View {
    let state: EditorState
    @State private var saved: [SavedTemplate] = []
    @State private var loaded = false
    @State private var all = false

    var body: some View {
        ScrollView(showsIndicators: false) {
            LazyVGrid(columns: [GridItem(.adaptive(minimum: 80), spacing: 0)], spacing: 0) {
                Press(tr(R.view_all), scale: 0.96, action: { all = true }) {
                    VStack(spacing: 0) {
                        MediaGridIcon()
                        label(tr(R.view_all), 16, Am.OnDark).lineLimit(1)
                    }
                    .frame(maxWidth: .infinity).frame(height: 96)
                }
                .tutorialGuard()
                ForEach(saved, id: \.id) { template in TemplateCell(template: template) { open(template) }.deskDrag(template.title) { open(template) }.frame(height: 96) }
            }
            if DeskLayoutKt.deskLayout && loaded && saved.isEmpty {
                VStack(spacing: 8) {
                    Icon(ChromeIcons.shared.TemplateTab, 40, Am.OnDarkDim)
                    label(tr(R.desk_templates_empty), 14, Am.OnDark, .medium)
                    label(tr(R.desk_templates_empty_hint), 13, Am.OnDarkDim).lineSpacing(2)
                    AccentPill(tr(R.desk_templates_export)) { state.playing = false; state.exportOpen = true }.frame(height: 36).padding(.top, 4)
                }
                .multilineTextAlignment(.center).padding(.horizontal, 24).padding(.top, 24)
            }
        }
        .clipped()
        .task { saved = await Task.detached { TemplateStore(context: Droid.context).list() }.value; loaded = true }
        .layer(all) {
            ZStack {
                Am.Panel.ignoresSafeArea()
                VStack(spacing: 0) {
                    if saved.isEmpty {
                        VStack(spacing: 8) {
                            label(tr(R.templates_nothing_here), 20, Am.OnDark, .bold).multilineTextAlignment(.center)
                            label(tr(R.templates_nothing_here_hint), 15, Am.OnDarkDim).lineSpacing(2.1).multilineTextAlignment(.center)
                        }
                        .padding(.horizontal, 32).fill()
                    } else {
                        ScrollView {
                            LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 0), count: 3), spacing: 0) {
                                ForEach(saved, id: \.id) { template in TemplateCell(template: template) { open(template) }.frame(height: 140) }
                            }
                        }
                    }
                    Press(tr(R.action_close), action: { all = false }) { label(tr(R.action_close), 18, Am.Accent).frame(maxWidth: .infinity, minHeight: 48) }.tutorialGuard()
                }
                .padding(8)
            }
        }
    }

    private func open(_ template: SavedTemplate) {
        all = false
        animate { state.addOpen = false }
        state.playing = false
        EmbedRequest.shared.templateId = template.id
    }
}

private struct TemplateCell: View {
    let template: SavedTemplate
    let action: () -> Void

    var body: some View {
        Press(template.title, scale: 0.96, action: action) {
            ZStack(alignment: .bottom) {
                Color.black
                FileImage(path: template.thumbnail?.path, stamp: template.modified)
                label(template.title, 12, .white, .bold).lineLimit(1).truncationMode(.tail).padding(.horizontal, 3).frame(maxWidth: .infinity, alignment: .leading).background(Color(argb: 0x66000000))
            }
            .padding(.horizontal, 2.5).padding(.vertical, 10)
        }
        .tutorialGuard()
    }
}

struct FileImage: View {
    let path: String?
    let stamp: Int64
    var fit = false
    @State private var image: UIImage?

    var body: some View {
        ZStack {
            if let image {
                if fit { Image(uiImage: image).resizable().scaledToFit() } else { Color.clear.overlay { Image(uiImage: image).resizable().scaledToFill() }.clipped() }
            }
        }
        .task(id: "\(path ?? "")\(stamp)") {
            guard let path else { return image = nil }
            image = await Task.detached { UIImage(contentsOfFile: path) }.value
        }
    }
}

private struct QuickBar: View {
    let state: EditorState
    let close: Bool

    var body: some View {
        VStack(spacing: 0) {
            QuickItem(name: R.add_quick_freehand_brush, icon: ChromeIcons.shared.Freehand, height: 61, iconTop: 7, labelTop: 35) { state.startFreehand() }
            QuickItem(name: R.add_quick_pen_tool, icon: ChromeIcons.shared.VectorDrawing, height: 61, iconTop: 6.5, labelTop: 35) { state.startVectorDrawing() }
            QuickItem(name: R.add_quick_text, icon: ChromeIcons.shared.TextTool, height: 48, iconTop: 4, labelTop: 31, target: "add_text") { state.addText() }
            QuickItem(name: R.add_quick_captions, icon: ChromeIcons.shared.Captions, height: 48, iconTop: 4, labelTop: 31) { animate { state.addOpen = false }; state.captionsOpen = true }
            if close {
                Press(tr(R.action_close), action: { animate { state.addOpen = false } }) { Icon(ChromeIcons.shared.CloseThick, 24, Am.OnDark).fill() }.frame(maxHeight: .infinity)
            }
        }
    }
}

private struct QuickItem: View {
    let name: Int32
    let icon: ImageVector
    let height: CGFloat
    let iconTop: CGFloat
    let labelTop: CGFloat
    var target: String?
    let action: () -> Void

    var body: some View {
        Press(scale: 0.96, action: action) {
            VStack(spacing: 0) {
                Color.clear.frame(height: iconTop)
                Icon(icon, 24, Am.OnDark)
                Color.clear.frame(height: labelTop - iconTop - 24)
                label(tr(name), 9, Am.OnDark, .bold).multilineTextAlignment(.center).lineLimit(tileLines(tr(name))).minimumScaleFactor(0.7).fixedSize(horizontal: false, vertical: true).padding(.horizontal, 2).frame(maxWidth: .infinity)
                Spacer(minLength: 0)
            }
            .frame(maxWidth: .infinity).frame(height: height)
        }
        .accessibilityLabel(tr(name)).tutorialSpot(target).tutorialGuard()
    }
}
