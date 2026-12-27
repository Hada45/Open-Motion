import AmApp
import SwiftUI

func rich(_ text: String, links: ((String) -> String?)? = nil) -> AttributedString {
    var out = (try? AttributedString(markdown: text, options: .init(interpretedSyntax: .inlineOnlyPreservingWhitespace))) ?? AttributedString(text)
    for run in out.runs {
        guard let link = run.link else { continue }
        let url = links?(link.absoluteString).flatMap(URL.init(string:))
        out[run.range].link = url
        if url != nil { out[run.range].underlineStyle = .single }
    }
    return out
}

struct NoteText: View {
    let text: String
    let size: CGFloat
    let color: Color
    var weight: Font.Weight = .regular
    var links: ((String) -> String?)?

    var body: some View { Text(rich(text, links: links)).font(UiType.font(size, weight)).foregroundStyle(color).tint(Am.HomeAccent).lineSpacing(2).fixedSize(horizontal: false, vertical: true).wide(.leading).multilineTextAlignment(.leading) }
}

struct NoteItem: View {
    let text: String
    var links: ((String) -> String?)?

    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: 10) {
            Circle().fill(Am.HomeAccent).box(6).alignmentGuide(.firstTextBaseline) { $0[.bottom] + 2 }
            if let parts = text.wholeMatch(of: #/\*\*(.+?)\*\*\s+[-\u{2013}\u{2014}]\s+(.+)/#) {
                let rest = String(parts.2)
                VStack(alignment: .leading, spacing: 1) {
                    NoteText(text: String(parts.1), size: 15, color: Am.Navy, weight: .bold, links: links)
                    NoteText(text: rest.prefix(1).uppercased() + rest.dropFirst(), size: 14, color: Am.HomeMid, links: links)
                }
            } else { NoteText(text: text, size: 14, color: Am.HomeInk, links: links) }
        }
    }
}

struct NoteLabel: View {
    let group: WhatsNewGroup

    var body: some View {
        HStack {
            label(group.title, 13, Am.HomeMid, .bold).wide(.leading).multilineTextAlignment(.leading).accessibilityAddTraits(.isHeader)
            label("\(group.items.count)", 12, Am.HomeMid)
        }
    }
}

struct MarkdownBody: View {
    let notes: WhatsNew

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            label(notes.title, 22, Am.Navy, .bold).padding(.top, 8).accessibilityAddTraits(.isHeader)
            ForEach(notes.intro, id: \.self) { NoteText(text: $0, size: 15, color: Am.HomeInk) }
            ForEach(notes.sections, id: \.self) { section in
                label(section.title, 18, Am.Navy, .bold).padding(.top, 12).accessibilityAddTraits(.isHeader)
                ForEach(section.items, id: \.self) { NoteItem(text: $0) }
                ForEach(section.groups, id: \.self) { group in
                    NoteLabel(group: group).padding(.top, 4)
                    ForEach(group.items, id: \.self) { NoteItem(text: $0) }
                }
            }
        }
        .padding(.bottom, 24)
    }
}

struct WhatsNewDialog: View {
    let notes: WhatsNew
    let close: () -> Void
    @State private var open: Set<Int> = [0]
    @State private var links = ReportLinks.companion.stored(context: Desk.shared.context)
    @State private var shown = false
    @Environment(\.tablet) private var tablet

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: 34, style: .continuous)
        ZStack {
            Scrim(dim: 0.6, close: close)
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 0, pinnedViews: .sectionHeaders) {
                    VStack(alignment: .leading, spacing: 8) {
                        label(notes.title, 24, Am.Navy, .bold).accessibilityAddTraits(.isHeader)
                        ForEach(notes.intro, id: \.self) { NoteText(text: $0, size: 15, color: Am.HomeMid, links: links.named) }
                    }
                    .padding(.bottom, 16)
                    ForEach(Array(notes.sections.enumerated()), id: \.offset) { i, section in
                        Section { if open.contains(i) { items(section).transition(.opacity) } } header: { header(i, section) }
                    }
                }
                .padding(.horizontal, 18).padding(.top, 24).padding(.bottom, 8).environment(\.layoutDirection, .leftToRight)
            }
            .safeAreaInset(edge: .bottom, spacing: 0) { BigButton(tr(R.action_continue), action: close).padding(16).background { LinearGradient(colors: [Am.Card.opacity(0), Am.Card, Am.Card], startPoint: .top, endPoint: .bottom) } }
            .background(Am.Card, in: shape).clipShape(shape).contentShape(shape)
            .frame(maxWidth: tablet ? 640 : 560, maxHeight: tablet ? 760 : .infinity).padding(.horizontal, 14).padding(.vertical, 20)
            .scaleEffect(shown ? 1 : 0.95).onAppear { withAnimation(.enter) { shown = true } }
        }
        .task { links = (try? await HomeHostKt.freshLinks()) ?? links }
        .accessibilityAddTraits(.isModal)
    }

    private func header(_ i: Int, _ section: WhatsNewSection) -> some View {
        Press(scale: 0.98, action: { animate(.slide) { if open.contains(i) { open.remove(i) } else { open.insert(i) } } }) {
            HStack(spacing: 8) {
                label(section.title, 16, Am.Navy, .bold).multilineTextAlignment(.leading).wide(.leading)
                label("\(section.count)", 13, Am.HomeMid, .medium).padding(.horizontal, 9).padding(.vertical, 3).background(Am.Card, in: Capsule())
                Icon(HomeIcons.shared.ChevronDown, 20, Am.HomeMid).rotationEffect(.degrees(open.contains(i) ? 180 : 0))
            }
            .padding(.horizontal, 14).frame(minHeight: 50).background(Am.HomeBg, in: RoundedRectangle(cornerRadius: 18, style: .continuous))
        }
        .accessibilityLabel(section.title).accessibilityValue("\(section.count)").accessibilityAddTraits(.isHeader).padding(.bottom, 8)
    }

    private func items(_ section: WhatsNewSection) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            ForEach(section.items, id: \.self) { NoteItem(text: $0, links: links.named) }
            ForEach(section.groups, id: \.self) { group in
                NoteLabel(group: group).padding(.top, 6)
                ForEach(group.items, id: \.self) { NoteItem(text: $0, links: links.named) }
            }
        }
        .padding(.horizontal, 14).padding(.top, 4).padding(.bottom, 18)
    }
}

struct ChangelogButton: View {
    let settings: AppSettings
    @State private var notes: WhatsNew?
    private let known = WhatsNewNotes.shared.currentName(context: Desk.shared.context) != nil

    var body: some View {
        if known {
            Press(tr(R.update_changelog), action: { notes = WhatsNewNotes.shared.current(context: Desk.shared.context) }) {
                Icon(HomeIcons.shared.Notes, 24, Am.Navy).overlay(alignment: .topTrailing) { if WhatsNewNotes.shared.unseen(context: Desk.shared.context, settings: settings) { Circle().fill(Am.HomeAccent).box(8).offset(x: 2, y: -1) } }.box(44)
            }
            .layer(notes) { now in WhatsNewDialog(notes: now) { notes = nil; WhatsNewNotes.shared.seen(context: Desk.shared.context, settings: settings) } }
        }
    }
}
