import AVFoundation
import AmApp
import ImageIO
import SwiftUI

struct ResultPreview: View {
    let kind: ExportKind
    let uris: [Uri]
    var large = false
    var window: KotlinIntRange?
    var onTap: (() -> Void)?

    init(_ kind: ExportKind, _ uris: [Uri], large: Bool = false, window: KotlinIntRange? = nil, onTap: (() -> Void)? = nil) {
        self.kind = kind
        self.uris = uris
        self.large = large
        self.window = window
        self.onTap = onTap
    }

    var body: some View {
        if let first = uris.first {
            switch kind {
            case .video: FoundFile(uri: first) { ClipPane(url: $0, uri: first, large: large, window: window.map { $0.first...max($0.first, $0.last) }, onTap: onTap) }
            case .gif: FoundFile(uri: first) { GifPicture(url: $0) }
            case .frame, .frameas: StillPane(uri: first)
            case .sequence: SequencePane(uris: uris)
            default: FilePane(uri: first)
            }
        }
    }
}

struct FoundFile<Inside: View>: View {
    let uri: Uri
    @ViewBuilder let inside: (URL) -> Inside
    @State private var url: URL?

    var body: some View {
        ZStack { if let url { inside(url) } else { Color.clear } }
            .task(id: "\(uri)") {
                url = nil
                url = (try? await ExportHostKt.resultPath(uri: uri)).map { URL(fileURLWithPath: $0) }
            }
    }
}

private struct StillPane: View {
    let uri: Uri
    @State private var picture: UIImage?

    var body: some View {
        ZStack { if let picture { Image(uiImage: picture).resizable().scaledToFit().transition(.opacity) } }
            .fill().task(id: "\(uri)") {
                let made = try? await ExportHostKt.resultPicture(uri: uri)
                withAnimation(.enter) { picture = made }
            }
    }
}

private struct SequencePane: View {
    let uris: [Uri]
    @State private var index = 0

    var body: some View {
        VStack(spacing: 0) {
            StillPane(uri: uris[min(index, uris.count - 1)])
            HStack(spacing: 0) {
                Press(tr(R.export_previous), enabled: index > 0, action: { index -= 1 }) { Icon(ExportIcons.shared.Prev, 19, Am.OnScrim).box(62) }
                label("\(index + 1) / \(uris.count)", 13, Am.OnScrim).monospacedDigit().wide()
                Press(tr(R.export_next), enabled: index < uris.count - 1, action: { index += 1 }) { Icon(ExportIcons.shared.Next, 19, Am.OnScrim).box(62) }
            }
            .frame(height: 62)
        }
    }
}

private struct FilePane: View {
    let uri: Uri
    @State private var name = ""

    var body: some View {
        VStack(spacing: 14) {
            Icon(ExportIcons.shared.File, 72, Am.OnScrim)
            label(name, 15, Am.OnScrim).multilineTextAlignment(.center).lineLimit(3)
        }
        .padding(.horizontal, 30).fill()
        .task(id: "\(uri)") { name = (try? await ExportHostKt.resultName(uri: uri)) ?? "" }
    }
}

private struct GifPicture: UIViewRepresentable {
    let url: URL

    final class Host: UIImageView {
        var stopped = false
    }

    func makeUIView(context: Context) -> Host {
        let view = Host()
        view.contentMode = .scaleAspectFit
        view.setContentCompressionResistancePriority(.defaultLow, for: .horizontal)
        view.setContentCompressionResistancePriority(.defaultLow, for: .vertical)
        CGAnimateImageAtURLWithBlock(url as CFURL, nil) { [weak view] _, frame, stop in
            guard let view, !view.stopped else { stop.pointee = true; return }
            view.image = UIImage(cgImage: frame)
        }
        return view
    }

    func updateUIView(_ view: Host, context: Context) {}
    static func dismantleUIView(_ view: Host, coordinator: ()) { view.stopped = true }
}

final class ClipPlayer: ObservableObject {
    @Published var ready = false
    @Published var playing = false
    @Published var position = 0.0
    @Published var duration = 0.0
    @Published var failed = false
    let player = AVPlayer()
    private let url: URL
    private let from: Double
    private let to: Double?
    private var tick: Any?
    private var watched: [NSObjectProtocol] = []
    private var status: NSKeyValueObservation?
    private var tries = 0

    init(url: URL, window: ClosedRange<Int32>?) {
        self.url = url
        from = Double(window?.lowerBound ?? 0) / 1000
        to = window.map { Double($0.upperBound) / 1000 }
        player.isMuted = false
        load()
        watched = [
            NotificationCenter.default.addObserver(forName: .AVPlayerItemDidPlayToEndTime, object: nil, queue: .main) { [weak self] note in
                if let self, note.object as? AVPlayerItem === player.currentItem { rewind() }
            },
            NotificationCenter.default.addObserver(forName: UIApplication.willResignActiveNotification, object: nil, queue: .main) { [weak self] _ in self?.pause() },
        ]
    }

    private func load() {
        let item = AVPlayerItem(url: url)
        status = item.observe(\.status, options: [.new]) { [weak self] item, _ in DispatchQueue.main.async { self?.loaded(item) } }
        player.replaceCurrentItem(with: item)
    }

