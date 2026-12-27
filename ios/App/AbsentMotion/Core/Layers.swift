import AmApp
import SwiftUI

struct LayerItem: Identifiable, Equatable {
    let id: Namespace.ID
    let order: Int
    let view: AnyView
    let tick: Int
    static func == (a: LayerItem, b: LayerItem) -> Bool { a.id == b.id && a.order == b.order && a.tick == b.tick }
}

struct LayerKey: PreferenceKey {
    static var defaultValue: [LayerItem] { [] }
    static func reduce(value: inout [LayerItem], nextValue: () -> [LayerItem]) { value += nextValue() }
}

private enum LayerTick {
    static var count = 0
    static func next() -> Int { count += 1; return count }
}

private struct LayerSource<Layer: View>: ViewModifier {
    let on: Bool
    let order: Int
    let layer: () -> Layer
    @Namespace private var id
    @Environment(\.editorScope) private var scope
    @Environment(\.library) private var library
    @Environment(\.layoutDirection) private var direction
    @Environment(\.colorScheme) private var scheme

    func body(content: Content) -> some View {
        content.background {
            if on { Color.clear.preference(key: LayerKey.self, value: [LayerItem(id: id, order: order, view: AnyView(layer().environment(\.editorScope, scope).environment(\.library, library).environment(\.layoutDirection, direction).environment(\.colorScheme, scheme)), tick: LayerTick.next())]) }
        }
    }
}

extension View {
    func layer<Layer: View>(_ on: Bool, order: Int = 0, @ViewBuilder _ layer: @escaping () -> Layer) -> some View {
        modifier(LayerSource(on: on, order: order, layer: layer))
    }

    func layer<Item, Layer: View>(_ item: Item?, order: Int = 0, @ViewBuilder _ layer: @escaping (Item) -> Layer) -> some View {
        modifier(LayerSource(on: item != nil, order: order, layer: { Shown(item: item, view: layer) }))
    }
}

private struct Shown<Item, Inside: View>: View {
    let item: Item?
    let view: (Item) -> Inside
    var body: some View { if let item { view(item) } }
}

private struct Leaving: Transition {
    func body(content: Content, phase: TransitionPhase) -> some View { content.opacity(phase.isIdentity ? 1 : 0).allowsHitTesting(phase != .didDisappear) }
}

struct LayerHost<Content: View>: View {
    @ViewBuilder let content: () -> Content
    @State private var covered = false
    @State private var still = false

    var body: some View {
        content()
            .unread(covered)
            .ignoresSafeArea(.keyboard, edges: covered || still ? .all : [])
            .task(id: covered) {
                if !covered { try? await Task.sleep(for: .milliseconds(500)) }
                if !Task.isCancelled { still = covered }
            }
            .onPreferenceChange(LayerKey.self) { [$covered] items in $covered.wrappedValue = !items.isEmpty }
            .overlayPreferenceValue(NameTagKey.self) { tag in if let tag { NameTagView(tag: tag) } }
            .overlayPreferenceValue(LayerKey.self) { items in
                let sorted = items.enumerated().sorted { ($0.element.order, $0.offset) < ($1.element.order, $1.offset) }.map(\.element)
                ZStack { ForEach(sorted) { item in LayerHost<AnyView> { item.view }.unread(item.id != sorted.last?.id).transition(Leaving()) } }
                    .animation(.enter, value: sorted.map(\.id))
            }
            .transformPreference(LayerKey.self) { $0 = [] }
            .transformPreference(NameTagKey.self) { $0 = nil }
    }
}

struct Scrim: View {
    var dim = 0.5
    var close: (() -> Void)?
    @State private var entry = BackEntry()

    var body: some View {
        Color.black.opacity(dim).ignoresSafeArea().contentShape(Rectangle()).onTapGesture(perform: leave)
            .modifier(BackEntryHolder(entry: entry, back: leave))
            .accessibilityAddTraits(.isButton).accessibilityLabel(tr(R.action_close)).accessibilityHidden(close == nil).accessibilitySortPriority(1)
    }

