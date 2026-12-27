import AmApp
import SwiftUI

struct CutoutFixHost: View {
    let state: EditorState
    let id: Int64

    var body: some View {
        Hosted(make: { CutoutFixJob(state: state, id: id) { state.cutoutFix = nil } }, start: { $0.start() }, stop: { $0.stop() }) { job in
            CutoutFixScreen(job: job, fixer: job.fixer) { state.cutoutFix = nil }.aiDialogs(job.fixer.tools, state: state)
        }
        .background(Am.TopBar.ignoresSafeArea())
    }
}

private struct CutoutFixScreen: View {
    let job: CutoutFixJob
    let fixer: CutoutFixer
    let close: () -> Void

    var body: some View {
        GeometryReader { space in
            let beside = space.size.width >= 560 && space.size.width > space.size.height
            VStack(spacing: 0) {
                bar
                if beside {
                    HStack(spacing: 0) {
                        canvas
                        ScrollView(showsIndicators: false) { controls }.frame(width: 300).background(Am.Panel)
                    }
                } else {
                    canvas
                    controls.background(Am.Panel.ignoresSafeArea())
                }
            }
        }
        .layer(fixer.asking) { question }
    }

    private var question: some View {
        DarkDialog(title: tr(R.cutout_fix_discard), cancel: { fixer.asking = false }, content: { EmptyView() }, buttons: {
            DialogPill(tr(R.discard), primary: false, editor: true, action: close)
            DialogPill(tr(R.template_keep_editing), editor: true) { fixer.asking = false }
        })
    }

    private var bar: some View {
        HStack(spacing: 8) {
            pill(tr(R.cancel), primary: false, enabled: true) { fixer.leave() }
            label(tr(R.cutout_fix), 15, Am.OnDark, .medium).lineLimit(1).minimumScaleFactor(0.6).wide()
            pill(tr(R.done), primary: true, enabled: fixer.view != nil) { fixer.done() }
        }
        .padding(.horizontal, 8).padding(.vertical, 6).frame(height: 48)
    }

    private func pill(_ text: String, primary: Bool, enabled: Bool, action: @escaping () -> Void) -> some View {
        Press(enabled: enabled, scale: 0.97, action: action) {
            label(text, 14, primary ? Am.OnAccent : Am.OnDark, .semibold).lineLimit(1).padding(.horizontal, 14).frame(minWidth: 72).tall()
                .background(primary ? Am.Accent : Am.FieldHi, in: RoundedRectangle(cornerRadius: 10, style: .continuous))
        }
    }

