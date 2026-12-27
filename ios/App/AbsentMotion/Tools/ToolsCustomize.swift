import AmApp
import SwiftUI

@Observable final class DragBoard {
    var frames: [String: CGRect] = [:]
    var held: String?
    var finger = CGPoint.zero
    var grab = CGPoint.zero

    func lifted(_ id: String) -> CGSize {
        guard held == id, let at = frames[id]?.origin else { return .zero }
        return CGSize(width: finger.x - grab.x - at.x, height: finger.y - grab.y - at.y)
    }

    func target(_ order: [String]) -> Int? {
        guard let id = held, let size = frames[id]?.size else { return nil }
        let x = finger.x - grab.x + size.width / 2, y = finger.y - grab.y + size.height / 2
        return order.firstIndex { other in
            guard other != id, let frame = frames[other] else { return false }
            return abs(x - frame.midX) < frame.width / 4 && abs(y - frame.midY) < frame.height / 4
        }
    }

    func gesture(_ id: String, moved: @escaping () -> Void, dropped: @escaping () -> Void = {}) -> some Gesture {
        LongPressGesture(minimumDuration: 0.4).sequenced(before: DragGesture(minimumDistance: 0, coordinateSpace: .named("board"))).onChanged { [self] value in
            guard case .second(true, let drag?) = value else { return }
            if held == nil {
                guard let at = frames[id]?.origin else { return }
                grab = CGPoint(x: drag.startLocation.x - at.x, y: drag.startLocation.y - at.y)
                finger = drag.startLocation
                held = id
                Haptic.hold()
            }
            finger = drag.location
            moved()
        }.onEnded { [self] _ in
            dropped()
            held = nil
        }
    }
}

private struct Slot: ViewModifier {
    let board: DragBoard
    let id: String

    func body(content: Content) -> some View {
        let lifted = board.held == id
        ZStack { content.offset(board.lifted(id)).scaleEffect(lifted ? 1.03 : 1) }
            .transaction { if lifted { $0.animation = nil } }
            .zIndex(lifted ? 1 : 0)
            .onGeometryChange(for: CGRect.self) { $0.frame(in: .named("board")) } action: { if board.frames[id] != $0 { board.frames[id] = $0 } }
    }
}

private extension View {
    func slot(_ board: DragBoard, _ id: String) -> some View { modifier(Slot(board: board, id: id)) }
}

private struct Grip: View {
    let board: DragBoard
    let id: String
    let moved: () -> Void

    var body: some View {
        Icon(EffectIcons.shared.Grip, 20, Am.HomeMid).box(44).contentShape(Rectangle()).accessibilityLabel(tr(R.effects_reorder)).gesture(board.gesture(id, moved: moved))
    }
}

private struct CheckMark: View {
    let on: Bool

    var body: some View {
        RoundedRectangle(cornerRadius: 6, style: .continuous).fill(on ? Am.Accent : .clear)
            .overlay { RoundedRectangle(cornerRadius: 6, style: .continuous).strokeBorder(on ? Am.Accent : Am.HomeMid, lineWidth: 2) }
            .overlay { if on { Icon(PanelIcons.shared.Check, 16, Am.OnAccent) } }
            .frame(width: 22, height: 22).animation(.fast, value: on)
    }
}

struct CustomizeToolsSheet: View {
    let settings: AppSettings
    let close: () -> Void
    @State private var tab = 0
    @State private var pageOrder: [String]
    @State private var pageHidden: Set<String>
    @State private var projectOrder: [String]
    @State private var projectHidden: Set<String>
    @State private var asking = false
    @State private var board = DragBoard()

    init(settings: AppSettings, close: @escaping () -> Void) {
        self.settings = settings
        self.close = close
        _pageOrder = State(initialValue: settings.toolOrder)
        _pageHidden = State(initialValue: settings.toolsHidden)
        _projectOrder = State(initialValue: settings.projectToolOrder)
        _projectHidden = State(initialValue: settings.projectToolsHidden)
    }

