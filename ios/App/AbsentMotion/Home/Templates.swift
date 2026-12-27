import AmApp
import SwiftUI

struct TemplatesTab: View {
    let app: IosAppState
    let version: Int
    let query: String
    var presets = false

    var body: some View { Hosted(make: { LibraryHost(app: app) }) { LibraryPage(host: $0, version: version, query: query, presets: presets) } }
}

private struct LibraryPage: View {
    let host: LibraryHost
    let version: Int
    let query: String
    let presets: Bool
    @State private var second = false
    @State private var renaming: Renaming?
    @State private var asking: Asking?
    @Environment(\.tablet) private var tablet

    private struct Renaming { let id: String; let title: String; let template: Bool }
    private struct Asking { let title: Int32; let id: String?; let template: Bool }

    private var onPresets: Bool { presets || second }

    var body: some View {
        VStack(spacing: 0) {
            if presets { PresetTools(host: host).padding(.top, 14) } else {
                HStack(spacing: 10) {
                    Chip(tr(R.template_my_templates), !second, large: true) { animate { second = false } }
                    Chip(tr(R.template_my_presets), second, large: true) { animate { second = true } }
                }
                .padding(.horizontal, 16).padding(.top, tablet ? 8 : 24).wide(.leading)
            }
            if onPresets { presetList } else { templateList }
        }
        .fill(.top)
        .task(id: "\(version)-\(host.revision)") { host.reload() }
        .layer(renaming != nil) {
            if let r = renaming { NamePrompt(title: tr(R.rename), start: r.title, close: { renaming = nil }) { name in
                renaming = nil
                host.rename(id: r.id, name: name.trimmingCharacters(in: .whitespaces).isEmpty ? r.title : name, template: r.template)
            } }
        }
        .layer(asking != nil) {
            if let a = asking { AppDialog(cancel: { asking = nil }, title: { Text(verbatim: tr(a.title)) }, content: { EmptyView() }, buttons: {
                DialogPill(tr(R.cancel), primary: false) { asking = nil }
                DialogPill(tr(R.delete)) { asking = nil; host.delete(id: a.id, template: a.template) }
            }) }
        }
    }

    @ViewBuilder private var templateList: some View {
        let shown = host.shownTemplates(query: query)
        if let all = host.templates {
            if all.isEmpty { none(R.template_none) } else if shown.isEmpty { missing(R.search_no_templates) } else {
                list { ForEach(shown, id: \.id) { t in templateCard(t) } }.animation(.enter, value: shown.map(\.id))
            }
        } else { Color.clear }
    }

    @ViewBuilder private var presetList: some View {
        let shown = host.shownPresets(query: query)
        if let all = host.presets {
            if all.isEmpty { none(R.template_no_presets) } else {
                HStack {
                    Spacer()
                    Press(action: { asking = Asking(title: R.template_delete_all_presets, id: nil, template: false) }) { label(tr(R.delete_all), 15, Am.Navy).frame(minHeight: 44) }
                }
                .padding(.horizontal, 16).padding(.top, 4)
                if shown.isEmpty { missing(R.search_no_presets) } else {
                    list { ForEach(shown, id: \.id) { p in presetCard(p) } }.animation(.enter, value: shown.map(\.id))
                }
            }
        } else { Color.clear }
    }

    private func none(_ text: Int32) -> some View { label(tr(text), 24, Am.Navy, .bold).multilineTextAlignment(.center).padding(.horizontal, 24).padding(.top, 180).fill(.top).enterFade() }

    private func missing(_ text: Int32) -> some View { label(tr(text, query), 17, Am.Navy).multilineTextAlignment(.center).lineLimit(3).padding(.horizontal, 12).padding(.top, 120).fill(.top) }

    private func list<Inside: View>(@ViewBuilder _ inside: () -> Inside) -> some View {
        ScrollView {
            Group {
                if tablet { LazyVGrid(columns: [GridItem(.adaptive(minimum: 320), spacing: 12)], spacing: 12, content: inside) } else { LazyVStack(spacing: 12, content: inside) }
            }
            .padding(.horizontal, 16).padding(.top, onPresets ? 4 : 24).padding(.bottom, 28)
        }
    }

    private func templateCard(_ t: SavedTemplate) -> some View {
        let scene = t.scene, ratio = host.ratio(scene: scene)
        return Press(scale: 0.98, action: { host.open(template: t) }) {
            LibraryCard(title: t.title, lines: 1, time: HomeScreenKt.duration(ms: scene.totalTime), picture: { try? await host.picture(template: t) }) {
                VStack(alignment: .leading, spacing: 4) {
                    HStack(spacing: 0) {
                        fact(ratio == nil ? HomeIcons.shared.Resolution : HomeIcons.shared.Aspect, ratio ?? "\(scene.width)x\(scene.height)")
                        if ratio != nil { fact(HomeIcons.shared.Resolution, "\(min(scene.width, scene.height))p") }
                    }
                    fact(HomeIcons.shared.FrameRate, "\(scene.fps)fps")
                }
            }
        }
        .accessibilityLabel(t.title)
        .overlay(alignment: .trailing) {
            more {
                Button { host.project(scene: scene) } label: { Label(tr(R.template_open_as_project), systemImage: "arrow.up.forward.app") }
                Button { renaming = Renaming(id: t.id, title: t.title, template: true) } label: { Label(tr(R.rename), systemImage: "pencil") }
                Button(role: .destructive) { asking = Asking(title: R.template_delete_template, id: t.id, template: true) } label: { Label(tr(R.delete), systemImage: "trash") }
            }
        }
    }

