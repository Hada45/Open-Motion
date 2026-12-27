import AmApp
import SwiftUI

private let marker = Color(red: 1, green: 0x3B / 255, blue: 0x30 / 255)

struct AiRemoveDialog: View {
    let tools: AiTools
    let scene: Scene

    var body: some View {
        if tools.removeSetup != nil {
            Hosted(make: { RemoveHost(tools: tools, scene: scene) }, start: { $0.start() }, stop: { $0.stop() }) { host in Dialog(host: host) }
        }
    }
}

private struct Dialog: View {
    let host: RemoveHost
    @State private var brush = false

    var body: some View {
        let downloading = host.downloading
        AppDialog(cancel: { if !downloading { host.close() } }, fill: Am.Field, title: { label(tr(AiAction.remove.title), 19, Am.OnDark, .semibold) }, content: {
            ScrollView(showsIndicators: false) { if host.installed { picker } else { download } }.capped(560)
        }, buttons: {
            DialogPill(tr(R.cancel), primary: false, editor: true) { if downloading { host.cancelDownload() } else { host.close() } }
            if host.installed { DialogPill(tr(R.start), enabled: host.canStart) { host.begin() } }
            else { DialogPill(tr(downloading ? R.ai_downloading_model : R.caption_download), enabled: !downloading) { host.download() } }
        })
    }

    private var download: some View {
        VStack(alignment: .leading, spacing: 0) {
            label(tr(R.ai_model_remove_strong), 15, Am.OnDark, .semibold)
            label(tr(R.remove_strong_hint, host.modelSize), 13, Am.Caption).lineSpacing(2.5).padding(.top, 6).wide(.leading)
            if host.downloading {
                label(tr(R.ai_downloading_model), 13, Am.OnDark).padding(.top, 14)
                ProgressLine(value: Double(host.progress)).padding(.top, 8)
            }
            if let failure = host.failure { label(failure, 12, Am.Warning).lineSpacing(1.7).padding(.top, 10).wide(.leading) }
        }
        .padding(14).wide(.leading).background(Am.PanelInset).rounded(12)
    }

    private var picker: some View {
        VStack(alignment: .leading, spacing: 0) {
            pills
            RemovePicker(host: host, brush: brush).padding(.top, 10)
            label(tr(brush ? R.remove_hint_brush : R.remove_hint_tap), 12, Am.Caption).lineSpacing(1.7).lineLimit(2).frame(minHeight: 32, alignment: .topLeading).wide(.leading).padding(.top, 6)
            grow
            note
        }
    }

    private var pills: some View {
        HStack(spacing: 0) {
            ForEach([false, true], id: \.self) { option in
                let on = option == brush
                Press(tr(option ? R.remove_brush : R.remove_tap), scale: 1, action: { if !on { brush = option } }) {
                    label(tr(option ? R.remove_brush : R.remove_tap), 12, on ? Am.Accent : Am.OnDark).lineLimit(2).multilineTextAlignment(.center).frame(maxWidth: .infinity, minHeight: 32).background(on ? Am.FieldHi : .clear).rounded(5).padding(2)
                }
                .accessibilityAddTraits(on ? .isSelected : [])
            }
        }
        .frame(minHeight: 36).background(Am.PanelInset).rounded(6).padding(.top, 6)
    }

    private var grow: some View {
        HStack(spacing: 0) {
            label(tr(R.remove_grow), 14, Am.OnDark).lineLimit(2).frame(width: 96, alignment: .leading)
            ThinSlider(Float(host.grow), range: 0...Float(host.maxGrow)) { host.grow(value: Int32($0.rounded())) }.accessibilityLabel(tr(R.remove_grow)).accessibilityValue("\(host.grow)")
            label("\(host.grow)", 14, Am.OnDark).lineLimit(1).frame(width: 36, alignment: .trailing)
        }
        .frame(height: 44)
    }

    private var note: some View {
        let text: String
        if !host.hasMedia { text = tr(R.aibrowser_no_size) }
        else if host.tooLong { text = trn(P.aibrowser_too_long, host.minutes, "\(host.minutes)") }
        else {
            let first = host.estimate ?? tr(host.image ? R.ai_checking_device : R.ai_checking_phone)
            text = host.missing > 0 ? first + "\n" + tr(R.ai_download_once, host.missingText) : first
        }
        let warn = host.tooLong || host.cannot
        return HStack(alignment: .top, spacing: 0) {
            if host.cannot && !host.tooLong { Icon(ExportIcons.shared.Warning, 16, Am.Warning).padding(.trailing, 6) }
            label(text, 12, warn ? Am.Warning : Am.Caption).lineSpacing(2.7).wide(.leading)
        }
        .frame(minHeight: 40, alignment: .top).padding(.top, 12)
    }
}

