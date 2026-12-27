import AmApp
import SwiftUI

struct ExportScreen: View {
    let app: IosAppState
    let scene: AmApp.Scene?
    let frame: Int
    let fromList: Bool
    let group: Bool
    var preset: SavedPreset?
    let close: () -> Void

    var body: some View {
        Hosted(make: { ExportHost(app: app, whole: scene, frame: Int32(frame), fromList: fromList, saved: preset, close: close) }, start: { $0.start() }, stop: { $0.stop() }) { host in
            if let session = host.session { ExportStage(app: app, host: host, x: session, group: group, close: close) } else { Am.SheetBg.ignoresSafeArea() }
        }
        .pageLook(light: AmApp.Am.shared.homeIsLight, bar: !app.isPad)
    }
}

private struct ExportStage: View {
    let app: IosAppState
    let host: ExportHost
    let x: ExportSession
    let group: Bool
    let close: () -> Void
    @Environment(\.tablet) private var tablet

    private var ui: ExportPages { x.ui }
    private var running: PhaseRunning? { ui.phase as? PhaseRunning }
    private var done: PhaseDone? { ui.phase as? PhaseDone }

    var body: some View {
        Group {
            if tablet {
                GeometryReader { space in
                    let two = space.size.width > space.size.height && space.size.width - 48 >= 720
                    ZStack {
                        Scrim(dim: 0.6) { if running == nil && !ui.saving { close() } }
                        pages(two).environment(\.wide, false).frame(maxWidth: two ? 980 : 520, maxHeight: 760).rounded(26).shadow(radius: 24).padding(24)
                    }
                    .fill()
                }
            } else { pages(false) }
        }
        .onChange(of: running != nil, initial: true) { _, on in UIApplication.shared.isIdleTimerDisabled = on }
        .onDisappear { UIApplication.shared.isIdleTimerDisabled = false }
        .modifier(ExportDialogs(app: app, host: host, ui: ui))
    }

    private func pages(_ two: Bool) -> some View {
        ZStack {
            if host.share != nil { BundlePage(settings: app.settings, host: host, x: x, group: group, back: close) } else { MainPage(app: app, host: host, x: x, group: group, two: two, close: leave).unread(ui.page != nil || running != nil || done != nil) }
            ZStack {
                if let page = ui.page { sub(page).unread(ui.audioPage).transition(.move(edge: .trailing)) }
                if ui.audioPage { ExportAudioPage(host: host, x: x) { ui.audioPage = false }.transition(.move(edge: .trailing)) }
            }
            .unread(running != nil || done != nil).animation(.slide, value: ui.page).animation(.slide, value: ui.audioPage)
            ZStack {
                if let running { RunningPanel(host: host, run: running, note: ui.note?.shown).darkPage().modalPage().transition(.opacity) }
                if let done { DonePage(host: host, x: x, done: done).darkPage().modalPage().transition(.opacity) }
            }
            .animation(.enter, value: running == nil).animation(.enter, value: done == nil)
        }
        .background(Am.SheetBg.ignoresSafeArea())
    }

    @ViewBuilder private func sub(_ page: ExportKind) -> some View {
        switch page {
        case .video: VideoPage(host: host, x: x, group: group) { ui.page = nil }
        case .package: BundlePage(settings: app.settings, host: host, x: x, group: group) { ui.page = nil }
        case .audio: AudioOnlyPage(host: host, x: x, group: group) { ui.page = nil }
        default: FormatPage(host: host, x: x, kind: page, group: group) { host.back() }
        }
    }

    private func leave() {
        running?.job.cancel(cause: nil)
        close()
    }
}

private struct ExportDialogs: ViewModifier {
    let app: IosAppState
    let host: ExportHost
    let ui: ExportPages
    @State private var reporting: String?

    func body(content: Content) -> some View {
        content
            .layer(ui.customizing) { CustomizeExportSheet(settings: app.settings) { host.customized() } }
            .layer(ui.risk) { ask in
                AppDialog(cancel: { host.answerRisk(go: false) }, title: { HStack(spacing: 10) { Icon(ExportIcons.shared.Warning, 22, Am.HomeAccent); Text(verbatim: tr(R.unlock_title)) } }, content: { ScrollView { label(host.risks(ask: ask), 15, Am.Navy).wide(.leading) }.capped(360) }, buttons: {
                    DialogPill(tr(R.cancel), primary: false) { host.answerRisk(go: false) }
                    DialogPill(tr(R.unlock_use_anyway)) { host.answerRisk(go: true) }
                })
            }
            .layer(ui.templateInfo) { AppDialog(tr(R.template), tr(R.also_keeps_the_project_with_its), cancel: { ui.templateInfo = false }) { DialogPill(tr(R.ok)) { ui.templateInfo = false } } }
            .layer(ui.help) { SmoothingHelp(host: host) { ui.help = false } }
            .layer(ui.failure) { f in
                AppDialog(cancel: { ui.failure = nil }, title: { Text(verbatim: tr(f.title)) }, content: {
                    ScrollView {
                        VStack(spacing: 12) {
                            label(f.text.shown, 15, Am.Navy).multilineTextAlignment(.leading).wide(.leading)
                            if f.hint { DialogPill(tr(R.report_button), primary: false) { reporting = tr(f.title) + "\n" + f.text.shown } }
                        }
                        .padding(2)
                    }
                    .capped(360).padding(-2)
                }, buttons: {
                    if f.proceed != nil { DialogPill(tr(R.cancel), primary: false) { ui.failure = nil } }
                    DialogPill(f.action?.shown ?? tr(R.ok)) { ui.failure = nil; f.proceed?() }
                })
            }
            .layer(reporting, order: 1) { text in ReportDialog(kind: text) { reporting = nil } }
    }
}

