import AmApp
import SwiftUI

private struct AddToProjectKey: EnvironmentKey { static let defaultValue: (([Uri]) -> Void)? = nil }

extension EnvironmentValues {
    var addToProject: (([Uri]) -> Void)? {
        get { self[AddToProjectKey.self] }
        set { self[AddToProjectKey.self] = newValue }
    }
}

private let cardShape = RoundedRectangle(cornerRadius: 12, style: .continuous)

struct ToolSheet<Content: View, Side: View, Bottom: View>: View {
    let title: String
    var closeButton = false
    var scrollable = true
    var hasSide = false
    let back: () -> Void
    @ViewBuilder let bottom: () -> Bottom
    @ViewBuilder let side: () -> Side
    @ViewBuilder let content: () -> Content
    @Environment(\.tablet) private var tablet

    var body: some View {
        GeometryReader { area in
            let framed = hasSide && area.size.width - 48 >= 720
            PhoneScreen(width: framed ? 1040 : 680, height: framed ? 780 : 820, back: back) { sheet }
        }
    }

    private var sheet: some View {
        GeometryReader { space in
            let two = hasSide && space.size.width >= 720
            VStack(spacing: 0) {
                PageBar(title: title, closing: closeButton, back: back) { EmptyView() }.background(.bar)
                if two { columns } else { single }
            }
            .background(Am.SheetBg.ignoresSafeArea())
        }
        .pageLook(light: AmApp.Am.shared.homeIsLight, bar: !tablet)
    }

    private var columns: some View {
        HStack(spacing: 24) {
            scrolled { VStack(alignment: .leading, spacing: 0, content: content) }.padding(.leading, 16)
            VStack(spacing: 0) {
                ScrollView { VStack(alignment: .leading, spacing: 0, content: side).wide(.leading).padding(.trailing, 16) }.fill(.top)
                bottom()
            }
            .fill(.top)
        }
        .fill(.top)
    }

    private var single: some View {
        VStack(spacing: 0) {
            scrolled { VStack(alignment: .leading, spacing: 0) { content(); side() }.padding(.horizontal, 16) }.fill(.top)
            bottom()
        }
    }

    @ViewBuilder private func scrolled<Inside: View>(@ViewBuilder _ inside: () -> Inside) -> some View {
        if scrollable { ScrollView { inside().wide(.leading) }.scrollDismissesKeyboard(.interactively).fill(.top) } else { inside().fill(.top) }
    }
}

extension ToolSheet where Side == EmptyView {
    init(_ title: String, closeButton: Bool = false, scrollable: Bool = true, back: @escaping () -> Void, @ViewBuilder bottom: @escaping () -> Bottom, @ViewBuilder content: @escaping () -> Content) {
        self.init(title: title, closeButton: closeButton, scrollable: scrollable, hasSide: false, back: back, bottom: bottom, side: { EmptyView() }, content: content)
    }
}

extension ToolSheet where Side == EmptyView, Bottom == EmptyView {
    init(_ title: String, closeButton: Bool = false, scrollable: Bool = true, back: @escaping () -> Void, @ViewBuilder content: @escaping () -> Content) {
        self.init(title: title, closeButton: closeButton, scrollable: scrollable, hasSide: false, back: back, bottom: { EmptyView() }, side: { EmptyView() }, content: content)
    }
}

extension ToolSheet {
    init(_ title: String, closeButton: Bool = false, scrollable: Bool = true, back: @escaping () -> Void, @ViewBuilder bottom: @escaping () -> Bottom, @ViewBuilder side: @escaping () -> Side, @ViewBuilder content: @escaping () -> Content) {
        self.init(title: title, closeButton: closeButton, scrollable: scrollable, hasSide: true, back: back, bottom: bottom, side: side, content: content)
    }
}

struct ToolLabel: View {
    let text: String
    init(_ text: String) { self.text = text }

    var body: some View { label(text, 14, Am.HomeMid, .bold).padding(.top, 16).padding(.bottom, 8).accessibilityAddTraits(.isHeader) }
}

struct BarText: View {
    let text: String
    let color: Color
    init(_ text: String, _ color: Color) {
        self.text = text
        self.color = color
    }

    var body: some View { label(text, 14, color).lineSpacing(0.3).lineLimit(2).wide(.leading) }
}

struct ToolChoiceRow: View {
    let title: String
    var about: String?
    let selected: Bool
    var enabled = true
    let action: () -> Void

