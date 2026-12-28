import AmApp
import ImageIO
import os
import SwiftUI
import UIKit

private extension CGImage {
    var decoded: CGImage {
        let order = CGImageAlphaInfo.premultipliedFirst.rawValue | CGBitmapInfo.byteOrder32Little.rawValue
        guard let space = CGColorSpace(name: CGColorSpace.sRGB), let page = CGContext(data: nil, width: width, height: height, bitsPerComponent: 8, bytesPerRow: 0, space: space, bitmapInfo: order) else { return self }
        page.draw(self, in: CGRect(x: 0, y: 0, width: width, height: height))
        return page.makeImage() ?? self
    }
}

final class StillPicture {
    let image: CGImage
    init(_ image: CGImage) { self.image = image }
    var cost: Int { image.bytesPerRow * image.height }
}

final class MovingPicture {
    private static let room = OSAllocatedUnfairLock(initialState: 64 << 20)
    let source: CGImageSource
    let count: Int
    let ends: [Double]
    private let reserved: Int
    private var kept = [Int: CGImage]()
    private var keeps = true

    init?(_ source: CGImageSource) {
        let count = CGImageSourceGetCount(source)
        guard count > 1 else { return nil }
        var total = 0.0
        var ends = [Double]()
        for index in 0..<count {
            let properties = CGImageSourceCopyPropertiesAtIndex(source, index, nil) as? [CFString: Any]
            let web = properties?[kCGImagePropertyWebPDictionary] as? [CFString: Any]
            let gif = properties?[kCGImagePropertyGIFDictionary] as? [CFString: Any]
            let delay = (web?[kCGImagePropertyWebPUnclampedDelayTime] as? Double) ?? (web?[kCGImagePropertyWebPDelayTime] as? Double)
                ?? (gif?[kCGImagePropertyGIFUnclampedDelayTime] as? Double) ?? (gif?[kCGImagePropertyGIFDelayTime] as? Double) ?? 0.1
            total += max(delay, 0.02)
            ends.append(total)
        }
        self.source = source
        self.count = count
        self.ends = ends
        let first = CGImageSourceCopyPropertiesAtIndex(source, 0, nil) as? [CFString: Any]
        let width = first?[kCGImagePropertyPixelWidth] as? Int ?? 0, height = first?[kCGImagePropertyPixelHeight] as? Int ?? 0
        let size = count * width * height * 4
        reserved = Self.room.withLock { left in
            guard size > 0, size <= left else { return 0 }
            left -= size
            return size
        }
    }

    deinit { Self.room.withLock { $0 += reserved } }

    @MainActor func ready(_ index: Int) -> CGImage? { kept[index] }

    @MainActor func keep(_ image: CGImage, _ index: Int) { if keeps, reserved > 0 { kept[index] = image } }

    @MainActor func forget() { keeps = false; kept = [:] }

    var total: Double { ends.last ?? 1 }

    func index(at time: Double) -> Int {
        let wrapped = time.truncatingRemainder(dividingBy: total)
        var low = 0, high = count - 1
        while low < high {
            let mid = (low + high) / 2
            if ends[mid] > wrapped { high = mid } else { low = mid + 1 }
        }
        return low
    }

    func frame(_ index: Int) -> CGImage? { CGImageSourceCreateImageAtIndex(source, index, nil)?.decoded }
}

enum LoadedPicture {
    case still(CGImage)
    case moving(MovingPicture)
}

final class EffectPictures {
    static let shared = EffectPictures()
    private let stills = NSCache<NSString, StillPicture>()
    private let workers: OperationQueue = {
        let queue = OperationQueue()
        queue.maxConcurrentOperationCount = 3
        queue.qualityOfService = .userInitiated
        return queue
    }()

    private init() { stills.totalCostLimit = 8 << 20 }

    func cached(_ path: String?) -> CGImage? { path.flatMap { stills.object(forKey: $0 as NSString)?.image } }

    func run(_ work: @escaping () -> Void) { workers.addOperation(work) }

    func load(_ catalog: EffectCatalog, _ path: String?, keep: Bool, still: Bool) async -> LoadedPicture? {
        await withCheckedContinuation { continuation in
            workers.addOperation { [self] in
                continuation.resume(returning: decode(catalog, path, keep: keep, still: still))
            }
        }
    }

    private func decode(_ catalog: EffectCatalog, _ path: String?, keep: Bool, still: Bool) -> LoadedPicture? {
        guard let data = EffectBrowserHostKt.effectPictureData(catalog: catalog, path: path) as Data?,
              let source = CGImageSourceCreateWithData(data as CFData, nil) else { return nil }
        if !still, let moving = MovingPicture(source) { return .moving(moving) }
        guard let image = CGImageSourceCreateImageAtIndex(source, 0, nil)?.decoded else { return nil }
        if keep, let path { let held = StillPicture(image); stills.setObject(held, forKey: path as NSString, cost: held.cost) }
        return .still(image)
    }
}

