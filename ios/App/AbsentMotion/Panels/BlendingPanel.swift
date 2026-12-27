import AmApp
import SwiftUI

struct BlendingPanel: View {
    let state: EditorState
    let layer: Layer
    @State private var expanded: Set<Int32> = []
    @State private var started = false

    private var categories: [(Int32, [Mode])] { BlendingPanelKt.Categories.map { ($0.first?.int32Value ?? 0, ($0.second as? [Mode]) ?? []) } }

    var body: some View {
        let opacity = layer.opacity, blend = layer.blend
        ZStack(alignment: .topLeading) {
            Icon(PanelIcons.shared.Opacity, px(56), Am.Faint).offset(x: px(19), y: px(43))
            PadSurface(make: { OpacityPad(state: state, density: $0) }).at(122, 14, 560, 113)
            label("\(Int((opacity * 100).rounded()))%", 15.5, Am.OnDark).lineLimit(1).frame(width: px(158), height: px(113)).background(Am.Well).rounded(4).contentShape(Rectangle())
                .twoTaps(type: { state.type([field("", opacity * 100, "%", min: 0, max: 100)]) { v in state.editSelected(key: nil) { $0.withValue(ref: BlendingPanelKt.OpacityRef, value: StylingKt.formatNumber(v: min(max(v[0] / 100, 0), 1))) } } })
                .offset(x: px(734), y: px(14))
            ScrollViewReader { proxy in
                ScrollView(showsIndicators: false) {
                    VStack(spacing: px(18)) {
                        ForEach(categories, id: \.0) { name, modes in group(name, modes, blend).id(name) }
                        if layer.maskable { MaskBrushRows(state: state, layer: layer) }
                    }
                    .padding(.horizontal, px(18)).padding(.bottom, px(18))
                }
                .padding(.top, px(145))
                .onChange(of: expanded) { old, now in
                    if let added = now.subtracting(old).first { withAnimation(.enter) { proxy.scrollTo(added, anchor: .bottom) } }
                }
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        .onAppear {
            guard !started else { return }
            started = true
            expanded = [categories.first { $0.1.contains { $0.id == blend } }?.0 ?? R.blend_cat_normal]
        }
    }

    private func group(_ name: Int32, _ modes: [Mode], _ blend: String) -> some View {
        let open = expanded.contains(name), current = modes.first { $0.id == blend }, single = modes.count == 1
        return VStack(spacing: px(18)) {
            Press(action: {
                if single { state.edit { $0.withBlend(id: modes[0].id) } } else { withAnimation(.enter) { if open { expanded.remove(name) } else { expanded.insert(name) } } }
            }) {
                HStack(spacing: 0) {
                    ZStack { if !single { Drawing { $0.drawBlendChevron() }.box(14).rotationEffect(.degrees(open ? 90 : 0)).animation(.fast, value: open) } }.frame(width: px(single ? 26 : 101))
                    label(tr(name), 15, Am.OnDark).lineLimit(1).wide(.leading)
                    if let current, !open || single {
                        label(tr(current.name), 15, Am.Accent).lineLimit(1)
                        tick.transition(.opacity)
                    }
                }
                .frame(height: px(104)).background(Am.Button).rounded(4)
            }
            if open && !single {
                VStack(spacing: px(18)) {
                    ForEach(modes, id: \.id) { mode in
                        let on = mode.id == blend
                        Press(action: { state.edit { $0.withBlend(id: mode.id) } }) {
                            HStack(spacing: 0) {
                                label(tr(mode.name), 15, on ? Am.Accent : Am.OnDark).lineLimit(1).padding(.leading, px(101)).wide(.leading)
                                if on { tick }
                            }
                            .frame(height: px(104)).background(Am.Field).rounded(4)
                        }.accessibilityAddTraits(on ? .isSelected : [])
                    }
                }
                .transition(.opacity.combined(with: .scale(scale: 0.96, anchor: .top)))
            }
        }
    }

    private var tick: some View { Icon(PanelIcons.shared.CheckCircle, px(56), Am.Accent).padding(.leading, px(24)).padding(.trailing, px(40)) }
}

private struct MaskBrushRows: View {
    let state: EditorState
    let layer: Layer

    var body: some View {
        let masked = layer.hasBrushMask, on = layer.brushMaskOn
        Press(action: { state.maskBrush() }) {
            HStack(spacing: 0) {
                label(tr(R.mask_brush), 15, Am.OnDark).lineLimit(1).padding(.leading, px(26)).wide(.leading)
                if masked {
                    Press(action: { state.switchBrushMask(id: layer.id) }) {
                        label(tr(on ? R.audio_choice_on : R.audio_choice_off), 13, on ? Am.Accent : Am.OnDark).lineLimit(1).padding(.horizontal, 14).padding(.vertical, 5).background(on ? Am.FieldHi : Am.Field).rounded(4)
                    }
                    .padding(.trailing, px(26))
                }
            }
            .frame(height: px(104)).background(Am.Button).rounded(4)
        }
        if masked {
            Press(action: { state.cutBrushMask(id: layer.id) }) {
                label(tr(R.mask_cut_to_layer), 15, Am.OnDark).lineLimit(1).padding(.leading, px(26)).wide(.leading).frame(height: px(104)).background(Am.Button).rounded(4)
            }
        }
    }
}
