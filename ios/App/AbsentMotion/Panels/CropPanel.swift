import AmApp
import SwiftUI

struct CropPanel: View {
    let state: EditorState

    var body: some View {
        if let layer = state.selected {
            Hosted(make: { CropHost(state: state) }, stop: { $0.close() }) { host in CropBody(state: state, layer: layer, host: host) }
        }
    }
}

private struct PageOffset: PreferenceKey {
    static let defaultValue: CGFloat = 0
    static func reduce(value: inout CGFloat, nextValue: () -> CGFloat) { value = nextValue() }
}

private struct CropBody: View {
    let state: EditorState
    let layer: Layer
    let host: CropHost
    @State private var position: Int? = 0
    @State private var fraction: CGFloat = 0

    var body: some View {
        let index = layer.cropIndex, page = Int(min(max(state.cropPage, 0), 1))
        let names = [tr(R.a11y_crop_page_effect), tr(R.a11y_crop_page_real)]
        GeometryReader { space in
            HStack(spacing: 0) {
                buttons(layer, index, page, space.size.height).frame(width: px(168)).tutorialGuard()
                VStack(spacing: 0) {
                    ZStack {
                        pager(layer, index).frame(maxWidth: .infinity, maxHeight: .infinity)
                        HStack(spacing: 0) {
                            LinearGradient(colors: [Color.black.opacity(0.15), .clear], startPoint: .leading, endPoint: .trailing).frame(width: 28).opacity(min(max(fraction, 0), 1))
                            Spacer(minLength: 0)
                            LinearGradient(colors: [.clear, Color.black.opacity(0.15)], startPoint: .leading, endPoint: .trailing).frame(width: 28).opacity(min(max(1 - fraction, 0), 1))
                        }
                        .allowsHitTesting(false)
                    }
                    .coordinateSpace(name: "cropPager").clipped()
                    HStack(spacing: 0) {
                        ForEach(0..<2, id: \.self) { i in
                            Press(names[i], action: { withAnimation(.fast) { position = i } }) {
                                Circle().fill(page == i ? Am.OnDark : Am.OnDarkDim.opacity(0.4)).frame(width: 6, height: 6).padding(.horizontal, 4).padding(.vertical, 2).padding(.horizontal, 4)
                            }
                            .accessibilityAddTraits(page == i ? .isSelected : [])
                        }
                    }
                    .padding(.top, 2).padding(.bottom, 6)
                }
                .fill().background(Am.PanelInset).environment(\.layoutDirection, .leftToRight)
            }
        }
        .background(Am.Panel)
        .onChange(of: position, initial: true) { _, now in
            guard let now, state.cropPage != Int32(now) else { return }
            state.cropPage = Int32(now)
            state.cropAspect = nil
        }
        .onChange(of: state.cropPage, initial: true) { _, now in
            let target = Int(min(max(now, 0), 1))
            if position != target { withAnimation(.fast) { position = target } }
            if now == 0 && index < 0 { state.panel = .tools }
        }
        .onChange(of: index) { if state.cropPage == 0 && index < 0 { state.panel = .tools } }
        .onChange(of: "\(layer.id)|\(index)|\(page)|\(state.playing)", initial: true) { host.sync(layerId: layer.id, index: index, page: Int32(page), playing: state.playing) }
        .opacity(state.cropPage == 0 && index < 0 ? 0 : 1)
    }

    @ViewBuilder private func buttons(_ layer: Layer, _ index: Int32, _ page: Int, _ height: CGFloat) -> some View {
        let keyed = index >= 0 && layer.onCropKeyframe(index: index), unit = height / 4
        VStack(spacing: 0) {
            PanelButton(PanelIcons.shared.Back, R.topbar_back) { animate { _ = state.stepBack() } }.frame(height: unit)
            if page == 0 && index >= 0 {
                RecordingKeyframeButton(state: state, name: tr(keyed ? R.a11y_remove_keyframe : R.a11y_add_keyframe), icon: keyed ? PanelIcons.shared.KeyframeRemove : PanelIcons.shared.Keyframe, canDelete: state.hasCropKeyframes, deleteAll: { state.deleteCropKeyframes() }) { state.toggleCropKeyframes() }.frame(height: unit)
            } else { Color.clear.frame(height: unit) }
            Color.clear.frame(height: unit * 2)
        }
    }

