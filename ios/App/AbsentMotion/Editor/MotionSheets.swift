import AmApp
import SwiftUI

private let tileShape = RoundedRectangle(cornerRadius: 12, style: .continuous)

private func seconds(_ ms: Int32) -> String { String(format: "%.1f s", Double(ms) / 1000) }

private func clockOf(_ date: Date) -> Float { Float(date.timeIntervalSinceReferenceDate.truncatingRemainder(dividingBy: 2) / 2) }

struct MotionSheet<Content: View>: View {
    let title: String
    let close: () -> Void
    @ViewBuilder let content: () -> Content
    @Environment(\.wide) private var wide

    var body: some View {
        SheetStage(centred: wide, width: 520, close: close) {
            VStack(spacing: 0) {
                HStack(spacing: 0) {
                    label(title, 17, Am.OnDark, .bold).lineLimit(1).wide(.leading).accessibilityAddTraits(.isHeader)
                    BarButton(ChromeIcons.shared.Close, tr(R.action_close), width: 40, height: 40, action: close)
                }
                .frame(height: 44)
                Am.Line.frame(height: 1)
                Color.clear.frame(height: 4)
                content()
            }
            .padding(.horizontal, 16)
        }
    }
}

private struct Line<Control: View>: View {
    let text: String
    @ViewBuilder let control: () -> Control

    var body: some View {
        HStack(spacing: 0) {
            label(text, 14, Am.OnDark).lineLimit(2).wide(.leading)
            control()
        }
        .frame(minHeight: 44)
    }
}

private struct TabChoices: View {
    let options: [String]
    let chosen: Int
    let choose: (Int) -> Void

    var body: some View {
        HStack(spacing: 0) {
            ForEach(options.indices, id: \.self) { i in
                Press(options[i], scale: 1, action: { choose(i) }) {
                    label(options[i], 13, i == chosen ? Am.OnAccent : Am.OnDark).lineLimit(1).padding(.horizontal, 10).frame(maxHeight: .infinity)
                        .background(i == chosen ? Am.Accent : .clear, in: RoundedRectangle(cornerRadius: 6, style: .continuous))
                }
                .accessibilityAddTraits(i == chosen ? .isSelected : [])
            }
        }
        .padding(2).frame(height: 32).background(Am.PanelInset, in: RoundedRectangle(cornerRadius: 6, style: .continuous))
    }
}

private struct CategoryRow<Content: View>: View {
    @ViewBuilder let content: () -> Content

    var body: some View {
        ScrollView(.horizontal, showsIndicators: false) { HStack(spacing: 6, content: content).frame(height: 38) }.frame(height: 38)
    }
}

private struct CategoryChip: View {
    let text: String
    let selected: Bool
    let action: () -> Void

    var body: some View {
        Press(text, scale: 0.95, action: action) {
            label(text, 14, selected ? Am.OnDark : Am.OnDarkDim, selected ? .bold : .medium).lineLimit(1).fixedSize().padding(.horizontal, 8).frame(height: 32)
        }
        .accessibilityAddTraits(selected ? .isSelected : [])
    }
}

struct MotionGrid<Item, Cell: View>: View {
    let items: [Item]
    var height: CGFloat = 292
    var reset: AnyHashable = 0
    @ViewBuilder let cell: (Item) -> Cell
    @Environment(\.wide) private var wide

    var body: some View {
        GeometryReader { space in
            let columns = wide ? min(max(Int((space.size.width - 24) / 108), 4), 8) : 4
            ScrollView {
                LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 10), count: columns), spacing: 10) {
                    ForEach(items.indices, id: \.self) { cell(items[$0]) }
                }
            }
            .id(reset)
        }
        .frame(height: height)
    }
}

struct MotionTile: View {
    let text: String
    let chosen: Bool
    let action: () -> Void
    var draw: ((DrawScope, Float) -> Void)?

    var body: some View {
        Press(text, scale: 0.95, action: action) {
            VStack(spacing: 5) {
                ZStack {
                    if let draw {
                        TimelineView(.animation) { timeline in
                            let clock = clockOf(timeline.date)
                            Drawing { draw($0, clock) }
                        }
                    } else {
                        Canvas { context, size in
                            let r = min(size.width, size.height) * 0.22, c = CGPoint(x: size.width / 2, y: size.height / 2), d = r * 0.707
                            let tint = Am.OnDarkDim.opacity(0.65)
                            context.stroke(Path(ellipseIn: CGRect(x: c.x - r, y: c.y - r, width: r * 2, height: r * 2)), with: .color(tint), lineWidth: 1.6)
                            context.stroke(Path { $0.move(to: CGPoint(x: c.x - d, y: c.y + d)); $0.addLine(to: CGPoint(x: c.x + d, y: c.y - d)) }, with: .color(tint), style: StrokeStyle(lineWidth: 1.6, lineCap: .round))
                        }
                    }
                }
                .aspectRatio(1, contentMode: .fit).background(Am.Well, in: tileShape).clipShape(tileShape)
                .overlay { tileShape.strokeBorder(chosen ? Am.Accent : .clear, lineWidth: 2) }
                label(text, 12, chosen ? Am.Accent : Am.OnDarkDim, chosen ? .semibold : .medium).lineLimit(1).minimumScaleFactor(8.5 / 12).frame(maxWidth: .infinity).frame(height: 16)
            }
        }
        .accessibilityAddTraits(chosen ? .isSelected : [])
    }
}

