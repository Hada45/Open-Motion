import AmApp
import SwiftUI

private let tileShape = RoundedRectangle(cornerRadius: 6, style: .continuous)

private func styleIcon(_ part: StylePart) -> ImageVector {
    switch part {
    case .colorfill: return PanelIcons.shared.PaintBucket
    case .bordershadow: return PanelIcons.shared.BorderShadow
    case .blending: return PanelIcons.shared.Blending
    case .transform: return PanelIcons.shared.MoveTransform
    case .text: return TextIcons.shared.Edit
    case .effects: return PanelIcons.shared.Effects
    case .speed: return PanelIcons.shared.Speed
    default: return PanelIcons.shared.Animate
    }
}

struct StylePasteHost: View {
    let state: EditorState

    var body: some View {
        let feedback = state.stylePasteFeedback
        Color.clear.frame(width: 0, height: 0)
            .onChange(of: feedback != nil, initial: true) {
                guard let feedback else { return }
                StructureUiKt.styleToast(context: Desk.shared.context, pasted: feedback, onto: true)
                state.stylePasteFeedback = nil
            }
            .layer(state.stylePasteOpen) {
                if let snapshot = StyleClipboard.shared.snapshot {
                    AppDialog(cancel: { state.stylePasteOpen = false }, fill: Am.Field, title: { EmptyView() }, content: {
                        PasteStylePanel(snapshot: snapshot, selected: StyleClipboard.shared.selection as? Set<StylePart> ?? [], onToggle: { StyleClipboard.shared.toggle(part: $0) }, onBack: nil, onCancel: { state.stylePasteOpen = false }) {
                            let parts = StyleClipboard.shared.activeSelection()
                            state.stylePasteOpen = false
                            StructureUiKt.styleToast(context: Desk.shared.context, pasted: state.pasteStyleOnChosen(parts: parts), onto: true)
                        }
                    }, buttons: { EmptyView() })
                }
            }
    }
}

struct PasteStylePanel: View {
    let snapshot: StyleSnapshot
    let selected: Set<StylePart>
    let onToggle: (StylePart) -> Void
    let onBack: (() -> Void)?
    let onCancel: () -> Void
    let onPaste: () -> Void

    init(snapshot: StyleSnapshot, selected: Set<StylePart>, onToggle: @escaping (StylePart) -> Void, onBack: (() -> Void)?, onCancel: @escaping () -> Void, onPaste: @escaping () -> Void) {
        self.snapshot = snapshot
        self.selected = selected
        self.onToggle = onToggle
        self.onBack = onBack
        self.onCancel = onCancel
        self.onPaste = onPaste
    }

    var body: some View {
        let parts = StylePasteKt.AlightStyleParts
        let active = selected.filter { snapshot.isOffered(part: $0) }.count
        VStack(spacing: 4) {
            HStack(spacing: 0) {
                if let onBack {
                    Press(tr(R.topbar_back), action: onBack) { Icon(PanelIcons.shared.Back, 20).box(36).background(tileShape.fill(Color.clear)) }
                }
                label(tr(R.menu_paste_style), 15, Am.OnDark, .medium).lineLimit(1).padding(.leading, onBack == nil ? 6 : 4).wide(.leading)
            }
            .frame(minHeight: 38)
            HStack(spacing: 4) { ForEach(Array(parts[0..<3]), id: \.self) { tile($0) } }
            HStack(spacing: 4) { ForEach(Array(parts[3..<7]), id: \.self) { tile($0) } }
            if snapshot.hasMotions { row(.motions) }
            HStack(spacing: 4) {
                Spacer(minLength: 0)
                textButton(tr(R.cancel), enabled: true, accent: false, action: onCancel)
                textButton(tr(R.downloader_paste), enabled: active > 0, accent: true, action: onPaste)
            }
            .padding(.top, 4)
        }
        .padding(6).fill(.top)
    }

    private func tile(_ part: StylePart) -> some View {
        let on = selected.contains(part), offered = snapshot.isOffered(part: part)
        return Press(tr(part.label), enabled: offered, scale: 1, dim: 1, action: { onToggle(part) }) {
            Icon(styleIcon(part), 24, !offered ? Am.OnDark.opacity(0.35) : on ? Am.Accent : Am.OnDark).frame(maxWidth: .infinity).frame(height: 52).background(Am.Button, in: tileShape)
        }
        .accessibilityAddTraits(on ? .isSelected : [])
    }

    private func row(_ part: StylePart) -> some View {
        let on = selected.contains(part), tint = on ? Am.Accent : Am.OnDark
        return Press(tr(part.label), scale: 1, action: { onToggle(part) }) {
            HStack(spacing: 10) {
                Icon(styleIcon(part), 20, tint)
                label(tr(part.label), 13, tint).lineLimit(1)
                Spacer(minLength: 0)
            }
            .padding(.horizontal, 12).frame(height: 40).background(Am.Button, in: tileShape)
        }
        .accessibilityAddTraits(on ? .isSelected : [])
    }

    private func textButton(_ text: String, enabled: Bool, accent: Bool, action: @escaping () -> Void) -> some View {
        Press(text, enabled: enabled, scale: 1, dim: 1, action: action) {
            label(text.uppercased(), 13, !enabled ? Am.OnDark.opacity(0.35) : accent ? Am.Accent : Am.OnDark, .semibold).lineLimit(1).padding(.horizontal, 14).frame(minHeight: 40)
        }
    }
}
