import AmApp
import SwiftUI

struct SoundTracksDialog: View {
    let pick: SoundTrackPick
    private let context = Desk.shared.context

    var body: some View {
        let percent = pick.percent.map { $0.int32Value }
        AppDialog(cancel: percent == nil ? { pick.cancel() } : nil, fill: Am.Field, title: { label(tr(R.menu_extract_audio), 19, Am.OnDark, .semibold) }, content: {
            VStack(alignment: .leading, spacing: 8) {
                ScrollView {
                    VStack(spacing: 0) {
                        row(tr(R.midi_all_tracks), pick.all) { pick.tickAll() }
                        ForEach(pick.tracks, id: \.index) { track in
                            row(track.details(context: context), pick.ticked.contains(KotlinInt(int: track.index))) { pick.tick(index: track.index) }
                        }
                    }
                }
                .scrollBounceBehavior(.basedOnSize).capped(280).disabled(percent != nil).dimmed(percent != nil)
                ZStack(alignment: .leading) {
                    label(tr(R.sound_tracks_about), 12, Am.Caption).multilineTextAlignment(.leading).fixedSize(horizontal: false, vertical: true).opacity(percent == nil ? 1 : 0).unread(percent != nil)
                    if let percent {
                        VStack(alignment: .leading, spacing: 8) {
                            label(tr(R.tools_extracting, percent), 14, Am.OnDark).lineLimit(1)
                            ProgressLine(value: Double(percent) / 100)
                        }
                    }
                }
                .frame(maxWidth: .infinity, minHeight: 40, alignment: .leading)
            }
        }, buttons: {
            DialogPill(tr(R.cancel), primary: false, editor: true) { pick.cancel() }
            DialogPill(tr(R.menu_extract_audio), enabled: percent == nil && !pick.ticked.isEmpty) { pick.start(context: context, scope: ClockKt.screenScope()) }
        })
        .onChange(of: percent != nil, initial: true) { _, running in UIApplication.shared.isIdleTimerDisabled = running }
        .onDisappear { UIApplication.shared.isIdleTimerDisabled = false }
    }

    private func row(_ name: String, _ on: Bool, action: @escaping () -> Void) -> some View {
        HStack(spacing: 8) {
            ZStack {
                RoundedRectangle(cornerRadius: 2, style: .continuous).fill(on ? Am.Accent : .clear)
                RoundedRectangle(cornerRadius: 2, style: .continuous).strokeBorder(on ? Am.Accent : Am.OnDark, lineWidth: 2)
                if on { Image(systemName: "checkmark").font(.system(size: 12, weight: .bold)).foregroundStyle(Am.OnAccent) }
            }
            .frame(width: 18, height: 18).padding(11)
            label(name, 15, Am.OnDark).lineLimit(2).multilineTextAlignment(.leading).wide(.leading)
        }
        .frame(minHeight: 44).contentShape(Rectangle()).onTapGesture(perform: action)
        .accessibilityElement(children: .combine).accessibilityAddTraits(.isButton).accessibilityAddTraits(on ? .isSelected : [])
    }
}