    private var project: Bool { tab == 1 }
    private var order: [String] { project ? projectOrder : pageOrder }
    private var hidden: Set<String> { project ? projectHidden : pageHidden }
    private var listed: [String] { order }
    private var shown: [String] { listed.filter { !hidden.contains($0) } }
    private var off: [String] { listed.filter { hidden.contains($0) } }
    private var changed: Bool {
        pageOrder != settings.toolOrder || pageHidden != settings.toolsHidden || projectOrder != settings.projectToolOrder || projectHidden != settings.projectToolsHidden
    }

    private func write(_ next: [String], _ nextHidden: Set<String>) {
        if project { projectOrder = next; projectHidden = nextHidden } else { pageOrder = next; pageHidden = nextHidden }
    }

    private func load() {
        pageOrder = settings.toolOrder
        pageHidden = settings.toolsHidden
        projectOrder = settings.projectToolOrder
        projectHidden = settings.projectToolsHidden
    }

    private func save() {
        settings.toolOrder = pageOrder
        settings.toolsHidden = pageHidden
        settings.projectToolOrder = projectOrder
        settings.projectToolsHidden = projectHidden
        load()
    }

    private func reorder() {
        let list = shown
        guard let to = board.target(list), let held = board.held, let from = list.firstIndex(of: held) else { return }
        let next = ToolsTabKt.movedToolOrder(order: list, from: Int32(from), to: Int32(to))
        if next != list { write(next + order.filter { !next.contains($0) }, hidden) }
    }

    var body: some View {
        let defaultHidden: Set<String> = project ? [] : ToolsTabKt.DefaultHiddenTools
        let defaultOrder = ToolsTabKt.toolOrder(saved: [], project: project)
        let canReset = order != defaultOrder || hidden != defaultHidden
        ToolSheet(tr(R.tools_customize), back: { if changed { asking = true } else { close() } }, bottom: {
            HStack(spacing: 12) {
                if changed {
                    BigButton(tr(R.discard), primary: false, action: load)
                    BigButton(tr(R.tools_save), action: save)
                } else {
                    BigButton(tr(R.audiofx_reset), primary: false, enabled: canReset) { write(defaultOrder, defaultHidden) }
                    BigButton(tr(R.done), action: close)
                }
            }
            .padding(16).background(Am.Card)
        }, content: {
            Color.clear.frame(height: 12)
            tabs
            Color.clear.frame(height: 16)
            if project { ProjectToolsEditor(order: order, hidden: hidden, shown: shown, off: off, write: write).id("project") } else { pageList }
            Color.clear.frame(height: 24)
        })
        .layer(asking) {
            AppDialog(tr(R.tools_unsaved_title), cancel: { asking = false }) {
                DialogPill(tr(R.discard), primary: false) { asking = false; close() }
                DialogPill(tr(R.tools_save)) { asking = false; save(); close() }
            }
        }
    }

    private var tabs: some View {
        HStack(spacing: 0) {
            ForEach([R.tools_customize_page, R.tools_customize_project].indices, id: \.self) { i in
                let on = tab == i
                Press(scale: 1, action: { board.held = nil; tab = i }) {
                    label(tr(i == 0 ? R.tools_customize_page : R.tools_customize_project), 15, on ? Am.OnNavy : Am.Navy, .medium).lineLimit(1).fill()
                        .background(on ? Am.Navy : .clear, in: RoundedRectangle(cornerRadius: 18, style: .continuous))
                }
                .accessibilityAddTraits(on ? .isSelected : [])
            }
        }
        .padding(4).frame(height: 44).wide().background(Am.Card, in: RoundedRectangle(cornerRadius: 22, style: .continuous)).animation(.fast, value: tab)
    }

    private var pageList: some View {
        VStack(spacing: 0) {
            VStack(spacing: 8) {
                ForEach(shown, id: \.self) { id in
                    CustomizeRow(id: id, on: true, toggle: { write(order, hidden.union([id])) }) { Grip(board: board, id: id, moved: reorder) }.slot(board, id)
                }
            }
            .animation(.enter, value: shown).coordinateSpace(.named("board"))
            if !off.isEmpty {
                label(tr(R.tools_not_shown), 13, Am.HomeDim, .medium).wide(.leading).padding(.leading, 4).padding(.top, 20).padding(.bottom, 8)
                VStack(spacing: 8) {
                    ForEach(off, id: \.self) { id in CustomizeRow(id: id, on: false, toggle: { write(order, hidden.subtracting([id])) }) { Color.clear.box(44) } }
                }
            }
        }
    }
}

