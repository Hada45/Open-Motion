import AmApp
import AVFoundation
import SwiftUI

@Observable private final class ReviewPlayer {
    var ready = false
    var playing = false
    var failed = false
    var position: Int64 = 0
    var duration: Int64 = 0
    private var player: AVAudioPlayer?
    private var timer: Timer?
    private var resume = false

    func load(_ path: String) {
        stop()
        do {
            try AVAudioSession.sharedInstance().setCategory(.playback)
            let made = try AVAudioPlayer(contentsOf: URL(fileURLWithPath: path))
            made.prepareToPlay()
            player = made
            duration = Int64(made.duration * 1000)
            ready = true
            failed = false
        } catch { failed = true }
    }

    func toggle() {
        guard let player, ready else { return }
        if playing { pause(); return }
        if duration > 0, position >= duration { position = 0 }
        player.currentTime = Double(position) / 1000
        if player.play() {
            playing = true
            timer = Timer.scheduledTimer(withTimeInterval: 0.05, repeats: true) { [weak self] _ in self?.tick() }
        } else { failed = true }
    }

    private func tick() {
        guard let player else { return }
        if !player.isPlaying { playing = false; position = 0; timer?.invalidate(); timer = nil; return }
        position = min(Int64(player.currentTime * 1000), duration)
    }

    private func pause() {
        player?.pause()
        playing = false
        timer?.invalidate()
        timer = nil
    }

    func seek(_ fraction: Float) {
        guard ready, duration > 0 else { return }
        if playing { pause(); resume = true }
        position = Int64(Double(fraction) * Double(duration))
        player?.currentTime = Double(position) / 1000
    }

    func finish() {
        if resume { resume = false; toggle() }
    }

    func stop() {
        timer?.invalidate()
        timer = nil
        player?.stop()
        player = nil
        ready = false
        playing = false
        failed = false
        position = 0
        duration = 0
        resume = false
    }
}

private struct RecordMeter: UIViewRepresentable {
    let host: RecordHost

    func makeUIView(context: Context) -> DrawnView {
        let view = DrawnView()
        view.isUserInteractionEnabled = false
        view.paint = { [host] in host.drawLevels(width: $0.width, height: $0.height) }
        return view
    }

    func updateUIView(_ view: DrawnView, context: Context) {}
}

struct RecordSheet: View {
    let state: EditorState
    let close: () -> Void
    @Environment(\.editorScope) private var scope

    var body: some View {
        if let scope {
            Hosted(make: { RecordHost(state: state, scope: scope, close: close) }, start: { $0.start() }, stop: { $0.stop() }) { host in
                Sheet(state: state, host: host)
            }
        }
    }
}

private struct Sheet: View {
    let state: EditorState
    let host: RecordHost
    @State private var review = ReviewPlayer()
    @Environment(\.scenePhase) private var scenePhase

    var body: some View {
        let phase = host.phase, recording = phase == .starting || phase == .recording
        MediaSheet(close: dismiss, clear: host.playAlong && host.live != nil) {
            VStack(spacing: 12) {
                HStack {
                    label(tr(R.audio_record), 17, Am.OnDark, .bold).frame(maxWidth: .infinity, alignment: .leading)
                    BarButton(ChromeIcons.shared.Close, tr(R.action_close), width: 40, height: 40, action: dismiss)
                }
                .frame(height: 48)
                if !host.allowed {
                    label(tr(R.audio_record_permission), 15, Am.OnDark).frame(maxWidth: .infinity, alignment: .leading)
                    MediaAction(text: tr(host.blocked ? R.camera_open_settings : R.sounds_permission_allow), primary: true) { host.ask() }
                } else {
                    let inReview = phase == .stopping || phase == .review || phase == .saving
                    label(clock(phase == .review || phase == .saving ? review.position : host.elapsed), 24, host.paused ? Am.OnDarkDim : Am.OnDark).monospacedDigit().animation(.fast, value: host.paused)
                    ZStack {
                        if inReview {
                            let enabled = phase == .review && review.duration > 0 && !review.failed
                            GeometryReader { space in
                                Drawing { $0.drawTakeSeek(fraction: review.duration > 0 ? Float(review.position) / Float(review.duration) : 0, enabled: enabled, trackColor: AmApp.Am.shared.Deepest, fillColor: AmApp.Am.shared.Accent) }
                                    .contentShape(Rectangle())
                                    .gesture(DragGesture(minimumDistance: 0).onChanged { g in if enabled { review.seek(RecordSheetKt.takeFraction(x: Float(g.location.x), width: Float(space.size.width), pad: 6)) } }.onEnded { _ in review.finish() })
                            }
                            .environment(\.layoutDirection, .leftToRight)
                        } else {
                            RecordMeter(host: host).frame(height: 6).background(Am.Deepest).rounded(3)
                        }
                    }
                    .frame(height: 28)
                    controls(phase: phase, recording: recording, inReview: inReview).frame(height: 76)
                    SwitchRow(tr(R.audio_record_play), host.playAlong, home: false) { host.setPlayAlong(on: $0) }.dimmed(phase != .ready)
                    label(host.failed ? tr(R.audio_record_failed) : "", 13, Am.Warning).frame(height: 20)
                }
            }
            .padding(.bottom, 16)
        }
        .onChange(of: phase == .review, initial: true) { _, reviewing in
            if reviewing, let path = host.reviewPath { review.load(path); host.learnDuration(ms: review.duration) } else { review.stop() }
        }
        .onChange(of: scenePhase) { _, now in
            if now == .active { host.refresh() }
            if now == .background { holdTake() }
        }
        .onReceive(NotificationCenter.default.publisher(for: AVAudioSession.interruptionNotification)) { note in
            if note.userInfo?[AVAudioSessionInterruptionTypeKey] as? UInt == AVAudioSession.InterruptionType.began.rawValue { holdTake() }
        }
        .onChange(of: host.live != nil, initial: true) { _, on in UIApplication.shared.isIdleTimerDisabled = on }
        .onChange(of: state.playing) { _, _ in DispatchQueue.main.async { if host.live != nil { UIApplication.shared.isIdleTimerDisabled = true } } }
        .onDisappear {
            review.stop()
            UIApplication.shared.isIdleTimerDisabled = false
        }
    }

