import AmApp
import SwiftUI

struct Popup<Content: View>: View {
    let at: CGRect
    var width: CGFloat?
    let close: () -> Void
    @ViewBuilder let content: () -> Content
    @State private var shown = false
    @State private var entry = BackEntry()

    var body: some View {
        GeometryReader { space in
            let from = space.frame(in: .global).origin
            ZStack(alignment: .topLeading) {
                Color.clear.contentShape(Rectangle()).ignoresSafeArea().onTapGesture(perform: close).accessibilityLabel(tr(R.action_close)).accessibilityAddTraits(.isButton)
                Beside(anchor: at.offsetBy(dx: -from.x, dy: -from.y)) {
                    ViewThatFits(in: .vertical) {
                        VStack(alignment: .leading, spacing: 0, content: content)
                        ScrollView { VStack(alignment: .leading, spacing: 0, content: content) }
                    }
                    .frame(width: width).fixedSize(horizontal: width == nil, vertical: false)
                    .padding(.vertical, 6)
                    .pane(20, Am.Field.opacity(0.78)).environment(\.colorScheme, .dark)
                    .scaleEffect(shown ? 1 : 0.9).opacity(shown ? 1 : 0)
                }
            }
        }
        .onAppear { withAnimation(.fast) { shown = true } }
        .modifier(BackEntryHolder(entry: entry, back: close))
        .accessibilityAddTraits(.isModal)
    }
}

struct Beside: Layout {
    let anchor: CGRect
    var margin: CGFloat = 8

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize { proposal.replacingUnspecifiedDimensions() }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        let below = bounds.height - anchor.maxY - margin * 2, above = anchor.minY - margin * 2
        for view in subviews {
            let wish = view.sizeThatFits(ProposedViewSize(width: bounds.width - margin * 2, height: nil))
            let under = wish.height <= below || below >= above
            let height = min(wish.height, max(under ? below : above, 80))
            let x = min(max(anchor.minX, margin), max(bounds.width - margin - wish.width, margin))
            let y = under ? anchor.maxY + margin / 2 : anchor.minY - margin / 2 - height
            view.place(at: CGPoint(x: bounds.minX + x, y: bounds.minY + min(max(y, margin), max(bounds.height - margin - height, margin))), proposal: ProposedViewSize(width: wish.width, height: height))
        }
    }
}

struct PopupItem: View {
    let text: String
    var icon: ImageVector?
    var checked = false
    var enabled = true
    var destructive = false
    let action: () -> Void

    init(_ text: String, icon: ImageVector? = nil, checked: Bool = false, enabled: Bool = true, destructive: Bool = false, action: @escaping () -> Void) {
        self.text = text
        self.icon = icon
        self.checked = checked
        self.enabled = enabled
        self.destructive = destructive
        self.action = action
    }

    var body: some View {
        let ink = destructive ? Color.red : Am.OnDark
        Press(text, enabled: enabled, scale: 1, tint: Am.OnDark.opacity(0.1), action: action) {
            HStack(spacing: 12) {
                if let icon { Icon(icon, 20, ink) }
                label(text, 15, ink).lineLimit(2).multilineTextAlignment(.leading)
                Spacer(minLength: 12)
                if checked { Image(systemName: "checkmark").font(.system(size: 13, weight: .semibold)).foregroundStyle(Am.Accent) }
            }
            .padding(.horizontal, 16).padding(.vertical, 8).frame(minWidth: 180, minHeight: 44).contentShape(Rectangle())
        }
        .dimmed(!enabled)
        .accessibilityAddTraits(checked ? .isSelected : [])
    }
}