private struct CustomizeRow<End: View>: View {
    let id: String
    let on: Bool
    let toggle: () -> Void
    @ViewBuilder let end: () -> End

    var body: some View {
        let tool = ToolsTabKt.toolInfo(id: id)
        HStack(spacing: 0) {
            Press(tr(tool.title), scale: 1, action: toggle) {
                HStack(spacing: 0) {
                    CheckMark(on: on)
                    Icon(tool.icon, 20, Am.OnNavy).box(40).background(Am.Navy, in: Circle()).padding(.leading, 14)
                    VStack(alignment: .leading, spacing: 0) {
                        label(tr(tool.title), 16, Am.Navy, .bold).lineLimit(1)
                        label(tr(tool.about), 13, Am.HomeDim).lineSpacing(1.5).lineLimit(1)
                    }
                    .wide(.leading).padding(.leading, 12)
                }
                .frame(minHeight: 64).contentShape(Rectangle())
            }
            .accessibilityAddTraits(on ? .isSelected : [])
            end()
        }
        .padding(.leading, 14).padding(.trailing, 2).background(Am.Card, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
    }
}

private let dropSlot = ""

private struct BlockGrid: Layout {
    let columns: Int
    let minRows: Int
    let rtl: Bool

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        CGSize(width: proposal.width ?? 80 * CGFloat(columns), height: CGFloat(max(minRows, (subviews.count + columns - 1) / columns)) * 96)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        let cell = (bounds.width / CGFloat(columns)).rounded(.down)
        for (i, view) in subviews.enumerated() {
            let column = CGFloat(i % columns)
            let x = rtl ? bounds.maxX - (column + 1) * cell : bounds.minX + column * cell
            view.place(at: CGPoint(x: x, y: bounds.minY + CGFloat(i / columns) * 96), proposal: ProposedViewSize(width: cell, height: 96))
        }
    }
}

private struct ProjectToolsEditor: View {
    let order: [String]
    let hidden: Set<String>
    let shown: [String]
    let off: [String]
    let write: ([String], Set<String>) -> Void
    @State private var board = DragBoard()
    @State private var index: Int?
    @State private var arrived: String?
    @State private var columns = 1
    @State private var offWidth: CGFloat = 0
    @State private var users: [InstalledTool] = []
    @Environment(\.layoutDirection) private var direction

    private func commit(_ next: [String], _ nextHidden: Set<String>) { write(next + order.filter { !next.contains($0) }, nextHidden) }

    private func cell() -> Int? {
        guard let id = board.held, let size = board.frames[id]?.size, let area = board.frames["|grid"] else { return nil }
        let x = board.finger.x - board.grab.x + size.width / 2 - area.minX, y = board.finger.y - board.grab.y + size.height / 2 - area.minY
        if x < 0 || x > area.width || y < -48 || y > area.height + 48 { return nil }
        let column = min(max(Int(x / max(area.width / CGFloat(columns), 1)), 0), columns - 1)
        return max(Int(y / 96), 0) * columns + (direction == .rightToLeft ? columns - 1 - column : column)
    }

    private func move() {
        guard let id = board.held else { return }
        let at = cell()
        if hidden.contains(id) { index = at.map { min(max($0, 0), shown.count) }; return }
        guard let at, let from = shown.firstIndex(of: id) else { return }
        let to = min(max(at, 0), shown.count - 1)
        if from != to { commit(ToolsTabKt.movedToolOrder(order: shown, from: Int32(from), to: Int32(to)), hidden) }
    }

    private func dropped() {
        guard let id = board.held else { return }
        let at = index
        index = nil
        guard hidden.contains(id), let at else { return }
        arrived = id
        var next = shown
        next.insert(id, at: min(max(at, 0), next.count))
        commit(next, hidden.subtracting([id]))
    }

