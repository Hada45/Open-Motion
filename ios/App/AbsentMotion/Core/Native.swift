import AmApp
import Vision
import AVFoundation
import BackgroundTasks
import ImageIO
import MediaPlayer
import Photos
import PhotosUI
import UIKit
import CoreImage
import CryptoKit
import UniformTypeIdentifiers
import UserNotifications
import VideoToolbox

enum Room {
    static var window: UIWindow? { UIApplication.shared.connectedScenes.compactMap { ($0 as? UIWindowScene)?.keyWindow }.first }
    static var size: CGSize { window?.bounds.size ?? UIScreen.main.bounds.size }
}

enum Present {
    static func top() -> UIViewController? {
        let scenes = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }
        let scene = scenes.first { $0.activationState == .foregroundActive } ?? scenes.first
        let windows = scene?.windows.filter { !$0.isHidden && $0.alpha > 0 && $0.rootViewController != nil } ?? []
        var shown = windows.reversed().max { $0.windowLevel < $1.windowLevel }?.rootViewController
            ?? scene?.keyWindow?.rootViewController
        while let next = shown?.presentedViewController, !next.isBeingDismissed { shown = next }
        return shown
    }

    static func show(_ controller: UIViewController) {
        DispatchQueue.main.async {
            guard let top = top() else { return }
            if let popover = controller.popoverPresentationController {
                popover.sourceView = top.view
                popover.sourceRect = CGRect(x: top.view.bounds.midX, y: top.view.bounds.midY, width: 1, height: 1)
                popover.permittedArrowDirections = []
            }
            top.present(controller, animated: true)
        }
    }
}

enum Files {
    static func free(_ name: String, in dir: URL) -> URL {
        let clean = name.replacingOccurrences(of: "/", with: "_")
        var url = dir.appendingPathComponent(clean)
        let base = url.deletingPathExtension().lastPathComponent, ext = url.pathExtension
        var n = 2
        while FileManager.default.fileExists(atPath: url.path) {
            url = dir.appendingPathComponent(ext.isEmpty ? "\(base) \(n)" : "\(base) \(n).\(ext)")
            n += 1
        }
        return url
    }

    static let plainPictures: Set<String> = ["png", "jpg", "jpeg", "gif", "webp", "bmp", "svg", "psd", "psb"]

    static func usablePicture(_ url: URL) -> URL {
        let ext = url.pathExtension.lowercased()
        guard UTType(filenameExtension: ext)?.conforms(to: .image) == true, !plainPictures.contains(ext),
              let source = CGImageSourceCreateWithURL(url as CFURL, nil) else { return url }
        let props = CGImageSourceCopyPropertiesAtIndex(source, 0, nil) as? [CFString: Any]
        let alpha = props?[kCGImagePropertyHasAlpha] as? Bool == true
        let target = free(url.deletingPathExtension().lastPathComponent + (alpha ? ".png" : ".jpg"), in: url.deletingLastPathComponent())
        guard let out = CGImageDestinationCreateWithURL(target as CFURL, (alpha ? UTType.png : UTType.jpeg).identifier as CFString, 1, nil) else { return url }
        CGImageDestinationAddImageFromSource(out, source, 0, alpha ? nil : [kCGImageDestinationLossyCompressionQuality: 0.95] as CFDictionary)
        guard CGImageDestinationFinalize(out) else { return url }
        try? FileManager.default.removeItem(at: url)
        return target
    }

    static func copyIn(_ url: URL, to dir: URL, name: String? = nil) -> URL? {
        let target = free(name ?? url.lastPathComponent, in: dir)
        do { try FileManager.default.copyItem(at: url, to: target) } catch { return nil }
        return target
    }

    static func utTypes(_ mime: String) -> [UTType] {
        switch mime {
        case "*/*", "application/octet-stream": return [.item, .data]
        case "image/*": return [.image]
        case "video/*": return [.movie, .video] + ["flv", "f4v", "mxf", "vob", "m2p", "m1v", "m2v", "dv", "dif", "mts", "h264", "264", "h265", "265", "hevc"].compactMap { UTType(filenameExtension: $0) }
        case "audio/*", "application/ogg", "application/x-flac": return [.audio] + ["w64", "wv", "tta", "dts", "thd", "mlp", "snd"].compactMap { UTType(filenameExtension: $0) }
        case "font/*": return [.font]
        case "text/xml", "application/xml": return [.xml]
        default: return UTType(mimeType: mime).map { [$0] } ?? []
        }
    }
}

final class MediaPick: NSObject, PHPickerViewControllerDelegate {
    let inbox: URL
    let stillsOnly: Bool
    let done: ([String]) -> Void
    private let serial = DispatchQueue(label: "app.absentmotion.pick")

    init(inbox: URL, stillsOnly: Bool, done: @escaping ([String]) -> Void) {
        self.inbox = inbox
        self.stillsOnly = stillsOnly
        self.done = done
    }

    func picker(_ picker: PHPickerViewController, didFinishPicking results: [PHPickerResult]) {
        picker.dismiss(animated: true)
        load(results.map(\.itemProvider))
    }