private struct SmoothingHelp: View {
    let host: ExportHost
    let close: () -> Void
    @State private var speed: String?

    var body: some View {
        AppDialog(cancel: close, title: { Text(verbatim: tr(R.export_interpolation)) }, content: {
            ScrollView {
                VStack(alignment: .leading, spacing: 10) {
                    if let speed { label(speed, 14, Am.Navy, .bold) }
                    ForEach(FrameInterpolation.entries, id: \.self) { method in
                        part(tr(method.label), [tr(method.help)] + (method.levels.map { [tr($0.int32Value)] } ?? []))
                    }
                    part(tr(R.export_motion_blur), [tr(R.export_motion_blur_help)])
                }
                .wide(.leading)
            }
            .capped(420)
        }, buttons: { DialogPill(tr(R.ok), action: close) })
        .task { speed = try? await host.smoothSpeed() }
    }

    private func part(_ title: String, _ lines: [String]) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            label(title, 15, Am.Navy, .bold).accessibilityAddTraits(.isHeader)
            ForEach(lines, id: \.self) { label($0, 14, Am.Navy).lineSpacing(2).multilineTextAlignment(.leading).fixedSize(horizontal: false, vertical: true) }
        }
    }
}

private struct MainPage: View {
    let app: IosAppState
    let host: ExportHost
    let x: ExportSession
    let group: Bool
    let two: Bool
    let close: () -> Void

    var body: some View {
        Group {
            if two {
                HStack(spacing: 0) {
                    ScrollView { VStack(spacing: 14) { Facts(host: host); FileNameField(name: x.exportName, kind: x.ui.kind, options: false); RangeField(name: x.exportName, kind: x.ui.kind) }.padding(15) }
                        .scrollDismissesKeyboard(.interactively).safeAreaInset(edge: .bottom, spacing: 0) { foot }.frame(width: 390)
                    Am.HomeLine.frame(width: 1)
                    ScrollView { VStack(spacing: 10) { cards }.padding(15) }
                }
            } else {
                ScrollView {
                    VStack(spacing: 10) {
                        Facts(host: host)
                        FileNameField(name: x.exportName, kind: x.ui.kind, options: false)
                        cards
                        RangeField(name: x.exportName, kind: x.ui.kind)
                    }
                    .padding(15).frame(maxWidth: 720).wide()
                }
                .scrollDismissesKeyboard(.interactively).safeAreaInset(edge: .bottom, spacing: 0) { foot }
            }
        }
        .safeAreaInset(edge: .top, spacing: 0) {
            PageBar(title: tr(group ? R.export_group : R.export_title), closing: true, back: close) {
                GlassButton(PanelIcons.shared.RgbSliders, tr(R.export_customize), ink: Am.Navy) { x.ui.customizing = true }
            }
            .background(.bar)
        }
        .fill()
    }

    private var foot: some View {
        VStack(spacing: 0) {
            HStack(spacing: 0) {
                label(tr(R.also_keep_a_copy_as_a), 16, Am.Navy).lineLimit(1).minimumScaleFactor(0.7)
                Press(tr(R.export_info), action: { x.ui.templateInfo = true }) { Icon(ExportIcons.shared.Info, 20, Am.HomeDim).box(40) }
                Spacer(minLength: 8)
                ThinSwitch(x.ui.asTemplate, tint: Am.HomeAccent) { x.ui.asTemplate = $0 }.accessibilityLabel(tr(R.also_keep_a_copy_as_a))
            }
            .padding(.horizontal, 15).frame(height: 52)
            ExportButton(x: x, group: group)
        }
        .frame(maxWidth: 720).wide().background(.bar)
    }

    private var cards: some View {
        ForEach(Array(x.kinds.enumerated()), id: \.element) { i, kind in KindCard(host: host, x: x, kind: kind).enterFade(rise: 10, delay: Double(min(i, 6)) * 0.03) }
    }
}

private struct ExportButton: View {
    let x: ExportSession
    let group: Bool

