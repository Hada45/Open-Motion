import AmApp
import SwiftUI

private let levels: [(CompressLevel, Int32, Int32)] = [
    (.low, R.compress_level_low, R.compress_level_low_about),
    (.medium, R.compress_level_medium, R.compress_level_medium_about),
    (.high, R.compress_level_high, R.compress_level_high_about),
    (.discord, R.compress_level_discord, R.compress_level_discord_about),
    (.custom, R.compress_level_custom, R.compress_level_custom_about),
]

private let discordNames = [R.compress_discord_free, R.compress_discord_basic, R.compress_discord_nitro]

struct CompressScreen: View {
    var from: Uri?
    let close: () -> Void

    var body: some View { ToolHolder { work in CompressBody(work: work, from: from, close: close) } }
}

private struct CompressBody: View {
    let work: ToolWork
    let from: Uri?
    let close: () -> Void
    @State private var picked: PickedMedia?
    @State private var unreadable = false
    @State private var level = CompressLevel.medium
    @State private var discord = DiscordLimit.free
    @State private var custom = ToolScreensHostKt.defaultCustom()
    @State private var run = CompressRun()
    @State private var reporting: String?
    @Environment(\.addToProject) private var add

    var body: some View {
        let source = picked?.source
        let video = source.flatMap { $0.video ? CompressPlanKt.planVideo(src: $0, level: level, custom: custom, discord: discord) : nil }
        let picture = source.flatMap { $0.video ? nil : CompressPlanKt.planPicture(level: level, custom: custom, discord: discord) }
        let estimate: Int64? = {
            guard let source else { return nil }
            if let video { return video.fits ? CompressPlanKt.estimateVideo(job: video, durationUs: source.durationUs) : nil }
            if let picture { return CompressPlanKt.estimatePicture(job: picture, width: source.width, height: source.height, memoryLimit: CompressorKt.memorySide()) }
            return nil
        }()
        let running = work.running
        ToolSheet(tr(R.tools_compress), back: { if running { work.cancel() } else { close() } }, bottom: {
            CompressBar(work: work, run: run, picked: picked, estimate: estimate, limit: video?.limitBytes ?? picture?.limitBytes ?? 0, tooLong: video.map { !$0.fits } ?? false, start: { start(video, picture) }, report: { reporting = $0 })
        }, side: {
            side(running, source)
        }, content: {
            Color.clear.frame(height: 20)
            PickCard(picked: picked, unreadable: unreadable, enabled: !running) { choose() }
            if let done = work.step as? ToolStepDone, let picked { CompressResult(result: done.result, original: picked.uri) }
        })
        .task(id: from?.description()) { await initial() }
        .layer(reporting) { text in ReportDialog(kind: text) { reporting = nil } }
    }

    @ViewBuilder private func side(_ running: Bool, _ source: CompressSource?) -> some View {
        sectionTitle(tr(R.compress_how_small))
        ForEach(levels, id: \.0) { value, title, about in
            ToolChoiceRow(title: tr(title), about: tr(about), selected: level == value, enabled: !running) { work.change { level = value } }
        }
        if level == .discord {
            Color.clear.frame(height: 4)
            Chips(discordNames.map { tr($0) }, Int(discord.ordinal), enabled: !running) { i in work.change { discord = DiscordLimit.entries[i] } }
        }
        if level == .custom { CustomPanel(video: source?.video != false, custom: custom, enabled: !running) { next in work.change { custom = next } } }
        Color.clear.frame(height: 24)
    }

    private func initial() async {
        guard let from else { return }
        picked = try? await CompressorKt.readPicked(context: Droid.context, uri: from)
        unreadable = picked == nil
    }

    private func choose() {
        IosPick.shared.media(kind: 0, multiple: false) { uris in
            guard let uri = uris.first else { return }
            Task {
                work.cancel()
                work.reset()
                picked = try? await CompressorKt.readPicked(context: Droid.context, uri: uri)
                unreadable = picked == nil
            }
        }
    }

    private func start(_ video: VideoJob?, _ picture: PictureJob?) {
        guard !work.running, let picked else { return }
        ToolScreensHostKt.startCompress(work: work, run: run, media: picked, video: video, picture: picture)
    }
}