    private func loaded(_ item: AVPlayerItem) {
        if item.status == .failed {
            ready = false
            playing = false
            tries += 1
            if tries == 1 { DispatchQueue.main.asyncAfter(deadline: .now() + 1) { [weak self] in self?.load() } } else { failed = true }
            return
        }
        guard item.status == .readyToPlay else { return }
        let total = item.duration.seconds.isFinite ? item.duration.seconds : 0
        duration = max((to.map { min($0, total) } ?? total) - from, 0.001)
        jump(0)
        ready = true
        failed = false
    }

    private func jump(_ at: Double) { player.seek(to: CMTime(seconds: max(from + at, 0.001), preferredTimescale: 600), toleranceBefore: .zero, toleranceAfter: .zero) }

    private func rewind() {
        pause()
        position = 0
        jump(0)
    }

    private func pause() {
        player.pause()
        playing = false
        if let tick { player.removeTimeObserver(tick) }
        tick = nil
    }

    func toggle() {
        if failed { failed = false; load(); return }
        guard ready else { return }
        if playing { pause(); return }
        player.play()
        playing = true
        tick = player.addPeriodicTimeObserver(forInterval: CMTime(seconds: 0.05, preferredTimescale: 600), queue: .main) { [weak self] time in
            guard let self, playing else { return }
            position = max(time.seconds - from, 0)
            if to != nil, position >= duration { rewind() }
        }
    }

    func seek(_ fraction: Double) {
        guard ready else { return }
        position = fraction * duration
        jump(position)
    }

    func stop() {
        pause()
        status = nil
        watched.forEach(NotificationCenter.default.removeObserver)
        watched = []
        player.replaceCurrentItem(with: nil)
    }
}

struct PlayerLayer: UIViewRepresentable {
    let player: AVPlayer

    final class Host: UIView {
        override class var layerClass: AnyClass { AVPlayerLayer.self }
    }

    func makeUIView(context: Context) -> Host {
        let host = Host()
        (host.layer as? AVPlayerLayer)?.player = player
        (host.layer as? AVPlayerLayer)?.videoGravity = .resizeAspect
        return host
    }

    func updateUIView(_ view: Host, context: Context) {}
}

struct ClipPane: View {
    let url: URL
    var uri: Uri?
    var large = false
    var window: ClosedRange<Int32>?
    var onTap: (() -> Void)?
    @State private var clip: ClipPlayer?

    var body: some View {
        VStack(spacing: 0) { if let clip { Shown(clip: clip, uri: uri, large: large, onTap: onTap) } else { Color.clear } }
            .onAppear { if clip == nil { clip = ClipPlayer(url: url, window: window) } }
            .onDisappear { clip?.stop(); clip = nil }
    }

    private struct Shown: View {
        @ObservedObject var clip: ClipPlayer
        let uri: Uri?
        let large: Bool
        let onTap: (() -> Void)?

        var body: some View {
            ZStack {
                PlayerLayer(player: clip.player).opacity(clip.ready ? 1 : 0.01).animation(.enter, value: clip.ready)
                if clip.failed, let uri { FilePane(uri: uri) }
            }
            .fill().contentShape(Rectangle()).onTapGesture { if let onTap { onTap() } else { clip.toggle() } }
            bar
        }

        private var bar: some View {
            let tall: CGFloat = large ? 88 : 62, knob: CGFloat = large ? 20 : 14, thick: CGFloat = large ? 6 : 4
            return HStack(spacing: 0) {
                Press(tr(clip.playing ? R.export_pause : R.export_play), enabled: clip.ready || clip.failed, scale: 1, action: clip.toggle) {
                    Icon(clip.playing ? ExportIcons.shared.Pause : ExportIcons.shared.Play, large ? 38 : 24, Am.OnScrim).box(tall)
                }
                GeometryReader { space in
                    let at = clip.duration > 0 ? min(max(clip.position / clip.duration, 0), 1) : 0
                    let x = 8 + CGFloat(at) * (space.size.width - 16)
                    ZStack(alignment: .leading) {
                        Capsule().fill(Am.OnScrim.opacity(0.3)).frame(height: thick).padding(.horizontal, 8)
                        Capsule().fill(Am.OnScrimAccent).frame(width: max(x - 8, 0), height: thick).padding(.leading, 8)
                        Circle().fill(Am.OnScrimAccent).frame(width: knob, height: knob).offset(x: x - knob / 2)
                    }
                    .fill(.leading).contentShape(Rectangle())
                    .gesture(DragGesture(minimumDistance: 0).onChanged { g in clip.seek(Double(min(max((g.location.x - 8) / (space.size.width - 16), 0), 1))) })
                    .accessibilityElement().accessibilityLabel("\(clock(clip.position)) / \(clock(clip.duration))").accessibilityAdjustableAction { clip.seek(min(max(at + ($0 == .increment ? 0.05 : -0.05), 0), 1)) }
                }
                label("\(clock(clip.position)) / \(clock(clip.duration))", large ? 18 : 13, Am.OnScrim).monospacedDigit().lineLimit(1).minimumScaleFactor(0.8).multilineTextAlignment(.center).frame(width: large ? 132 : 92)
            }
            .frame(height: tall).dimmed(!(clip.ready || clip.failed)).environment(\.layoutDirection, .leftToRight)
        }

        private func clock(_ value: Double) -> String { String(format: "%d:%02d", Int(value) / 60, Int(value) % 60) }
    }
}