    var body: some View {
        let slotAt = board.held.flatMap { hidden.contains($0) ? index : nil }
        var top = shown
        if let slotAt { top.insert(dropSlot, at: min(max(slotAt, 0), top.count)) }
        return VStack(spacing: 0) {
            ProjectToolsPreview { count in
                BlockGrid(columns: count, minRows: 1, rtl: direction == .rightToLeft) {
                    ForEach(top, id: \.self) { id in
                        if id == dropSlot {
                            RoundedRectangle(cornerRadius: 12, style: .continuous).strokeBorder(Am.OnDark.opacity(0.35), lineWidth: 1.5).padding(6)
                        } else {
                            ToolBlock(id: id, shown: true, board: board, arrived: arrived == id, change: { add in
                                arrived = id
                                if add { commit(shown + [id], hidden.subtracting([id])) } else { write(order, hidden.union([id])) }
                            }, moved: move, dropped: dropped).slot(board, id)
                        }
                    }
                    ForEach(users, id: \.key) { tool in
                        VStack(spacing: 0) {
                            Icon(UserToolsKt.toolLogo(tool: tool) ?? HomeIcons.shared.ToolsTab, 28, Am.OnDark)
                            label(tool.manifest.name, 12, Am.OnDark).multilineTextAlignment(.center).lineLimit(3).padding(.top, 6).padding(.horizontal, 4)
                        }
                    }
                }
                .animation(.enter, value: top)
                .onGeometryChange(for: CGRect.self) { $0.frame(in: .named("board")) } action: { if board.frames["|grid"] != $0 { board.frames["|grid"] = $0 } }
                .onChange(of: count, initial: true) { _, now in columns = now }
            }
            if !off.isEmpty {
                label(tr(R.tools_not_shown), 13, Am.HomeDim, .medium).wide(.leading).padding(.leading, 4).padding(.top, 20).padding(.bottom, 8)
                BlockGrid(columns: max(1, Int(offWidth / 80)), minRows: 0, rtl: direction == .rightToLeft) {
                    ForEach(off, id: \.self) { id in
                        ToolBlock(id: id, shown: false, board: board, arrived: false, change: { _ in arrived = id; commit(shown + [id], hidden.subtracting([id])) }, moved: move, dropped: dropped).slot(board, id)
                    }
                }
                .padding(.vertical, 4).background(Am.Panel, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
                .onGeometryChange(for: CGFloat.self) { $0.size.width } action: { offWidth = $0 }
            }
        }
        .coordinateSpace(.named("board"))
        .task(id: ToolsChanged.shared.revision) {
            users = await Task.detached { ToolStore(context: Droid.context).list().filter { ($0.manifest.where as NSSet).contains("editor") && $0.usable } }.value
        }
    }
}

private struct ToolBlock: View {
    let id: String
    let shown: Bool
    let board: DragBoard
    let arrived: Bool
    let change: (Bool) -> Void
    let moved: () -> Void
    let dropped: () -> Void
    @State private var fade = 1.0

    var body: some View {
        let tool = ToolsTabKt.toolInfo(id: id)
        let title = tr(tool.title)
        let lifted = board.held == id
        ZStack(alignment: .topTrailing) {
            VStack(spacing: 0) {
                Icon(tool.icon, 28, Am.OnDark)
                label(title, 12, Am.OnDark).multilineTextAlignment(.center).lineLimit(3).padding(.top, 6).padding(.horizontal, 4)
            }
            .fill().opacity(shown || lifted ? 1 : 0.6).accessibilityElement(children: .ignore).accessibilityLabel(title)
            Press(tr(shown ? R.added_effect_remove : R.palette_add) + " " + title, scale: 1, action: { change(!shown) }) {
                Icon(shown ? ChromeIcons.shared.Close : ChromeIcons.shared.Plus, 11, shown ? Am.Card : Am.OnAccent).box(20).background(shown ? Am.Warning : Am.Accent, in: Circle()).box(32)
            }
            .padding(2)
        }
        .opacity(fade).background(lifted ? Am.FieldHi : .clear, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
        .contentShape(Rectangle()).gesture(board.gesture(id, moved: moved, dropped: dropped))
        .onAppear { if arrived { fade = 0; withAnimation(.easeOut(duration: 0.26)) { fade = 1 } } }
    }
}

struct ProjectToolsPreview<Grid: View>: View {
    @ViewBuilder let grid: (Int) -> Grid
    @State private var width: CGFloat = 0

