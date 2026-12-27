import AmApp
import SwiftUI

private let maxPause: Float = 0.85

struct EasingPanel: View {
    let state: EditorState
    @State private var lockOvershoot = false
    @State private var disableOvershoot = false
    @State private var loopControls = false

    var body: some View {
        if let easing = state.easing {
            let family = Int(EasingCatalog.shared.familyOf(easing: easing))
            let basic = easing.type == "linear" || easing.type == "cubicBezier"
            let requires = easing.type == "cubicBezier" && easing.p.contains { $0.floatValue < 0 || $0.floatValue > 1 }
            let overshoot = state.panel != .speed && basic && !disableOvershoot && (state.overshoot || requires || lockOvershoot)
            GeometryReader { g in
                let w = g.size.width
                HStack(spacing: 0) {
                    LeftColumn(state: state, easing: easing, basic: basic, overshoot: overshoot, loopControls: loopControls, toggleLoop: { loopControls.toggle() }) {
                        state.overshoot = !overshoot
                        disableOvershoot = overshoot
                        lockOvershoot = !overshoot
                    }
                    .frame(width: w * 168 / 1080)
                    Graph(state: state, easing: easing, overshoot: overshoot, loopControls: loopControls) { loopControls = true }.frame(width: w * 575 / 1080)
                    Presets(state: state, easing: easing, family: family).frame(width: w * 169 / 1080)
                    Families(state: state, family: family).frame(width: w * 168 / 1080)
                }
            }
            .background(Am.Field)
            .onChange(of: easing.type, initial: true) { disableOvershoot = false; loopControls = false }
            .onChange(of: overshoot, initial: true) { lockOvershoot = overshoot }
        } else {
            Color.clear.onAppear { state.easingOpen = false }
        }
    }
}

private struct LeftColumn: View {
    let state: EditorState
    let easing: Easing_
    let basic: Bool
    let overshoot: Bool
    let loopControls: Bool
    let toggleLoop: () -> Void
    let toggleOvershoot: () -> Void
    @State private var menu: CGRect?
    @State private var at = CGRect.zero

    var body: some View {
        let reversed = easing.reversed()
        VStack(spacing: 0) {
            cell(tr(R.topbar_back)) { state.easingOpen = false } icon: { Icon(PanelIcons.shared.Back, 26, Am.OnDark) }
            if easing.type == "cyclic" {
                cell(tr(R.easing_loop_controls), action: toggleLoop) { Drawing { $0.drawLoopStepOf(showing: loopControls, tint: (loopControls ? Am.Accent : Am.OnDark).argb) }.box(px(85), px(70)) }
            } else {
                cell(tr(R.easing_save_curve)) { state.saveCurve() } icon: { Icon(PanelIcons.shared.Star, 26, Am.OnDark) }
            }
            cell(tr(R.a11y_reverse_curve), enabled: reversed != nil) { if let reversed { state.setEasing(easing: reversed, key: nil) } } icon: {
                Drawing { $0.drawReverseOf(tint: Am.OnDark.argb) }.box(px(85), px(70)).dimmed(reversed == nil)
            }
            cell(tr(R.effects_more)) { menu = at } icon: { Icon(PanelIcons.shared.More, 26, Am.OnDark) }.trackFrame($at)
        }
        .layer(menu) { rect in
            Popup(at: rect, width: 250, close: { menu = nil }) {
                PopupItem(tr(R.easing_copy_curve)) { state.doCopyCurve(); menu = nil }
                PopupItem(tr(R.easing_paste_curve), enabled: state.canPasteCurve) { state.pasteCurve(); menu = nil }
                PopupItem(tr(R.easing_apply_to_all), enabled: state.canPasteCurve) { state.pasteCurveToAll(); menu = nil }
                if basic && state.panel != .speed { PopupItem(tr(overshoot ? R.easing_disable_overshoot : R.easing_enable_overshoot)) { toggleOvershoot(); menu = nil } }
                if easing.type == "cyclic" { PopupItem(tr(R.easing_save_curve)) { state.saveCurve(); menu = nil } }
            }
        }
    }

    private func cell<I: View>(_ name: String, enabled: Bool = true, action: @escaping () -> Void, @ViewBuilder icon: @escaping () -> I) -> some View {
        Press(name, enabled: enabled, scale: 1, action: action) { icon().fill().contentShape(Rectangle()) }.opacity(1).fill()
    }
}

private struct Graph: View {
    let state: EditorState
    let easing: Easing_
    let overshoot: Bool
    let loopControls: Bool
    let openLoop: () -> Void

    var body: some View {
        VStack(spacing: 0) {
            ZStack(alignment: .bottom) {
                PadSurface(make: { EasingGraphPad(state: state, density: $0) }) { pad in
                    pad.easing = easing
                    pad.overshoot = overshoot
                }
                .clipped()
                HStack(spacing: 0) {
                    stretch(-1)
                    label(tr(EasingCatalog.shared.presetOf(easing: easing).label), 9, Am.Caption).lineLimit(1).wide()
                    stretch(1)
                }
                .frame(height: px(98))
            }
            .fill()
            if easing.type == "cyclic" {
                if loopControls { CyclicBar(state: state, easing: easing) } else { CyclicRow(easing: easing, open: openLoop) }
            }
            MyCurves(state: state)
        }
        .background(Am.Chosen)
    }