    var body: some View {
        let blocked = x.blocked?.shown
        Press(enabled: x.ui.phase is PhaseIdle, scale: 0.97, action: { UIApplication.shared.sendAction(#selector(UIResponder.resignFirstResponder), to: nil, from: nil, for: nil); x.start() }) {
            label(blocked ?? tr(group ? R.export_group : R.export), blocked == nil ? 19 : 17, blocked == nil ? Am.OnAccent : Am.Navy, .bold).lineLimit(1).minimumScaleFactor(0.6)
                .padding(.horizontal, 14).frame(maxWidth: .infinity, minHeight: 52).glass(Capsule(), tint: blocked == nil ? Am.Accent : Am.HomeLine, interactive: true)
        }
        .padding(.horizontal, 15).padding(.top, 8).padding(.bottom, 12)
    }
}

private struct Facts: View {
    let host: ExportHost

    var body: some View {
        let facts = host.facts()
        VStack(spacing: 0) {
            ForEach(Array(facts.enumerated()), id: \.offset) { i, fact in
                if i > 0 { Am.HomeLine.frame(height: 0.7) }
                HStack(spacing: 10) {
                    label(fact.label, 15, Am.Navy).lineLimit(1).wide(.leading)
                    label(fact.value, 15, fact.warn ? Am.HomeAccent : Am.Navy, fact.warn ? .bold : .regular).lineLimit(1).layoutPriority(1)
                }
                .frame(height: 34).accessibilityElement(children: .combine)
            }
        }
        .padding(.horizontal, 15).padding(.vertical, 3).background(Am.Card, in: RoundedRectangle(cornerRadius: 18, style: .continuous))
    }
}

private struct KindCard: View {
    let host: ExportHost
    let x: ExportSession
    let kind: ExportKind

    var body: some View {
        let on = x.ui.kind == kind, silent = host.silent(kind: kind), more = kind != .frame && kind != .xml
        VStack(spacing: 0) {
            HStack(spacing: 0) {
                Press(scale: 0.98, action: { host.choose(kind: kind, open: false) }) {
                    HStack(spacing: 0) {
                        Image(systemName: on ? "largecircle.fill.circle" : "circle").font(.system(size: 26, weight: .light)).foregroundStyle(on ? Am.HomeAccent : Am.Navy).frame(width: 58)
                        KindMark(kind: kind)
                        VStack(alignment: .leading, spacing: 2) {
                            label(host.title(kind: kind), 18, Am.Navy, .bold).lineLimit(1)
                            if let note = host.note(kind: kind) { label(note, 12, Am.HomeDim).lineLimit(1) }
                        }
                        .padding(.leading, 16).wide(.leading)
                    }
                    .opacity(silent ? 0.38 : 1).frame(height: 70)
                }
                .accessibilityLabel([host.title(kind: kind), host.note(kind: kind)].compactMap { $0 }.joined(separator: ", ")).accessibilityAddTraits(on ? .isSelected : [])
                if more { Press(tr(R.settings), action: { host.choose(kind: kind, open: true) }) { Icon(ExportIcons.shared.ChevronRight, 24, Am.HomeDim).box(44, 70).opacity(silent ? 0.38 : 1) } }
            }
            if kind == .video {
                Am.HomeLine.frame(height: 1)
                SizeMenu(host: host, kind: .video)
            }
        }
        .background(Am.Card, in: RoundedRectangle(cornerRadius: 18, style: .continuous))
        .overlay { if on { RoundedRectangle(cornerRadius: 18, style: .continuous).strokeBorder(Am.HomeAccent, lineWidth: 1.5) } }
        .animation(.fast, value: on)
    }
}

struct KindMark: View {
    let kind: ExportKind

    var body: some View {
        if let icon = kind.icon() { Icon(icon, 22, Am.Navy) } else {
            label(tr(R.gif), 7, Am.Navy, .bold).box(22).overlay { Circle().inset(by: 1).stroke(Am.Navy, style: StrokeStyle(lineWidth: 1.2, dash: [2.5, 2])) }
        }
    }
}

private struct SizeMenu: View {
    let host: ExportHost
    let kind: ExportKind

    var body: some View {
        let options = host.resolutions(kind: kind)
        Menu {
            ForEach(Array(options.enumerated()), id: \.offset) { _, o in
                Button { o.pick() } label: { if o.on { Label(o.label, systemImage: "checkmark") } else if o.risky { Label(o.label, systemImage: "exclamationmark.triangle") } else if !o.enabled { Label(o.label, systemImage: "nosign") } else { Text(verbatim: o.label) } }
            }
        } label: {
            HStack {
                label(host.resolution(kind: kind), 16, Am.Navy).wide(.leading)
                Icon(ExportIcons.shared.ChevronDown, 20, Am.Navy)
            }
            .padding(.horizontal, 16).frame(height: 44).contentShape(Rectangle())
        }
        .accessibilityLabel("\(tr(R.export_resolution)), \(host.resolution(kind: kind))")
    }
}

private struct Field<Content: View, Side: View>: View {
    let title: String
    var value: String?
    var help: (() -> Void)?
    @ViewBuilder let side: () -> Side
    @ViewBuilder let content: () -> Content

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack(spacing: 0) {
                label(title, 17, Am.Navy).lineLimit(1).minimumScaleFactor(0.7).accessibilityAddTraits(.isHeader)
                if let help { Press(tr(R.export_what_is, title), action: help) { Icon(ExportIcons.shared.Help, 20, Am.HomeDim).box(34, 28) } }
                Spacer(minLength: 8)
                if let value { label(value, 14, Am.HomeDim).lineLimit(1) }
                side()
            }
            .frame(minHeight: 28)
            content()
        }
        .wide(.leading)
    }
}

extension Field where Side == EmptyView {
    init(_ title: String, _ value: String? = nil, help: (() -> Void)? = nil, @ViewBuilder content: @escaping () -> Content) { self.init(title: title, value: value, help: help, side: { EmptyView() }, content: content) }
}

private struct Hint: View {
    let text: String
    init(_ text: String) { self.text = text }
    var body: some View { label(text, 13, Am.HomeDim).lineSpacing(1).multilineTextAlignment(.leading).fixedSize(horizontal: false, vertical: true) }
}

private struct Options: View {
    let options: [ExportOption]
    init(_ options: [ExportOption]) { self.options = options }

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: 11, style: .continuous)
        EvenRow(texts: options.map(\.label), size: options.count > 4 ? 13 : 15) { size in HStack(spacing: 0) {
            ForEach(Array(options.enumerated()), id: \.offset) { _, o in
                Press(o.label, scale: 1, action: { Haptic.tick(); o.pick() }) {
                    HStack(spacing: 2) {
                        if o.risky { Icon(ExportIcons.shared.Warning, 13, o.on ? Am.OnNavyAccent : Am.HomeAccent) }
                        label(o.label, size, o.on ? Am.OnNavyAccent : Am.Navy, .medium).lineLimit(1).minimumScaleFactor(0.6)
                    }
                    .padding(.horizontal, 3).opacity(o.enabled ? 1 : 0.38).fill().background(o.on ? Am.Navy : .clear, in: shape).contentShape(shape)
                }
                .accessibilityAddTraits(o.on ? .isSelected : [])
            }
        } }
        .padding(3).frame(height: 44).background(Am.Card, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
    }
}

