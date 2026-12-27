import AmApp
import SwiftUI

struct QuickEffectsPalette: View {
    let state: EditorState
    let close: () -> Void

    var body: some View {
        Hosted(make: { QuickEffectsHost(state: state) }) { host in QuickEffectsBody(state: state, host: host, close: close) }
    }
}

private struct QuickEffectsBody: View {
    let state: EditorState
    let host: QuickEffectsHost
    let close: () -> Void
    @State private var query = ""
    @State private var keepOpen = false
    @State private var active = 0
    @State private var shown = false
    @FocusState private var focused: Bool

    private var catalog: EffectCatalog { ClockKt.live(flow: state.engine.effects) as! EffectCatalog }

    private func finish() {
        focused = false
        close()
    }

    private func apply(_ entry: QuickEntry) {
        if !host.apply(entry: entry, close: finish) { return }
        if keepOpen { query = ""; active = 0; focused = true } else { finish() }
    }

    var body: some View {
        let results = host.results(catalog: catalog, query: query)
        let multi = host.multi
        let layer = multi ? nil : state.selectedLayer
        let target = multi ? trn(P.structure_layers_selected, Int32(MultiSelect.shared.ids.count), "\(MultiSelect.shared.ids.count)") : (layer?.shown ?? "")
        GeometryReader { space in
            let top = min(72, max(space.size.height * 0.1, 16))
            let limit = min(max(space.size.height - top - 24, 240), 480)
            ZStack(alignment: .top) {
                Color.black.opacity(0.45 * (shown ? 1 : 0)).ignoresSafeArea().contentShape(Rectangle()).onTapGesture(perform: finish)
                VStack(spacing: 0) {
                    header(target)
                    search
                    Rectangle().fill(Am.Line).frame(height: 1)
                    list(results)
                    Rectangle().fill(Am.Line).frame(height: 1)
                    footer
                }
                .frame(maxWidth: 520).frame(maxHeight: limit)
                .background(Am.Panel, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                .overlay { RoundedRectangle(cornerRadius: 14, style: .continuous).strokeBorder(Am.Line, lineWidth: 1) }
                .rounded(14).shadow(color: .black.opacity(0.4), radius: 24)
                .padding(.top, top).padding(.horizontal, 16).padding(.bottom, 24)
                .contentShape(Rectangle()).onTapGesture {}
            }
        }
        .onAppear { withAnimation(.fast) { shown = true }; focused = true }
        .onChange(of: query) { _, _ in active = 0 }
        .onChange(of: results.count) { _, count in active = count == 0 ? 0 : min(active, count - 1) }
        .onKeyPress(.downArrow) { if !results.isEmpty { active = (active + 1) % results.count }; return .handled }
        .onKeyPress(.upArrow) { if !results.isEmpty { active = (active - 1 + results.count) % results.count }; return .handled }
        .onKeyPress(.return) { if results.indices.contains(active) { apply(results[active]) }; return .handled }
        .onKeyPress(.escape) { finish(); return .handled }
        .accessibilityAddTraits(.isModal)
    }

    private func header(_ target: String) -> some View {
        HStack(spacing: 0) {
            Icon(PanelIcons.shared.Effects, 16, Am.Accent)
            label(tr(R.quick_effects_title), 14, Am.OnDark, .semibold).lineLimit(1).padding(.leading, 8)
            if !target.isEmpty { label(" · \(target)", 12, Am.OnDarkDim).lineLimit(1).truncationMode(.tail).padding(.trailing, 8).frame(maxWidth: .infinity, alignment: .leading) }
            else { Spacer(minLength: 0) }
            Press(tr(R.action_close), scale: 1, action: finish) { Icon(ChromeIcons.shared.Close, 20).box(30) }
        }
        .padding(.leading, 16).padding(.trailing, 8).padding(.top, 10).padding(.bottom, 6)
    }

    private var search: some View {
        HStack(spacing: 8) {
            Icon(TextIcons.shared.Search, 16, Am.OnDarkDim)
            TextField("", text: $query, prompt: label(tr(R.quick_effects_search), 15, Am.OnDarkDim)).font(UiType.font(15)).foregroundStyle(Am.OnDark).tint(Am.Accent)
                .focused($focused).submitLabel(.go).autocorrectionDisabled().textInputAutocapitalization(.never)
            if !query.isEmpty {
                Press(tr(R.search_clear), scale: 1, action: { query = "" }) { Icon(ChromeIcons.shared.CloseThick, 14, Am.OnDarkDim).box(28) }
            }
        }
        .padding(.leading, 12).padding(.trailing, 6).frame(height: 42)
        .background(Am.PanelInset, in: RoundedRectangle(cornerRadius: 10, style: .continuous))
        .overlay { RoundedRectangle(cornerRadius: 10, style: .continuous).strokeBorder(Am.Accent.opacity(0.65), lineWidth: 1) }
        .padding(.horizontal, 14).padding(.bottom, 10)
    }

    private func list(_ results: [QuickEntry]) -> some View {
        Group {
            if results.isEmpty { NoMatches(query, R.quick_effects_no_matches).frame(height: 140) }
            else {
                ScrollViewReader { proxy in
                    ScrollView {
                        LazyVStack(spacing: 2) {
                            ForEach(results.indices, id: \.self) { index in
                                QuickRow(catalog: catalog, entry: results[index], highlighted: index == active, recent: query.trimmingCharacters(in: .whitespaces).isEmpty && ((results[index] as? QuickEntryVisual)?.recent ?? false)) { apply(results[index]) }
                                    .id(index)
                            }
                        }
                        .padding(6)
                    }
                    .scrollIndicators(.hidden)
                    .onChange(of: active) { _, now in withAnimation(.fast) { proxy.scrollTo(now) } }
                }
            }
        }
        .frame(minHeight: 120)
    }

    private var footer: some View {
        HStack(spacing: 8) {
            label(tr(R.quick_effects_hint), 11.5, Am.OnDarkDim).lineLimit(1).frame(maxWidth: .infinity, alignment: .leading)
            Press(tr(R.quick_effects_keep_open), scale: 1, action: { keepOpen.toggle(); focused = true }) {
                HStack(spacing: 6) {
                    ZStack {
                        RoundedRectangle(cornerRadius: 4, style: .continuous).fill(keepOpen ? Am.Accent : .clear)
                        RoundedRectangle(cornerRadius: 4, style: .continuous).strokeBorder(keepOpen ? Am.Accent : Am.OnDarkDim, lineWidth: 1.5)
                        if keepOpen { Icon(PanelIcons.shared.Check, 11, Am.OnAccent) }
                    }
                    .frame(width: 15, height: 15)
                    label(tr(R.quick_effects_keep_open), 12, keepOpen ? Am.OnDark : Am.OnDarkDim, keepOpen ? .medium : .regular).lineLimit(1)
                }
                .padding(.horizontal, 6).padding(.vertical, 3).contentShape(Rectangle())
            }
            .accessibilityAddTraits(keepOpen ? .isSelected : [])
        }
        .padding(.horizontal, 14).padding(.vertical, 8).background(Am.PanelInset)
    }
}

private struct QuickRow: View {
    let catalog: EffectCatalog
    let entry: QuickEntry
    let highlighted: Bool
    let recent: Bool
    let tap: () -> Void

