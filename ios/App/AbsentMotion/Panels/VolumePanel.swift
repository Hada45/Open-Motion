import AmApp
import SwiftUI

struct VolumePanel: View {
    let state: EditorState
    @State private var direct = false
    @State private var effects = false
    @State private var started = false

    var body: some View {
        if let layer = state.selected {
            ZStack {
                if effects { AudioEffectsPanel(state: state) { if direct { state.volumeOpen = false } else { animate { effects = false } } }.transition(.opacity) }
                else { VolumeMain(state: state, layer: layer) { state.easingOpen = false; animate { effects = true } }.transition(.opacity) }
            }
            .fill()
            .onAppear {
                guard !started else { return }
                started = true
                direct = state.audioFxFocus != nil
                effects = direct
            }
            .onChange(of: state.audioFxFocus) { if state.audioFxFocus != nil { animate { effects = true } } }
            .onDisappear {
                if !state.effectBrowserOpen && state.audioFxFocus == nil { state.volumeOpen = false }
                state.easingOpen = false
                state.keyTarget = nil
            }
        }
    }
}

private struct VolumeMain: View {
    let state: EditorState
    let layer: Layer
    let openEffects: () -> Void
    @Environment(\.rail) private var rail

    var body: some View {
        if state.easingOpen && !rail { EasingPanel(state: state).onAppear(perform: target) }
        else { main.onAppear(perform: target) }
    }

    private func target() { state.keyTarget = KeyTarget(ref: AudioClipKt.GainRef, default: "1.000000", type: "") }

    private var main: some View {
        let percent = Int((layer.gain * 100).rounded()), name = tr(R.volume_volume), count = layer.audioEffects.count
        let on = layer.onKeyframe(ref: AudioClipKt.GainRef), boost = percent > 100
        return VStack(spacing: 0) {
            HStack(spacing: 0) {
                Press(action: openEffects) {
                    label(count == 0 ? tr(R.volume_audio_effects) : tr(R.volume_audio_effects_count, "\(count)"), 14, Am.OnDark).lineLimit(1).padding(.leading, 14).wide(.leading).fill()
                }
                Press(name, action: { state.volumeOpen = false }) {
                    ZStack(alignment: .bottomLeading) {
                        Icon(AudioIcons.shared.Speaker, 32, Am.AccentLit).fill()
                        Path { $0.move(to: .zero); $0.addLine(to: CGPoint(x: 0, y: 4)); $0.addLine(to: CGPoint(x: 4, y: 4)); $0.closeSubpath() }.fill(Am.OnDark.opacity(0.3)).frame(width: 4, height: 4).padding(.leading, px(14)).padding(.bottom, px(14))
                    }
                    .fill()
                }
                .frame(width: px(183))
            }
            .frame(height: px(107)).background(Am.Button).rounded(4)
            HStack(spacing: 0) {
                VStack(spacing: 0) {
                    RecordingKeyframeButton(state: state, name: tr(on ? R.a11y_remove_keyframe : R.a11y_add_keyframe), icon: on ? PanelIcons.shared.KeyframeRemove : PanelIcons.shared.Keyframe) { state.toggleKeyframe() }.frame(height: px(118))
                    PanelButton(PanelIcons.shared.Easing, R.a11y_easing) { state.openEasing(layer: layer, ref: AudioClipKt.GainRef, elsewhere: nil) }.frame(height: px(118))
                    Spacer(minLength: 0)
                }
                .padding(.top, px(11)).frame(width: px(140))
                HStack(spacing: 0) {
                    Color.clear.frame(width: px(42))
                    Icon(AudioIcons.shared.Level, width: 15, height: 12, boost ? Am.Gold : Am.OnDark.opacity(0.5))
                    Color.clear.frame(width: px(20))
                    PadSurface(make: { VolumePad(state: state, density: $0) }).frame(height: px(113))
                        .accessibilityElement().accessibilityLabel(name).accessibilityValue("\(percent)%")
                        .accessibilityAdjustableAction { direction in
                            let next = min(max(Float(percent) + (direction == .increment ? 5 : -5), 0), AudioClipKt.MAX_GAIN * 100)
                            state.setGain(value: next / 100, key: nil)
                            state.endGesture()
                        }
                    Color.clear.frame(width: px(20))
                    VStack(spacing: 0) {
                        label("\(percent)%", 14, boost ? Am.Gold : Am.OnDark).lineLimit(1)
                        label(MeterBallistics.companion.decibels(level: layer.gain, decimals: 1) + " dB", 10, Am.OnDark.opacity(0.6)).lineLimit(1)
                    }
                    .frame(width: px(172), height: px(101)).background(Am.PanelInset).rounded(4).contentShape(Rectangle())
                    .twoTaps(type: {
                        state.type([field(name, layer.gain * 100, "%", min: 0, max: AudioClipKt.MAX_GAIN * 100)]) { v in state.setGain(value: min(max(v[0], 0), AudioClipKt.MAX_GAIN * 100) / 100, key: nil) }
                    })
                }
                .padding(.trailing, px(24)).fill()
            }
            .frame(height: px(365)).background(Am.TimelineBg).rounded(4)
            Spacer(minLength: 0)
        }
        .padding(.horizontal, px(62)).padding(.top, px(42)).fill().background(Am.Panel)
    }
}