    var body: some View {
        Press(enabled: enabled, scale: 0.98, dim: 0.5, action: action) {
            HStack(spacing: 14) {
                ZStack {
                    Circle().fill(selected ? Am.OnNavy : Am.HomeLine)
                    Circle().fill(selected ? Am.Navy : Am.Card).frame(width: selected ? 10 : 16, height: selected ? 10 : 16)
                }
                .frame(width: 22, height: 22)
                VStack(alignment: .leading, spacing: 0) {
                    label(title, 17, selected ? Am.OnNavy : Am.Navy, .bold)
                    if let about { label(about, 14, selected ? Am.OnNavy.opacity(0.8) : Am.HomeDim).lineSpacing(0.3) }
                }
                .wide(.leading)
            }
            .padding(.horizontal, 16).padding(.vertical, 8).frame(minHeight: about == nil ? 52 : 64)
            .background(selected ? Am.Navy : Am.Card, in: cardShape)
        }
        .padding(.bottom, 8).animation(.fast, value: selected)
        .accessibilityElement(children: .ignore).accessibilityLabel(title).accessibilityValue(about ?? "").accessibilityAddTraits(selected ? [.isButton, .isSelected] : .isButton)
    }
}

struct FoldedChoices<Choices: View>: View {
    let title: String
    let chosen: String
    @ViewBuilder let choices: (@escaping () -> Void) -> Choices
    @State private var open = false

    var body: some View {
        VStack(spacing: 0) {
            Press(scale: 1, action: { animate { open.toggle() } }) {
                HStack(spacing: 0) {
                    label(title, 17, Am.Navy, .bold).lineLimit(1).layoutPriority(2)
                    Am.HomeLine.frame(height: 1).padding(.horizontal, 12)
                    label(chosen, 15, Am.HomeDim, .medium).lineLimit(1).layoutPriority(1)
                    Icon(HomeIcons.shared.ChevronDown, 20, Am.Navy).rotationEffect(.degrees(open ? 180 : 0)).padding(.leading, 6)
                }
                .padding(.vertical, 6).frame(minHeight: 48).contentShape(Rectangle())
            }
            .padding(.top, 12).padding(.bottom, 6).accessibilityLabel(title).accessibilityValue(chosen).accessibilityAddTraits(.isButton)
            if open { VStack(spacing: 0) { choices { animate { open = false } } }.transition(.opacity) }
        }
        .clipped()
    }
}

struct PickCard: View {
    let picked: PickedMedia?
    var unreadable = false
    var enabled = true
    var pick = R.compress_pick
    var problem = R.compress_unreadable
    let action: () -> Void
    @State private var thumb: UIImage?

    var body: some View {
        Press(enabled: enabled, scale: 0.98, dim: 0.6, action: action) {
            HStack(spacing: 14) {
                ZStack {
                    Am.HomeLine
                    if let thumb { Image(uiImage: thumb).resizable().scaledToFill() } else { Icon(HomeIcons.shared.Plus, 28, Am.Navy) }
                }
                .frame(width: 72, height: 72).clipShape(RoundedRectangle(cornerRadius: 8, style: .continuous))
                VStack(alignment: .leading, spacing: 0) {
                    if let picked {
                        label(picked.name, 16, Am.Navy, .bold).lineLimit(1)
                        label(PickCard.details(picked), 14, Am.HomeDim).lineLimit(2)
                    } else {
                        label(tr(pick), 17, Am.Navy, .bold).lineLimit(2)
                        label(tr(unreadable ? problem : R.compress_pick_note), 14, unreadable ? Am.Accent : Am.HomeDim).lineSpacing(1.3).lineLimit(2)
                    }
                }
                .wide(.leading)
                if picked != nil { label(tr(R.compress_change), 15, Am.Navy, .bold).padding(.leading, 8) }
            }
            .padding(12).frame(height: 96).background(Am.Card, in: cardShape)
        }
        .task(id: picked?.uri.description()) {
            guard let picked else { thumb = nil; return }
            let made = try? await IosPlatformKt.slotPicture(context: Droid.context, uri: picked.uri.description(), video: picked.source.video)?.picture()
            if !Task.isCancelled { thumb = made }
        }
    }