    private var canvas: some View {
        ZStack {
            Am.PreviewBg
            if let view = fixer.view {
                FixSurface { density in CutoutFixPad(view: view, density: density, fixer: fixer) }.id(ObjectIdentifier(view)).accessibilityLabel(tr(R.cutout_fix_hint))
                if view.hint {
                    label(tr(DeskLayoutKt.deskLayout ? R.cutout_fix_hint_desk : R.cutout_fix_hint), 13, Am.OnDark).multilineTextAlignment(.center).padding(.horizontal, 14).padding(.vertical, 7)
                        .background(Am.Panel.opacity(0.92), in: RoundedRectangle(cornerRadius: 12, style: .continuous)).padding(10).fill(.top).allowsHitTesting(false)
                }
            }
            if let failure = fixer.failure { label(failure, 14, Am.Warning).multilineTextAlignment(.center).padding(24) }
            else if fixer.view == nil || fixer.slow {
                VStack(spacing: 10) {
                    ProgressView().tint(Am.Accent).controlSize(.large)
                    if fixer.slow { label(tr(R.cutout_fix_following) + " \(Int((fixer.progress * 100).rounded()))%", 13, Am.OnDark).monospacedDigit().lineLimit(1) }
                }
                .padding(16).background(fixer.slow ? Am.Panel.opacity(0.9) : .clear, in: RoundedRectangle(cornerRadius: 14, style: .continuous)).allowsHitTesting(false)
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity).clipped()
    }

    private var controls: some View {
        let view = fixer.view, on = view != nil
        return VStack(spacing: 4) {
            HStack(spacing: 0) {
                DrawingTopButton(icon: ChromeIcons.shared.Undo, name: tr(R.draw_undo), enabled: fixer.canUndo) { fixer.undo() }
                DrawingTopButton(icon: ChromeIcons.shared.Redo, name: tr(R.draw_redo), enabled: fixer.canRedo) { fixer.redo() }
                DrawingTopButton(icon: TimelineIcons.shared.Eye, name: tr(R.cutout_fix_result), on: view?.result == true, enabled: on) { if let view { view.showResult(on: !view.result) } }
                Spacer(minLength: 0)
                Press(enabled: fixer.canClear, scale: 1, action: { fixer.clear() }) { label(tr(R.cutout_fix_clear), 13, Am.OnDark).lineLimit(1).minimumScaleFactor(0.62).padding(.horizontal, 10).frame(height: 36).contentShape(Rectangle()) }
            }
            .frame(height: 44)
            choices([(tr(R.cutout_fix_back), true), (tr(R.cutout_fix_away), false)], view?.add ?? true, main: true) { view?.add = $0 }
            HStack(spacing: 0) {
                name(tr(R.panel_size), 52)
                ThinSlider(view?.sizeShare ?? 0.5, enabled: on, done: { view?.keep() }) { view?.sizeShare = $0 }.accessibilityLabel(tr(R.panel_size))
                Color.clear.frame(width: 8, height: 1)
                name(tr(R.cutout_fix_soft), 64)
                ThinSlider(view?.soft ?? 0.2, enabled: on, done: { view?.keep() }) { view?.soft = $0 }.accessibilityLabel(tr(R.cutout_fix_soft))
            }
            .frame(height: 36)
            HStack(spacing: 0) {
                label(tr(R.cutout_fix_cling), 13, Am.OnDark).lineLimit(1).wide(.leading)
                ThinSwitch(view?.cling ?? true, enabled: on, name: tr(R.cutout_fix_cling)) { view?.cling = $0; view?.keep() }
            }
            .frame(height: 34)
            if !fixer.still { frames(view) }
        }
        .padding(.horizontal, 10).padding(.vertical, 6)
    }

    private func choices<T: Equatable>(_ options: [(String, T)], _ chosen: T, main: Bool, pick: @escaping (T) -> Void) -> some View {
        HStack(spacing: 0) {
            ForEach(options.indices, id: \.self) { i in
                let on = options[i].1 == chosen
                Press(options[i].0, enabled: fixer.view != nil, scale: 0.98, action: { pick(options[i].1) }) {
                    label(options[i].0, main ? 14 : 13, on ? (main ? Am.OnAccent : Am.Accent) : Am.OnDark, main ? .semibold : .medium).multilineTextAlignment(.center).lineLimit(lines(options[i].0)).minimumScaleFactor(0.6).padding(.horizontal, 4).fill()
                        .background(on ? (main ? Am.Accent : Am.FieldHi) : .clear, in: RoundedRectangle(cornerRadius: 8, style: .continuous)).contentShape(Rectangle())
                }
                .accessibilityAddTraits(on ? .isSelected : [])
            }
        }
        .padding(3).frame(height: main ? 42 : 36).background(Am.PanelInset, in: RoundedRectangle(cornerRadius: 10, style: .continuous))
    }

    private func lines(_ text: String) -> Int { text.contains(" ") ? 2 : 1 }

    private func name(_ text: String, _ width: CGFloat) -> some View {
        label(text, 12, Am.Caption).lineLimit(lines(text)).minimumScaleFactor(0.66).multilineTextAlignment(.leading).padding(.trailing, 4).frame(width: width, alignment: .leading)
    }

    @ViewBuilder private func frames(_ view: FixView?) -> some View {
        let index = fixer.index, count = fixer.count
        choices(job.spans.map { (tr($0.title), $0) }, view?.span ?? FixSpan.onward, main: false) { view?.span = $0; view?.keep() }
        HStack(spacing: 0) {
            BarButton(DrawingIcons.shared.Prev, tr(R.draw_previous_frame), width: 40, height: 40, enabled: view != nil && index > 0) { fixer.go(to: index - 1) }
            ThinSlider(Float(index), range: 0...Float(max(count - 1, 1)), enabled: view != nil && count > 1) { fixer.go(to: Int32($0.rounded())) }
            BarButton(DrawingIcons.shared.Next, tr(R.draw_next_frame), width: 40, height: 40, enabled: view != nil && index < count - 1) { fixer.go(to: index + 1) }
            label("\(index + 1) / \(count)", 12, Am.Caption).monospacedDigit().lineLimit(1).frame(width: 76, alignment: .trailing)
        }
        .frame(height: 40)
    }
}

private struct FixSurface: UIViewRepresentable {
    let make: (Float) -> CutoutFixPad

    final class Holder {
        var pad: CutoutFixPad?
        deinit { pad?.close() }
    }

    func makeCoordinator() -> Holder { Holder() }

    func makeUIView(context: Context) -> DrawnView {
        let view = DrawnView(), scale = context.environment.displayScale, pad = make(Float(scale))
        context.coordinator.pad = pad
        pad.start()
        view.takeWheel()
        view.pointer = pad.pointer
        view.paint = { size in Drawn.shared.paint(width: size.width, height: size.height, density: Float(scale)) { pad.draw(scope: $0) } }
        view.resized = { size in pad.pointer.size = IntSize(width: Int32(size.width * scale), height: Int32(size.height * scale)) }
        view.wheel = { by, at, _ in Reads.shared.together { pad.wheel(x: Float(at.x * scale), y: Float(at.y * scale), by: Float(by.y)) } }
        view.pinched = { by, at in Reads.shared.together { pad.pinch(x: Float(at.x * scale), y: Float(at.y * scale), scale: Float(by)) } }
        return view
    }

    func updateUIView(_ view: DrawnView, context: Context) {}

    static func dismantleUIView(_ view: DrawnView, coordinator: Holder) {
        coordinator.pad?.close()
        coordinator.pad = nil
    }
}