private struct DurationLine: View {
    let state: EditorState
    let ms: Int32
    let range: ClosedRange<Int32>
    let change: (Int32) -> Void
    @State private var keypad: KeypadRequest?

    var body: some View {
        let name = tr(R.mediainfo_duration)
        Line(text: name) {
            ThinSlider(Float(ms), range: Float(range.lowerBound)...Float(range.upperBound), track: Am.Field, done: { state.endGesture() }) { v in
                let next = min(max(Int32((v / 100).rounded()) * 100, range.lowerBound), range.upperBound)
                if next != ms { change(next) }
            }
            .accessibilityLabel(name).accessibilityValue(seconds(ms))
            .frame(width: 180)
            label(seconds(ms), 14, Am.OnDark).lineLimit(1).monospacedDigit().frame(width: 48, alignment: .trailing).contentShape(Rectangle())
                .twoTaps(select: {}) {
                    keypad = numberKeys([field(name, Float(ms) / 1000, "s", min: Float(range.lowerBound) / 1000, max: Float(range.upperBound) / 1000)]) { v in
                        let next = min(max(Int32((v[0] * 10).rounded()) * 100, range.lowerBound), range.upperBound)
                        if next != ms { change(next) }
                        state.endGesture()
                    }
                }
                .keypad($keypad)
        }
    }
}

private struct Pictures {
    let list: [TilePicture: ImageBitmap]

    func pair(_ category: TransitionCategory) -> [ImageBitmap] {
        let both = category.pictures()
        return [both.first, both.second].compactMap { $0 }.compactMap { list[$0] }
    }
}

@MainActor private func loadPictures(_ into: Binding<Pictures>) async {
    if let loaded = try? await MotionPreviewsKt.loadMotionPictures(context: Desk.shared.context) { into.wrappedValue = Pictures(list: loaded as? [TilePicture: ImageBitmap] ?? [:]) }
}

struct TransitionSheet: View {
    let state: EditorState
    let pairs: [KotlinPair<KotlinLong, KotlinLong>]
    let close: () -> Void
    @State private var ms: Int32
    @State private var note: UiText?
    @State private var category: TransitionCategory?
    @State private var pictures = Pictures(list: [:])

    init(state: EditorState, pairs: [KotlinPair<KotlinLong, KotlinLong>], close: @escaping () -> Void) {
        self.state = state
        self.pairs = pairs
        self.close = close
        let cut = pairs[0]
        let record = Self.record(state, cut)
        _ms = State(initialValue: record?.ms ?? 500)
    }

    private static func record(_ state: EditorState, _ cut: KotlinPair<KotlinLong, KotlinLong>) -> MotionRecord? {
        guard let b = cut.second?.int64Value, let a = cut.first?.int64Value else { return nil }
        return state.scene.layer(id: b)?.motion(slot: MotionSlot.entries[0]).flatMap { $0.transition && $0.partner == a ? $0 : nil }
    }

    private func apply(_ kind: TransitionKind?, key: String? = nil) {
        var told: UiText?
        state.edit(key: key, pivot: nil) { scene in
            if pairs.count == 1, let a = pairs[0].first?.int64Value, let b = pairs[0].second?.int64Value {
                let result = scene.withTransition(aId: a, bId: b, kind: kind, ms: ms)
                told = result.note
                return result.scene
            }
            return scene.transitionCuts(cuts: pairs, kind: kind, ms: ms)
        }
        note = told
    }

