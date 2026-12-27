import AmApp
import SwiftUI

struct SourcePickBar: View {
    let state: EditorState

    var body: some View {
        if let pick = state.sourcePick {
            let usable = pick.usable as? Set<Int64> ?? []
            let picked = (MultiSelect.shared.ids as? Set<Int64> ?? []).filter { usable.contains($0) }.sorted()
            VStack(alignment: .leading, spacing: 8) {
                label(tr(R.caption_pick_hint), 13, Am.OnDark).lineLimit(2).lineSpacing(1.5)
                HStack(spacing: 10) {
                    pill(tr(R.cancel), primary: false) { pick.done(nil) }
                    pill(tr(R.done), primary: true) { pick.done(picked.map { KotlinLong(value: $0) }) }
                }
            }
            .padding(.horizontal, 16).padding(.vertical, 10).frame(height: 108, alignment: .top).background(Am.Panel).contentShape(Rectangle()).onTapGesture {}
            .onChange(of: state.selectedId, initial: true) {
                guard let id = state.selectedId?.int64Value else { return }
                if usable.contains(id) && !MultiSelect.shared.active { pick.done([KotlinLong(value: id)]) } else { state.selectedId = nil }
            }
        }
    }

    private func pill(_ text: String, primary: Bool, action: @escaping () -> Void) -> some View {
        Press(text, scale: 1, action: action) {
            label(text, 15, primary ? Am.OnAccent : Am.OnDark, .bold).multilineTextAlignment(.center).padding(.horizontal, 8).frame(maxWidth: .infinity, minHeight: 40)
                .background(primary ? Am.Accent : Am.Button, in: RoundedRectangle(cornerRadius: 6, style: .continuous))
        }
    }
}