    func load(_ providers: [NSItemProvider]) {
        var paths = [String?](repeating: nil, count: providers.count)
        let lock = NSLock()
        let group = DispatchGroup()
        for (i, provider) in providers.enumerated() {
            group.enter()
            load(provider, index: i) { path in
                lock.lock()
                paths[i] = path
                lock.unlock()
                group.leave()
            }
        }
        group.notify(queue: .global()) {
            lock.lock()
            let picked = paths.compactMap { $0 }
            lock.unlock()
            self.done(picked)
        }
    }

    private func load(_ provider: NSItemProvider, index: Int, done: @escaping (String?) -> Void) {
        let name = provider.suggestedName
        func file(_ type: UTType) {
            provider.loadFileRepresentation(forTypeIdentifier: type.identifier) { url, _ in
                guard let url else { return done(nil) }
                let stem = name ?? "picked-\(index + 1)"
                let path: String? = self.serial.sync {
                    autoreleasepool {
                        Files.copyIn(url, to: self.inbox, name: url.pathExtension.isEmpty ? stem : "\(stem).\(url.pathExtension)")
                            .map { Files.usablePicture($0).path }
                    }
                }
                done(path)
            }
        }
        if provider.hasItemConformingToTypeIdentifier(UTType.gif.identifier) { return file(.gif) }
        if provider.hasItemConformingToTypeIdentifier(UTType.movie.identifier) { return file(.movie) }
        if !stillsOnly && provider.canLoadObject(ofClass: PHLivePhoto.self) {
            _ = provider.loadObject(ofClass: PHLivePhoto.self) { object, _ in
                guard let live = object as? PHLivePhoto,
                      let motion = PHAssetResource.assetResources(for: live).first(where: { $0.type == .pairedVideo }) else { return file(.image) }
                let path: String? = self.serial.sync {
                    let target = Files.free((name ?? "live-\(index + 1)") + ".mov", in: self.inbox)
                    let wait = DispatchSemaphore(value: 0)
                    var failed: Error?
                    PHAssetResourceManager.default().writeData(for: motion, toFile: target, options: nil) { failed = $0; wait.signal() }
                    wait.wait()
                    return failed == nil ? target.path : nil
                }
                if let path { done(path) } else { file(.image) }
            }
            return
        }
        if provider.hasItemConformingToTypeIdentifier(UTType.image.identifier) { return file(.image) }
        done(nil)
    }
}

final class FilePick: NSObject, UIDocumentPickerDelegate {
    let inbox: URL?
    let done: ([URL]) -> Void

    init(inbox: URL?, done: @escaping ([URL]) -> Void) {
        self.inbox = inbox
        self.done = done
    }

    func documentPicker(_ controller: UIDocumentPickerViewController, didPickDocumentsAt urls: [URL]) {
        guard let inbox else { return done(urls) }
        DispatchQueue.global(qos: .userInitiated).async {
            let copied = urls.compactMap { url -> URL? in
                let target = Files.free(url.lastPathComponent, in: inbox)
                do { try FileManager.default.moveItem(at: url, to: target) } catch { return Files.copyIn(url, to: inbox).map(Files.usablePicture) }
                return Files.usablePicture(target)
            }
            self.done(copied)
        }
    }

    func documentPickerWasCancelled(_ controller: UIDocumentPickerViewController) { done([]) }
}

final class MusicPick: NSObject, MPMediaPickerControllerDelegate {
    private let inbox: URL
    private let done: ([String]) -> Void

    init(inbox: URL, done: @escaping ([String]) -> Void) {
        self.inbox = inbox
        self.done = done
    }

    func mediaPickerDidCancel(_ mediaPicker: MPMediaPickerController) {
        mediaPicker.dismiss(animated: true)
        done([])
    }

    func mediaPicker(_ mediaPicker: MPMediaPickerController, didPickMediaItems collection: MPMediaItemCollection) {
        mediaPicker.dismiss(animated: true)
        let items = collection.items.compactMap { item in item.assetURL.map { (item, $0) } }
        Task { @MainActor in
            var paths: [String] = []
            for (index, (item, url)) in items.enumerated() {
                let name = (item.title ?? "Song \(index + 1)").replacingOccurrences(of: "/", with: "-")
                let target = Files.free("\(name).m4a", in: inbox)
                guard let export = AVAssetExportSession(asset: AVURLAsset(url: url), presetName: AVAssetExportPresetAppleM4A) else { continue }
                do {
                    try await export.export(to: target, as: .m4a)
                    paths.append(target.path)
                } catch {
                    NSLog("AMMusic export failed: %@", error.localizedDescription)
                }
            }
            done(paths)
        }
    }
}

final class CameraTimer: UIButton {
    private weak var picker: UIImagePickerController?
    private var ticking: Timer?
    private var left = 0