final class FrameTicker {
    static let shared = FrameTicker()
    private let views = NSHashTable<PictureView>.weakObjects()
    private var link: CADisplayLink?

    private init() {
        NotificationCenter.default.addObserver(forName: UIApplication.didReceiveMemoryWarningNotification, object: nil, queue: .main) { [weak self] _ in
            MainActor.assumeIsolated { self?.views.allObjects.forEach { $0.forget() } }
        }
    }

    func add(_ view: PictureView) {
        views.add(view)
        guard link == nil else { return }
        let made = CADisplayLink(target: self, selector: #selector(tick))
        made.preferredFramesPerSecond = 30
        made.add(to: .main, forMode: .common)
        link = made
    }

    func remove(_ view: PictureView) {
        views.remove(view)
        if views.count == 0 { link?.invalidate(); link = nil }
    }

    @objc private func tick(_ link: CADisplayLink) {
        let now = link.targetTimestamp
        for view in views.allObjects { view.advance(now) }
        if views.count == 0 { self.link?.invalidate(); self.link = nil }
    }
}

final class PictureView: UIView {
    private var path: String?
    private var catalog: EffectCatalog?
    private var animate = true
    private var still = false
    private var keep = true
    private var token = 0
    private var moving: MovingPicture?
    private var started: CFTimeInterval?
    private var requested = -1
    private var pending = false

    override init(frame: CGRect) {
        super.init(frame: frame)
        layer.masksToBounds = true
        layer.contentsGravity = .resizeAspect
        isAccessibilityElement = false
    }

    required init?(coder: NSCoder) { nil }

    func configure(catalog: EffectCatalog, path: String?, fallback: String?, crop: Bool, animate: Bool, hero: Bool) {
        layer.contentsGravity = crop ? .resizeAspectFill : .resizeAspect
        self.animate = animate
        if path == self.path, self.catalog != nil, layer.contents != nil || pending { self.catalog = catalog; return }
        self.catalog = catalog
        self.path = path
        still = hero || !animate
        keep = !hero
        token += 1
        moving = nil
        started = nil
        requested = -1
        pending = false
        layer.contents = nil
        guard let path else { return }
        if let cached = EffectPictures.shared.cached(path) { layer.contents = cached; return }
        let mine = token
        Task { [weak self] in
            var found = await EffectPictures.shared.load(catalog, path, keep: keep, still: still)
            if found == nil, let fallback {
                if let cached = EffectPictures.shared.cached(fallback) { found = .still(cached) } else { found = await EffectPictures.shared.load(catalog, fallback, keep: true, still: !animate) }
            }
            guard let loaded = found, let self, self.token == mine else { return }
            switch loaded {
            case .still(let image): self.layer.contents = image
            case .moving(let frames): self.moving = frames; self.show(0, frames, mine)
            }
            self.register()
        }
    }

    private func register() {
        if moving != nil, window != nil { FrameTicker.shared.add(self) }
    }

    override func didMoveToWindow() {
        super.didMoveToWindow()
        if window == nil { FrameTicker.shared.remove(self); started = nil } else { register() }
    }

    private func show(_ index: Int, _ frames: MovingPicture, _ mine: Int) {
        requested = index
        if let ready = frames.ready(index) { layer.contents = ready; return }
        pending = true
        EffectPictures.shared.run { [weak self] in
            let image = frames.frame(index)
            DispatchQueue.main.async {
                guard let self, self.token == mine else { return }
                self.pending = false
                if let image { self.layer.contents = image; frames.keep(image, index) }
            }
        }
    }

    func forget() { moving?.forget() }

    func advance(_ now: CFTimeInterval) {
        guard let moving, animate, let window, !isHidden, alpha > 0.01 else { started = nil; return }
        let box = convert(bounds, to: window)
        guard box.intersects(window.bounds) else { started = nil; return }
        let begin = started ?? now
        started = begin
        let index = moving.index(at: now - begin)
        if index != requested, !pending { show(index, moving, token) }
    }
}

struct EffectPicture: UIViewRepresentable {
    let catalog: EffectCatalog
    let path: String?
    var crop = false
    var animate = true
    var hero = false
    var fallback: String?

    func makeUIView(context: Context) -> PictureView { PictureView() }

    func updateUIView(_ view: PictureView, context: Context) {
        view.configure(catalog: catalog, path: path, fallback: fallback, crop: crop, animate: animate, hero: hero)
    }
}

struct EffectThumb: View {
    let catalog: EffectCatalog
    let path: String?
    var crop = false

    var body: some View {
        ZStack {
            Am.PanelInset
            EffectPicture(catalog: catalog, path: path, crop: crop)
        }
        .accessibilityHidden(true)
    }
}