    var body: some View {
        let current = TransitionKind.companion.of(id: Self.record(state, pairs[0])?.id)
        let clip = tr(R.transition_clip)
        let names = [pairs[0].first, pairs[0].second].map { id in id.flatMap { state.scene.layer(id: $0.int64Value)?.label }.flatMap { $0.isEmpty ? nil : $0 } ?? clip }
        let kinds: [TransitionKind?] = [nil] + TransitionKind.entries.filter { category == nil || $0.category == category }
        MotionSheet(title: tr(R.transition_title), close: close) {
            label(pairs.count == 1 ? "\(names[0])  →  \(names[1])" : trn(P.multi_transition_count, Int32(pairs.count), "\(pairs.count)"), 13, Am.OnDarkDim).lineLimit(1).frame(maxWidth: .infinity, alignment: .leading).frame(height: 40)
            CategoryRow {
                CategoryChip(text: tr(R.animation_category_all), selected: category == nil) { category = nil }
                ForEach(TransitionCategory.entries, id: \.self) { cat in CategoryChip(text: tr(cat.label), selected: category == cat) { category = cat } }
            }
            Color.clear.frame(height: 4)
            MotionGrid(items: kinds, reset: AnyHashable(category?.name ?? "")) { kind in
                if let kind {
                    let shown = pictures.pair(kind.category)
                    MotionTile(text: tr(kind.label), chosen: kind == current, action: { apply(kind) }) { $0.drawTransition(kind: kind, clock: $1, pictures: shown) }
                } else {
                    MotionTile(text: tr(R.none), chosen: current == nil, action: { apply(nil) })
                }
            }
            Am.Line.frame(height: 1)
            DurationLine(state: state, ms: ms, range: MotionsKt.MOTION_MIN_MS...MotionsKt.MOTION_MAX_MS) { length in
                ms = length
                if pairs.count == 1 { if let current { apply(current, key: "transition-duration") } }
                else {
                    let found = pairs.compactMap { cut in TransitionKind.companion.of(id: Self.record(state, cut)?.id).map { (cut, $0) } }
                    state.edit(key: "transition-duration", pivot: nil) { scene in found.reduce(scene) { $0.transitionCuts(cuts: [$1.0], kind: $1.1, ms: length) } }
                }
            }
            label(note?.resolve(context: nil) ?? "", 12.5, Am.Warning).lineLimit(2).frame(maxWidth: .infinity, alignment: .topLeading).frame(height: 36)
        }
        .task { await loadPictures($pictures) }
    }
}

private enum AnimationItem {
    case none
    case inOut(Motion)
    case loop(String, Int32)
}

struct AnimationSheet: View {
    let state: EditorState
    let ids: Set<Int64>
    var onPick: (() -> Void)?
    let close: () -> Void

    var body: some View {
        if ids.contains(where: { state.scene.layer(id: $0)?.canAnimate == true }) {
            MotionSheet(title: tr(R.animation_title), close: close) { AnimationChoices(state: state, ids: ids, onPick: onPick) }
        }
    }
}

struct AnimationChoices: View {
    let state: EditorState
    let ids: Set<Int64>
    var onPick: (() -> Void)?
    @State private var tab = 0
    @State private var category: MotionCategory?
    @State private var ms: Int32 = 500
    @State private var pictures = Pictures(list: [:])

    init(state: EditorState, ids: Set<Int64>, onPick: (() -> Void)? = nil) {
        self.state = state
        self.ids = ids
        self.onPick = onPick
        let id = ids.first { state.scene.layer(id: $0)?.canAnimate == true }
        let record = id.flatMap { state.scene.layer(id: $0)?.motion(slot: MotionSlot.entries[0]) }
        _ms = State(initialValue: record.flatMap { $0.transition ? nil : $0.ms } ?? 500)
    }

    private func record(_ slot: MotionSlot) -> MotionRecord? {
        ids.first { state.scene.layer(id: $0)?.canAnimate == true }.flatMap { state.scene.layer(id: $0)?.motion(slot: slot) }
    }

    private func apply(_ motionId: String?, key: String? = nil) {
        let slot = MotionSlot.entries[tab], length = ms
        let count = state.scene.layers.filter { ids.contains($0.id) && $0.canAnimate }.count
        state.edit(key: key, pivot: nil) { $0.animateLayers(ids: Set(ids.map { KotlinLong(value: $0) }), slot: slot, motionId: motionId, ms: length) }
        if ids.count > 1 && key == nil { toast(trn(P.multi_applied_count, Int32(count), "\(count)")) }
        if motionId != nil && key == nil { onPick?() }
    }

    private func reset() {
        let found = record(MotionSlot.entries[tab])
        ms = found.flatMap { $0.transition ? nil : $0.ms } ?? (tab == 2 ? 1000 : 500)
    }