    private func presetCard(_ p: SavedPreset) -> some View {
        let media = presets ? host.preview : nil
        return LibraryCard(title: p.title, lines: 2, time: nil, key: "\(media?.uri ?? "") \(p.placeholder)", picture: { try? await host.picture(preset: p, on: media) }) { EmptyView() }
            .overlay(alignment: .trailing) {
                more {
                    Button { renaming = Renaming(id: p.id, title: p.title, template: false) } label: { Label(tr(R.rename), systemImage: "pencil") }
                    Button(role: .destructive) { asking = Asking(title: R.template_delete_preset, id: p.id, template: false) } label: { Label(tr(R.delete), systemImage: "trash") }
                    Button { host.share(preset: p) } label: { Label(tr(R.preset_share), systemImage: "square.and.arrow.up") }
                }
            }
    }

    private func fact(_ icon: ImageVector, _ text: String) -> some View {
        HStack(spacing: 6) { Icon(icon, 16, Am.HomeDim); label(text, 12, Am.HomeDim).lineLimit(1) }.frame(minWidth: 85, alignment: .leading)
    }

    private func more<Rows: View>(@ViewBuilder _ rows: () -> Rows) -> some View {
        Menu(content: rows) { Icon(HomeIcons.shared.More, 24, Am.HomeDim).box(48, 80).contentShape(Rectangle()) }.accessibilityLabel(tr(R.home_more))
    }
}

private struct LibraryCard<Facts: View>: View {
    let title: String
    let lines: Int
    let time: String?
    var key = ""
    let picture: () async -> UIImage?
    @ViewBuilder let facts: () -> Facts
    @State private var shown: UIImage?

    var body: some View {
        HStack(spacing: 0) {
            ZStack {
                Canvas { c, size in checkerboard(&c, CGRect(origin: .zero, size: size), 5) }
                if let shown { Image(uiImage: shown).resizable().scaledToFit() }
            }
            .overlay(alignment: .bottomLeading) {
                if let time { label(time, 12, Am.OnNavy, .medium).monospacedDigit().lineLimit(1).minimumScaleFactor(0.6).padding(.horizontal, 4).background(Am.Navy, in: RoundedRectangle(cornerRadius: 5)).padding(4) }
            }
            .box(80).rounded(12).padding(8).accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 8) { label(title, 17, Am.Navy, .bold).lineLimit(lines).multilineTextAlignment(.leading); facts() }.padding(.leading, 8).padding(.trailing, 48).wide(.leading)
        }
        .frame(minHeight: 96).background(Am.Card, in: RoundedRectangle(cornerRadius: 18, style: .continuous))
        .task(id: title + key) { shown = await picture() }
    }
}

private struct PresetTools: View {
    let host: LibraryHost

    var body: some View {
        let chosen = host.preview, some = !(host.presets ?? []).isEmpty
        VStack(spacing: 8) {
            HStack(spacing: 0) {
                Press(scale: 0.98, action: { host.pickPreview() }) {
                    HStack(spacing: 10) {
                        Icon(HomeIcons.shared.Picture, 22, Am.Navy)
                        label(chosen?.title.isEmpty == false ? chosen!.title : tr(R.presets_preview_on), 14, Am.Navy, .medium).lineLimit(2).multilineTextAlignment(.leading).padding(.vertical, 8).wide(.leading)
                        if chosen == nil { Icon(HomeIcons.shared.ChevronRight, 18, Am.HomeMid).padding(.trailing, 14) }
                    }
                    .padding(.leading, 14).frame(minHeight: 48)
                }
                if chosen != nil { Press(tr(R.presets_preview_clear), action: { host.preview = nil }) { Icon(HomeIcons.shared.Close, 20, Am.HomeMid).box(48) } }
            }
            .background(Am.Card, in: RoundedRectangle(cornerRadius: 18, style: .continuous))
            HStack(spacing: 8) {
                tool(HomeIcons.shared.Download, R.presets_back_up, some) { host.backUp() }
                tool(HomeIcons.shared.ImportFile, R.presets_load, true) { host.load() }
            }
            .fixedSize(horizontal: false, vertical: true)
        }
        .padding(.horizontal, 16)
    }

    private func tool(_ icon: ImageVector, _ text: Int32, _ enabled: Bool, _ action: @escaping () -> Void) -> some View {
        Press(enabled: enabled, scale: 0.97, action: action) {
            HStack(spacing: 10) {
                Icon(icon, 22, Am.Navy)
                label(tr(text), 14, Am.Navy, .medium).lineLimit(2).multilineTextAlignment(.leading).wide(.leading)
            }
            .padding(.horizontal, 14).padding(.vertical, 8).frame(maxWidth: .infinity, minHeight: 48, maxHeight: .infinity).background(Am.Card, in: RoundedRectangle(cornerRadius: 18, style: .continuous))
        }
    }
}
