@testable import AbsentMotion
import AmApp
import AVFoundation
import SwiftUI
import XCTest

@MainActor
final class AppTests: XCTestCase {
    private let samples = ["audit", "easing", "media", "shapes", "styles", "text"]
    private var made: [String] = []

    private var app: IosAppState { IosHost.shared.state! }

    override func tearDown() async throws {
        if app.editor != nil {
            try await app.close()
            try await until("editor closed") { timeline == nil }
        }
        made.forEach { app.store.delete(id: $0, aiDir: nil, keep: false) }
        made = []
    }

    private func sample(_ name: String) throws -> AmApp.Scene {
        let folder = try XCTUnwrap(Bundle.main.resourceURL?.appending(path: "samples"))
        let xml = try String(contentsOf: folder.appending(path: "scenes/\(name).xml"), encoding: .utf8)
        return AmApp.Scene.companion.parse(xml: xml.replacingOccurrences(of: "testdata/media/", with: folder.appending(path: "media").absoluteString + "/"))
    }

    private func open(_ name: String) async throws -> EditorState {
        let id = app.store.create(scene: try sample(name))
        made.append(id)
        try await app.open(id: id)
        return try XCTUnwrap(app.editor)
    }

    private func export(_ kind: ExportKind, _ scene: AmApp.Scene, frame: Int32 = 0, smoothing: Int = 0) async throws -> URL {
        let folder = FileManager.default.temporaryDirectory.appending(path: "test-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        addTeardownBlock { try? FileManager.default.removeItem(at: folder) }
        let host = ExportHost(app: app, whole: scene, frame: frame, fromList: true, saved: nil) {}
        host.start()
        defer { host.stop() }
        try await until("export session") { host.session != nil }
        if kind == .video { host.methods(kind: kind)[smoothing].pick() }
        let exporter = Exporter(context: Droid.context, engine: app.engine, store: FolderExport(dir: File(path: folder.path)), access: MediaAccess.companion.forApp(context: Droid.context), bundles: nil, stage: nil, videos: nil, sounds: nil)
        let result = try await exporter.export(kind: kind, scene: scene, s: host.settings(kind: kind), frame: frame, name: "test", note: { _ in }, community: nil, includeAddedEffects: false) { _ in }
        return URL(filePath: try XCTUnwrap(result.uris.first?.path))
    }

    private func until(_ what: String, seconds: Int = 10, _ done: () -> Bool) async throws {
        for _ in 0..<(seconds * 10) where !done() { try await Task.sleep(for: .milliseconds(100)) }
        XCTAssertTrue(done(), what)
    }

    private func find<T: UIView>(_ type: T.Type, in view: UIView) -> T? {
        view as? T ?? view.subviews.lazy.compactMap { self.find(type, in: $0) }.first
    }

    private var timeline: TimelineSurface? {
        UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.flatMap(\.windows).lazy.compactMap { self.find(TimelineSurface.self, in: $0) }.first
    }

    private func undated(_ xml: String) -> String { xml.replacing(#/ modifiedTime="\d+"/#, with: "") }

    private func pixels(_ picture: CGImage, _ width: Int, _ height: Int) -> [UInt8] {
        var bytes = [UInt8](repeating: 0, count: width * height * 4)
        CGContext(data: &bytes, width: width, height: height, bitsPerComponent: 8, bytesPerRow: width * 4, space: CGColorSpace(name: CGColorSpace.sRGB)!, bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)?
            .draw(picture, in: CGRect(x: 0, y: 0, width: width, height: height))
        return bytes
    }

    private func colours(_ picture: CGImage) -> Int {
        let side = 64
        var pixels = [UInt32](repeating: 0, count: side * side)
        let context = CGContext(data: &pixels, width: side, height: side, bitsPerComponent: 8, bytesPerRow: side * 4, space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)
        context?.draw(picture, in: CGRect(x: 0, y: 0, width: side, height: side))
        return Set(pixels).count
    }

    func testSampleProjectsStayTheSameWhenSaved() throws {
        for name in samples {
            let scene = try sample(name), id = app.store.create(scene: scene)
            made.append(id)
            let before = undated(scene.toXml()), after = undated(try XCTUnwrap(app.store.load(id: id)).toXml())
            XCTAssertTrue(before == after, "\(name) changed")
        }
    }

    func testEverySampleProjectDrawsAPicture() async throws {
        for name in samples {
            let file = try await export(.frame, try sample(name), frame: 15)
            let picture = try XCTUnwrap(UIImage(contentsOfFile: file.path)?.cgImage, name)
            XCTAssertGreaterThan(colours(picture), 8, "\(name) is blank")
        }
    }

    func testAProjectGoesIntoAFolderAndComesBackWhenItIsDeleted() async throws {
        let host = HomeHost(app: app), id = app.store.create(scene: try sample("shapes")), name = "Folder \(UUID().uuidString)"
        made.append(id)
        host.reload()
        try await until("the list") { host.projects.contains { $0.id == id } }
        let info = try XCTUnwrap(host.projects.first { $0.id == id })
        host.makeFolder(name: name, infos: [info])
        try await until("the folder") { host.folders.all.contains { $0.name == name } }
        let folder = try XCTUnwrap(host.folders.all.first { $0.name == name })
        XCTAssertFalse(host.rows(query: "").contains { $0.info?.id == id })
        XCTAssertEqual(host.rows(query: "").first { $0.folder?.id == folder.id }?.items.map(\.id), [id])
        XCTAssertTrue(host.rows(query: info.title).contains { $0.info?.id == id })
        host.folder = folder
        XCTAssertEqual(host.rows(query: "").compactMap { $0.info?.id }, [id])
        host.tab = 1
        host.tab = 0
        XCTAssertNil(host.folder)
        host.remove(folder: folder)
        try await until("the folder is gone") { !host.folders.all.contains { $0.name == name } }
        XCTAssertTrue(host.rows(query: "").contains { $0.info?.id == id })
    }

    func testTextPhysicsFallsAsOnAComputer() async throws {
        let folder = URL(filePath: #filePath).appending(path: "../../../../testdata/physics").standardizedFileURL
        let scene = AmApp.Scene.companion.parse(xml: try String(contentsOf: folder.appending(path: "text.xml"), encoding: .utf8))
        let file = try await export(.frame, scene, frame: 45)
        let drawn = pixels(try XCTUnwrap(UIImage(contentsOfFile: file.path)?.cgImage), 640, 360)
        let expected = pixels(try XCTUnwrap(UIImage(contentsOfFile: folder.appending(path: "text-1500.png").path)?.cgImage), 640, 360)
        let off = stride(from: 0, to: drawn.count, by: 4).filter { i in (0..<3).contains { abs(Int(drawn[i + $0]) - Int(expected[i + $0])) > 48 } }.count
        XCTAssertLessThan(off, 400, "\(off) pixels differ")
    }

    func testAProjectArrivesFromAComputerWithTheRightCodeOnly() async throws {
        let zeros = Data(count: 32), once = Data(count: 12), native = try XCTUnwrap(IosHost.shared.native)
        let sealed = try XCTUnwrap(native.aesGcm(seal: true, key: zeros, nonce: once, extra: Data(), body: Data(count: 16)))
        XCTAssertEqual(sealed.map { String(format: "%02x", $0) }.joined(), "cea7403d4d606b6e074ec5d3baf39d18d0d1c8a799996bf0265b98b5d48ab919")
        XCTAssertNil(native.aesGcm(seal: false, key: zeros, nonce: once, extra: Data([1]), body: sealed))

        let file = try await export(.package, try sample("media")), send = DeviceSend.shared, before = Set(app.store.list(includeDamaged: false).map(\.id))
        let server = LinkServer(name: "Computer", computer: true, sends: true, wifi: nil, hosts: { ["127.0.0.1"] }, now: { KotlinLong(value: Int64(Date().timeIntervalSince1970 * 1000)) }, bind: InetAddress.companion.getLoopbackAddress())
        nonisolated(unsafe) let listening = server
        nonisolated(unsafe) var joined: LinkChannel?
        let accepted = expectation(description: "accepted")
        Thread.detachNewThread { joined = listening.accept(); accepted.fulfill() }
        let code = server.issue()
        let forged = LinkCode(hosts: code.hosts, port: code.port, name: code.name, key: KotlinByteArray(size: 32), expires: code.expires, sends: true, computer: true, wifi: nil, version: code.version)

        send.scan(context: Droid.context, project: nil)
        XCTAssertTrue(send.scanned(context: Droid.context, text: forged.text()))
        try await until("a wrong code is refused") { send.view == .problem }
        send.close()
        send.scan(context: Droid.context, project: nil)
        XCTAssertTrue(send.scanned(context: Droid.context, text: code.text()))
        await fulfillment(of: [accepted], timeout: 10)
        let channel = try XCTUnwrap(joined), size = Int64(try file.resourceValues(forKeys: [.fileSizeKey]).fileSize ?? 0)
        _ = try await DeviceLinkKt.greet(channel: channel, me: Peer(id: "computer", name: "Computer", computer: true, sends: true), client: false)
        _ = try await DeviceLinkKt.sendProject(channel: channel, offer: Offer(title: "Sent", size: size, pictures: 0, project: "sent", back: nil), file: File(path: file.path), onPlan: { _ in }, onProgress: { _ in })
        try await until("the project arrived") { send.view == .done }
        let id = try XCTUnwrap(send.result)
        made.append(id)
        XCTAssertFalse(before.contains(id))
        XCTAssertEqual(app.store.load(id: id)?.layers.count, try sample("media").layers.count)
        send.close()
        channel.close()
        server.close()
    }

    func testALightCopyShowsTheSameVideoUntilItIsRemoved() async throws {
        let state = try await open("media"), context = Droid.context
        let uri = try XCTUnwrap(state.project.videoUris().first), host = ProxyHost(uri: uri)
        host.start()
        defer { host.stop() }
        XCTAssertFalse(VideoProxies.shared.has(context: context, uri: uri))
        host.toggle()
        try await until("the copy is made", seconds: 40) { VideoProxies.shared.has(context: context, uri: uri) && host.proxied }
        let folder = URL(filePath: VideoProxies.shared.dir(context: context).path)
        let copies = try FileManager.default.contentsOfDirectory(at: folder, includingPropertiesForKeys: nil).filter { $0.pathExtension == "mp4" }
        let copy = AVURLAsset(url: try XCTUnwrap(copies.first)), original = AVURLAsset(url: try XCTUnwrap(URL(string: uri)))
        let made = try await copy.load(.duration).seconds, whole = try await original.load(.duration).seconds
        XCTAssertEqual(made, whole, accuracy: 0.1)
        var pictures: [[UInt8]] = []
        for asset in [copy, original] {
            let reader = AVAssetImageGenerator(asset: asset)
            reader.requestedTimeToleranceBefore = .zero
            reader.requestedTimeToleranceAfter = .zero
            pictures.append(pixels(try await reader.image(at: CMTime(seconds: 0.5, preferredTimescale: 600)).image, 64, 64))
        }
        XCTAssertLessThan(zip(pictures[0], pictures[1]).reduce(0) { $0 + abs(Int($1.0) - Int($1.1)) } / pictures[0].count, 8)
        host.toggle()
        try await until("the copy is gone") { !VideoProxies.shared.has(context: context, uri: uri) && !host.proxied }
        XCTAssertFalse(copies.contains { FileManager.default.fileExists(atPath: $0.path) })
    }

    func testAPictureDroppedIntoTheEditorBecomesALayer() async throws {
        let state = try await open("shapes"), host = EditorHost(state: state), before = state.scene.layers.count
        let picture = FileManager.default.temporaryDirectory.appending(path: "dropped-\(UUID().uuidString).png")
        try XCTUnwrap(UIGraphicsImageRenderer(size: CGSize(width: 40, height: 30)).image { UIColor.red.setFill(); $0.fill(CGRect(x: 0, y: 0, width: 40, height: 30)) }.pngData()).write(to: picture)
        addTeardownBlock { try? FileManager.default.removeItem(at: picture) }
        MediaPick(inbox: URL(filePath: host.dropFolder()), stillsOnly: false) { paths in DispatchQueue.main.async { host.dropped(paths: paths, link: nil) } }.load([try XCTUnwrap(NSItemProvider(contentsOf: picture))])
        try await until("a new layer") { state.scene.layers.count == before + 1 }
        XCTAssertNotNil(state.selected?.mediaFill)
        host.stop()
    }

    func testDroppedAndPastedFilesDoNotStayASecondTimeForGood() async throws {
        let host = EditorHost(state: try await open("shapes")), inbox = URL(filePath: host.dropFolder())
        let old = inbox.appending(path: "old-\(UUID().uuidString).png"), new = inbox.appending(path: "new-\(UUID().uuidString).png")
        addTeardownBlock { for file in [old, new] { try? FileManager.default.removeItem(at: file) } }
        for file in [old, new] { try Data([1]).write(to: file) }
        try FileManager.default.setAttributes([.modificationDate: Date(timeIntervalSinceNow: -2 * 86_400)], ofItemAtPath: old.path)
        IosPick.shared.forgetOld()
        XCTAssertFalse(FileManager.default.fileExists(atPath: old.path))
        XCTAssertTrue(FileManager.default.fileExists(atPath: new.path))
        host.stop()
    }

    func testATemplateGoesIntoTheOpenProject() async throws {
        let store = TemplateStore(context: Droid.context), scene = try sample("shapes")
        let template = try await store.add(scene: scene, timeMs: 0, engine: app.engine)
        addTeardownBlock { store.delete(id: template) }
        let state = try await open("styles"), before = state.scene.layers.count
        EmbedRequest.shared.templateId = template
        let host = TemplateHost(app: app, id: template, into: state)
        host.load()
        try await until("the template is read") { host.template_ != nil }
        host.proceed()
        try await until("the template is a layer") { state.scene.layers.count == before + 1 && EmbedRequest.shared.templateId == nil }
        host.stop()
        XCTAssertEqual(state.selected?.kind, "embedScene")
        state.undo()
        XCTAssertEqual(state.scene.layers.count, before)
    }

    func testAnEarlierVersionComesBackInTheOpenProject() async throws {
        let state = try await open("shapes"), id = state.projectId, before = state.scene.layers.count
        let version = try XCTUnwrap(app.store.versions.list(id: id).first)
        state.selectedId = KotlinLong(value: state.scene.layers[0].id)
        state.deleteSelected()
        XCTAssertLessThan(state.scene.layers.count, before)
        state.historyOpen = true
        try await app.restoreVersion(id: id, version: version)
        let now = try XCTUnwrap(app.editor)
        XCTAssertFalse(now === state)
        XCTAssertEqual(now.scene.layers.count, before)
    }

    func testTheDeviceCheckFinishesAndNamesTheFormats() async throws {
        let host = PhoneCheckHost(app: app)
        host.run()
        try await until("the check is done", seconds: 40) { host.finished && !host.running }
        host.stop()
        XCTAssertFalse(host.failed)
        XCTAssertNotNil(host.speed)
        XCTAssertNotNil(host.formats.first?.second)
    }

    func testPasteTakesWhateverWasCopiedLast() async throws {
        let state = try await open("shapes"), context = Droid.context
        let picture = UIGraphicsImageRenderer(size: CGSize(width: 4, height: 4)).image { UIColor.red.setFill(); $0.fill(CGRect(x: 0, y: 0, width: 4, height: 4)) }
        UIPasteboard.general.image = picture
        state.selectedId = KotlinLong(value: state.scene.layers[0].id)
        state.doCopySelected()
        XCTAssertTrue(IosPlatformKt.layerCopyOnClipboard(context: context))
        UIPasteboard.general.image = picture
        XCTAssertFalse(IosPlatformKt.layerCopyOnClipboard(context: context))
        UIPasteboard.general.items = []
    }

    func testAnExportedVideoPlaysWithSound() async throws {
        let scene = try sample("media"), file = try await export(.video, scene), asset = AVURLAsset(url: file)
        let video = try await asset.loadTracks(withMediaType: .video), sound = try await asset.loadTracks(withMediaType: .audio), length = try await asset.load(.duration).seconds
        XCTAssertEqual(video.count, 1)
        XCTAssertEqual(sound.count, 1)
        XCTAssertEqual(length, Double(scene.totalTime) / 1000, accuracy: 0.15)
        let picture = try await AVAssetImageGenerator(asset: asset).image(at: CMTime(seconds: length / 2, preferredTimescale: 600)).image
        XCTAssertGreaterThan(colours(picture), 8)
    }

    func testBlendAndOpticalFlowFillTheFramesInBetween() async throws {
        let slow = try sample("media").toXml().replacing("speed=\"1.000000\"", with: "speed=\"0.250000\"").replacing(#/totalTime="\d+"/#, with: "totalTime=\"1000\"", maxReplacements: 1)
        XCTAssertTrue(slow.contains("speed=\"0.250000\""))
        var pictures = [[UInt8]]()
        for method in 0..<3 {
            let asset = AVURLAsset(url: try await export(.video, AmApp.Scene.companion.parse(xml: slow), smoothing: method)), reader = AVAssetImageGenerator(asset: asset)
            reader.requestedTimeToleranceBefore = .zero
            reader.requestedTimeToleranceAfter = .zero
            pictures.append(pixels(try await reader.image(at: CMTime(value: 14, timescale: 30)).image, 540, 960))
        }
        for (a, b) in [(0, 1), (0, 2), (1, 2)] { XCTAssertGreaterThan(zip(pictures[a], pictures[b]).filter { abs(Int($0) - Int($1)) > 40 }.count, 200, "\(a) and \(b)") }
    }

    func testAlightProjectsOpenWithTheirLayersAndEffects() async throws {
        let folder = URL(filePath: #filePath).appending(path: "../../../../testdata/alight").standardizedFileURL
        for name in ["move-transform", "effects-fixture"] {
            let copy = FileManager.default.temporaryDirectory.appending(path: "\(name).xml"), xml = try String(contentsOf: folder.appending(path: "\(name).xml"), encoding: .utf8)
            XCTAssertTrue(xml.contains("com.alightcreative.motion"))
            try xml.write(to: copy, atomically: true, encoding: .utf8)
            defer { try? FileManager.default.removeItem(at: copy) }
            app.openLater(files: [File(path: copy.path)])
            try await until("\(name) is imported") { app.editor != nil || !app.imported.isEmpty }
            if app.editor == nil {
                let id = try XCTUnwrap(app.imported.first).id
                app.imported = []
                made.append(id)
                try await app.open(id: id)
            }
            let state = try XCTUnwrap(app.editor)
            made.append(state.projectId)
            XCTAssertEqual(state.scene.layers.count, xml.components(separatedBy: "<shape ").count - 1, name)
            XCTAssertEqual(state.scene.layers.reduce(0) { $0 + $1.effects.count }, xml.components(separatedBy: "<effect ").count - 1, name)
            let file = try await export(.frame, state.scene, frame: 15), picture = try XCTUnwrap(UIImage(contentsOfFile: file.path)?.cgImage, name)
            XCTAssertGreaterThan(colours(picture), 1, "\(name) is blank")
            try await app.close()
            try await until("editor closed") { timeline == nil }
        }
    }

    func testAMissingFontIsFetchedWhenAProjectOpens() async throws {
        let library = try XCTUnwrap(app.engine.fonts), scene = AmApp.Scene.companion.parse(xml: try sample("text").toXml().replacing("Pacifico", with: "Creepster"))
        let name = try XCTUnwrap(scene.fontNames().first { $0.contains("Creepster") })
        _ = try await library.resolve(name: name, download: false)?.delete()
        let gone = try await library.resolve(name: name, download: false)
        XCTAssertNil(gone)
        let id = app.store.create(scene: scene)
        made.append(id)
        try await app.open(id: id)
        for _ in 0..<40 {
            if try await library.resolve(name: name, download: false) != nil { return }
            try await Task.sleep(for: .milliseconds(500))
        }
        do { _ = try await URLSession.shared.data(from: XCTUnwrap(URL(string: "https://fonts.gstatic.com"))) } catch { throw XCTSkip("no connection to the font server") }
        XCTFail("\(name) was not fetched")
    }

    func testADamagedToolIsRefusedInsteadOfClosingTheApp() async throws {
        let file = FileManager.default.temporaryDirectory.appending(path: "broken.amtool")
        try Data("not a tool".utf8).write(to: file)
        defer { try? FileManager.default.removeItem(at: file) }
        do {
            _ = try await ToolStore(context: Droid.context).review(context: Droid.context, uri: Uri.companion.fromFile(file: File(path: file.path)))
            XCTFail("a broken tool was accepted")
        } catch {}
    }

    func testAFileNestedTooDeepIsRefusedInsteadOfClosingTheApp() throws {
        let file = URL(filePath: Droid.context.filesDir.path).appending(path: "themes/custom999999.json")
        try FileManager.default.createDirectory(at: file.deletingLastPathComponent(), withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: file) }
        for step in ["[", "{\"a\":"] {
            try Data(("{\"a\":" + String(repeating: step, count: 100_000)).utf8).write(to: file)
            XCTAssertNil(Themes.shared.custom(context: Droid.context, id: "custom999999"))
        }
    }

    func testATextFullOfAmpersandsIsReadAtOnce() {
        let start = ContinuousClock.now
        let scene = AmApp.Scene.companion.parse(xml: "<scene title=\"" + String(repeating: "&", count: 400_000) + "\"/>")
        XCTAssertEqual(scene.title.utf8.count, 400_000)
        XCTAssertLessThan(ContinuousClock.now - start, .seconds(5))
    }

    func testAwaitedFunctionsComeBackOnTheMainThread() async throws {
        _ = try await open("shapes")
        XCTAssertTrue(Thread.isMainThread)
        try await app.close()
        XCTAssertTrue(Thread.isMainThread)
        XCTAssertNil(app.editor)
    }

    func testThePreviewFitsAfterEveryChangeOfQuality() async throws {
        let state = try await open("shapes"), before = app.settings.previewQuality
        defer { app.settings.previewQuality = before }
        try await until("first picture") { state.engine.output.fits }
        for turn in 0..<40 {
            app.settings.previewQuality = turn % 2 == 0 ? .quarter : .full
            try await Task.sleep(for: .milliseconds(60))
            XCTAssertTrue(state.engine.output.fits, "change \(turn)")
        }
    }

    func testDrawnPicturesAreNotAllKept() {
        for _ in 0..<40 { autoreleasepool { _ = DrawnPictures.shared.of(image: Bitmap.companion.createBitmap(w: 2048, h: 1024, config: .argb8888).asImageBitmap()) } }
        XCTAssertGreaterThan(DrawnPictures.shared.pixels, 0)
        XCTAssertLessThanOrEqual(DrawnPictures.shared.pixels, 32 * 1024 * 1024)
    }

    func testEffectPicturesAreDecodedBeforeTheyReachTheScreen() async throws {
        let state = try await open("shapes")
        var found: EffectDefinition?
        try await until("effects library") {
            found = (ClockKt.live(flow: state.engine.effects) as? EffectCatalog)?.definitions.first { $0.key == "copies3d" }
            return found != nil
        }
        let catalog = try XCTUnwrap(ClockKt.live(flow: state.engine.effects) as? EffectCatalog), path = try XCTUnwrap(found?.thumbnail)
        guard case .moving(let frames) = await EffectPictures.shared.load(catalog, path, keep: false, still: false) else { return XCTFail("no moving picture") }
        guard case .still(let still) = await EffectPictures.shared.load(catalog, path, keep: false, still: true) else { return XCTFail("no picture") }
        XCTAssertNotNil(CGImageSourceCreateImageAtIndex(frames.source, 20, nil)?.utType, "a picture that is not decoded names its file type")
        XCTAssertNil(frames.frame(20)?.utType)
        XCTAssertNil(still.utType)
        XCTAssertEqual(frames.frame(20)?.width, still.width)
    }

    func testAPanelScrollsWhenTheFingerStartsOnARuler() {
        final class Down: UIPanGestureRecognizer {
            override func velocity(in view: UIView?) -> CGPoint { CGPoint(x: 0, y: -400) }
        }
        for ruler in [RulerView(), EffectRulerView()] as [UIView] {
            let list = UIScrollView(), scroll = Down(), own = Down()
            list.addSubview(ruler)
            list.addGestureRecognizer(scroll)
            ruler.addGestureRecognizer(own)
            XCTAssertTrue(ruler.gestureRecognizerShouldBegin(scroll), "\(type(of: ruler)) stops the list")
            XCTAssertFalse(ruler.gestureRecognizerShouldBegin(own), "\(type(of: ruler)) turns on its own")
        }
    }

    func testEveryShortcutHasAKey() {
        let chords = IosKeys.shared.chords()
        XCTAssertGreaterThan(chords.count, 20)
        for chord in chords { XCTAssertNotNil(KeyView.input(Int(chord.code)), "\(chord.action)") }
    }

    func testTheTimelineShowsTheChosenLayerAndKeepsItsVoiceOverRows() async throws {
        let state = try await open("shapes")
        state.selectedId = KotlinLong(value: try XCTUnwrap(state.scene.layers.first).id)
        var surface: TimelineSurface?
        try await until("timeline") {
            surface = timeline
            return surface?.accessibilityElements?.isEmpty == false
        }
        try await Task.sleep(for: .seconds(1))
        let first = try XCTUnwrap(surface?.accessibilityElements as? [NSObject]), second = try XCTUnwrap(surface?.accessibilityElements as? [NSObject])
        XCTAssertFalse(first.isEmpty)
        XCTAssertTrue(first.elementsEqual(second) { $0 === $1 })
        XCTAssertTrue(first.contains { $0.accessibilityTraits.contains(.selected) }, "the chosen layer is out of view")
    }

    func testARealLinkIsSavedWithPictureAndSound() async throws {
        let links = (ProcessInfo.processInfo.environment["AM_REAL_DOWNLOADS"] ?? "").split(separator: " ").map(String.init)
        try XCTSkipIf(links.isEmpty, "set TEST_RUNNER_AM_REAL_DOWNLOADS to one or more links")
        let addOn = DownloaderAddOn.shared
        if !addOn.ready { addOn.get(tell: false) }
        try await until("add-on", seconds: 60) { addOn.ready || addOn.problem != 0 }
        XCTAssertTrue(addOn.ready, tr(addOn.problem))
        let work = DownloaderWork(app: app)
        defer { work.close() }
        for link in links {
            let started = Date()
            work.type(next: link)
            try await until("link", seconds: 120) { work.warns || work.canStart }
            XCTAssertFalse(work.warns, work.status)
            print("\(work.title) | \(work.status) | \(work.qualityNames) | \(Int(Date().timeIntervalSince(started))) s")
            for mode in 0..<3 {
                work.saveAs(index: Int32(mode))
                guard !work.qualityNames.isEmpty else { print("mode \(mode): not offered"); continue }
                work.pick(index: Int32(work.qualityNames.count - 1))
                work.start()
                try await until("download", seconds: 120) { !work.running }
                XCTAssertNil(work.failed)
                let path = try XCTUnwrap(work.savedAny?.path)
                addTeardownBlock { try? FileManager.default.removeItem(atPath: path) }
                let asset = AVURLAsset(url: URL(filePath: path))
                let video = try await asset.loadTracks(withMediaType: .video).count, audio = try await asset.loadTracks(withMediaType: .audio).count
                print("mode \(mode): \(path.split(separator: "/").last ?? "") video \(video) audio \(audio) | \(work.savedText)")
                XCTAssertEqual(video > 0, mode != 2)
                XCTAssertEqual(audio > 0, mode != 1)
            }
        }
    }
}