    private func pager(_ layer: Layer, _ index: Int32) -> some View {
        GeometryReader { space in
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 0) {
                    effectPage(layer, index).frame(width: space.size.width, height: space.size.height).id(0)
                    realPage(layer).frame(width: space.size.width, height: space.size.height).id(1)
                }
                .scrollTargetLayout()
                .background(GeometryReader { g in Color.clear.preference(key: PageOffset.self, value: -g.frame(in: .named("cropPager")).minX / max(space.size.width, 1)) })
            }
            .scrollPosition(id: $position).scrollTargetBehavior(.paging).onPreferenceChange(PageOffset.self) { fraction = $0 }
        }
    }

    @ViewBuilder private func effectPage(_ layer: Layer, _ index: Int32) -> some View {
        let box = layer.cropBox(index: index), labels = host.labels() as? [String: String] ?? [:]
        CropPageContent(state: state, box: box, labels: labels, resetEnabled: true, actionLabel: tr(R.done),
            aspect: { host.fit(ratio: $0.map { KotlinFloat(value: $0) }, page: 0, real: false) }, keypad: { host.keypad(labels: labels, box: box, active: Int32($0), real: false) },
            reset: { state.cropAspect = nil; state.setCrop(box: CropBox(left: 0, top: 0, right: 0, bottom: 0), key: nil) }, action: { state.panel = .tools })
    }

    @ViewBuilder private func realPage(_ layer: Layer) -> some View {
        if !layer.canRealCrop {
            label(tr(R.crop_real_unavailable), 13, Am.Caption).lineSpacing(1.5).multilineTextAlignment(.center).padding(.horizontal, 16).fill()
        } else {
            let box = state.realCropBox, labels = host.labels() as? [String: String] ?? [:]
            let pending = box.left > 0 || box.top > 0 || box.right > 0 || box.bottom > 0
            CropPageContent(state: state, box: box, labels: labels, resetEnabled: layer.mediaCrop != nil || pending, actionLabel: tr(pending ? R.apply : R.done),
                aspect: { host.fit(ratio: $0.map { KotlinFloat(value: $0) }, page: 1, real: true) }, keypad: { host.keypad(labels: labels, box: box, active: Int32($0), real: true) },
                reset: { state.resetRealCrop() },
                action: { if pending { state.applyRealCrop(box: box); state.panel = .tools } else { state.closeRealCrop() } })
        }
    }
}

private struct CropPageContent: View {
    let state: EditorState
    let box: CropBox
    let labels: [String: String]
    let resetEnabled: Bool
    let actionLabel: String
    let aspect: (Float?) -> Void
    let keypad: (Int) -> Void
    let reset: () -> Void
    let action: () -> Void

    var body: some View {
        VStack(spacing: 0) {
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 6) {
                    ForEach(Array(CropPanelKt.CropAspects.enumerated()), id: \.offset) { _, pair in
                        let ratio = pair.first?.floatValue, name = (pair.second as String?) ?? "", chosen = state.cropAspect?.floatValue == ratio
                        Press(name.isEmpty ? tr(R.crop_free) : tr(R.a11y_crop_ratio, name), action: { aspect(ratio) }) {
                            label(name.isEmpty ? tr(R.crop_free) : name, 14, chosen ? Am.Accent : Am.OnDark).lineLimit(1).padding(.horizontal, 10).frame(minWidth: 52).frame(height: 44).background(chosen ? Am.PreviewBg : Am.Field).rounded(4)
                        }
                        .accessibilityAddTraits(chosen ? .isSelected : [])
                    }
                }
            }
            Spacer(minLength: 0)
            HStack(spacing: 6) {
                ForEach(Array(CropKt.CropSides.enumerated()), id: \.offset) { i, side in
                    let name = labels[side] ?? side, value = fixed(box.side(i: Int32(i)) * 100, 1) + "%"
                    VStack(spacing: 0) {
                        label(name, 11, Am.Caption).lineLimit(1)
                        label(value, 15, Am.OnDark).lineLimit(1)
                    }
                    .fill().background(Am.Field).rounded(4).contentShape(Rectangle()).twoTaps(type: { keypad(i) }).accessibilityElement(children: .combine).accessibilityLabel("\(name) \(value)")
                }
            }
            .frame(height: 48)
            Spacer(minLength: 0)
            HStack(spacing: 6) {
                button(tr(R.crop_reset), resetEnabled, reset)
                button(actionLabel, true, action)
            }
            .frame(height: 44)
        }
        .padding(.horizontal, 8).padding(.vertical, 4)
    }

    private func button(_ text: String, _ enabled: Bool, _ tap: @escaping () -> Void) -> some View {
        Press(enabled: enabled, action: tap) { label(text, 14, Am.OnDark).lineLimit(1).fill().background(Am.Button).rounded(4) }
    }
}