    init(_ picker: UIImagePickerController) {
        self.picker = picker
        super.init(frame: CGRect(x: 16, y: 120, width: 76, height: 44))
        var look = UIButton.Configuration.filled()
        look.baseBackgroundColor = .black.withAlphaComponent(0.45)
        look.baseForegroundColor = .white
        look.cornerStyle = .capsule
        look.image = UIImage(systemName: "timer")
        look.imagePadding = 4
        configuration = look
        accessibilityLabel = tr(R.camera_timer)
        showsMenuAsPrimaryAction = true
        menu = UIMenu(title: tr(R.camera_timer), children: [3, 10].map { seconds in
            UIAction(title: "\(seconds) s") { [weak self] _ in self?.start(seconds) }
        })
        addAction(UIAction { [weak self] _ in self?.stop() }, for: .touchUpInside)
    }

    required init?(coder: NSCoder) { nil }

    override func willMove(toWindow window: UIWindow?) {
        super.willMove(toWindow: window)
        if window == nil { stop() }
    }

    private func start(_ seconds: Int) {
        left = seconds
        show("\(left)")
        showsMenuAsPrimaryAction = false
        let timer = Timer(timeInterval: 1, repeats: true) { [weak self] _ in self?.tick() }
        ticking = timer
        RunLoop.main.add(timer, forMode: .common)
    }

    private func tick() {
        left -= 1
        guard left <= 0 else { return show("\(left)") }
        stop()
        guard let picker else { return }
        if picker.cameraCaptureMode == .video { _ = picker.startVideoCapture() } else { isHidden = true; picker.takePicture() }
    }

    private func stop() {
        ticking?.invalidate()
        ticking = nil
        show(nil)
        showsMenuAsPrimaryAction = true
    }

    private func show(_ text: String?) { configuration?.title = text; accessibilityValue = text }
}

final class CameraTake: NSObject, UIImagePickerControllerDelegate, UINavigationControllerDelegate {
    private let inbox: URL
    private let done: (String?, Int32) -> Void

    init(inbox: URL, done: @escaping (String?, Int32) -> Void) {
        self.inbox = inbox
        self.done = done
    }

    func imagePickerControllerDidCancel(_ picker: UIImagePickerController) {
        picker.dismiss(animated: true)
        done(nil, 0)
    }

    func imagePickerController(_ picker: UIImagePickerController, didFinishPickingMediaWithInfo info: [UIImagePickerController.InfoKey: Any]) {
        picker.dismiss(animated: true)
        let stamp = Int(Date().timeIntervalSince1970)
        let movie = info[.mediaURL] as? URL
        let image = info[.originalImage] as? UIImage
        DispatchQueue.global(qos: .userInitiated).async {
            if let movie {
                let target = self.inbox.appendingPathComponent("VID_\(stamp).\(movie.pathExtension.isEmpty ? "mov" : movie.pathExtension)")
                do { try FileManager.default.moveItem(at: movie, to: target); self.done(target.path, 2) } catch { self.done(nil, 3) }
            } else if let image, let data = image.jpegData(compressionQuality: 0.95) {
                let target = self.inbox.appendingPathComponent("IMG_\(stamp).jpg")
                do { try data.write(to: target); self.done(target.path, 1) } catch { self.done(nil, 3) }
            } else {
                self.done(nil, 3)
            }
        }
    }
}

final class NativeHost: NSObject, IosNative, PHPhotoLibraryChangeObserver {
    private var held: [NSObject] = []
    private var names: [String: (String, String)] = [:]
    private var scoped: [String: (url: URL, count: Int)] = [:]
    private let scopedLock = NSLock()
    private let gallery = DispatchQueue(label: "app.absentmotion.gallery")
    private var watching = false
    private let stateLock = NSLock()
    private var inBackground = false
    private var continuedGpu = false