private struct RemovePicker: View {
    let host: RemoveHost
    let brush: Bool
    @State private var drawing: [CGPoint] = []

    var body: some View {
        GeometryReader { space in
            let width = Float(space.size.width), height = Float(space.size.height)
            ZStack {
                if let picture = host.picture {
                    layers(picture, space.size, width, height)
                    if !host.empty {
                        Press(tr(R.remove_clear), scale: 1, action: { host.clear() }) {
                            label(tr(R.remove_clear), 13, .white).lineLimit(1).padding(.horizontal, 12).frame(height: 30).background(Color.black.opacity(0.6), in: Capsule())
                        }
                        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading).padding(6)
                    }
                } else { label(tr(R.about_loading), 12, Am.Caption) }
            }
            .frame(width: space.size.width, height: space.size.height)
        }
        .frame(height: 240).background(Am.PanelInset).rounded(6)
    }

    private func layers(_ picture: UIImage, _ size: CGSize, _ width: Float, _ height: Float) -> some View {
        let box = host.box(width: width, height: height).map { $0.map { CGFloat(truncating: $0) } } ?? [0, 0, 0, 0]
        let frame = CGRect(x: box[0], y: box[1], width: max(box[2], 1), height: max(box[3], 1))
        return ZStack(alignment: .topLeading) {
            Image(uiImage: picture).resizable().frame(width: frame.width, height: frame.height).offset(x: frame.minX, y: frame.minY)
            if let overlay = host.overlay { Image(uiImage: overlay).resizable().frame(width: frame.width, height: frame.height).offset(x: frame.minX, y: frame.minY) }
            Canvas { c, _ in marks(c, frame, width, height) }.allowsHitTesting(false)
        }
        .frame(width: size.width, height: size.height, alignment: .topLeading).contentShape(Rectangle()).gesture(brush ? stroke(width, height) : nil).gesture(brush ? nil : tap(width, height))
        .accessibilityLabel(tr(brush ? R.remove_hint_brush : R.remove_hint_tap))
    }

    private func marks(_ c: GraphicsContext, _ frame: CGRect, _ width: Float, _ height: Float) {
        if !drawing.isEmpty {
            let path = Path { p in drawing.enumerated().forEach { i, at in if i == 0 { p.move(to: at) } else { p.addLine(to: at) } } }
            c.stroke(path, with: .color(marker.opacity(0.6)), style: StrokeStyle(lineWidth: 0.05 * min(frame.width, frame.height), lineCap: .round, lineJoin: .round))
        }
        for pt in host.taps(width: width, height: height) {
            let at = CGPoint(x: CGFloat(pt.x), y: CGFloat(pt.y))
            c.fill(Path(ellipseIn: CGRect(x: at.x - 10.5, y: at.y - 10.5, width: 21, height: 21)), with: .color(.black.opacity(0.55)))
            c.fill(Path(ellipseIn: CGRect(x: at.x - 9, y: at.y - 9, width: 18, height: 18)), with: .color(Am.Accent))
            c.fill(Path(ellipseIn: CGRect(x: at.x - 3, y: at.y - 3, width: 6, height: 6)), with: .color(.white))
        }
    }

    private func stroke(_ width: Float, _ height: Float) -> some Gesture {
        DragGesture(minimumDistance: 0)
            .onChanged { drag in if host.inside(x: Float(drag.location.x), y: Float(drag.location.y), width: width, height: height) { drawing.append(drag.location) } }
            .onEnded { _ in
                if !drawing.isEmpty { host.stroke(points: drawing.map { Pt(x: Float($0.x), y: Float($0.y)) }, width: width, height: height) }
                drawing = []
            }
    }

    private func tap(_ width: Float, _ height: Float) -> some Gesture {
        SpatialTapGesture().onEnded { host.tap(x: Float($0.location.x), y: Float($0.location.y), width: width, height: height, radius: 24) }
    }
}