    private func leave() { if Scrims.shared.closes { close?() } }
}

struct AppDialog<Title: View, Content: View, Buttons: View>: View {
    var close: (() -> Void)?
    var cancel: (() -> Void)?
    var width: CGFloat = 440
    var fill: Color = Am.Card
    @ViewBuilder let title: () -> Title
    @ViewBuilder let content: () -> Content
    @ViewBuilder let buttons: () -> Buttons
    @State private var shown = false

    var body: some View {
        ZStack {
            Scrim(close: cancel)
            VStack(spacing: 16) {
                if Title.self != EmptyView.self || close != nil {
                    ZStack {
                        title().font(UiType.font(19, .semibold)).foregroundStyle(Am.Navy).multilineTextAlignment(.center).fixedSize(horizontal: false, vertical: true).padding(.horizontal, close == nil ? 0 : 44)
                        if let close { GlassButton(HomeIcons.shared.Close, tr(R.action_close), ink: Am.Navy, action: close).wide(.leading) }
                    }
                    .frame(minHeight: 40).accessibilityAddTraits(.isHeader)
                }
                content().font(UiType.font(15)).foregroundStyle(Am.HomeInk).wide()
                DialogButtons { buttons() }
            }
            .padding(EdgeInsets(top: 18, leading: 22, bottom: 20, trailing: 22))
            .frame(maxWidth: width)
            .pane(30, fill.opacity(0.92))
            .padding(24)
            .scaleEffect(shown ? 1 : 0.94)
            .onAppear { withAnimation(.enter) { shown = true } }
        }
        .environment(\.colorScheme, fill == Am.Card && AmApp.Am.shared.homeIsLight ? .light : .dark).environment(\.darkDialog, fill != Am.Card)
        .accessibilityAddTraits(.isModal).accessibilityAction(.escape) { (cancel ?? close)?() }
    }
}

extension AppDialog where Title == Text, Content == Text {
    init(_ title: String, _ text: String, cancel: (() -> Void)? = nil, @ViewBuilder buttons: @escaping () -> Buttons) {
        self.init(cancel: cancel, title: { Text(verbatim: title) }, content: { Text(verbatim: text) }, buttons: buttons)
    }
}

extension AppDialog where Title == EmptyView, Content == Text {
    init(_ text: String, cancel: (() -> Void)? = nil, @ViewBuilder buttons: @escaping () -> Buttons) {
        self.init(cancel: cancel, title: { EmptyView() }, content: { Text(verbatim: text) }, buttons: buttons)
    }
}

struct DialogButtons: Layout {
    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let width = proposal.width ?? 280
        if subviews.count == 2 {
            let each = ProposedViewSize(width: (width - 10) / 2, height: nil)
            return CGSize(width: width, height: subviews.map { $0.sizeThatFits(each).height }.max() ?? 0)
        }
        return CGSize(width: width, height: subviews.reduce(CGFloat(max(subviews.count - 1, 0)) * 10) { $0 + $1.sizeThatFits(ProposedViewSize(width: width, height: nil)).height })
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        if subviews.count == 2 {
            let each = (bounds.width - 10) / 2
            for (i, view) in subviews.enumerated() { view.place(at: CGPoint(x: bounds.minX + CGFloat(i) * (each + 10), y: bounds.midY), anchor: .leading, proposal: ProposedViewSize(width: each, height: bounds.height)) }
            return
        }
        var y = bounds.minY
        for view in subviews {
            let height = view.sizeThatFits(ProposedViewSize(width: bounds.width, height: nil)).height
            view.place(at: CGPoint(x: bounds.minX, y: y), proposal: ProposedViewSize(width: bounds.width, height: height))
            y += height + 10
        }
    }
}

