import AmApp
import AVFoundation
import SwiftUI
import UIKit

@main
enum Launch {
    static func main() { Reads.shared.run(cell: { Cell() }, main: { AbsentMotionApp.main() }) }
}

struct AbsentMotionApp: App {
    @UIApplicationDelegateAdaptor(AppDelegate.self) private var appDelegate
    private let state: IosAppState

    init() {
        try? AVAudioSession.sharedInstance().setCategory(.playback, mode: .default)
        IosHost.shared.native = NativeHost()
        Drawn.shared.parts = Parts()
        IosHost.shared.useSystemBar()
        state = IosAppKt.startApp()
        Typing.watch()
    }

    var body: some SwiftUI.Scene {
        WindowGroup { RootView(app: state).onOpenURL { url in Opened.take(url) } }
    }
}

enum Typing {
    static func watch() {
        for (began, ended) in [(UITextField.textDidBeginEditingNotification, UITextField.textDidEndEditingNotification), (UITextView.textDidBeginEditingNotification, UITextView.textDidEndEditingNotification)] {
            NotificationCenter.default.addObserver(forName: began, object: nil, queue: .main) { _ in DeskTyping.shared.active += 1 }
            NotificationCenter.default.addObserver(forName: ended, object: nil, queue: .main) { _ in DeskTyping.shared.active = max(0, DeskTyping.shared.active - 1); KeyView.regain() }
        }
    }
}

final class AppDelegate: NSObject, UIApplicationDelegate {
    func application(_ application: UIApplication, supportedInterfaceOrientationsFor window: UIWindow?) -> UIInterfaceOrientationMask {
        if UIDevice.current.userInterfaceIdiom == .pad { return .all }
        return IosHost.shared.allowLandscape() ? .allButUpsideDown : .portrait
    }
}

enum Orientation {
    static func refresh() {
        guard UIDevice.current.userInterfaceIdiom != .pad else { return }
        let allowLandscape = IosHost.shared.allowLandscape()
        for scene in UIApplication.shared.connectedScenes.compactMap({ $0 as? UIWindowScene }) {
            for window in scene.windows {
                window.rootViewController?.setNeedsUpdateOfSupportedInterfaceOrientations()
            }
            if !allowLandscape {
                scene.requestGeometryUpdate(.iOS(interfaceOrientations: .portrait)) { _ in }
            }
        }
    }
}

enum Opened {
    static func take(_ url: URL) {
        DispatchQueue.global().async {
            let inbox = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0]
                .appendingPathComponent("AbsentMotion/opened/\(UUID().uuidString)")
            try? FileManager.default.createDirectory(at: inbox, withIntermediateDirectories: true)
            let scoped = url.startAccessingSecurityScopedResource()
            defer { if scoped { url.stopAccessingSecurityScopedResource() } }
            var copied: URL?
            NSFileCoordinator().coordinate(readingItemAt: url, options: .withoutChanges, error: nil) { readable in
                copied = Files.copyIn(readable, to: inbox, name: url.lastPathComponent)
            }
            guard let copied else { return }
            let systemInbox = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
                .appendingPathComponent("Inbox").resolvingSymlinksInPath().path + "/"
            if url.resolvingSymlinksInPath().path.hasPrefix(systemInbox) { try? FileManager.default.removeItem(at: url) }
            IosHost.shared.opened(paths: [copied.path])
        }
    }
}