    private func stretch(_ direction: Int32) -> some View {
        StretchButton(state: state, direction: direction, enabled: state.hasStretch(direction: direction), name: tr(direction > 0 ? R.export_next : R.export_previous))
    }
}

private struct StretchButton: View {
    let state: EditorState
    let direction: Int32
    let enabled: Bool
    let name: String

    var body: some View {
        Press(name, enabled: enabled, scale: 0.93, dim: 1, action: { state.gotoStretch(direction: direction) }) {
            Drawing { $0.drawChevronOf(next: direction > 0, tint: Am.OnDark.opacity(enabled ? 0.6 : 0.1).argb) }.box(px(70)).background(Am.Field).rounded(px(14)).box(px(98))
        }
        .opacity(1)
    }
}

private struct CyclicBar: View {
    let state: EditorState
    let easing: Easing_

    var body: some View {
        let crest = easing.p[safe: 2]?.floatValue ?? 0.5, pause = min(max(easing.p[safe: 5]?.floatValue ?? 0, 0), maxPause), alt = (easing.p[safe: 6]?.floatValue ?? 0) >= 0.5
        VStack(spacing: 4) {
            HStack(spacing: 4) {
                chip(tr(R.loop_repeat), !alt && crest >= 0.9) { set(crest: 1, alt: false) }
                chip(tr(R.loop_ping_pong), !alt && crest < 0.9) { set(crest: 0.5, alt: false) }
                chip(tr(R.loop_alternating), alt) { set(crest: 1, alt: true) }
            }
            .frame(height: 24)
            HStack(spacing: 6) {
                label(tr(R.loop_pause), 10, Am.OnDarkDim).lineLimit(1)
                GeometryReader { g in
                    let pad: CGFloat = 6, cy = g.size.height / 2, fill = pad + (g.size.width - 2 * pad) * CGFloat(min(max(pause / maxPause, 0), 1))
                    Canvas { c, size in
                        c.stroke(Path { $0.move(to: CGPoint(x: pad, y: cy)); $0.addLine(to: CGPoint(x: size.width - pad, y: cy)) }, with: .color(Am.Well), style: StrokeStyle(lineWidth: 2.5, lineCap: .round))
                        c.stroke(Path { $0.move(to: CGPoint(x: pad, y: cy)); $0.addLine(to: CGPoint(x: fill, y: cy)) }, with: .color(Am.Accent), style: StrokeStyle(lineWidth: 2.5, lineCap: .round))
                        c.fill(Path(ellipseIn: CGRect(x: fill - 4.5, y: cy - 4.5, width: 9, height: 9)), with: .color(Am.Accent))
                    }
                    .contentShape(Rectangle())
                    .gesture(DragGesture(minimumDistance: 0).onChanged { d in
                        let p = ColourHostKt.pausePick(x: Float(d.location.x), width: Float(g.size.width), pad: Float(pad))
                        state.setEasing(easing: easing.withCyclic(crest: nil, pause: KotlinFloat(float: p), alt: nil), key: "easing-handle")
                    }.onEnded { _ in state.endGesture() })
                }
                label("\(Int((pause * 100).rounded()))%", 10, Am.OnDark).lineLimit(1)
            }
            .frame(height: 22)
        }
        .padding(.horizontal, 6).padding(.vertical, 4).background(Am.Field)
    }

    private func set(crest: Float, alt: Bool) { state.setEasing(easing: easing.withCyclic(crest: KotlinFloat(float: crest), pause: nil, alt: KotlinBoolean(bool: alt)), key: nil) }

    private func chip(_ text: String, _ on: Bool, _ action: @escaping () -> Void) -> some View {
        Press(scale: 1, action: action) { label(text, 10, on ? Am.OnAccent : Am.OnDark).lineLimit(1).padding(.horizontal, 4).fill().background(on ? Am.Accent : Am.Button).rounded(4) }
    }
}

private struct CyclicRow: View {
    let easing: Easing_
    let open: () -> Void

    var body: some View {
        let crest = easing.p[safe: 2]?.floatValue ?? 0.5, pause = min(max(easing.p[safe: 5]?.floatValue ?? 0, 0), maxPause)
        let mode = (easing.p[safe: 6]?.floatValue ?? 0) >= 0.5 ? R.loop_alternating : crest >= 0.9 ? R.loop_repeat : R.loop_ping_pong
        Press(scale: 1, action: open) {
            HStack(spacing: 6) {
                label(tr(mode), 10, Am.Accent).lineLimit(1).wide(.leading)
                label("\(tr(R.loop_pause)) \(Int((pause * 100).rounded()))%", 10, Am.OnDarkDim).lineLimit(1)
            }
            .padding(.horizontal, 8).frame(height: 22).background(Am.Field)
        }
    }
}

