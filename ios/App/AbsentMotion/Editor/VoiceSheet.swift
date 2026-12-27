import AmApp
import SwiftUI

struct VoiceSheet: View {
    let state: EditorState
    let close: () -> Void
    @Environment(\.editorScope) private var scope
    @Environment(\.wide) private var wide

    var body: some View {
        if let scope {
            Hosted(make: { VoiceHost(state: state, scope: scope, close: close) }, start: { $0.start() }, stop: { $0.stop() }) { host in
                MediaSheet(close: host.dismiss) { sheet(host) }
            }
        }
    }

    private func sheet(_ host: VoiceHost) -> some View {
        VStack(spacing: 0) {
            HStack {
                label(tr(R.text_to_speech), 17, Am.OnDark, .bold).frame(maxWidth: .infinity, alignment: .leading)
                BarButton(ChromeIcons.shared.Close, tr(R.action_close), width: 40, height: 40, action: host.dismiss)
            }
            .frame(height: 48)
            if wide {
                HStack(alignment: .top, spacing: 24) { input(host).frame(maxWidth: .infinity); VStack(spacing: 0) { controls(host) }.frame(maxWidth: .infinity) }
            } else {
                input(host)
                controls(host)
            }
            VStack(spacing: 0) {
                let note = host.message.isEmpty ? (host.voices == nil ? tr(R.voice_loading) : host.all.isEmpty ? tr(host.noVoices) : host.busy ? tr(R.voice_making) : "") : host.message
                label(note, 13, host.message.isEmpty ? Am.OnDarkDim : Am.Warning).lineLimit(2).frame(maxWidth: .infinity, minHeight: 36, maxHeight: 36, alignment: .topLeading)
                HStack(spacing: 10) {
                    MediaAction(text: tr(R.voice_preview)) { host.preview() }
                    MediaAction(text: tr(host.busy ? R.cancel : R.voice_add), primary: true) { host.act() }
                }
            }
            .frame(height: 100, alignment: .top).padding(.vertical, 12)
        }
    }

    private func input(_ host: VoiceHost) -> some View {
        ZStack(alignment: .topLeading) {
            SwiftUI.TextEditor(text: Binding(get: { host.text }, set: { host.text = String($0.prefix(Int(host.maxChars))) }))
                .scrollContentBackground(.hidden).font(UiType.font(15)).foregroundStyle(Am.OnDark).tint(Am.Accent).padding(-8)
            if host.text.isEmpty { label(tr(R.type_what_the_voice_says), 15, Am.OnDarkDim).allowsHitTesting(false) }
        }
        .padding(10).frame(height: 112).background(Am.Field, in: RoundedRectangle(cornerRadius: 6, style: .continuous))
    }

    @ViewBuilder private func controls(_ host: VoiceHost) -> some View {
        Choice(text: tr(R.voice_language), shown: host.voice?.language, items: host.languages, enabled: !host.languages.isEmpty) { host.pickLanguage(i: Int32($0)) }
        Choice(text: tr(R.voice_voice), shown: host.voice?.name, items: host.inLanguage.map(\.name), enabled: !host.inLanguage.isEmpty) { host.pickVoice(i: Int32($0)) }
        MediaLine(text: tr(R.voice_speed)) { MediaSteps(state: state, name: tr(R.voice_speed), value: Int(host.speed), range: 50...200, step: 10, unit: "%") { host.speed = Int32($0) } }
        MediaLine(text: tr(R.voice_pitch)) { MediaSteps(state: state, name: tr(R.voice_pitch), value: Int(host.pitch), range: 50...200, step: 10, unit: "%") { host.pitch = Int32($0) } }
    }

    private struct Choice: View {
        let text: String
        let shown: String?
        let items: [String]
        let enabled: Bool
        let pick: (Int) -> Void
        @State private var open = false
        @State private var at = CGRect.zero

        var body: some View {
            Press(text, enabled: enabled, scale: 1, action: { open = true }) {
                MediaLine(text: text) {
                    label(shown ?? "—", 14, Am.OnDark).lineLimit(1).frame(maxWidth: 220, alignment: .trailing)
                    Icon(ChromeIcons.shared.ChevronDown, 24, Am.OnDark)
                }
            }
            .onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { at = $0 }
            .layer(open) {
                Popup(at: at, width: 220, close: { open = false }) {
                    ForEach(items.indices, id: \.self) { i in PopupItem(items[i]) { pick(i); open = false } }
                }
            }
        }
    }
}