    override init() {
        super.init()
        NotificationCenter.default.addObserver(self, selector: #selector(didEnterBackground), name: UIApplication.didEnterBackgroundNotification, object: nil)
        NotificationCenter.default.addObserver(self, selector: #selector(willEnterForeground), name: UIApplication.willEnterForegroundNotification, object: nil)
        NotificationCenter.default.addObserver(self, selector: #selector(willEnterForeground), name: UIApplication.didBecomeActiveNotification, object: nil)
    }

    @objc private func didEnterBackground() {
        stateLock.lock()
        inBackground = true
        stateLock.unlock()
    }

    @objc private func willEnterForeground() {
        stateLock.lock()
        inBackground = false
        stateLock.unlock()
        if ExportRun.shared.running && background == .invalid {
            exportStarted()
        }
    }

    func exportGpuPaused() -> Bool {
        stateLock.lock()
        let paused = inBackground && !continuedGpu
        stateLock.unlock()
        return paused
    }

    func photoLibraryDidChange(_ changeInstance: PHChange) {
        IosHost.shared.galleryChanged()
    }

    private func hold(_ object: NSObject) { DispatchQueue.main.async { self.held.append(object) } }
    private func drop(_ object: NSObject) { DispatchQueue.main.async { self.held.removeAll { $0 === object } } }

    func pickMedia(kind: Int32, limit: Int32, inbox: String, done: @escaping ([String]) -> Void) {
        DispatchQueue.main.async {
            var config = PHPickerConfiguration()
            config.selectionLimit = Int(limit)
            config.preferredAssetRepresentationMode = .current
            config.filter = kind == 1 ? .videos : kind == 2 ? .images : .any(of: [.images, .videos, .livePhotos])
            let picker = PHPickerViewController(configuration: config)
            var delegate: MediaPick?
            delegate = MediaPick(inbox: URL(fileURLWithPath: inbox), stillsOnly: kind == 2) { [weak self] paths in
                done(paths)
                if let delegate { self?.drop(delegate) }; delegate = nil
            }
            picker.delegate = delegate
            self.hold(delegate!)
            Present.show(picker)
        }
    }

    func pickMusic(inbox: String, done: @escaping ([String]) -> Void) {
        MPMediaLibrary.requestAuthorization { status in
            DispatchQueue.main.async {
                guard status == .authorized else { return done([]) }
                let picker = MPMediaPickerController(mediaTypes: .music)
                picker.allowsPickingMultipleItems = true
                picker.showsCloudItems = false
                picker.showsItemsWithProtectedAssets = false
                var delegate: MusicPick?
                delegate = MusicPick(inbox: URL(fileURLWithPath: inbox)) { [weak self] paths in
                    done(paths)
                    if let delegate { self?.drop(delegate) }; delegate = nil
                }
                picker.delegate = delegate
                self.hold(delegate!)
                Present.show(picker)
            }
        }
    }

    private var recorder: AVAudioRecorder?

    func micAccess() -> Int32 {
        switch AVAudioApplication.shared.recordPermission {
        case .granted: return 2
        case .denied: return 1
        default: return 0
        }
    }

    func askMic(done: @escaping () -> Void) {
        AVAudioApplication.requestRecordPermission { _ in done() }
    }

    func recordStart(path: String) -> Bool {
        let session = AVAudioSession.sharedInstance()
        let settings: [String: Any] = [AVFormatIDKey: kAudioFormatMPEG4AAC, AVSampleRateKey: 48_000, AVNumberOfChannelsKey: 1, AVEncoderBitRateKey: 128_000]
        do {
            try session.setCategory(.playAndRecord, mode: .default, options: [.defaultToSpeaker, .allowBluetoothHFP])
            try session.setActive(true)
            let recorder = try AVAudioRecorder(url: URL(fileURLWithPath: path), settings: settings)
            recorder.isMeteringEnabled = true
            guard recorder.record() else { throw CocoaError(.fileWriteUnknown) }
            self.recorder = recorder
            return true
        } catch {
            NSLog("AMRecord not started: %@", error.localizedDescription)
            try? session.setCategory(.playback, mode: .default)
            return false
        }
    }

    func recordPeak() -> Float {
        guard let recorder else { return 0 }
        recorder.updateMeters()
        return min(1, powf(10, recorder.peakPower(forChannel: 0) / 20))
    }

    func recordPause(on: Bool) {
        guard let recorder else { return }
        if on { return recorder.pause() }
        try? AVAudioSession.sharedInstance().setActive(true)
        recorder.record()
    }

    func recordStop() {
        guard let recorder else { return }
        recorder.stop()
        self.recorder = nil
        try? AVAudioSession.sharedInstance().setCategory(.playback, mode: .default)
    }

    func camera(inbox: String, done: @escaping (String?, KotlinInt) -> Void) {
        DispatchQueue.main.async {
            guard UIImagePickerController.isSourceTypeAvailable(.camera) else { return done(nil, KotlinInt(int: -1)) }
            let open = {
                let picker = UIImagePickerController()
                picker.sourceType = .camera
                picker.mediaTypes = UIImagePickerController.availableMediaTypes(for: .camera) ?? [UTType.image.identifier]
                picker.videoQuality = .typeHigh
                picker.cameraOverlayView = CameraTimer(picker)
                var delegate: CameraTake?
                delegate = CameraTake(inbox: URL(fileURLWithPath: inbox)) { [weak self] path, kind in
                    done(path, KotlinInt(int: kind))
                    if let delegate { self?.drop(delegate) }; delegate = nil
                }
                picker.delegate = delegate
                self.hold(delegate!)
                Present.show(picker)
            }
            switch AVCaptureDevice.authorizationStatus(for: .video) {
            case .denied, .restricted: done(nil, KotlinInt(int: -2))
            case .notDetermined:
                AVCaptureDevice.requestAccess(for: .video) { ok in DispatchQueue.main.async { ok ? open() : done(nil, KotlinInt(int: -2)) } }
            default: open()
            }
        }
    }

    func pickFiles(types: [String], multiple: Bool, inbox: String, done: @escaping ([String]) -> Void) {
        DispatchQueue.main.async {
            let wanted = types.flatMap(Files.utTypes)
            let picker = UIDocumentPickerViewController(forOpeningContentTypes: wanted.isEmpty ? [.item] : wanted, asCopy: true)
            picker.allowsMultipleSelection = multiple
            var delegate: FilePick?
            delegate = FilePick(inbox: URL(fileURLWithPath: inbox)) { [weak self] urls in
                done(urls.map(\.path))
                if let delegate { self?.drop(delegate) }; delegate = nil
            }
            picker.delegate = delegate
            self.hold(delegate!)
            Present.show(picker)
        }
    }

    func pickFolder(done: @escaping (String?) -> Void) {
        DispatchQueue.main.async {
            let picker = UIDocumentPickerViewController(forOpeningContentTypes: [.folder])
            var delegate: FilePick?
            delegate = FilePick(inbox: nil) { [weak self] urls in
                defer { if let delegate { self?.drop(delegate) }; delegate = nil }
                guard let url = urls.first, url.startAccessingSecurityScopedResource() else { return done(nil) }
                defer { url.stopAccessingSecurityScopedResource() }
                done((try? url.bookmarkData())?.base64EncodedString())
            }
            picker.delegate = delegate
            self.hold(delegate!)
            Present.show(picker)
        }
    }

    func openBookmark(bookmark: String) -> [String] {
        guard let data = Data(base64Encoded: bookmark) else { return [] }
        var stale = false
        guard let url = try? URL(resolvingBookmarkData: data, bookmarkDataIsStale: &stale) else { return [] }
        scopedLock.lock()
        if let entry = scoped[url.path] {
            scoped[url.path] = (entry.url, entry.count + 1)
        } else if url.startAccessingSecurityScopedResource() {
            scoped[url.path] = (url, 1)
        }
        scopedLock.unlock()
        guard stale, let fresh = try? url.bookmarkData() else { return [url.path] }
        return [url.path, fresh.base64EncodedString()]
    }

    func closeBookmark(path: String) {
        scopedLock.lock()
        var release: URL?
        if let entry = scoped[path] {
            if entry.count > 1 {
                scoped[path] = (entry.url, entry.count - 1)
            } else {
                scoped.removeValue(forKey: path)
                release = entry.url
            }
        }
        scopedLock.unlock()
        release?.stopAccessingSecurityScopedResource()
    }

    private static func level(_ status: PHAuthorizationStatus) -> Int32 {
        switch status {
        case .authorized: return 3
        case .limited: return 2
        case .denied, .restricted: return 1
        default: return 0
        }
    }

    func photosAccess() -> Int32 { Self.level(PHPhotoLibrary.authorizationStatus(for: .readWrite)) }

    func askPhotos(done: @escaping (KotlinInt) -> Void) {
        PHPhotoLibrary.requestAuthorization(for: .readWrite) { done(KotlinInt(int: Self.level($0))) }
    }

    func morePhotos(done: @escaping () -> Void) {
        DispatchQueue.main.async {
            guard let top = Present.top() else { return done() }
            PHPhotoLibrary.shared().presentLimitedLibraryPicker(from: top) { _ in done() }
        }
    }

    func opensVideo(codec: Int32) -> Bool {
        let type = CMVideoCodecType(bitPattern: codec)
        if #available(iOS 26.2, *) { VTRegisterSupplementalVideoDecoderIfAvailable(type) }
        return VTIsHardwareDecodeSupported(type)
    }

    func galleryList() -> [String] {
        guard PHPhotoLibrary.authorizationStatus(for: .readWrite).rawValue >= PHAuthorizationStatus.authorized.rawValue else { return [] }
        return gallery.sync {
            if !watching {
                watching = true
                PHPhotoLibrary.shared().register(self)
            }
            var albumOf: [String: (String, String)] = [:]
            PHAssetCollection.fetchAssetCollections(with: .album, subtype: .any, options: nil).enumerateObjects { album, _, _ in
                let title = album.localizedTitle ?? ""
                PHAsset.fetchAssets(in: album, options: nil).enumerateObjects { asset, _, _ in
                    if albumOf[asset.localIdentifier] == nil { albumOf[asset.localIdentifier] = (album.localIdentifier, title) }
                }
            }
            let library = PHAssetCollection.fetchAssetCollections(with: .smartAlbum, subtype: .smartAlbumUserLibrary, options: nil).firstObject
            let recents = (library?.localIdentifier ?? "recents", library?.localizedTitle ?? "Recents")
            let options = PHFetchOptions()
            options.sortDescriptors = [NSSortDescriptor(key: "creationDate", ascending: false)]
            var rows: [String] = []
            var seen: [String: (String, String)] = [:]
            PHAsset.fetchAssets(with: options).enumerateObjects { asset, _, _ in
                guard asset.mediaType == .image || asset.mediaType == .video else { return }
                let id = asset.localIdentifier
                let (name, mime) = self.names[id] ?? {
                    let rawName = (asset.value(forKey: "filename") as? String) ?? id
                    let fallbackMime = asset.mediaType == .video ? "video/quicktime" : "image/jpeg"
                    let ext = (rawName as NSString).pathExtension.lowercased()
                    let guessedMime = ext.isEmpty ? fallbackMime : (UTType(filenameExtension: ext)?.preferredMIMEType ?? fallbackMime)
                    return (rawName, guessedMime)
                }()
                seen[id] = (name, mime)
                let album = albumOf[id] ?? recents
                let fields = [id, name, asset.mediaType == .video ? "1" : "0", String(Int64(asset.duration * 1000)),
                              String(Int64(asset.creationDate?.timeIntervalSince1970 ?? 0)), String(Int64((asset.modificationDate ?? asset.creationDate)?.timeIntervalSince1970 ?? 0)),
                              album.0, album.1, mime]
                rows.append(fields.map { $0.replacingOccurrences(of: "\t", with: " ") }.joined(separator: "\t"))
            }
            self.names = seen
            return rows
        }
    }

    private func asset(_ id: String) -> PHAsset? { PHAsset.fetchAssets(withLocalIdentifiers: [id], options: nil).firstObject }

    func galleryThumb(id: String, side: Int32, path: String) -> Bool {
        guard let asset = asset(id) else { return false }
        let options = PHImageRequestOptions()
        options.isSynchronous = true
        options.deliveryMode = .highQualityFormat
        options.resizeMode = .fast
        options.isNetworkAccessAllowed = true
        var data: Data?
        PHImageManager.default().requestImage(for: asset, targetSize: CGSize(width: Int(side), height: Int(side)), contentMode: .aspectFill, options: options) { image, _ in
            data = image?.jpegData(compressionQuality: 0.85)
        }
        guard let data else { return false }
        let ok = FileManager.default.createFile(atPath: path, contents: data)
        if !ok { try? FileManager.default.removeItem(atPath: path) }
        return ok
    }

    func galleryFile(id: String, dir: String) -> String? {
        guard let asset = asset(id) else { return nil }
        let resources = PHAssetResource.assetResources(for: asset)
        let order: [PHAssetResourceType] = asset.mediaType == .video ? [.fullSizeVideo, .video] : [.fullSizePhoto, .photo]
        guard let resource = order.lazy.compactMap({ type in resources.first { $0.type == type } }).first else { return nil }
        let target = Files.free(resource.originalFilename, in: URL(fileURLWithPath: dir))
        FileManager.default.createFile(atPath: target.path, contents: nil)
        guard let handle = try? FileHandle(forWritingTo: target) else {
            try? FileManager.default.removeItem(at: target)
            return nil
        }
        let options = PHAssetResourceRequestOptions()
        options.isNetworkAccessAllowed = true
        let moved = NSLock()
        var progressed = false
        options.progressHandler = { _ in moved.lock(); progressed = true; moved.unlock() }
        let ioLock = NSLock()
        var closed = false
        var writeError: Error?
        var failed: Error?
        let wait = DispatchSemaphore(value: 0)
        let requestId = PHAssetResourceManager.default().requestData(for: resource, options: options, dataReceivedHandler: { chunk in
            ioLock.lock()
            defer { ioLock.unlock() }
            guard !closed, writeError == nil else { return }
            do {
                try handle.write(contentsOf: chunk)
            } catch {
                writeError = error
            }
        }) { error in
            ioLock.lock()
            let wasClosed = closed
            closed = true
            failed = error ?? writeError
            if !wasClosed { try? handle.close() }
            ioLock.unlock()
            wait.signal()
        }
        while wait.wait(timeout: .now() + 30) == .timedOut {
            moved.lock()
            let alive = progressed
            progressed = false
            moved.unlock()
            if !alive {
                PHAssetResourceManager.default().cancelDataRequest(requestId)
                ioLock.lock()
                if !closed {
                    closed = true
                    try? handle.close()
                }
                ioLock.unlock()
                try? FileManager.default.removeItem(at: target)
                return nil
            }
        }
        ioLock.lock()
        let error = failed
        ioLock.unlock()
        guard error == nil else {
            try? FileManager.default.removeItem(at: target)
            return nil
        }
        return Files.usablePicture(target).path
    }

    func share(paths: [String]) {
        guard !paths.isEmpty else { return }
        DispatchQueue.main.async {
            Present.show(UIActivityViewController(activityItems: paths.map { URL(fileURLWithPath: $0) }, applicationActivities: nil))
        }
    }

    func saveToPhotos(path: String, done: @escaping (String?) -> Void) {
        let url = URL(fileURLWithPath: path)
        let type = UTType(filenameExtension: url.pathExtension.lowercased())
        let video = type?.conforms(to: .movie) == true
        guard video || type?.conforms(to: .image) == true else { return done("not a picture or video") }
        PHPhotoLibrary.requestAuthorization(for: .addOnly) { status in
            guard status == .authorized || status == .limited else { return done("no access to Photos") }
            PHPhotoLibrary.shared().performChanges({
                PHAssetCreationRequest.forAsset().addResource(with: video ? .video : .photo, fileURL: url, options: nil)
            }) { ok, error in done(ok ? nil : error?.localizedDescription ?? "not saved") }
        }
    }

    private var background = UIBackgroundTaskIdentifier.invalid

    private var continued: AnyObject?

    private var exportWatched = false

    func exportStarted() {
        DispatchQueue.main.async {
            if self.background == .invalid {
                self.background = UIApplication.shared.beginBackgroundTask(withName: "Export") {
                    self.endBackgroundTaskOnly()
                }
            }
            guard !self.exportWatched else { return }
            self.exportWatched = true
            UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound]) { _, _ in }
            if #available(iOS 26.0, *) { self.continueInBackground() }
            self.watchExport(quietFor: 0)
        }
    }

    @available(iOS 26.0, *)
    private func continueInBackground() {
        guard continued == nil, BGTaskScheduler.supportedResources.contains(.gpu), let bundle = Bundle.main.bundleIdentifier,
              (Bundle.main.object(forInfoDictionaryKey: "BGTaskSchedulerPermittedIdentifiers") as? [String])?.contains(bundle + ".export.*") == true else { return }
        let identifier = bundle + ".export." + UUID().uuidString
        let registered = BGTaskScheduler.shared.register(forTaskWithIdentifier: identifier, using: .main) { task in
            guard let task = task as? BGContinuedProcessingTask else { return task.setTaskCompleted(success: false) }
            guard ExportRun.shared.running else { return task.setTaskCompleted(success: IosHost.shared.exportSucceeded()) }
            task.progress.totalUnitCount = 1000
            task.expirationHandler = { [weak task] in
                DispatchQueue.main.async { if let task, self.continued === task { self.finishContinued(success: false) } }
            }
            self.continued = task
            self.stateLock.lock()
            self.continuedGpu = true
            self.stateLock.unlock()
            self.updateContinued()
        }
        guard registered else { return }
        let request = BGContinuedProcessingTaskRequest(identifier: identifier, title: IosHost.shared.exportTitle(), subtitle: "0%")
        request.strategy = .fail
        request.requiredResources = .gpu
        do {
            try BGTaskScheduler.shared.submit(request)
        } catch {
            NSLog("AMExport continued GPU task not started: %@", error.localizedDescription)
        }
    }

    private func updateContinued() {
        guard #available(iOS 26.0, *), let task = continued as? BGContinuedProcessingTask else { return }
        let done = Int64((IosHost.shared.exportProgress() * 1000).rounded())
        task.progress.completedUnitCount = min(max(done, 0), 1000)
        task.updateTitle(IosHost.shared.exportTitle(), subtitle: "\(done / 10)%")
    }

    private func finishContinued(success: Bool) {
        stateLock.lock()
        continuedGpu = false
        stateLock.unlock()
        guard #available(iOS 26.0, *), let task = continued as? BGContinuedProcessingTask else { return }
        continued = nil
        if success { task.progress.completedUnitCount = task.progress.totalUnitCount }
        task.setTaskCompleted(success: success)
    }

    private func watchExport(quietFor: Int) {
        DispatchQueue.main.asyncAfter(deadline: .now() + 1) {
            let quiet = ExportRun.shared.running ? 0 : quietFor + 1
            if quiet == 0 { self.updateContinued() } else if quiet == 1 { self.finishContinued(success: IosHost.shared.exportSucceeded()); self.noticeIfAway() }
            if quiet >= 3 { self.endBackground() } else { self.watchExport(quietFor: quiet) }
        }
    }

    private func noticeIfAway() {
        guard UIApplication.shared.applicationState != .active, let title = IosHost.shared.exportNotice() else { return }
        let content = UNMutableNotificationContent()
        content.title = title
        content.sound = .default
        UNUserNotificationCenter.current().add(UNNotificationRequest(identifier: "export", content: content, trigger: nil))
    }

    private func endBackgroundTaskOnly() {
        guard background != .invalid else { return }
        UIApplication.shared.endBackgroundTask(background)
        background = .invalid
    }

    private func endBackground() {
        exportWatched = false
        finishContinued(success: IosHost.shared.exportSucceeded())
        endBackgroundTaskOnly()
    }

    private let talker = AVSpeechSynthesizer()
    private var writers: [AVSpeechSynthesizer] = []

    private func utterance(_ text: String, _ voice: String, _ rate: Float, _ pitch: Float) -> AVSpeechUtterance {
        let spoken = AVSpeechUtterance(string: text)
        spoken.voice = AVSpeechSynthesisVoice(identifier: voice)
        spoken.rate = min(max(AVSpeechUtteranceDefaultSpeechRate * rate, AVSpeechUtteranceMinimumSpeechRate), AVSpeechUtteranceMaximumSpeechRate)
        spoken.pitchMultiplier = min(max(pitch, 0.5), 2)
        return spoken
    }

    func speechVoices() -> [String] {
        AVSpeechSynthesisVoice.speechVoices()
            .map { ($0, Locale.current.localizedString(forIdentifier: $0.language) ?? $0.language) }
            .sorted { ($0.1, $0.0.name) < ($1.1, $1.0.name) }
            .map { "\($0.0.identifier)\t\($0.0.name)\t\($0.1)" }
    }

    func speak(text: String, voice: String, rate: Float, pitch: Float) {
        DispatchQueue.main.async {
            self.talker.stopSpeaking(at: .immediate)
            self.talker.speak(self.utterance(text, voice, rate, pitch))
        }
    }

    func speechToFile(text: String, voice: String, rate: Float, pitch: Float, path: String, done: @escaping (KotlinBoolean) -> Void) {
        DispatchQueue.main.async {
            let writer = AVSpeechSynthesizer()
            self.writers.append(writer)
            var file: AVAudioFile?
            var finished = false
            var writeFailed = false
            var wroteFrames = false
            let lock = NSLock()
            DispatchQueue.main.asyncAfter(deadline: .now() + 30 + 0.2 * Double(text.count)) {
                lock.lock()
                let open = !finished
                let created = file != nil || wroteFrames
                finished = true
                file = nil
                lock.unlock()
                guard open else { return }
                writer.stopSpeaking(at: .immediate)
                if created { try? FileManager.default.removeItem(atPath: path) }
                done(KotlinBoolean(bool: false))
                self.writers.removeAll { $0 === writer }
            }
            writer.write(self.utterance(text, voice, rate, pitch)) { buffer in
                lock.lock()
                defer { lock.unlock() }
                guard !finished, let pcm = buffer as? AVAudioPCMBuffer else { return }
                if pcm.frameLength == 0 {
                    finished = true
                    file = nil
                    let ok = !writeFailed && wroteFrames && FileManager.default.fileExists(atPath: path)
                    if !ok && (writeFailed || wroteFrames) { try? FileManager.default.removeItem(atPath: path) }
                    done(KotlinBoolean(bool: ok))
                    DispatchQueue.main.async { self.writers.removeAll { $0 === writer } }
                    return
                }
                guard !writeFailed else { return }
                if file == nil {
                    do {
                        file = try AVAudioFile(forWriting: URL(fileURLWithPath: path), settings: pcm.format.settings, commonFormat: pcm.format.commonFormat, interleaved: pcm.format.isInterleaved)
                    } catch {
                        writeFailed = true
                        return
                    }
                }
                do {
                    try file?.write(from: pcm)
                    wroteFrames = true
                } catch {
                    writeFailed = true
                }
            }
        }
    }

    func stopSpeaking() {
        DispatchQueue.main.async { self.talker.stopSpeaking(at: .immediate) }
    }

    func aesGcm(seal: Bool, key: Data, nonce: Data, extra: Data, body: Data) -> Data? {
        let secret = SymmetricKey(data: key)
        guard let once = try? AES.GCM.Nonce(data: nonce) else { return nil }
        if seal { return (try? AES.GCM.seal(body, using: secret, nonce: once, authenticating: extra)).map { $0.ciphertext + $0.tag } }
        guard body.count >= 16, let box = try? AES.GCM.SealedBox(nonce: once, ciphertext: body.dropLast(16), tag: body.suffix(16)) else { return nil }
        return try? AES.GCM.open(box, using: secret, authenticating: extra)
    }

    func qrCodes(path: String) -> [String] {
        autoreleasepool { qrCodesCapped(path) }
    }

    private func qrCodesCapped(_ path: String) -> [String] {
        guard let source = CGImageSourceCreateWithURL(URL(fileURLWithPath: path) as CFURL, nil),
              let props = CGImageSourceCopyPropertiesAtIndex(source, 0, nil) as? [CFString: Any],
              let width = props[kCGImagePropertyPixelWidth] as? Int, let height = props[kCGImagePropertyPixelHeight] as? Int,
              width > 0, height > 0, width * height <= 100_000_000 else { return [] }
        let thumb: [CFString: Any] = [kCGImageSourceCreateThumbnailFromImageAlways: true, kCGImageSourceCreateThumbnailWithTransform: true,
                                      kCGImageSourceThumbnailMaxPixelSize: 3000, kCGImageSourceShouldCacheImmediately: true]
        guard let image = CGImageSourceCreateThumbnailAtIndex(source, 0, thumb as CFDictionary) else { return [] }
        let request = VNDetectBarcodesRequest()
        request.symbologies = [.qr]
        let handler = VNImageRequestHandler(cgImage: image, options: [:])
        let found = (try? handler.perform([request])) != nil ? (request.results ?? []).compactMap { $0.payloadStringValue } : []
        if !found.isEmpty { return found }
        let detector = CIDetector(ofType: CIDetectorTypeQRCode, context: nil, options: [CIDetectorAccuracy: CIDetectorAccuracyHigh])
        return (detector?.features(in: CIImage(cgImage: image)) ?? []).compactMap { ($0 as? CIQRCodeFeature)?.messageString }
    }

    func textHeight(font: String, index: Int32, weight: Int32, text: String, size: Float, wrap: Int32) -> Float {
        let made = Typefaces.font(font, index: Int(index), weight: CGFloat(weight), size: CGFloat(size))
        let setter = CTFramesetterCreateWithAttributedString(NSAttributedString(string: text, attributes: [.font: made]))
        let limit = CGSize(width: wrap > 0 ? CGFloat(wrap) : .greatestFiniteMagnitude, height: .greatestFiniteMagnitude)
        return Float(CTFramesetterSuggestFrameSizeWithConstraints(setter, CFRange(), nil, limit, nil).height)
    }

    func openSettings() {
        DispatchQueue.main.async {
            if let url = URL(string: UIApplication.openSettingsURLString) { UIApplication.shared.open(url) }
        }
    }
}