private struct Presets: View {
    let state: EditorState
    let easing: Easing_
    let family: Int
    private let names = [R.easing_linear, R.easing_ease_in, R.easing_ease_out, R.easing_ease_in_out]

    var body: some View {
        let list = EasingCatalog.shared.families[family], bare = easing.doCopy(type: easing.type, p: easing.p, prefixes: [])
        VStack(spacing: 0) {
            ForEach(Array(list.enumerated()), id: \.offset) { i, preset in
                let lit = EasingCatalog.shared.matches(a: preset.easing, b: bare) || (easing.type != "cubicBezier" && preset.easing.type == easing.type)
                let name = tr(family == 0 ? names[i] : preset.label)
                let icon = preset.easing.type == "linear" ? Easing_(type: "cubicBezier", p: [0.25, 0.25, 0.75, 0.75].map { KotlinFloat(float: $0) }, prefixes: []) : preset.easing
                Press(name, scale: 0.93, action: { state.setEasing(easing: preset.easing, key: nil) }) {
                    Drawing { $0.drawCurveThumbOf(easing: icon, tint: (lit ? Am.Accent : Am.OnDark).argb) }.box(px(68)).padding(.leading, px(22)).padding(.trailing, px(22)).padding(.top, px(11)).padding(.bottom, px(12)).fill()
                        .background(lit ? Am.Button : Color.clear).rounded(6)
                }
                .fill()
            }
        }
        .background(Am.Field)
    }
}

private struct Families: View {
    let state: EditorState
    let family: Int
    private let names = [R.easing_family_curves, R.easing_family_bounce, R.easing_family_steps]

    var body: some View {
        VStack(spacing: 0) {
            ForEach(0..<3, id: \.self) { i in
                let chosen = i == family, locked = state.panel == .speed && i != 0
                let icon = EasingCatalog.shared.families[i][i == 0 ? 3 : 0].easing
                Press(tr(names[i]), enabled: !locked, scale: 0.93, action: { if !chosen { state.setEasing(easing: EasingCatalog.shared.families[i][0].easing, key: nil) } }) {
                    Drawing { $0.drawCurveThumbOf(easing: icon, tint: (chosen ? Am.Accent : Am.OnDark).argb) }.box(px(68)).padding(.leading, px(22)).padding(.trailing, px(22)).padding(.top, px(11)).padding(.bottom, px(12)).fill()
                        .background(chosen ? Am.PreviewBg : Color.clear).rounded(6)
                }.accessibilityAddTraits(chosen ? .isSelected : [])
                .dimmed(locked).fill()
            }
        }
        .background(Am.Panel)
        .background(Drawing { $0.drawFamilyArrow(family: Int32(family)) })
    }
}

private struct MyCurves: View {
    let state: EditorState
    @State private var renaming: SavedCurve?
    @State private var menu: (SavedCurve, CGRect)?

    var body: some View {
        let speed = state.panel == .speed
        let curves = state.settings.savedCurves.filter { !speed || ["linear", "cubicBezier"].contains(Easing_.companion.parse(text: $0.easing).type) }
        if !curves.isEmpty {
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 4) {
                    ForEach(curves, id: \.easing) { curve in Chip(state: state, curve: curve) { menu = ($0, $1) } }
                }
                .padding(.horizontal, 6).padding(.vertical, 3)
            }
            .frame(height: 28).background(Am.Field)
            .layer(menu.map { Menu(curve: $0.0, at: $0.1) }) { m in
                Popup(at: m.at, width: 200, close: { menu = nil }) {
                    PopupItem(tr(R.rename)) { menu = nil; renaming = m.curve }
                    PopupItem(tr(R.delete)) { menu = nil; state.settings.savedCurves = SavedCurves.shared.without(list: state.settings.savedCurves, curve: m.curve) }
                }
            }
            .layer(renaming) { target in
                NamePrompt(title: tr(R.rename), start: target.name, close: { renaming = nil }) { name in
                    renaming = nil
                    state.settings.savedCurves = SavedCurves.shared.renamed(list: state.settings.savedCurves, curve: target, name: name)
                }
            }
        }
    }

    private struct Menu { let curve: SavedCurve; let at: CGRect }

    private struct Chip: View {
        let state: EditorState
        let curve: SavedCurve
        let open: (SavedCurve, CGRect) -> Void
        @State private var at = CGRect.zero

        var body: some View {
            let chosen = state.easing.map { "\($0)" } == curve.easing
            Press(long: { open(curve, at) }, action: { state.setEasing(easing: Easing_.companion.parse(text: curve.easing), key: nil) }) {
                label(curve.name, 11, chosen ? Am.OnAccent : Am.OnDark).lineLimit(1).padding(.horizontal, 10).fill().background(chosen ? Am.Accent : Am.Button).rounded(4)
            }.accessibilityAddTraits(chosen ? .isSelected : [])
            .trackFrame($at)
        }
    }
}
