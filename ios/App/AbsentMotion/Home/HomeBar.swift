import AmApp
import SwiftUI

struct HomeBar: View {
    let page: Int
    let wide: Bool
    let classic: Bool
    let new: () -> Void
    let go: (Int) -> Void
    @State private var held = false
    @State private var width: CGFloat = 1
    @Environment(\.layoutDirection) private var direction
    private let gap: CGFloat = 64

    var body: some View {
        if classic {
            ZStack(alignment: .top) {
                tabs.frame(maxWidth: wide ? 600 : .infinity).padding(.top, 6).frame(maxWidth: .infinity)
                    .background { Rectangle().fill(Am.Card).shadow(color: .black.opacity(0.22), radius: 7, y: 1).ignoresSafeArea() }
                    .padding(.top, 16)
                Press(tr(R.home_new_project), scale: 0.9, action: new) {
                    Icon(HomeIcons.shared.Plus, 24, Am.OnAccent).box(56).background(Am.Accent, in: Circle()).shadow(color: Am.Accent.opacity(0.45), radius: 9, y: 4)
                }
            }
        } else {
            ZStack {
                tabs.glass(Capsule())
                Press(tr(R.home_new_project), scale: 0.9, action: new) { Icon(HomeIcons.shared.Plus, 24, Am.OnAccent).box(56).glass(Circle(), tint: Am.Accent, interactive: true) }
            }
            .frame(maxWidth: wide ? 600 : 460).padding(.horizontal, 14).padding(.bottom, 4)
        }
    }

    private var tabs: some View {
        HStack(spacing: 0) {
            item(0, R.home_tab_projects, HomeIcons.shared.ProjectsTab, HomeIcons.shared.ProjectsTabOff)
            item(3, R.home_tab_community, HomeIcons.shared.CommunityTabOn, HomeIcons.shared.CommunityTab)
            Color.clear.frame(width: gap)
            item(1, R.home_tab_templates, HomeIcons.shared.TemplatesTabOn, HomeIcons.shared.TemplatesTab)
            item(2, R.home_tab_tools, HomeIcons.shared.ToolsTabOn, HomeIcons.shared.ToolsTab)
        }
        .frame(height: 62).onGeometryChange(for: CGFloat.self) { $0.size.width } action: { width = $0 }
        .contentShape(Rectangle()).simultaneousGesture(slide)
    }

    private func item(_ i: Int, _ name: Int32, _ on: ImageVector, _ off: ImageVector) -> some View {
        Press(scale: 0.92, action: { if page != i { Haptic.tick() }; go(i) }) {
            VStack(spacing: 3) {
                Icon(page == i ? on : off, 24, Am.Navy)
                label(tr(name), classic ? 12 : 10.5, Am.Navy, page == i && !classic ? .semibold : .medium).lineLimit(1).minimumScaleFactor(0.75)
            }
            .padding(.horizontal, 2).fill()
            .background { Capsule().fill(Am.Navy.opacity(page == i ? held ? 0.16 : classic ? 0 : 0.09 : 0)).padding(4) }
        }
        .accessibilityLabel(tr(name)).accessibilityAddTraits(page == i ? .isSelected : [])
    }

    private var slide: some Gesture {
        LongPressGesture(minimumDuration: 0.4).sequenced(before: DragGesture(minimumDistance: 0)).onChanged { value in
            guard case .second(true, let drag) = value else { return }
            if !held { held = true; Haptic.hold() }
            guard let x = drag?.location.x, let next = BarSlide.shared.tab(x: Float(x), width: Float(width), gap: Float(gap), tools: true, rtl: direction == .rightToLeft), next.intValue != page else { return }
            Haptic.tick()
            go(next.intValue)
        }
        .onEnded { _ in held = false }
    }
}
