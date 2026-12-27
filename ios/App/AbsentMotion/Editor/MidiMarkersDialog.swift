import AmApp
import SwiftUI

struct MidiMarkersDialog: View {
    let state: EditorState
    let close: () -> Void

    var body: some View {
        Hosted(make: { MidiHost(state: state) }, stop: { $0.stop() }) { host in
            MidiBody(host: host, close: close)
        }
    }
}

private struct MidiBody: View {
    let host: MidiHost
    let close: () -> Void
    @State private var choice: Int32?

    var body: some View {
        let song = host.song
        AppDialog(cancel: close, fill: Am.Field, title: { label(tr(R.midi_markers_title), 19, Am.OnDark, .semibold) }, content: {
            ScrollView {
                VStack(alignment: .leading, spacing: 0) {
                    if let song {
                        row(tr(R.midi_all_tracks), choice == nil) { choice = nil }
                        ForEach(song.tracks, id: \.index) { track in
                            let name = track.name.isEmpty ? tr(R.midi_track_name, track.index + 1) : track.name
                            row(tr(R.midi_track_row, name, track.notes), choice == track.index) { choice = track.index }
                        }
                    } else {
                        label(tr(host.message.map { Int32(truncating: $0) } ?? R.midi_from_playhead), 14, Am.OnDark).wide(.leading)
                    }
                }
            }
            .capped(360)
        }, buttons: {
            DialogPill(tr(R.cancel), primary: false, editor: true, action: close)
            if song == nil { DialogPill(tr(R.midi_choose_file)) { host.pick() } }
            else {
                DialogPill(tr(R.midi_place)) {
                    let added = host.place(track: choice.map { KotlinInt(int: $0) })
                    toast(trn(P.midi_markers_added, added, "\(added)"))
                    close()
                }
            }
        })
    }

    private func row(_ text: String, _ on: Bool, action: @escaping () -> Void) -> some View {
        Press(text, scale: 1, action: action) { label(text, 15, on ? Am.Accent : Am.OnDark).wide(.leading).padding(.vertical, 10).contentShape(Rectangle()) }
            .accessibilityAddTraits(on ? .isSelected : [])
    }
}