    static func details(_ picked: PickedMedia) -> String {
        let s = picked.source
        let turned = picked.rotation % 180 != 0
        let size = "\(turned ? s.height : s.width) × \(turned ? s.width : s.height)"
        if !s.video { return "\(size) · \(ExportOptionsKt.formatBytes(bytes: s.bytes))" }
        let seconds = (s.durationUs + 500_000) / 1_000_000
        return "\(size) · \(String(format: "%d:%02d", seconds / 60, seconds % 60)) · \(ExportOptionsKt.formatBytes(bytes: s.bytes))"
    }
}

struct ToolHolder<Content: View>: View {
    @ViewBuilder let content: (ToolWork) -> Content

    var body: some View {
        Hosted(make: { LongJobsHostKt.doNewToolWork(scope: ClockKt.screenScope()) }, stop: { $0.cancel() }) { work in content(work) }
    }
}

struct ToolBar: View {
    let work: ToolWork
    var hint: String?
    var warn = false
    let doneText: String
    let running: Int32
    let startLabel: String
    var startIcon: ImageVector?
    let canStart: Bool
    var onSave: ((ToolStepDone) -> Void)?
    var share = true
    let start: () -> Void
    @Environment(\.addToProject) private var add
    @State private var reporting: String?

    var body: some View {
        let step = work.step
        VStack(spacing: 0) {
            ZStack(alignment: .leading) { status(step) }.frame(height: 48, alignment: .leading).wide(.leading)
            Color.clear.frame(height: 10)
            HStack(spacing: 12) { buttons(step) }.fixedSize(horizontal: false, vertical: true)
        }
        .padding(16).background(Am.Card)
        .onChange(of: work.running, initial: true) { _, on in UIApplication.shared.isIdleTimerDisabled = on }
        .onDisappear { UIApplication.shared.isIdleTimerDisabled = false }
        .layer(reporting) { text in ReportDialog(kind: text) { reporting = nil } }
    }

    @ViewBuilder private func status(_ step: any ToolStep) -> some View {
        if let step = step as? ToolStepRunning { ToolProgress(work: work, text: tr(running, Int(step.percent)), percent: Int(step.percent)) }
        else if step is ToolStepDone { BarText(doneText, Am.Navy) }
        else if let step = step as? ToolStepFailed { BarText(tr(R.tools_failed, step.message), Am.Accent) }
        else if let hint { BarText(hint, warn ? Am.Accent : Am.Navy) }
    }

    @ViewBuilder private func buttons(_ step: any ToolStep) -> some View {
        if step is ToolStepRunning {
            BigButton(tr(R.cancel), primary: false) { work.cancel() }
        } else if let done = step as? ToolStepDone {
            if let add { BigButton(tr(R.tools_add_to_project), icon: HomeIcons.shared.Plus) { add(done.result.files.map { Uri.companion.fromFile(file: $0) }) } }
            BigButton(tr(done.saved ? R.compress_saved : R.tools_save), icon: HomeIcons.shared.Download, primary: add == nil, enabled: !done.saved && !work.saving) { if let onSave { onSave(done) } else { work.save(done: done) } }
            if add == nil && share { BigButton(tr(R.compress_share), icon: ExportIcons.shared.Share, primary: false) { work.share(done: done) } }
        } else if let failed = step as? ToolStepFailed {
            BigButton(startLabel, icon: startIcon, enabled: canStart, action: start)
            BigButton(tr(R.report_button), primary: false) { reporting = tr(R.tools_failed, failed.message) }
        } else {
            BigButton(startLabel, icon: startIcon, enabled: canStart, action: start)
        }
    }
}

struct ToolProgress: View {
    let work: ToolWork
    let text: String
    let percent: Int

    var body: some View {
        let download = work.download.map { Int($0.intValue) }
        VStack(alignment: .leading, spacing: 10) {
            label(download.map { "\(tr(R.ai_downloading_model)) \($0)%" } ?? text, 15, Am.Navy).lineLimit(1)
            ProgressLine(value: Double(download ?? percent) / 100, color: download != nil ? Am.Navy : Am.Accent).background(Am.Navy.opacity(0.12), in: Capsule()).clipShape(Capsule())
        }
    }
}

struct ToolResult: View {
    let result: Compressed
    let kind: ExportKind

    var body: some View {
        sectionTitle(tr(R.compress_result))
        ResultPreview(kind, [Uri.companion.fromFile(file: result.file)]).id(result.file.path).frame(height: 260).wide().background(Am.Scrim).clipShape(cardShape)
    }
}