private struct Ends: View {
    let left: String
    let right: String

    var body: some View {
        HStack { label(left, 12, Am.HomeDim); Spacer(); label(right, 12, Am.HomeDim) }.padding(.horizontal, 4).environment(\.layoutDirection, .leftToRight).accessibilityHidden(true)
    }
}

private struct Steps: View {
    let count: Int
    let at: Int
    let name: String
    let shown: String
    let pick: (Int) -> Void

    var body: some View {
        ThinSlider(Float(at) / Float(max(count - 1, 1)), tint: Am.HomeAccent, glass: true) { v in
            let next = Int((v * Float(count - 1)).rounded())
            if next != at { Haptic.tick(); pick(next) }
        }
        .environment(\.layoutDirection, .leftToRight).accessibilityLabel(name).accessibilityValue(shown)
    }
}

private struct TextBox: View {
    let name: String
    let value: String
    var limit = 200
    var lines = 1
    var decimal = false
    var done: (() -> Void)?
    let change: (String) -> Void
    @FocusState private var focused: Bool

    var body: some View {
        TextField("", text: Binding(get: { value }, set: { now in
            let next = String((decimal ? now.filter { $0.isNumber || $0 == "." || $0 == "," } : now).prefix(limit))
            if next != value { change(next) }
        }), axis: lines > 1 ? .vertical : .horizontal)
        .lineLimit(lines > 1 ? lines...8 : 1...1).font(UiType.font(16)).foregroundStyle(Am.Navy).tint(Am.HomeAccent).focused($focused)
        .keyboardType(decimal ? .decimalPad : .default).submitLabel(.done).onSubmit { done?(); focused = false }
        .toolbar { if focused, decimal || lines > 1 { ToolbarItemGroup(placement: .keyboard) { Spacer(); Button(tr(R.done)) { focused = false } } } }
        .padding(.horizontal, 14).padding(.vertical, 13).background(Am.Card, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
        .contentShape(Rectangle()).onTapGesture { focused = true }
        .accessibilityLabel(name)
    }
}

private struct FileNameField: View {
    let name: ExportName
    let kind: ExportKind
    var options = true

    var body: some View {
        let free = kind.randomNameAllowed, random = name.random && free
        Field(tr(R.export_filename)) {
            if random { label(tr(R.export_filename_generated), 16, Am.Navy).wide(.leading).padding(.horizontal, 14).padding(.vertical, 13).background(Am.Card, in: RoundedRectangle(cornerRadius: 14, style: .continuous)) } else {
                TextBox(name: tr(R.export_filename), value: name.value, limit: 160) { name.value = $0 }
            }
            if options && free { SwitchLine(text: tr(R.export_filename_random), on: name.random) { name.random = $0 } }
        }
    }
}

private struct SwitchLine: View {
    let text: String
    let on: Bool
    let change: (Bool) -> Void

    var body: some View {
        HStack(spacing: 12) {
            label(text, 15, Am.Navy).multilineTextAlignment(.leading).wide(.leading)
            ThinSwitch(on, tint: Am.HomeAccent, change: change)
        }
        .frame(minHeight: 40).accessibilityElement(children: .combine)
    }
}

private struct RangeField: View {
    let name: ExportName
    let kind: ExportKind

    var body: some View {
        if kind.rangeAllowed {
            Field(tr(R.export_range)) {
                SwitchLine(text: tr(R.export_range_only), on: name.rangeOn) { on in animate { name.rangeOn = on } }
                if name.rangeOn {
                    label(tr(R.export_range_start), 13, Am.HomeDim)
                    TextBox(name: tr(R.export_range_start), value: name.rangeStart, limit: 9, decimal: true) { name.rangeStart = $0 }
                    label(tr(R.export_range_end), 13, Am.HomeDim)
                    TextBox(name: tr(R.export_range_end), value: name.rangeEnd, limit: 9, decimal: true) { name.rangeEnd = $0 }
                }
            }
        }
    }
}

private struct SubPage<Content: View, Bottom: View>: View {
    let title: String
    var closing = false
    var host: ExportHost?
    let back: () -> Void
    @ViewBuilder let bottom: () -> Bottom
    @ViewBuilder let content: () -> Content

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 18) {
                if let host { Facts(host: host) }
                content()
            }
            .padding(EdgeInsets(top: 12, leading: 15, bottom: 20, trailing: 15)).frame(maxWidth: 720).wide()
        }
        .scrollDismissesKeyboard(.interactively).fill()
        .safeAreaInset(edge: .top, spacing: 0) { PageBar(title: title, closing: closing, back: back) { EmptyView() }.background(.bar, ignoresSafeAreaEdges: [.top, .horizontal]) }
        .when(Bottom.self != EmptyView.self) { $0.safeAreaInset(edge: .bottom, spacing: 0) { bottom().frame(maxWidth: 720).wide().background(.bar) } }
        .background(Am.SheetBg.ignoresSafeArea())
        .modifier(SwipeBack(back: back))
    }
}

private struct RateField: View {
    let host: ExportHost
    let kind: ExportKind