private struct CompressBar: View {
    let work: ToolWork
    let run: CompressRun
    let picked: PickedMedia?
    let estimate: Int64?
    let limit: Int64
    let tooLong: Bool
    let start: () -> Void
    let report: (String) -> Void
    @Environment(\.addToProject) private var add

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
    }

    @ViewBuilder private func status(_ step: any ToolStep) -> some View {
        if let step = step as? ToolStepRunning {
            ToolProgress(work: work, text: tr(run.retry ? R.compress_retrying : R.compress_running, Int32(step.percent)), percent: Int(step.percent))
        } else if let done = step as? ToolStepDone {
            let change = CompressorKt.sizeChange(before: picked?.source.bytes ?? 0, after: done.bytes)
            BarText((change.second?.intValue ?? 0) > 0 ? tr(R.compress_done, change.first, (change.second?.intValue ?? 0)) : tr(R.compress_not_smaller, change.first), Am.Navy)
        } else if let failed = step as? ToolStepFailed {
            BarText(tr(R.compress_failed, failed.message), Am.Accent)
        } else if let picked {
            if tooLong {
                BarText(tr(R.compress_too_long, CompressorKt.limitText(bytes: limit)), Am.Accent)
            } else if let estimate {
                let now = ExportOptionsKt.formatBytes(bytes: picked.source.bytes)
                let main = limit > 0 && limit <= estimate ? tr(R.compress_estimate_limit, ExportOptionsKt.formatBytes(bytes: estimate), now) : tr(R.compress_estimate, ExportOptionsKt.formatBytes(bytes: estimate), now)
                BarText(Double(estimate) >= Double(picked.source.bytes) * 0.85 ? main + "\n" + tr(R.compress_already_small) : main, Am.Navy)
            }
        } else {
            BarText(tr(R.compress_choose_first), Am.HomeDim)
        }
    }

    @ViewBuilder private func buttons(_ step: any ToolStep) -> some View {
        if step is ToolStepRunning {
            BigButton(tr(R.cancel), primary: false) { work.cancel() }
        } else if let done = step as? ToolStepDone {
            if let add { BigButton(tr(R.tools_add_to_project), icon: HomeIcons.shared.Plus) { add([Uri.companion.fromFile(file: done.result.file)]) } }
            BigButton(tr(done.saved ? R.compress_saved : R.compress_save), icon: HomeIcons.shared.Download, enabled: !done.saved) { work.save(done: done) }
            if add == nil { BigButton(tr(R.compress_share), icon: ExportIcons.shared.Share, primary: false) { work.share(done: done) } }
        } else if let failed = step as? ToolStepFailed {
            BigButton(tr(R.compress_start), icon: HomeIcons.shared.Compress, enabled: picked != nil && estimate != nil, action: start)
            BigButton(tr(R.report_button), primary: false) { report(tr(R.compress_failed, failed.message)) }
        } else {
            BigButton(tr(R.compress_start), icon: HomeIcons.shared.Compress, enabled: picked != nil && estimate != nil, action: start)
        }
    }
}

private struct CompressResult: View {
    let result: Compressed
    let original: Uri
    @State private var before = false
    @State private var full = false

    var body: some View {
        let kind: ExportKind = result.video ? .video : .frame
        let shown = before ? original : Uri.companion.fromFile(file: result.file)
        sectionTitle(tr(R.compress_result))
        Chips([tr(R.compress_after), tr(R.compress_before)], before ? 1 : 0) { before = $0 == 1 }
        Color.clear.frame(height: 8)
        ZStack(alignment: .topTrailing) {
            if !full { ResultPreview(kind, [shown], onTap: { full = true }).id(before) }
            Press(tr(R.compress_full_screen), action: { full = true }) {
                Icon(ChromeIcons.shared.Fullscreen, 20, .white).box(40).background(Color.black.opacity(0.55), in: Circle())
            }
            .padding(10)
        }
        .frame(height: 320).wide().background(Am.Scrim).rounded(12)
        .id(result.file.path)
        .layer(full) { fullScreen(kind, shown) }
    }

    private func fullScreen(_ kind: ExportKind, _ shown: Uri) -> some View {
        VStack(spacing: 0) {
            HStack(spacing: 8) {
                ForEach(Array([R.compress_after, R.compress_before].enumerated()), id: \.offset) { i, name in
                    let chosen = (i == 1) == before
                    Press(scale: 0.96, action: { before = i == 1 }) {
                        label(tr(name), 16, chosen ? Am.OnAccent : .white, .bold).lineLimit(1).padding(.horizontal, 20).frame(height: 40)
                            .background(chosen ? Am.Accent : Color.white.opacity(0.14), in: Capsule())
                    }
                    .accessibilityAddTraits(chosen ? .isSelected : [])
                }
                Spacer(minLength: 0)
                Press(tr(R.action_close), action: { full = false }) { Icon(ChromeIcons.shared.Close, 26, .white).box(48) }
            }
            .padding(.horizontal, 12).frame(height: 64)
            ResultPreview(kind, [shown], large: true).id(before).fill()
        }
        .background(Color.black.ignoresSafeArea())
    }
}