    private let tabs: [(Int32, ImageVector)] = [
        (R.add_tab_shape, ChromeIcons.shared.ShapeTab), (R.add_tab_media, ChromeIcons.shared.MediaTab), (R.add_tab_audio, ChromeIcons.shared.AudioTab),
        (R.add_tab_object_asset, ChromeIcons.shared.ObjectTab), (R.add_tab_template, ChromeIcons.shared.TemplateTab), (R.add_tab_tools, HomeIcons.shared.ToolsTab),
    ]
    private let rail: [(Int32, ImageVector, CGFloat, CGFloat, CGFloat)] = [
        (R.add_quick_freehand_brush, ChromeIcons.shared.Freehand, 61, 7, 35), (R.add_quick_pen_tool, ChromeIcons.shared.VectorDrawing, 61, 6.5, 35),
        (R.add_quick_text, ChromeIcons.shared.TextTool, 48, 4, 31), (R.add_quick_captions, ChromeIcons.shared.Captions, 48, 4, 31),
    ]

    var body: some View {
        HStack(spacing: 0) {
            VStack(spacing: 0) {
                GeometryReader { space in
                    let each = min(64, (space.size.width - 6) / CGFloat(tabs.count - 1))
                    HStack(spacing: 0) {
                        ForEach(tabs.indices, id: \.self) { i in tab(tabs[i], i == tabs.count - 1).frame(width: each) }
                    }
                    .padding(.leading, 6).frame(width: space.size.width, alignment: .trailing)
                }
                .frame(height: 58).clipped().accessibilityElement(children: .ignore).accessibilityLabel(tr(R.add_tab_tools)).allowsHitTesting(false)
                grid(max(1, Int((width - 64) / 80))).padding(.bottom, 8).wide().background(Am.Panel)
            }
            .frame(maxWidth: .infinity)
            VStack(spacing: 0) {
                ForEach(rail.indices, id: \.self) { i in quick(rail[i]) }
            }
            .frame(width: 64).accessibilityHidden(true).allowsHitTesting(false)
        }
        .background(Am.Button).clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
        .onGeometryChange(for: CGFloat.self) { $0.size.width } action: { width = $0 }
    }

    private func tab(_ tab: (Int32, ImageVector), _ active: Bool) -> some View {
        let tint = active ? Am.Accent : Am.OnDark
        return VStack(spacing: 0) {
            Color.clear.frame(height: 6.5)
            Icon(tab.1, 24, tint)
            Color.clear.frame(height: 5)
            label(tr(tab.0), 9, tint, .bold).multilineTextAlignment(.center).lineLimit(2).fixedSize(horizontal: false, vertical: true).padding(.horizontal, 2).frame(maxWidth: .infinity)
            Spacer(minLength: 0)
        }
        .frame(maxHeight: .infinity)
    }

    private func quick(_ item: (Int32, ImageVector, CGFloat, CGFloat, CGFloat)) -> some View {
        VStack(spacing: 0) {
            Color.clear.frame(height: item.3)
            Icon(item.1, 24, Am.OnDark)
            Color.clear.frame(height: item.4 - item.3 - 24)
            label(tr(item.0), 9, Am.OnDark, .bold).multilineTextAlignment(.center).lineLimit(2).fixedSize(horizontal: false, vertical: true).padding(.horizontal, 2).frame(maxWidth: .infinity)
            Spacer(minLength: 0)
        }
        .frame(maxWidth: .infinity).frame(height: item.2)
    }
}

struct CustomizeQuickSheet: View {
    let settings: AppSettings
    let close: () -> Void
    @State private var draft: [String]
    @State private var asking = false

    init(settings: AppSettings, close: @escaping () -> Void) {
        self.settings = settings
        self.close = close
        _draft = State(initialValue: settings.quickSettings)
    }

    private func save() { settings.quickSettings = draft; close() }