    var body: some View {
        let rates = host.rates(kind: kind).map(\.intValue), fps = Int(host.settings(kind: kind).fps)
        Field(tr(R.export_frame_rate), "\(fps)fps") {
            Steps(count: rates.count, at: rates.firstIndex(of: fps) ?? 0, name: tr(R.export_frame_rate), shown: "\(fps)fps") { host.rate(kind: kind, index: Int32($0)) }
            Ends(left: "\(rates.first ?? 0)fps", right: "\(rates.last ?? 0)fps")
        }
    }
}

private struct SmoothFields: View {
    let host: ExportHost
    let kind: ExportKind
    let help: () -> Void

    var body: some View {
        Field(tr(R.export_interpolation), help: help) {
            Options(host.methods(kind: kind))
            if host.smooths(kind: kind) { Options(host.levels(kind: kind)).transition(.opacity) }
            Hint(tr(R.export_interpolation_hint))
            if let note = host.smoothNote { Hint(note) }
        }
        .animation(.enter, value: host.smooths(kind: kind))
        Field(tr(R.export_motion_blur), help: help) {
            Options(host.blurs(kind: kind))
            Hint(tr(R.export_motion_blur_hint))
        }
    }
}

private struct VideoPage: View {
    let host: ExportHost
    let x: ExportSession
    let group: Bool
    let back: () -> Void
    @State private var source: Int32 = 0

    var body: some View {
        let s = host.settings(kind: .video), sole = host.sole()
        SubPage(title: tr(R.export_kind_video), host: host, back: back, bottom: { foot }) {
            FileNameField(name: x.exportName, kind: .video)
            Field(tr(R.export_resolution_heading)) { SizeMenu(host: host, kind: .video).background(Am.Card, in: RoundedRectangle(cornerRadius: 14, style: .continuous)) }
            Field(tr(R.export_format)) { Options(host.containers()) }
            Field(tr(R.export_codec)) { Options(host.codecs()) }
            if host.canClear() { SwitchLine(text: tr(R.export_transparent_background), on: s.clear) { host.clear(on: $0) } }
            RateField(host: host, kind: .video)
            SmoothFields(host: host, kind: .video) { x.ui.help = true }
            Field(tr(R.export_quality), host.rateText()) {
                if sole != nil { Options(host.sources(source: source)) }
                if sole == nil || s.bitrate <= 0 {
                    ThinSlider(s.quality, tint: Am.HomeAccent, glass: true) { host.quality(value: $0) }.environment(\.layoutDirection, .leftToRight).accessibilityLabel(tr(R.export_quality))
                    Ends(left: tr(R.export_quality_low), right: tr(R.export_quality_high))
                }
            }
            Field(tr(R.export_kind_audio)) {
                Press(tr(R.export_audio_settings), scale: 0.98, action: { x.ui.audioPage = true }) {
                    HStack(spacing: 8) {
                        VStack(alignment: .leading, spacing: 2) {
                            label(host.audioLine(), 15, Am.Navy).lineLimit(1)
                            if !x.hasAudio { label(tr(R.export_no_sound_yet), 12, Am.HomeDim).lineLimit(1) }
                        }
                        .wide(.leading)
                        Icon(ExportIcons.shared.ChevronRight, 22, Am.HomeDim)
                    }
                    .padding(.leading, 16).padding(.trailing, 8).frame(height: 52).background(Am.Card, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                }
                .accessibilityValue(host.audioLine())
            }
            RangeField(name: x.exportName, kind: .video)
        }
        .task(id: sole) { if let sole { source = (try? await host.source(uri: sole))?.int32Value ?? 0 } }
    }

    private var foot: some View {
        VStack(spacing: 0) {
            if let warning = x.warning?.shown {
                VStack(alignment: .leading, spacing: 4) {
                    label(tr(host.slow ? R.export_slow_title : R.onboarding_check_unsupported), 15, Am.HomeAccent, .bold)
                    label(warning, 14, Am.Navy).lineSpacing(1).multilineTextAlignment(.leading).fixedSize(horizontal: false, vertical: true)
                    HStack(spacing: 8) {
                        if host.slow { DialogPill(tr(R.export_continue_anyway), primary: false) { host.dismissWarning() } }
                        if let use = x.suggestion?.shown { DialogPill(use) { x.useBetter() } }
                    }
                    .padding(.top, 4)
                }
                .padding(.horizontal, 15).padding(.top, 10).wide(.leading).transition(.opacity)
            }
            ExportButton(x: x, group: group)
        }
        .animation(.enter, value: x.warning?.shown)
    }
}

private struct AudioTail: View {
    let host: ExportHost
    let kind: ExportKind

    var body: some View {
        let a = host.settings(kind: kind).audio
        if host.audioLossy(kind: kind) { Field(tr(R.export_bit_rate), "\(a.bitrateKbps) kbps") { Options(host.audioBitrates(kind: kind)) } }
        Field(tr(R.export_sample_rate)) { Options(host.audioRates(kind: kind)) }
        Field(tr(R.export_channels)) { Options(host.audioChannels(kind: kind)) }
        VStack(alignment: .leading, spacing: 2) {
            SwitchLine(text: tr(R.export_even_loudness), on: a.even) { host.even(kind: kind, on: $0) }
            Hint(tr(R.export_even_loudness_hint))
        }
    }
}

private struct ExportAudioPage: View {
    let host: ExportHost
    let x: ExportSession
    let back: () -> Void

    var body: some View {
        SubPage(title: tr(R.export_kind_audio), back: back, bottom: { EmptyView() }) {
            Hint(host.audioHelp())
            Field(tr(R.export_codec)) { Options(host.audioCodecs()) }
            AudioTail(host: host, kind: .video)
        }
    }
}

private struct AudioOnlyPage: View {
    let host: ExportHost
    let x: ExportSession
    let group: Bool
    let back: () -> Void