private struct CustomPanel: View {
    let video: Bool
    let custom: CustomChoice
    let enabled: Bool
    let change: (CustomChoice) -> Void
    @State private var text = ""
    @FocusState private var typing: Bool

    var body: some View {
        let original = tr(R.compress_original)
        let sides = (video ? CompressPlanKt.CustomVideoSides : CompressPlanKt.CustomPictureSides).map(\.intValue)
        let rates = CompressPlanKt.CustomFrameRates.map(\.intValue)
        let kbps = CompressPlanKt.SoundKbps.map(\.int32Value)
        ToolLabel(tr(R.compress_size))
        Chips(sides.map { $0 == 0 ? original : video ? "\($0)p" : "\($0) px" }, Int(custom.size), enabled: enabled) { change(copy(size: Int32($0))) }
        ToolLabel(tr(R.compress_quality))
        Chips([R.compress_quality_best, R.compress_quality_good, R.compress_quality_small, R.compress_quality_smallest].map { tr($0) }, custom.bySize ? -1 : Int(custom.quality), enabled: enabled) { change(copy(quality: Int32($0), bySize: false)) }
        Color.clear.frame(height: 8)
        HStack(spacing: 10) {
            Chip(tr(R.compress_aim_size), custom.bySize, enabled: enabled) { change(copy(bySize: true)) }
            targetField(enabled && custom.bySize)
        }
        if video {
            ToolLabel(tr(R.compress_frame_rate))
            Chips(rates.map { $0 == 0 ? original : "\($0)" }, rates.firstIndex(of: Int(custom.fps)) ?? -1, enabled: enabled) { change(copy(fps: Int32(rates[$0]))) }
            ToolLabel(tr(R.compress_sound))
            Chips([R.compress_sound_off, R.compress_quality_small, R.compress_quality_good, R.compress_quality_best].map { tr($0) }, custom.sound ? (kbps.firstIndex(of: custom.soundKbps) ?? -1) + 1 : 0, enabled: enabled) { i in
                change(i == 0 ? copy(sound: false) : copy(sound: true, soundKbps: kbps[i - 1]))
            }
        } else {
            ToolLabel(tr(R.compress_format))
            Chips(["JPEG", "WebP"], custom.webp ? 1 : 0, enabled: enabled) { change(copy(webp: $0 == 1)) }
        }
    }

    private func targetField(_ on: Bool) -> some View {
        HStack(spacing: 0) {
            TextField("", text: Binding(get: { text.isEmpty && !typing ? "\(custom.targetMb)" : text }, set: { typed in
                text = String(typed.filter(\.isNumber).prefix(4))
                change(copy(targetMb: Int32(text) ?? 0))
            }))
            .font(UiType.font(16)).foregroundStyle(Am.HomeInk).tint(Am.Accent).keyboardType(.numberPad).focused($typing).disabled(!on)
            label(tr(R.compress_megabytes), 15, Am.HomeDim)
        }
        .padding(.horizontal, 14).frame(width: 116, height: 42).background(Am.Card, in: RoundedRectangle(cornerRadius: 14, style: .continuous)).opacity(on ? 1 : 0.5)
        .overlay { if on && !typing { Color.clear.contentShape(Rectangle()).twoTaps { text = "\(custom.targetMb)"; typing = true } } }
    }

    private func copy(size: Int32? = nil, quality: Int32? = nil, bySize: Bool? = nil, targetMb: Int32? = nil, fps: Int32? = nil, sound: Bool? = nil, soundKbps: Int32? = nil, webp: Bool? = nil) -> CustomChoice {
        custom.doCopy(size: size ?? custom.size, quality: quality ?? custom.quality, bySize: bySize ?? custom.bySize, targetMb: targetMb ?? custom.targetMb, fps: fps ?? custom.fps, sound: sound ?? custom.sound, soundKbps: soundKbps ?? custom.soundKbps, webp: webp ?? custom.webp)
    }
}