    private func holdTake() {
        if host.phase == .recording && !host.paused { host.togglePause() }
    }

    private func dismiss() {
        if host.phase == .saving { return }
        review.stop()
        host.dismiss()
    }

    @ViewBuilder private func controls(phase: TakePhase, recording: Bool, inReview: Bool) -> some View {
        HStack(spacing: 28) {
            if inReview {
                RoundButton(icon: PanelIcons.shared.TabRotate, name: tr(R.audio_record_retake), enabled: phase == .review) { review.stop(); host.retake() }
                RoundButton(icon: review.playing ? ChromeIcons.shared.Pause : ChromeIcons.shared.Play, name: tr(review.playing ? R.export_pause : R.export_play), enabled: phase == .review && host.reviewPath != nil && !review.failed) { review.toggle() }
                RoundButton(icon: PanelIcons.shared.Check, name: tr(R.palette_use), enabled: phase == .review && !state.addingMedia, busy: phase == .stopping || phase == .saving, fill: Am.Accent, tint: Am.OnAccent) {
                    review.stop()
                    host.use()
                }
            } else {
                RoundButton(icon: PanelIcons.shared.TabRotate, name: tr(R.audio_record_retake), enabled: recording) { host.retake() }.opacity(recording ? 1 : 0).scaleEffect(recording ? 1 : 0.8).allowsHitTesting(recording)
                Press(tr(recording ? R.stop : R.camera_start_recording), enabled: phase == .ready || phase == .recording, scale: 0.96, action: { host.toggleRecord() }) {
                    RoundedRectangle(cornerRadius: recording ? 5 : 30, style: .continuous).fill(Color(argb: Int32(bitPattern: 0xFFE53935))).box(recording ? 26 : 60).fill()
                        .padding(8).box(76).overlay(Circle().strokeBorder(Am.OnDark, lineWidth: 4))
                }
                .animation(.fast, value: recording)
                RoundButton(icon: host.paused ? ChromeIcons.shared.Play : ChromeIcons.shared.Pause, name: tr(host.paused ? R.camera_resume_recording : R.camera_pause_recording), enabled: phase == .recording) { host.togglePause() }
                    .opacity(recording ? 1 : 0).scaleEffect(recording ? 1 : 0.8).allowsHitTesting(recording)
            }
        }
        .animation(.fast, value: recording)
    }
}

private struct RoundButton: View {
    let icon: ImageVector
    let name: String
    var enabled = true
    var busy = false
    var fill = Am.Button
    var tint = Am.OnDark
    let action: () -> Void

    var body: some View {
        Press(name, enabled: enabled && !busy, scale: 0.96, action: action) {
            ZStack {
                if busy { Spinner(size: 22, color: tint) } else { Icon(icon, 24, tint) }
            }
            .box(56).background(fill, in: Circle())
        }
        .dimmed(!enabled && !busy).accessibilityLabel(name)
    }
}