    var body: some View {
        ToolSheet(tr(R.settings_quick_customize), back: { if draft != settings.quickSettings { asking = true } else { close() } }, bottom: {
            HStack(spacing: 12) {
                BigButton(tr(R.audiofx_reset), primary: false, enabled: draft != SettingsDrawerKt.QuickDefault) { draft = SettingsDrawerKt.QuickDefault }
                BigButton(tr(R.tools_save), action: save)
            }
            .padding(16).background(Am.Card)
        }, content: {
            QuickEditor(settings: settings, chosen: draft) { draft = $0 }
        })
        .layer(asking) {
            AppDialog(tr(R.quick_unsaved_title), cancel: { asking = false }) {
                DialogPill(tr(R.discard), primary: false) { asking = false; close() }
                DialogPill(tr(R.tools_save)) { asking = false; save() }
            }
        }
    }
}

private func quickLabel(_ id: String) -> String {
    switch id {
    case "app": return tr(R.desk_updates)
    case "advanced": return tr(R.settings_advanced_open)
    case "theme": return tr(R.theme_select)
    case "language": return tr(R.settings_language)
    case "help": return tr(R.settings_help)
    case "tutorial": return tr(R.tutorials_title)
    case "about": return tr(R.settings_about)
    case "report": return tr(R.settings_report_issue) + " · " + tr(R.settings_suggest_feature)
    case "discord": return tr(R.join_discord)
    case "crash": return tr(R.crash_logs)
    case "accent": return tr(R.settings_theme_color)
    case "font": return tr(R.settings_app_font)
    case "duration": return tr(R.new_layer_length)
    case "vibration": return tr(R.settings_vibration)
    default: return tr(R.settings_transition_in_preview)
    }
}

struct QuickEditor: View {
    let settings: AppSettings
    let chosen: [String]
    let onChosen: ([String]) -> Void
    @State private var board = DragBoard()
    private let links = ReportLinks.companion.stored(context: Desk.shared.context)

    private var shown: [String] { chosen.filter { $0 != "app" } }
    private var off: [String] { SettingsDrawerKt.QuickAll.filter { !chosen.contains($0) } }

    private func reorder() {
        let list = shown
        guard let to = board.target(list), let held = board.held, let from = list.firstIndex(of: held) else { return }
        let next = ToolsTabKt.movedToolOrder(order: list, from: Int32(from), to: Int32(to))
        if next != list { onChosen(["app"] + next) }
    }

    var body: some View {
        Hosted(make: { SettingsHost(settings: settings) }, stop: { $0.stop() }) { host in editor(host) }
    }

    private func item(_ id: String, _ host: SettingsHost) -> some View {
        DrawerQuickItem(id: id, settings: settings, host: host, links: links, advanced: {}, open: { _ in })
            .allowsHitTesting(false).accessibilityElement(children: .ignore).accessibilityLabel(quickLabel(id))
    }

    private func editor(_ host: SettingsHost) -> some View {
        let frame = RoundedRectangle(cornerRadius: 12, style: .continuous)
        var last: String? = "app"
        let gaps = shown.map { id -> Bool in defer { last = id }; return SettingsDrawerKt.quickGap(last: last, id: id) }
        return VStack(spacing: 0) {
            Color.clear.frame(height: 12)
            VStack(spacing: 0) {
                line(nil) { label(tr(R.settings), 18, Am.HomeInk, .bold).wide(.leading).padding(.leading, 11).frame(minHeight: 50).accessibilityAddTraits(.isHeader) }
                line(false) { item("app", host) }
                VStack(spacing: 0) {
                    ForEach(Array(shown.enumerated()), id: \.element) { i, id in
                        if gaps[i] { Color.clear.frame(height: 10) }
                        HStack(spacing: 0) {
                            toggle(false) { onChosen(chosen.filter { $0 != id }) }
                            item(id, host).frame(maxWidth: 280)
                            Grip(board: board, id: id, moved: reorder)
                        }
                        .slot(board, id)
                    }
                }
                .animation(.enter, value: shown).coordinateSpace(.named("board"))
                line(false) {
                    Icon(ChromeIcons.shared.Gear, 26, Am.HomeInk).box(56).background(Am.HomePanel, in: Circle()).padding(.vertical, 8).wide().accessibilityElement(children: .ignore).accessibilityLabel(tr(R.camera_open_settings))
                }
            }
            .background { frame.fill(Am.Card).overlay { frame.strokeBorder(Am.HomeLine, lineWidth: 1) }.padding(.horizontal, 44) }
            if !off.isEmpty {
                label(tr(R.tools_not_shown), 13, Am.HomeDim, .medium).wide(.leading).padding(.leading, 48).padding(.top, 20).padding(.bottom, 8)
                VStack(spacing: 8) {
                    ForEach(off, id: \.self) { id in
                        HStack(spacing: 0) {
                            toggle(true) { onChosen(chosen + [id]) }
                            item(id, host).frame(maxWidth: 280).padding(.vertical, 6).background(Am.Card, in: frame)
                            Color.clear.box(44)
                        }
                    }
                }
            }
            Color.clear.frame(height: 24)
        }
        .frame(maxWidth: 368).wide(.center)
    }

