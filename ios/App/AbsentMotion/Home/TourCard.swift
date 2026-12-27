import AmApp
import SwiftUI

struct CoachCard: View {
    let view: TourView
    let onCollapse: () -> Void
    let onExit: () -> Void
    let onNext: () -> Void
    let onDoIt: () -> Void

    var body: some View {
        ViewThatFits(in: .vertical) { card(scrolling: false); card(scrolling: true) }
    }

    private func card(scrolling: Bool) -> some View {
        let shape = RoundedRectangle(cornerRadius: 14, style: .continuous)
        return VStack(spacing: 0) {
            header
            VStack(spacing: 0) {
                progress
                if scrolling { ScrollView(showsIndicators: false) { texts }.padding(.top, 10) } else { texts.padding(.top, 10) }
                buttons.padding(.top, 12)
            }
            .padding(.trailing, 10)
        }
        .padding(EdgeInsets(top: 4, leading: 16, bottom: 12, trailing: 6))
        .frame(maxWidth: .infinity)
        .background(Am.Field, in: shape)
        .overlay(shape.strokeBorder(Am.Line, lineWidth: 1))
        .shadow(color: .black.opacity(0.35), radius: 10, y: 4)
        .contentShape(shape).onTapGesture {}
    }

    private var header: some View {
        HStack(spacing: 0) {
            label(tr(R.tutorial_step_count, view.number, view.count), 12, Am.OnDarkDim).lineLimit(1).wide(.leading)
            TourIcon(icon: TextIcons.shared.Down, name: R.tutorial_hide, action: onCollapse)
            TourIcon(icon: ChromeIcons.shared.Close, name: R.tutorial_exit, action: onExit)
        }
    }

    private var progress: some View {
        Am.Line.frame(height: 3).overlay(alignment: .leading) {
            GeometryReader { space in Am.Accent.frame(width: space.size.width * CGFloat(view.number) / CGFloat(max(view.count, 1))) }
        }
        .clipShape(Capsule())
    }

    private var texts: some View {
        VStack(alignment: .leading, spacing: 0) {
            if let note = view.note { label(tr(note.int32Value), 13, Am.Accent, .medium).lineSpacing(3).padding(.bottom, 4) }
            label(tr(view.step.title), 17, Am.OnDark, .bold).lineSpacing(2).accessibilityAddTraits(.isHeader)
            label(tr(view.step.body), 15, Am.OnDark).lineSpacing(3).padding(.top, 4)
            if let hint = view.hint { label(tr(hint.int32Value), 14, Am.Accent, .medium).lineSpacing(3).padding(.top, 6) }
        }
        .multilineTextAlignment(.leading).fixedSize(horizontal: false, vertical: true).wide(.leading)
    }

    private var buttons: some View {
        HStack(spacing: 8) {
            if view.canDoIt {
                TourButton(text: tr(R.tutorial_skip_step), filled: false, action: onNext)
                TourButton(text: tr(R.tutorial_do_it), filled: true, action: onDoIt)
            } else {
                Color.clear.frame(maxWidth: .infinity, maxHeight: 1)
                TourButton(text: tr(view.last ? R.tutorial_finish : R.tutorial_next), filled: true, action: onNext)
            }
        }
    }
}

private struct TourIcon: View {
    let icon: ImageVector
    let name: Int32
    let action: () -> Void

    var body: some View { Press(tr(name), action: action) { Icon(icon, 20, Am.OnDark).box(44) } }
}

private struct TourButton: View {
    let text: String
    let filled: Bool
    let action: () -> Void

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: 10, style: .continuous)
        Press(action: action) {
            label(text, 14, filled ? Am.OnAccent : Am.OnDark, .medium).lineSpacing(2).multilineTextAlignment(.center)
                .padding(8).frame(maxWidth: .infinity, minHeight: 44)
                .background(filled ? Am.Accent : .clear, in: shape)
                .overlay { if !filled { shape.strokeBorder(Am.Line, lineWidth: 1) } }
        }
    }
}

struct TourPill: View {
    let view: TourView
    let open: () -> Void

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: 20, style: .continuous)
        Press(action: open) {
            HStack(spacing: 6) {
                label(tr(R.tutorial_pill, view.number, view.count), 14, Am.OnDark, .medium).lineLimit(1)
                Icon(TextIcons.shared.Up, 18, Am.Accent)
            }
            .padding(.horizontal, 14).frame(minHeight: 44)
            .background(Am.Field, in: shape)
            .overlay(shape.strokeBorder(Am.Accent, lineWidth: 1))
            .shadow(color: .black.opacity(0.35), radius: 8, y: 3)
        }
        .accessibilityHint(tr(R.tutorial_show))
    }
}