    var body: some View {
        SubPage(title: tr(R.export_kind_audio_only), host: host, back: back, bottom: { ExportButton(x: x, group: group) }) {
            Field(tr(R.export_format)) { ForEach(Array(host.audioFormats().enumerated()), id: \.offset) { _, row in Options(row) } }
            AudioTail(host: host, kind: .audio)
            Hint(tr(R.export_audio_only_hint))
        }
    }
}

private struct FormatPage: View {
    let host: ExportHost
    let x: ExportSession
    let kind: ExportKind
    let group: Bool
    let back: () -> Void

    var body: some View {
        let images = kind != .gif, moving = kind != .frameas, s = host.settings(kind: kind)
        SubPage(title: tr(kind.title()), closing: !moving, host: host, back: back, bottom: { ExportButton(x: x, group: group) }) {
            FileNameField(name: x.exportName, kind: kind)
            if moving { Field(tr(images ? R.export_resolution : R.export_size), host.size(kind: kind)) { SizeMenu(host: host, kind: kind).background(Am.Card, in: RoundedRectangle(cornerRadius: 14, style: .continuous)) } }
            if images { Field(tr(R.export_format), moving ? nil : host.whole()) { ForEach(Array(host.images(kind: kind).enumerated()), id: \.offset) { _, row in Options(row) } } }
            if moving {
                RateField(host: host, kind: kind)
                SmoothFields(host: host, kind: kind) { x.ui.help = true }
            }
            if host.lossy(kind: kind) {
                let all = host.qualities.map(\.intValue)
                Field(tr(R.export_quality), "\(s.imageQuality)%") {
                    Steps(count: all.count, at: all.firstIndex(of: Int(s.imageQuality)) ?? 0, name: tr(R.export_quality), shown: "\(s.imageQuality)%") { host.imageQuality(kind: kind, index: Int32($0)) }
                    Ends(left: tr(R.export_quality_low), right: tr(R.export_quality_high))
                }
            }
            if host.flat(kind: kind) { Field(tr(R.export_transparent_becomes)) { Options(host.backgrounds(kind: kind)) } }
            RangeField(name: x.exportName, kind: kind)
        }
        .animation(.enter, value: s.image)
    }
}

private struct BundlePage: View {
    let settings: AppSettings
    let host: ExportHost
    let x: ExportSession
    let group: Bool
    let back: () -> Void

    var body: some View {
        let share = host.share != nil, details = x.ui.community
        SubPage(title: tr(share ? R.preset_share : R.project_bundle), closing: share, host: host, back: back, bottom: { ExportButton(x: x, group: group) }) {
            if !share {
                Field(tr(R.project_bundle)) {
                    Options([false, true].map { on in ExportOption(label: tr(on ? R.bundle_community : R.project_bundle), on: (details != nil) == on, enabled: true, risky: false) { host.community(on: on) } })
                    Hint(tr(details == nil ? R.one_absproj_package_with_the_project : R.bundle_community_note).replacingOccurrences(of: "Documents/AbsentMotion", with: "AbsentMotion/Exports"))
                }
            }
            if let details { CommunityFields(host: host, x: x, details: details) }
            Field(tr(R.bundle_save_in)) { SaveInField(settings: settings) }
            let count = host.effectCount(scene: x.scene)
            if count > 0 { SwitchLine(text: tr(R.bundle_include_added_effects, count), on: x.ui.includeAddedEffects) { x.ui.includeAddedEffects = $0 } }
        }
        .animation(.enter, value: details == nil)
    }
}

private struct CommunityFields: View {
    let host: ExportHost
    let x: ExportSession
    let details: CommunityDetails
    @State private var custom = ""
    @State private var picking = false
    @State private var rules = false
    @State private var bytes: Int64 = 0

    var body: some View {
        if host.share != nil { PlaceholderField(host: host, scene: x.scene) } else { thumbnail }
        Field(tr(R.community_title)) { TextBox(name: tr(R.community_title), value: details.title, limit: 80) { host.title(text: $0) } }
        Field(tr(R.community_description)) { TextBox(name: tr(R.community_description), value: details.description_, limit: 500, lines: 3) { host.about(text: $0) } }
        Field(tr(R.community_tags), "\(details.tags.count)/8") {
            FlowLayout { ForEach(host.tags(), id: \.self) { tag in Chip(tag, details.tags.contains(tag), enabled: details.tags.contains(tag) || details.tags.count < 8) { host.tag(tag: tag) } } }
        }
        Field(tr(R.community_tag_hint)) { TextBox(name: tr(R.community_tag_hint), value: custom, limit: 24, done: { if host.addTag(custom: custom) { custom = "" } }) { custom = $0 } }
        Field(tr(R.community_creator)) { TextBox(name: tr(R.community_creator), value: details.creator, limit: 60) { host.creator(text: $0) } }
        Field(tr(R.community_size), "\(host.bytesText(bytes: bytes)) / 20 MB") {
            if host.tooBig(bytes: bytes) { label(tr(R.community_too_big, host.bytesText(bytes: bytes)), 13, Am.HomeAccent).multilineTextAlignment(.leading) }
        }
        .task(id: "\(ObjectIdentifier(x.scene)) \(x.ui.includeAddedEffects)") { bytes = (try? await host.bundleBytes(scene: x.scene, effects: x.ui.includeAddedEffects))?.int64Value ?? 0 }
        VStack(alignment: .leading, spacing: 4) {
            Tick(on: details.confirmed, change: { host.confirmed(on: $0) }) { label(tr(R.community_confirm), 15, Am.Navy) }
            Tick(on: details.guidelinesConfirmed, change: { host.guidelines(on: $0) }) { Text(sentence).font(UiType.font(15)).foregroundStyle(Am.Navy).tint(Am.HomeAccent) }
                .environment(\.openURL, OpenURLAction { _ in rules = true; return .handled })
        }
        .layer(rules) { Page(tr(R.community_guidelines), closing: true, back: { rules = false }) { MarkdownBody(notes: host.rules()) } }
        .layer(picking) { ThumbnailPicker(host: host, scene: x.scene, details: details) { picking = false } }
    }