    var body: some View {
        let slot = MotionSlot.entries[tab], found = record(slot), chosen = found.flatMap { $0.transition ? nil : $0.id }
        let loop = tab == 2, shown = loop ? nil : category
        let items: [AnimationItem] = [.none] + (loop ? Animations.shared.Loops.map { AnimationItem.loop($0.first as String? ?? "", $0.second?.int32Value ?? 0) } : Animations.shared.InOut.filter { shown == nil || $0.category == shown }.map { AnimationItem.inOut($0) })
        let compact = onPick != nil
        VStack(spacing: 0) {
            HStack(spacing: 0) {
                TabChoices(options: [tr(R.animation_in), tr(R.animation_out), tr(R.animation_loop)], chosen: tab) { tab = $0; reset() }
                Spacer(minLength: 0)
            }
            .frame(height: 40).when(compact) { $0.tutorialSpot("animation_tabs") }
            CategoryRow {
                CategoryChip(text: tr(R.animation_category_all), selected: shown == nil) { if !loop { category = nil } }
                if !loop {
                    ForEach(MotionCategory.entries, id: \.self) { cat in
                        CategoryChip(text: tr(cat.label), selected: category == cat) { category = cat }
                            .when(compact && cat == .shake) { $0.tutorialSpot("animation_shake") }
                    }
                }
            }
            Color.clear.frame(height: 4)
            MotionGrid(items: items, height: compact ? 236 : 292, reset: AnyHashable("\(tab)\(shown?.name ?? "")")) { item in
                switch item {
                case .none: MotionTile(text: tr(R.none), chosen: found == nil, action: { apply(nil) })
                case .inOut(let motion):
                    let picture = pictures.list[motion.tilePicture()]
                    MotionTile(text: tr(motion.label), chosen: motion.id == chosen, action: { apply(motion.id) }) { $0.drawAnimation(motion: motion, inSide: tab == 0, clock: $1, picture: picture) }
                case .loop(let id, let name):
                    let picture = pictures.list[MotionPreviewsKt.loopPicture(id: id)]
                    MotionTile(text: tr(name), chosen: id == chosen, action: { apply(id) }) { $0.drawLoop(id: id, clock: $1, picture: picture) }
                }
            }
            .when(compact) { $0.tutorialSpot("animation_choices") }
            Am.Line.frame(height: 1)
            DurationLine(state: state, ms: ms, range: (loop ? MotionsKt.LOOP_MIN_MS : MotionsKt.MOTION_MIN_MS)...(loop ? MotionsKt.LOOP_MAX_MS : MotionsKt.MOTION_MAX_MS)) { length in
                ms = length
                if let chosen { apply(chosen, key: "animation-duration") }
            }
            label(found?.transition == true ? tr(R.animation_replaces_transition) : "", 12.5, Am.OnDarkDim).lineLimit(2).frame(maxWidth: .infinity, alignment: .topLeading).frame(height: 36)
        }
        .task { await loadPictures($pictures) }
    }
}

struct CameraMovesSheet: View {
    let state: EditorState
    let id: Int64
    let close: () -> Void
    @State private var start: Int32
    @State private var before: Scene
    @State private var ms: Int32 = 3000
    @State private var chosen: CameraMove?

    init(state: EditorState, id: Int64, close: @escaping () -> Void) {
        self.state = state
        self.id = id
        self.close = close
        _start = State(initialValue: state.sampleMs)
        _before = State(initialValue: state.scene)
    }

    private func apply(_ move: CameraMove, key: String? = nil) {
        guard before.cameraMoveSpan(id: id, fromMs: start, ms: ms) != nil else { return }
        let scene = before, from = start, length = ms
        state.edit(key: key, pivot: nil) { _ in scene.withCameraMove(id: id, move: move, fromMs: from, ms: length, clearToMs: 0) }
        chosen = move
    }

    var body: some View {
        let span = state.scene.cameraMoveSpan(id: id, fromMs: start, ms: ms)
        MotionSheet(title: tr(R.camera_moves), close: close) {
            label(tr(R.camera_moves_start, seconds(span?.first?.int32Value ?? start)), 13, Am.OnDarkDim).lineLimit(1).frame(maxWidth: .infinity, alignment: .leading).frame(height: 24)
            MotionGrid(items: CameraMove.entries) { move in
                MotionTile(text: tr(move.label), chosen: move == chosen, action: { apply(move) }) { $0.drawCameraMove(move: move, clock: $1) }
            }
            Am.Line.frame(height: 1)
            DurationLine(state: state, ms: ms, range: CameraRigKt.CAMERA_MOVE_MIN_MS...CameraRigKt.CAMERA_MOVE_MAX_MS) { length in
                ms = length
                if let chosen { apply(chosen, key: "camera-move-duration") }
            }
            let short = span.map { ($0.second?.int32Value ?? 0) - ($0.first?.int32Value ?? 0) < ms } == true
            label(short ? tr(R.camera_moves_shortened, seconds((span?.second?.int32Value ?? 0) - (span?.first?.int32Value ?? 0))) : "", 13, Am.Warning).lineLimit(2).frame(maxWidth: .infinity, alignment: .topLeading).frame(height: 40)
        }
    }
}
