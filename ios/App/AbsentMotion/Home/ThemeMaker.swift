import AmApp
import SwiftUI

struct ThemeMaker: View {
    let settings: AppSettings
    let close: () -> Void

    var body: some View {
        Hosted(make: { ThemeDraft(settings: settings) }, stop: { $0.finish() }) { draft in ThemeMakerPage(settings: settings, draft: draft, close: close) }
    }
}

private struct ThemeMakerPage: View {
    let settings: AppSettings
    let draft: ThemeDraft
    let close: () -> Void
    @State private var editing: FullColor?
    @State private var help = false

    var body: some View {
        Page(tr(R.theme_maker_title), closing: true, back: close, bottom: { bottom }) {
            VStack(alignment: .leading, spacing: 0) {
                BigButton(tr(R.settings_import_theme), primary: false, action: draft.load).padding(.top, 12)
                label(tr(R.theme_maker_about), 14, Am.HomeDim).lineSpacing(3).wide(.leading).multilineTextAlignment(.leading).padding(.top, 12)
                Press(tr(R.theme_maker_help), scale: 0.97, action: { help = true }) { label(tr(R.theme_maker_help), 14, Am.HomeAccent, .bold).padding(.vertical, 6) }.padding(.top, 4)
                sectionTitle(tr(R.theme_maker_name))
                TextField("", text: Binding(get: { draft.name }, set: { draft.rename(text: $0) })).font(UiType.font(16)).foregroundStyle(Am.HomeInk).tint(Am.Navy)
                    .modifier(DoneKeyboard()).padding(.horizontal, 12).frame(minHeight: 44).background(Am.Card, in: shape).accessibilityLabel(tr(R.theme_maker_name))
                sectionTitle(tr(R.theme_maker_start))
                starts
                ForEach(Array(ThemeMakerKt.ThemeGroups.enumerated()), id: \.offset) { _, group in
                    sectionTitle(tr(group.title))
                    VStack(spacing: 0) {
                        ForEach(Array(group.colors.enumerated()), id: \.offset) { i, pair in
                            row(key: pair.first as String? ?? "", about: pair.second?.int32Value ?? 0)
                            if i < group.colors.count - 1 { Am.HomeLine.frame(height: 1).padding(.leading, 54) }
                        }
                    }
                    .background(Am.Card, in: shape)
                }
                Color.clear.frame(height: 16)
            }
        }
        .layer(editing) { color in FullColorPicker(settings: settings, color: color) { editing = nil }.darkPage() }
        .layer(help) { HelpScreen(page: "themes.html") { help = false } }
    }

    private var shape: RoundedRectangle { RoundedRectangle(cornerRadius: 12, style: .continuous) }

    private var bottom: some View {
        HStack(spacing: 10) {
            BigButton(tr(R.export), primary: false, action: draft.export)
            BigButton(tr(R.theme_maker_save)) { if draft.save() { close() } }
        }
        .padding(16).background(.bar)
    }

    private var starts: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
                ForEach(draft.starts, id: \.first) { pair in
                    Press(pair.second?.shown ?? "", scale: 0.97, action: { draft.startFrom(id: pair.first as String? ?? "") }) {
                        label(pair.second?.shown ?? "", 15, Am.Navy).lineLimit(1).padding(.horizontal, 14).padding(.vertical, 10).background(Am.Card, in: shape)
                    }
                }
            }
        }
    }

    private func row(key: String, about: Int32) -> some View {
        Press(key, scale: 0.98, action: { editing = FullColor(start: draft.argb(key: key), sampled: nil) { c, _ in draft.set(key: key, argb: c.int32Value) } }) {
            HStack(spacing: 12) {
                Circle().fill(Color(argb: draft.argb(key: key))).box(30).overlay { Circle().strokeBorder(Am.HomeLine, lineWidth: 1) }
                VStack(alignment: .leading, spacing: 0) {
                    label(key, 15, Am.HomeInk, .bold).lineLimit(1)
                    label(tr(about), 13, Am.HomeDim).lineLimit(2).multilineTextAlignment(.leading)
                }
                .wide(.leading)
                Text(verbatim: draft.hex(key: key)).font(.system(size: 13, design: .monospaced)).foregroundStyle(Am.HomeMid).lineLimit(1)
            }
            .padding(.horizontal, 12).padding(.vertical, 10)
        }
    }
}