    private var sentence: AttributedString {
        let link = tr(R.community_guidelines_link)
        var out = AttributedString(tr(R.community_follows_guidelines, link))
        if let range = out.range(of: link) {
            out[range].link = URL(string: "absentmotion:guidelines")
            out[range].underlineStyle = .single
        }
        return out
    }

    private var thumbnail: some View {
        let w = CGFloat(max(x.scene.width, 1)), h = CGFloat(max(x.scene.height, 1))
        return Field(tr(R.community_thumbnail)) {
            ZStack {
                SceneStill(host: host, scene: x.scene, time: details.thumbMs)
                if w != h { SquareOver(width: x.scene.width, height: x.scene.height, square: { host.square() ?? ThumbSquare(left: 0, top: 0, side: 1) }, change: nil) }
            }
            .padding(12).aspectRatio(min(max(w / h, 0.5), 2), contentMode: .fit).wide().background(Am.Card, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
            BigButton(tr(R.community_choose_thumbnail)) { picking = true }
        }
    }
}

private struct Tick<Words: View>: View {
    let on: Bool
    let change: (Bool) -> Void
    @ViewBuilder let words: () -> Words

    var body: some View {
        HStack(spacing: 6) {
            Press(scale: 0.9, action: { Haptic.tap(); change(!on) }) { Image(systemName: on ? "checkmark.square.fill" : "square").font(.system(size: 22)).foregroundStyle(on ? Am.HomeAccent : Am.Navy).box(44) }
                .accessibilityAddTraits(on ? .isSelected : [])
            words().multilineTextAlignment(.leading).fixedSize(horizontal: false, vertical: true).wide(.leading).contentShape(Rectangle()).onTapGesture { Haptic.tap(); change(!on) }
        }
        .accessibilityElement(children: .combine)
    }
}

private struct SceneStill: View {
    let host: ExportHost
    let scene: AmApp.Scene
    let time: Int32
    @State private var picture: UIImage?

    var body: some View {
        ZStack { if let picture { Image(uiImage: picture).resizable().scaledToFit() } else { Color.clear } }
            .task(id: "\(ObjectIdentifier(scene)) \(time)") { picture = (try? await host.still(scene: scene, time: time)) ?? picture }
    }
}

private struct SquareOver: View {
    let width: Int32
    let height: Int32
    let square: () -> ThumbSquare
    let change: ((ThumbSquare) -> Void)?

    var body: some View {
        PadSurface(make: { SquarePad(density: $0, width: width, height: height, square: square, change: change) }).allowsHitTesting(change != nil)
            .accessibilityElement().accessibilityLabel(tr(R.a11y_crop_area)).environment(\.layoutDirection, .leftToRight)
    }
}

private struct ThumbnailPicker: View {
    let host: ExportHost
    let scene: AmApp.Scene
    let details: CommunityDetails
    let close: () -> Void

    var body: some View {
        Hosted(make: { ThumbnailHost(host: host, scene: scene, startMs: details.thumbMs, start: host.square() ?? ThumbSquare(left: 0, top: 0, side: 1)) }, start: { $0.start() }, stop: { $0.stop() }) { pick in
            GeometryReader { space in
                VStack(spacing: 0) {
                    HStack(spacing: 8) {
                        GlassButton(ChromeIcons.shared.Back, tr(R.export_back), action: close)
                        label(tr(R.community_thumbnail), 16, Am.OnDark).lineLimit(1).wide(.leading)
                        AccentPill(tr(R.community_confirm_thumbnail), enabled: pick.ready) { host.thumbnail(timeMs: pick.state.timeMs, square: pick.square); close() }.fixedSize()
                    }
                    .padding(.horizontal, 10).frame(height: 56)
                    ZStack {
                        Am.PreviewBg
                        if let picture = pick.picture { Image(uiImage: picture).resizable().scaledToFit().padding(10) }
                        if scene.width != scene.height { SquareOver(width: scene.width, height: scene.height, square: { pick.square }) { pick.square = $0 }.padding(10) }
                    }
                    HStack(spacing: 14) {
                        label(pick.clock, 14, Am.OnDark).monospacedDigit()
                        label(tr(R.community_picker_hint), 12, Am.OnDark.opacity(0.7)).lineLimit(2).multilineTextAlignment(.leading).wide(.leading)
                    }
                    .padding(.horizontal, 14).frame(height: 46)
                    Timeline(state: pick.state).frame(height: min(280, space.size.height * 0.45)).background(Am.TimelineBg)
                }
            }
            .background(Am.TopBar.ignoresSafeArea())
        }
        .background(Am.TopBar.ignoresSafeArea()).darkPage(!AmApp.Am.shared.editorIsLight)
    }
}

private struct PlaceholderField: View {
    let host: ExportHost
    let scene: AmApp.Scene
    @State private var picture: UIImage?