    private func line<Inside: View>(_ add: Bool?, @ViewBuilder _ content: () -> Inside) -> some View {
        HStack(spacing: 0) {
            if add == false { Icon(ExportIcons.shared.Lock, 18, Am.HomeMid).box(44) } else { Color.clear.box(44) }
            content().frame(maxWidth: 280)
            Color.clear.box(44)
        }
    }

    private func toggle(_ add: Bool, _ action: @escaping () -> Void) -> some View {
        Press(tr(add ? R.palette_add : R.added_effect_remove), action: action) {
            Icon(add ? ChromeIcons.shared.Plus : ChromeIcons.shared.Minus, 14, add ? Am.OnAccent : Am.Card).box(24).background(add ? Am.Accent : Am.Warning, in: Circle()).box(44)
        }
    }
}

struct CustomizeExportSheet: View {
    let settings: AppSettings
    let close: () -> Void
    @State private var board = DragBoard()
    @State private var menu: [KotlinPair<ExportKind, KotlinBoolean>]

    init(settings: AppSettings, close: @escaping () -> Void) {
        self.settings = settings
        self.close = close
        _menu = State(initialValue: settings.exportMenu)
    }

    private func apply(_ next: [KotlinPair<ExportKind, KotlinBoolean>]) { settings.exportMenu = next; menu = next }

    private func reorder() {
        let names = menu.compactMap { $0.first?.name }
        guard let to = board.target(names), let held = board.held, let from = names.firstIndex(of: held) else { return }
        let moved = ToolsTabKt.movedToolOrder(order: names, from: Int32(from), to: Int32(to))
        if moved != names { apply(moved.compactMap { name in menu.first { $0.first?.name == name } }) }
    }

    var body: some View {
        let enabled = menu.filter { $0.second?.boolValue == true }.count
        ToolSheet(tr(R.export_customize), back: close, bottom: {
            HStack(spacing: 12) {
                BigButton(tr(R.audiofx_reset), primary: false, enabled: menu != ExportOptionsKt.ExportMenuDefault) { apply(ExportOptionsKt.ExportMenuDefault) }
                BigButton(tr(R.done), action: close)
            }
            .padding(16).background(Am.Card)
        }, content: {
            VStack(spacing: 8) {
                ForEach(menu.compactMap { entry in entry.first.map { ($0, entry.second?.boolValue == true) } }, id: \.0.name) { kind, on in
                    HStack(spacing: 0) {
                        Press(kind.called, enabled: !on || enabled > 1, scale: 1, action: { apply(menu.map { $0.first == kind ? KotlinPair(first: kind, second: KotlinBoolean(bool: !on)) : $0 }) }) {
                            HStack(spacing: 0) {
                                CheckMark(on: on)
                                KindMark(kind: kind).padding(.leading, 14)
                                label(kind.called, 16, Am.Navy).lineLimit(1).wide(.leading).padding(.leading, 12)
                            }
                            .fill().contentShape(Rectangle())
                        }
                        .accessibilityAddTraits(on ? .isSelected : [])
                        Grip(board: board, id: kind.name, moved: reorder)
                    }
                    .padding(.leading, 14).padding(.trailing, 2).frame(height: 52).background(Am.Card, in: RoundedRectangle(cornerRadius: 12, style: .continuous)).slot(board, kind.name)
                }
            }
            .padding(16).animation(.enter, value: menu.compactMap { $0.first?.name }).coordinateSpace(.named("board"))
        })
    }
}

private extension ExportKind {
    var called: String { self == .frameas ? ExportOptionsKt.frameTitle(image: .jpeg) : tr(title()) }
}