struct SoundResult: View {
    let result: Compressed
    let length: String

    var body: some View {
        sectionTitle(tr(R.compress_result))
        VStack(spacing: 8) {
            ForEach(result.files, id: \.path) { file in
                HStack(spacing: 14) {
                    Icon(HomeIcons.shared.Audio, 24, Am.OnNavy).box(48).background(Am.Navy, in: Circle())
                    VStack(alignment: .leading, spacing: 0) {
                        label(file.name, 16, Am.Navy, .bold).lineLimit(1)
                        label(tr(R.tools_facts, shownBytes(file.length()), length), 14, Am.HomeDim).lineLimit(1)
                    }
                    .wide(.leading)
                }
                .padding(16).background(Am.Card, in: cardShape)
            }
        }
    }
}

private final class RangeRefs {
    var range = TrimRange(startUs: 0, endUs: 0)
    var keys: KotlinLongArray?
    var snap = false
    var send: (TrimRange) -> Void = { _ in }
}

private struct RangeSignature: Hashable {
    let start: Int64
    let end: Int64
    let snap: Bool
    let keys: Int32?
    let duration: Int64
    let span: Int64
}

struct RangePicker: View {
    let uri: Uri
    let durationUs: Int64
    let range: TrimRange
    var keys: KotlinLongArray?
    var snap = false
    let maxSpanUs: Int64
    var enabled = true
    let onRange: (TrimRange) -> Void
    @State private var active = Handle_.start
    @State private var frames: [UIImage?] = []
    @State private var still: UIImage?
    @State private var refs = RangeRefs()
    @State private var edit: RangeEdit?
    @State private var grab: (handle: Handle_, offset: CGFloat)?

    private var shownAt: Int64 { active == .start ? range.startUs : max(range.endUs - 1, 0) }

    var body: some View {
        VStack(spacing: 0) {
            preview
            Color.clear.frame(height: 12)
            strip
            Color.clear.frame(height: 10)
            HStack(spacing: 10) {
                RangeStepper(text: tr(R.tools_start), timeUs: range.startUs, durationUs: durationUs, enabled: enabled, selected: active == .start, less: { step(.start, false) }, more: { step(.start, true) }, typed: { type(.start, $0) })
                RangeStepper(text: tr(R.tools_end), timeUs: range.endUs, durationUs: durationUs, enabled: enabled, selected: active == .end, less: { step(.end, false) }, more: { step(.end, true) }, typed: { type(.end, $0) })
            }
            label(tr(R.tools_length, ToolPlansKt.clock(us: range.lengthUs)), 14, Am.HomeMid, .bold).frame(height: 20).wide(.leading).padding(.top, 8)
        }
        .onChange(of: RangeSignature(start: range.startUs, end: range.endUs, snap: snap, keys: keys?.size, duration: durationUs, span: maxSpanUs), initial: true) { sync() }
        .task(id: "\(uri.description())\(durationUs)") { await loadFrames() }
        .task(id: shownAt) { await loadStill() }
    }

    private func sync() {
        refs.range = range
        refs.keys = keys
        refs.snap = snap
        refs.send = onRange
        edit = RangeEdit(durationUs: durationUs, maxSpanUs: maxSpanUs, range: { [refs] in refs.range }, keys: { [refs] in refs.keys }, snap: { [refs] in KotlinBoolean(bool: refs.snap) }, send: { [refs] in refs.send($0) })
    }

    private var preview: some View {
        ZStack(alignment: .bottomLeading) {
            Am.Scrim
            if let still { Image(uiImage: still).resizable().scaledToFit().fill() }
            label(ToolPlansKt.clock(us: shownAt), 13, .white, .bold).padding(.horizontal, 8).padding(.vertical, 4)
                .background(Color.black.opacity(0.55), in: RoundedRectangle(cornerRadius: 8, style: .continuous)).padding(10)
        }
        .frame(height: 220).clipShape(cardShape)
    }

