import AVFoundation
import AmApp
import SwiftUI

struct QrScanner: View {
    let found: (String) -> Void
    @State private var access = AVCaptureDevice.authorizationStatus(for: .video)
    @Environment(\.scenePhase) private var phase

    var body: some View {
        ZStack {
            Color.black
            switch access {
            case .authorized:
                QrCamera(found: found)
                Finder().padding(.horizontal, 48).aspectRatio(1, contentMode: .fit).allowsHitTesting(false)
            case .notDetermined: Spinner()
            default:
                VStack(spacing: 16) {
                    label(tr(R.send_camera_blocked), 15, Am.OnDark).multilineTextAlignment(.center)
                    AccentPill(tr(R.camera_open_settings)) { openAppSettings() }
                }
                .padding(24)
            }
        }
        .task { if access == .notDetermined { _ = await AVCaptureDevice.requestAccess(for: .video); refresh() } }
        .onChange(of: phase) { _, now in if now == .active { refresh() } }
        #if DEBUG && targetEnvironment(simulator)
        .task { while !Task.isCancelled { if let text = UserDefaults.standard.string(forKey: "scan") { found(text) }; try? await Task.sleep(for: .seconds(1)) } }
        #endif
    }

    private func refresh() { access = AVCaptureDevice.authorizationStatus(for: .video) }
}

func openAppSettings() { if let url = URL(string: UIApplication.openSettingsURLString) { UIApplication.shared.open(url) } }

private struct Finder: View {
    var body: some View {
        GeometryReader { space in
            let side = min(space.size.width, space.size.height), arm = side * 0.18
            Path { path in
                for (x, y) in [(0.0, 0.0), (side, 0.0), (0.0, side), (side, side)] {
                    path.move(to: CGPoint(x: x == 0 ? arm : side - arm, y: y))
                    path.addLine(to: CGPoint(x: x, y: y))
                    path.addLine(to: CGPoint(x: x, y: y == 0 ? arm : side - arm))
                }
            }
            .stroke(Am.Accent, style: StrokeStyle(lineWidth: 4, lineCap: .round, lineJoin: .round))
        }
        .accessibilityHidden(true)
    }
}

private struct QrCamera: UIViewRepresentable {
    let found: (String) -> Void

    func makeUIView(context: Context) -> QrCameraView { QrCameraView(found: found) }
    func updateUIView(_ view: QrCameraView, context: Context) { view.found = found }
    static func dismantleUIView(_ view: QrCameraView, coordinator: ()) { view.stop() }
}

final class QrCameraView: UIView, AVCaptureMetadataOutputObjectsDelegate {
    var found: (String) -> Void
    private let session = AVCaptureSession()
    private let queue = DispatchQueue(label: "app.absentmotion.qr")
    private var turn: AVCaptureDevice.RotationCoordinator?
    private var watch: NSKeyValueObservation?

    override class var layerClass: AnyClass { AVCaptureVideoPreviewLayer.self }
    private var preview: AVCaptureVideoPreviewLayer { layer as! AVCaptureVideoPreviewLayer }

    init(found: @escaping (String) -> Void) {
        self.found = found
        super.init(frame: .zero)
        preview.session = session
        preview.videoGravity = .resizeAspectFill
        guard let camera = AVCaptureDevice.default(for: .video), let input = try? AVCaptureDeviceInput(device: camera), session.canAddInput(input) else { return }
        session.addInput(input)
        let output = AVCaptureMetadataOutput()
        guard session.canAddOutput(output) else { return }
        session.addOutput(output)
        output.setMetadataObjectsDelegate(self, queue: .main)
        guard output.availableMetadataObjectTypes.contains(.qr) else { return }
        output.metadataObjectTypes = [.qr]
        let turn = AVCaptureDevice.RotationCoordinator(device: camera, previewLayer: preview)
        self.turn = turn
        watch = turn.observe(\.videoRotationAngleForHorizonLevelPreview, options: [.initial, .new]) { [weak self] turn, _ in
            let angle = turn.videoRotationAngleForHorizonLevelPreview
            guard let connection = self?.preview.connection, connection.isVideoRotationAngleSupported(angle) else { return }
            connection.videoRotationAngle = angle
        }
        queue.async { [session] in session.startRunning() }
    }

    required init?(coder: NSCoder) { nil }

    func stop() { queue.async { [session] in session.stopRunning() } }

    func metadataOutput(_ output: AVCaptureMetadataOutput, didOutput objects: [AVMetadataObject], from connection: AVCaptureConnection) {
        if let text = objects.lazy.compactMap({ ($0 as? AVMetadataMachineReadableCodeObject)?.stringValue }).first { found(text) }
    }
}

struct QrPicture: View {
    let text: String

    var body: some View {
        ZStack {
            Color.white
            if let picture = Self.draw(text) { Image(uiImage: picture).interpolation(.none).resizable().scaledToFit().padding(14) }
        }
        .aspectRatio(1, contentMode: .fit).clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous)).accessibilityHidden(true)
    }

    static func draw(_ text: String) -> UIImage? {
        let filter = CIFilter(name: "CIQRCodeGenerator", parameters: ["inputMessage": Data(text.utf8), "inputCorrectionLevel": "M"])
        guard let made = filter?.outputImage, let cut = CIContext().createCGImage(made, from: made.extent) else { return nil }
        return UIImage(cgImage: cut)
    }
}