    var body: some View {
        let visual = entry as? QuickEntryVisual
        Press(entry.name, enabled: entry.enabled, scale: 1, action: tap) {
            HStack(spacing: 0) {
                thumb.frame(width: 34, height: 34).clipShape(RoundedRectangle(cornerRadius: 6, style: .continuous))
                HStack(spacing: 6) {
                    label(entry.name, 14, Am.OnDark, highlighted ? .semibold : .medium).lineLimit(1)
                    if visual?.favourite == true { Icon(PanelIcons.shared.StarFilled, 12, Am.Favorite) }
                    if visual?.effect.isAdded == true { AddedBadge(size: 14) }
                    Spacer(minLength: 0)
                }
                .padding(.leading, 12).padding(.trailing, 8)
                if recent {
                    label(tr(R.effectbrowser_recent), 10.5, Am.Accent, .medium).lineLimit(1).padding(.horizontal, 6).padding(.vertical, 2)
                        .background(Am.Accent.opacity(0.16), in: RoundedRectangle(cornerRadius: 5, style: .continuous)).padding(.trailing, 6)
                }
                label(entry.categoryLabel, 11, Am.OnDarkDim).lineLimit(1).padding(.horizontal, 8).padding(.vertical, 3)
                    .background(Am.PanelInset, in: RoundedRectangle(cornerRadius: 6, style: .continuous))
                    .overlay { RoundedRectangle(cornerRadius: 6, style: .continuous).strokeBorder(Am.Line, lineWidth: 1) }
            }
            .padding(.horizontal, 10).frame(height: 48).frame(maxWidth: .infinity)
            .background(highlighted ? Am.Accent.opacity(0.18) : .clear, in: RoundedRectangle(cornerRadius: 8, style: .continuous))
            .overlay { if highlighted { RoundedRectangle(cornerRadius: 8, style: .continuous).strokeBorder(Am.Accent.opacity(0.45), lineWidth: 1) } }
            .contentShape(Rectangle())
        }
        .dimmed(!entry.enabled, 0.4)
        .accessibilityAddTraits(highlighted ? .isSelected : [])
    }

    @ViewBuilder private var thumb: some View {
        if let visual = entry as? QuickEntryVisual { EffectThumb(catalog: catalog, path: visual.effect.thumbnail) }
        else if let audio = entry as? QuickEntryAudioEffect { AudioBackdropView(seed: audio.seed) }
        else if let voice = entry as? QuickEntryVoiceEffect { AudioBackdropView(seed: voice.seed) }
        else if let tool = entry as? QuickEntryAiTool { AiBackdropView(action: tool.action) }
    }
}
