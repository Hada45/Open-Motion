import AmApp
import SwiftUI

struct HistoryNotes: View {
    let state: EditorState

    var body: some View {
        let notes = state.historyNotes as? [HistoryNote] ?? []
        VStack(spacing: 6) {
            ForEach(notes, id: \.id) { HistoryNoteRow(state: state, note: $0) }
        }
        .padding(.horizontal, 12).padding(.vertical, 10)
        .background(SmoothUpdates(state: state))
    }
}

private struct SmoothUpdates: View {
    let state: EditorState

    var body: some View {
        Hosted(make: { SmoothUpdatesHost(state: state) }, start: { $0.start() }, stop: { $0.stop() }) { host in
            Color.clear.aiDialogs(host.ai, state: state)
            .layer(host.keeper.asking) { change in
                AppDialog(cancel: { host.keeper.asking = nil }, fill: Am.Field, title: { label(tr(R.smooth_stale_title), 19, Am.OnDark, .semibold) }, content: {
                    label(tr(R.smooth_stale_body), 14, Am.OnDark).wide(.leading)
                }, buttons: {
                    VStack(alignment: .trailing, spacing: 8) {
                        DialogPill(tr(R.smooth_redo)) { host.keeper.asking = nil; host.keeper.redo(change: change) }
                        DialogPill(tr(R.smooth_remove), primary: false, editor: true) {
                            host.keeper.asking = nil
                            state.edit(key: nil, pivot: nil) { $0.withoutAiMark(id: change.id, kind: .smooth) }
                        }
                        if state.canUndo {
                            DialogPill(tr(R.smooth_undo_change), primary: false, editor: true) {
                                host.keeper.asking = nil
                                if state.scene.layer(id: change.id)?.node === change.node { state.undo() }
                            }
                        }
                    }
                })
            }
        }
    }
}

private struct HistoryNoteRow: View {
    let state: EditorState
    let note: HistoryNote
    @State private var shown = false
    @State private var held = false
    @State private var pull: CGFloat = 0
    @State private var began: Date?

    private func close() { state.historyNotes.remove(note) }
    private func go() {
        if let back = note.back { state.stepTo(target: back.int32Value) } else if let spot = note.spot { _ = state.goTo(spot: spot) }
        close()
    }

    var body: some View {
        let undo = note.back != nil || note.text.id == R.history_undid
        HStack(spacing: 0) {
            if !note.faint { Icon(undo ? ChromeIcons.shared.Undo : ChromeIcons.shared.Redo, 16) }
            label(note.text.resolve(context: nil), 13, note.faint ? Am.OnDarkDim : Am.OnDark).lineLimit(note.faint ? 2 : 1).padding(.leading, note.faint ? 0 : 8)
        }
        .padding(.horizontal, 14).padding(.vertical, 8).frame(maxWidth: 280)
        .background(Color(argb: Int32(bitPattern: note.faint ? 0x99222222 : 0xE6222222)), in: RoundedRectangle(cornerRadius: 18, style: .continuous))
        .offset(y: pull).opacity(shown ? 1 - min(max(pull / 120, 0), 1) : 0).offset(y: shown ? 0 : 8)
        .contentShape(Rectangle())
        .gesture(DragGesture(minimumDistance: 0)
            .onChanged { value in
                if began == nil { began = Date() }
                held = true
                pull = max(0, value.translation.height)
            }
            .onEnded { value in
                let tap = hypot(value.translation.width, value.translation.height) < 10 && Date().timeIntervalSince(began ?? Date()) < 0.5
                began = nil
                if tap && !note.faint { go() }
                else if pull >= 40 || value.predictedEndTranslation.height - value.translation.height > 350 {
                    withAnimation(.timingCurve(0, 0, 0.2, 1, duration: 0.3)) { pull += 80 }
                    close()
                } else { withAnimation(.spring()) { pull = 0 }; held = false }
                if tap { held = false }
            })
        .animation(.enter, value: shown)
        .task(id: held) {
            shown = true
            if held { return }
            try? await Task.sleep(nanoseconds: note.back != nil ? 5_000_000_000 : 2_200_000_000)
            if Task.isCancelled { return }
            shown = false
            try? await Task.sleep(nanoseconds: 300_000_000)
            if !Task.isCancelled { close() }
        }
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(note.faint ? [] : .isButton)
        .accessibilityAction(named: tr(R.action_close)) { close() }
        .accessibilityAction(named: tr(R.history_go_to_change)) { if !note.faint { go() } }
    }
}