struct DialogField: View {
    @Binding var text: String
    var hint = ""
    var limit = 200
    let done: () -> Void

    var body: some View {
        TextField("", text: $text, prompt: label(hint, 16, Am.HomeDim)).font(UiType.font(16)).foregroundStyle(Am.HomeInk).tint(Am.HomeAccent).submitLabel(.done).onSubmit(done)
            .padding(.horizontal, 14).frame(minHeight: 46).background(Am.HomeBg, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
            .onChange(of: text) { _, now in if now.count > limit { text = String(now.prefix(limit)) } }
            .accessibilityLabel(hint)
    }
}

struct NamePrompt: View {
    let title: String
    let start: String
    var hint = ""
    var editor = false
    var limit = 200
    let close: () -> Void
    let done: (String) -> Void
    @State private var text = ""
    @FocusState private var focused: Bool

    var body: some View {
        AppDialog(cancel: close, title: { Text(verbatim: title) }, content: {
            DialogField(text: $text, hint: hint, limit: limit) { done(text) }.focused($focused)
        }, buttons: {
            DialogPill(tr(R.cancel), primary: false, action: close)
            DialogPill(tr(R.done)) { done(text) }
        })
        .onAppear {
            text = start
            focused = true
            Task { UIApplication.shared.sendAction(#selector(UIResponder.selectAll(_:)), to: nil, from: nil, for: nil) }
        }
    }
}

struct SheetStage<Inside: View>: View {
    var centred = false
    var width: CGFloat = 560
    var dim = 0.5
    var fill = Am.Panel
    let close: () -> Void
    @ViewBuilder let inside: () -> Inside
    @State private var shown = false
    @GestureState private var pulled: CGFloat = 0

    var body: some View {
        ZStack(alignment: centred ? .center : .bottom) {
            Scrim(dim: dim, close: close)
            VStack(spacing: 0) {
                Capsule().fill(.white.opacity(0.28)).frame(width: 38, height: 5).padding(.top, 7).padding(.bottom, 5).wide().contentShape(Rectangle()).gesture(pull).accessibilityHidden(true)
                ViewThatFits(in: .vertical) { inside(); ScrollView { inside() }.scrollDismissesKeyboard(.interactively) }
            }
            .padding(.bottom, 12).frame(maxWidth: width)
            .pane(36, fill.opacity(0.94)).onTapGesture {}
            .offset(y: pulled + (shown ? 0 : 900)).padding(8).padding(.top, 40)
        }
        .ignoresSafeArea(.container, edges: .bottom)
        .animation(.fast, value: pulled == 0)
        .onAppear { withAnimation(.slide) { shown = true } }
        .environment(\.colorScheme, fill == Am.SheetBg && AmApp.Am.shared.homeIsLight ? .light : .dark)
        .accessibilityAddTraits(.isModal).accessibilityAction(.escape, close)
    }

    private var pull: some Gesture {
        DragGesture(minimumDistance: 4, coordinateSpace: .global).updating($pulled) { g, now, _ in now = max(0, g.translation.height) }
            .onEnded { if $0.translation.height > 110 || $0.predictedEndTranslation.height > 380 { close() } }
    }
}

struct BottomSheet<Inside: View>: View {
    var width: CGFloat = 420
    let close: () -> Void
    @ViewBuilder let inside: () -> Inside
    @Environment(\.tablet) private var tablet

    var body: some View { SheetStage(centred: tablet, width: width, dim: 0.6, fill: Am.SheetBg, close: close, inside: inside) }
}

struct DialogPill: View {
    let text: String
    var primary = true
    var enabled = true
    var editor = false
    let action: () -> Void
    @Environment(\.darkDialog) private var darkDialog

    init(_ text: String, primary: Bool = true, enabled: Bool = true, editor: Bool = false, action: @escaping () -> Void) {
        self.text = text
        self.primary = primary
        self.enabled = enabled
        self.editor = editor
        self.action = action
    }

    var body: some View { AccentPill(text, primary: primary, enabled: enabled, ink: primary ? Am.OnAccent : darkDialog ?? editor ? Am.OnDark : Am.Navy, wide: true, action: action) }
}

struct AccentPill: View {
    let text: String
    var primary = true
    var enabled = true
    var ink: Color?
    var wide = false
    let action: () -> Void

    init(_ text: String, primary: Bool = true, enabled: Bool = true, ink: Color? = nil, wide: Bool = false, action: @escaping () -> Void) {
        self.text = text
        self.primary = primary
        self.enabled = enabled
        self.ink = ink
        self.wide = wide
        self.action = action
    }

    var body: some View {
        Press(enabled: enabled, action: action) {
            label(text, 15, ink ?? (primary ? Am.OnAccent : Am.OnDark), .medium).multilineTextAlignment(.center).lineLimit(2)
                .padding(.horizontal, wide ? 12 : 24).frame(maxWidth: wide ? .infinity : nil, minHeight: 48)
                .glass(Capsule(), tint: primary ? Am.Accent : nil, interactive: true)
        }
        .accessibilityLabel(text)
    }
}

struct BigButton: View {
    let text: String
    var icon: ImageVector?
    var primary = true
    var enabled = true
    let action: () -> Void

    init(_ text: String, icon: ImageVector? = nil, primary: Bool = true, enabled: Bool = true, action: @escaping () -> Void) {
        self.text = text
        self.icon = icon
        self.primary = primary
        self.enabled = enabled
        self.action = action
    }

    var body: some View {
        let ink = primary ? Am.OnAccent : Am.Navy
        Press(enabled: enabled, scale: 0.96, action: action) {
            HStack(spacing: 8) {
                if let icon { Icon(icon, 20, ink) }
                label(text, 17, ink, .bold).multilineTextAlignment(.center).lineLimit(2)
            }
            .padding(.horizontal, 12).padding(.vertical, 4).frame(maxWidth: .infinity, minHeight: 52)
            .glass(RoundedRectangle(cornerRadius: 18, style: .continuous), tint: primary ? Am.Accent : Am.HomeLine, interactive: true)
        }
        .accessibilityLabel(text)
    }
}

struct SlideOver<Inside: View>: View {
    let open: Bool
    @ViewBuilder let inside: () -> Inside

    var body: some View {
        ZStack { if open { inside().geometryGroup().transition(.move(edge: .trailing)) } }.animation(.slide, value: open)
    }
}

struct PageBar<Trailing: View>: View {
    let title: String
    var closing = false
    let back: () -> Void
    @ViewBuilder let trailing: () -> Trailing

    var body: some View {
        ZStack {
            label(title, 18, Am.Navy, .bold).lineLimit(1).minimumScaleFactor(0.7).padding(.horizontal, 60).accessibilityAddTraits(.isHeader)
            HStack {
                GlassButton(closing ? HomeIcons.shared.Close : ExportIcons.shared.Back, tr(closing ? R.action_close : R.home_back), ink: Am.Navy, action: back)
                Spacer()
                trailing()
            }
        }
        .padding(.horizontal, 12).frame(height: 52)
    }
}

struct Page<Trailing: View, Content: View, Bottom: View>: View {
    let title: String
    var closing = false
    var scrolls = true
    var width: CGFloat = 680
    let back: () -> Void
    @ViewBuilder let trailing: () -> Trailing
    @ViewBuilder let bottom: () -> Bottom
    @ViewBuilder let content: () -> Content
    @Environment(\.tablet) private var tablet

    var body: some View {
        PhoneScreen(width: width, back: back) {
            Group {
                if scrolls { ScrollView { VStack(alignment: .leading, spacing: 0, content: content).padding(.horizontal, 16).padding(.bottom, 16) } .scrollDismissesKeyboard(.interactively) }
                else { VStack(spacing: 0, content: content) }
            }
            .fill()
            .safeAreaInset(edge: .top, spacing: 0) { PageBar(title: title, closing: closing, back: back, trailing: trailing).background(.bar, ignoresSafeAreaEdges: [.top, .horizontal]) }
            .when(Bottom.self != EmptyView.self) { $0.safeAreaInset(edge: .bottom, spacing: 0, content: bottom) }
            .background(Am.SheetBg.ignoresSafeArea())
        }
        .pageLook(light: AmApp.Am.shared.homeIsLight, bar: !tablet)
    }
}

extension Page where Trailing == EmptyView {
    init(_ title: String, closing: Bool = false, scrolls: Bool = true, width: CGFloat = 680, back: @escaping () -> Void, @ViewBuilder bottom: @escaping () -> Bottom, @ViewBuilder content: @escaping () -> Content) {
        self.init(title: title, closing: closing, scrolls: scrolls, width: width, back: back, trailing: { EmptyView() }, bottom: bottom, content: content)
    }
}

extension Page where Trailing == EmptyView, Bottom == EmptyView {
    init(_ title: String, closing: Bool = false, scrolls: Bool = true, width: CGFloat = 680, back: @escaping () -> Void, @ViewBuilder content: @escaping () -> Content) {
        self.init(title: title, closing: closing, scrolls: scrolls, width: width, back: back, trailing: { EmptyView() }, bottom: { EmptyView() }, content: content)
    }
}

struct PhoneScreen<Content: View>: View {
    var width: CGFloat = 680
    var height: CGFloat = 820
    var back: (() -> Void)?
    @ViewBuilder let content: () -> Content
    @Environment(\.tablet) private var tablet

    var body: some View {
        if tablet {
            ZStack {
                Scrim(dim: 0.6, close: back)
                content().environment(\.wide, false).frame(maxWidth: width, maxHeight: height).rounded(26).shadow(radius: 24).padding(24)
            }
            .transition(.opacity)
        } else if let back { content().modifier(SwipeBack(back: back)).transition(.move(edge: .trailing)) } else { content().transition(.opacity) }
    }
}

private struct WideKey: EnvironmentKey { static let defaultValue = false }
private struct TabletKey: EnvironmentKey { static let defaultValue = false }
private struct RailKey: EnvironmentKey { static let defaultValue = false }
private struct DarkDialogKey: EnvironmentKey { static let defaultValue: Bool? = nil }

extension EnvironmentValues {
    var wide: Bool { get { self[WideKey.self] } set { self[WideKey.self] = newValue } }
    var tablet: Bool { get { self[TabletKey.self] } set { self[TabletKey.self] = newValue } }
    var rail: Bool { get { self[RailKey.self] } set { self[RailKey.self] = newValue } }
    var darkDialog: Bool? { get { self[DarkDialogKey.self] } set { self[DarkDialogKey.self] = newValue } }
}

struct TopBarOver<Bar: View>: ViewModifier {
    @ViewBuilder let bar: () -> Bar

    func body(content: Content) -> some View {
        if #available(iOS 26, *) { content.safeAreaBar(edge: .top, spacing: 0, content: bar) }
        else { content.safeAreaInset(edge: .top, spacing: 0) { bar().background(.bar, ignoresSafeAreaEdges: [.top, .horizontal]) } }
    }
}

extension View {
    func onKeyboard(_ height: @escaping (CGFloat) -> Void) -> some View {
        onReceive(NotificationCenter.default.publisher(for: UIResponder.keyboardWillChangeFrameNotification)) { note in
            guard let to = note.userInfo?[UIResponder.keyboardFrameEndUserInfoKey] as? CGRect else { return }
            animate { height(max(0, Room.size.height - (Room.window.map { $0.convert(to, from: $0.screen.coordinateSpace) } ?? to).minY)) }
        }
    }
}
