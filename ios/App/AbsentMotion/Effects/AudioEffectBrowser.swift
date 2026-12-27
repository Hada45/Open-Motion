import AmApp
import SwiftUI

struct AudioTile: View {
    let title: String
    let seed: Int32
    let enabled: Bool
    let tap: () -> Void

    var body: some View {
        PlainTile(title: title, size: 10, line: 11, dim: !enabled, tap: { if enabled { tap() } }) { AudioBackdropView(seed: seed) }
    }
}

struct AudioFolderTile: View {
    let title: String
    let count: Int
    let tap: () -> Void

    var body: some View {
        Press(title, scale: 0.93, action: tap) {
            ZStack {
                Drawing { $0.drawWaveRow(seed: 2) }
                HStack(spacing: 0) {
                    Icon(HomeIcons.shared.Folder, 26, .white)
                    label(title, 15, .white, .bold).lineLimit(1).shadow(color: .black, radius: 5).padding(.leading, 10).frame(maxWidth: .infinity, alignment: .leading)
                    label("\(count)", 13, Color.white.opacity(0.85)).shadow(color: .black, radius: 5)
                    Icon(ChromeIcons.shared.ChevronRight, 20, Color.white.opacity(0.75)).padding(.leading, 4)
                }
                .padding(.horizontal, 14)
            }
            .frame(height: 66.5).clipShape(effectThumbShape).contentShape(Rectangle())
        }
        .padding(5).accessibilityElement(children: .ignore).accessibilityLabel(title).accessibilityAddTraits(.isButton)
    }
}

struct AudioPage: View {
    let ctx: BrowserCtx

    private var columns: [GridItem] {
        [GridItem(.adaptive(minimum: ctx.twoPane ? 120 : 110), spacing: 0, alignment: .topLeading)]
    }

    var body: some View {
        let nav = ctx.nav
        let effects = ctx.layer?.audioEffects ?? []
        let plain = EffectBrowserKt.VoiceOrder.filter { $0 != FxKind.voice }
        let hasVoice = effects.contains { $0.kind == FxKind.voice } || AudioFxKt.fits(effects, kind: FxKind.voice)
        ScrollView {
            VStack(spacing: 0) {
                if nav.category == "audio" {
                    AudioFolderTile(title: tr(R.layer_tool_voice_filters), count: plain.count + AudioFxKt.VoicePresets.count) { withAnimation(.enter) { nav.fromAudio = true; nav.category = "voice" } }
                }
                LazyVGrid(columns: columns, spacing: 0) {
                    if nav.category == "audio" {
                        ForEach(Array(EffectBrowserKt.AudioOrder.enumerated()), id: \.element) { index, kind in
                            AudioTile(title: tr(kind.label), seed: Int32(index), enabled: AudioFxKt.fits(effects, kind: kind)) { ctx.addAudio(kind) }
                        }
                    } else {
                        ForEach(Array(plain.enumerated()), id: \.element) { index, kind in
                            AudioTile(title: tr(kind.label), seed: Int32(index), enabled: AudioFxKt.fits(effects, kind: kind)) { ctx.addAudio(kind) }
                        }
                        ForEach(Array(AudioFxKt.VoicePresets.enumerated()), id: \.element.name) { index, preset in
                            AudioTile(title: tr(preset.name), seed: Int32(index + 2), enabled: hasVoice) { ctx.applyVoice(preset) }
                        }
                    }
                }
                .environment(\.tileFills, true)
            }
            .padding(10)
        }
        .scrollIndicators(.hidden)
    }
}