    private var strip: some View {
        GeometryReader { space in
            ZStack {
                HStack(spacing: 0) {
                    ForEach(0..<8, id: \.self) { i in
                        Color.clear.overlay { if i < frames.count, let image = frames[i] { Image(uiImage: image).resizable().scaledToFill() } }.clipped().frame(maxWidth: .infinity)
                    }
                }
                .environment(\.layoutDirection, .leftToRight)
                Drawing { [range, durationUs] in $0.drawRangeStrip(range: range, durationUs: durationUs) }.allowsHitTesting(false)
            }
            .contentShape(Rectangle())
            .gesture(DragGesture(minimumDistance: 0).onChanged { g in drag(g, width: max(space.size.width, 1)) }.onEnded { _ in grab = nil })
        }
        .frame(height: 60).background(Am.Card).clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous)).opacity(enabled ? 1 : 0.5)
        .accessibilityElement(children: .ignore).accessibilityLabel(tr(R.tools_length, ToolPlansKt.clock(us: range.lengthUs)))
    }

    private func drag(_ g: DragGesture.Value, width: CGFloat) {
        guard enabled, let edit else { return }
        if grab == nil {
            let start = CGFloat(range.startUs) / CGFloat(durationUs) * width
            let end = CGFloat(range.endUs) / CGFloat(durationUs) * width
            let which: Handle_ = g.startLocation.x < (start + end) / 2 ? .start : .end
            let edge = which == .start ? start : end
            let offset = abs(g.startLocation.x - edge) <= 36 ? edge - g.startLocation.x : 0
            grab = (which, offset)
            active = which
        }
        guard let grab else { return }
        edit.place(which: grab.handle, timeUs: Int64((g.location.x + grab.offset) / width * CGFloat(durationUs)))
    }

    private func step(_ which: Handle_, _ forward: Bool) {
        active = which
        edit?.step(which: which, forward: forward)
    }

    private func type(_ which: Handle_, _ seconds: Float) {
        active = which
        edit?.place(which: which, timeUs: Int64(seconds * 1_000_000))
    }

    private func loadFrames() async {
        let times = (0..<8).map { KotlinLong(value: Int64((Double($0) + 0.5) * Double(durationUs) / 8)) }
        let found = (try? await MediaToolsKt.videoStills(context: Droid.context, uri: uri, timesUs: times, side: 160, exact: false)) ?? []
        if Task.isCancelled { return }
        frames = found.map { ($0 as? ImageBitmap)?.picture() }
    }

    private func loadStill() async {
        try? await Task.sleep(nanoseconds: 120_000_000)
        if Task.isCancelled { return }
        let found = try? await MediaToolsKt.videoStills(context: Droid.context, uri: uri, timesUs: [KotlinLong(value: shownAt)], side: 640, exact: true)
        if Task.isCancelled { return }
        if let image = (found?.first as? ImageBitmap)?.picture() { still = image }
    }
}

private struct RangeStepper: View {
    let text: String
    let timeUs: Int64
    let durationUs: Int64
    let enabled: Bool
    let selected: Bool
    let less: () -> Void
    let more: () -> Void
    let typed: (Float) -> Void
    @State private var keypad: KeypadRequest?

    var body: some View {
        HStack(spacing: 0) {
            Press(tr(R.tools_earlier), enabled: enabled, scale: 1, dim: 1, action: less) { Icon(ExportIcons.shared.Prev, 18, Am.Navy).box(48) }
            VStack(spacing: 0) {
                label(text, 12, Am.HomeDim).lineLimit(1)
                label(ToolPlansKt.clock(us: timeUs), 16, Am.Navy, .bold).lineLimit(1)
            }
            .wide().contentShape(Rectangle()).accessibilityElement(children: .combine)
            .twoTaps { if enabled { keypad = numberKeys([field(text, Float(timeUs) / 1_000_000, "s", min: 0, max: Float(durationUs) / 1_000_000)]) { typed($0[0]) } } }
            .keypad($keypad)
            Press(tr(R.tools_later), enabled: enabled, scale: 1, dim: 1, action: more) { Icon(ExportIcons.shared.Next, 18, Am.Navy).box(48) }
        }
        .frame(height: 52).background(selected ? Am.HomeLine : Am.Card, in: cardShape).opacity(enabled ? 1 : 0.5)
    }
}

struct VideoPicker<Content: View>: View {
    let initial: Uri?
    let onNew: () -> Void
    @ViewBuilder let content: (VideoPick) -> Content

    var body: some View {
        Hosted(make: { LongJobsHostKt.doNewVideoPick(scope: ClockKt.screenScope(), initial: initial, onNew: onNew) }) { pick in content(pick) }
    }
}