    var body: some View {
        Field(tr(R.preset_placeholder)) {
            ZStack { Checkers(); if let picture { Image(uiImage: picture).resizable().scaledToFit().padding(10) } }
                .frame(height: 200).wide().rounded(14)
                .task(id: ObjectIdentifier(scene)) { picture = (try? await host.presetStill(scene: scene)) ?? picture }
            ForEach(Array(host.placeholders().enumerated()), id: \.offset) { _, o in
                HStack(spacing: 0) {
                    PrefRadio(text: o.label, on: o.on) { o.pick() }
                    if o.on, host.randomPlaceholder, o.label == tr(R.preset_placeholder_random) { AccentPill(tr(R.preset_shuffle), primary: false, ink: Am.Navy) { host.shuffle() }.padding(.trailing, 4) }
                }
                .frame(minHeight: 52).background(Am.Card, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
            }
            Hint(tr(R.preset_placeholder_note))
        }
    }
}

private struct Checkers: View {
    var body: some View {
        Canvas { context, size in
            context.fill(Path(CGRect(origin: .zero, size: size)), with: .color(Color(white: 0.8)))
            var dark = Path()
            for row in 0...Int(size.height / 8) { for column in 0...Int(size.width / 8) where (row + column) % 2 == 0 { dark.addRect(CGRect(x: CGFloat(column) * 8, y: CGFloat(row) * 8, width: 8, height: 8)) } }
            context.fill(dark, with: .color(Color(white: 0.62)))
        }
        .accessibilityHidden(true)
    }
}

private struct RunningPanel: View {
    let host: ExportHost
    let run: PhaseRunning
    let note: String?

    var body: some View {
        let part = CGFloat(min(max(run.progress, 0), 1))
        ZStack {
            Rectangle().fill(.regularMaterial).overlay(Color.black.opacity(0.45)).environment(\.colorScheme, .dark).ignoresSafeArea()
            VStack(spacing: 0) {
                label(tr(run.title), 18, Am.OnScrim).multilineTextAlignment(.center).padding(.bottom, 15)
                Capsule().fill(Am.OnScrim.opacity(0.2)).overlay(alignment: .leading) { Capsule().fill(Am.OnScrimAccent).frame(width: 220 * part) }.clipShape(Capsule()).frame(width: 220, height: 7).padding(.bottom, 6)
                TimelineView(.periodic(from: .now, by: 0.5)) { _ in
                    HStack { label("\(Int(part * 100))%", 13, Am.OnScrim).monospacedDigit(); Spacer(); label(host.left(run: run), 13, Am.OnScrim).monospacedDigit() }.frame(width: 220)
                }
                Group {
                    if let heat = host.heat() { label(heat, 21, Am.OnScrimAccent, .bold).lineLimit(3) } else if let note { label(note, 15, Am.OnScrim).lineLimit(4) } else { Color.clear }
                }
                .multilineTextAlignment(.center).padding(.top, 16).frame(width: 300, height: 100, alignment: .top)
                AccentPill(tr(R.cancel), primary: false) { run.job.cancel(cause: nil) }
            }
            label(tr(host.runs(kind: run.kind) ? R.export_running_leave : R.keep_absentmotion_open_and_your_screen), 12, Am.OnScrim).multilineTextAlignment(.center).padding(30).fill(.bottom)
        }
        .contentShape(Rectangle()).accessibilityAddTraits(.isModal)
    }
}

private struct DonePage: View {
    let host: ExportHost
    let x: ExportSession
    let done: PhaseDone
    @Environment(\.verticalSizeClass) private var tall

    var body: some View {
        let waiting = done.staged != nil && !done.saved
        VStack(spacing: 0) {
            VStack(spacing: 4) {
                label(tr(waiting ? R.export_ready : R.saved_to_storage), 17, Am.OnDone, .bold).accessibilityAddTraits(.isHeader)
                if !waiting { label(done.result.where, 13, Am.OnDone.opacity(0.7)).multilineTextAlignment(.center) }
                if let problem = host.problem(done: done) { label(problem, 13, Am.OnDoneAccent).lineLimit(3).multilineTextAlignment(.center) }
                if host.unchecked(done: done) { label(tr(R.export_checked_unavailable), 13, Am.OnDone.opacity(0.7)).lineLimit(3).multilineTextAlignment(.center) }
            }
            .padding(.horizontal, 20).padding(.vertical, 14).wide()
            ResultPreview(done.kind, done.result.uris).fill().background(Am.Scrim)
            let row = tall == .compact ? AnyLayout(HStackLayout(spacing: 12)) : AnyLayout(VStackLayout(spacing: 12))
            row {
                pill(tr(ExportDoneKt.shareLabel(kind: done.kind)), ExportIcons.shared.Share, primary: true) { host.shareResult(done: done) }
                pill(tr(R.ok), nil, primary: false) { x.ui.phase = PhaseIdle.shared }
            }
            .padding(20)
        }
        .background(Am.DoneBg.ignoresSafeArea()).modifier(SwipeBack { x.ui.phase = PhaseIdle.shared })
    }

    private func pill(_ text: String, _ icon: ImageVector?, primary: Bool, action: @escaping () -> Void) -> some View {
        Press(text, scale: 0.97, action: action) {
            HStack(spacing: 10) {
                if let icon { Icon(icon, 20, primary ? Am.OnAccent : Am.OnDone) }
                label(text, 17, primary ? Am.OnAccent : Am.OnDone, .medium).lineLimit(1).minimumScaleFactor(0.65)
            }
            .padding(.horizontal, 12).frame(maxWidth: .infinity, minHeight: 54).glass(Capsule(), tint: primary ? Am.Accent : nil, interactive: true)
        }
    }
}
