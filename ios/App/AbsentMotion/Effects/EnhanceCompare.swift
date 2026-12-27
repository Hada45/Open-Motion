import AmApp
import SwiftUI

struct EnhanceCompareSheet: View {
    let images: CompareImages
    let close: () -> Void

    var body: some View {
        Page(tr(R.ai_compare), back: close, bottom: { BigButton(tr(R.action_close), action: close).padding(16) }) {
            EnhanceCompare(images: images).padding(.vertical, 16)
        }
    }
}

struct EnhanceCompare: View {
    let images: CompareImages
    @State private var before: UIImage?
    @State private var after: UIImage?
    @State private var once = Once { ComparePad(density: Float(UIScreen.main.scale)) }
    private var pad: ComparePad { once.value }
    @Environment(\.displayScale) private var scale

    private func load(_ uri: String, _ turn: Int32) async -> UIImage? {
        let made = try? await EnhanceCompareKt.comparePicture(context: Desk.shared.context, uri: uri, turn: turn)
        return made?.picture()
    }

    var body: some View {
        let key = images.description()
        Group {
            if let picture = after ?? before { frame(picture) } else { Color.clear.frame(height: 1) }
        }
        .task(id: key) {
            before = await load(images.before, images.beforeTurn)
            after = await load(images.after, images.afterTurn)
        }
        .id(key)
    }

    private func frame(_ picture: UIImage) -> some View {
        let ratio = picture.size.width / max(picture.size.height, 1)
        return GeometryReader { space in
            let width = min(space.size.width, 500 * ratio)
            ZStack { stage(width: width, height: width / ratio) }
                .frame(width: space.size.width, height: width / ratio)
        }
        .aspectRatio(ratio, contentMode: .fit)
        .frame(maxWidth: 500 * ratio)
        .frame(maxWidth: .infinity)
    }

    private func stage(width: CGFloat, height: CGFloat) -> some View {
        let compare = pad.compare
        let fraction = CGFloat(min(max(compare.fraction, 0), 1))
        let view = compare.view
        let zoom = CGFloat(view.zoom.isFinite ? view.zoom : 1)
        let panX = CGFloat(view.pan.x.isFinite ? view.pan.x : 0) / scale
        let panY = CGFloat(view.pan.y.isFinite ? view.pan.y : 0) / scale
        func shown(_ image: UIImage?) -> some View {
            Group { if let image { Image(uiImage: image).resizable() } else { Color.clear } }
                .frame(width: width, height: height)
                .scaleEffect(zoom, anchor: .topLeading).offset(x: panX, y: panY)
                .frame(width: width, height: height, alignment: .topLeading)
        }
        return ZStack(alignment: .topLeading) {
            shown(after)
            shown(before).mask(alignment: .leading) { Rectangle().frame(width: width * fraction) }
            PadSurface(make: { _ in pad }).frame(width: width, height: height)
            tag(tr(R.ai_compare_before), 12, 0.7).padding(8).frame(width: width, height: height, alignment: .topLeading)
            tag(tr(R.ai_compare_after), 12, 0.7).padding(8).frame(width: width, height: height, alignment: .topTrailing)
            if (zoom * 10).rounded() > 10 {
                tag(String(format: "%.1f×", zoom), 11, 0.5, vertical: 2, horizontal: 6).padding(8).frame(width: width, height: height, alignment: .bottomLeading)
            }
        }
        .frame(width: width, height: height).background(Color.black).clipped()
    }

    private func tag(_ text: String, _ size: CGFloat, _ opacity: Double, vertical: CGFloat = 4, horizontal: CGFloat = 8) -> some View {
        label(text, size, .white).lineLimit(1).padding(.horizontal, horizontal).padding(.vertical, vertical)
            .background(Color.black.opacity(opacity), in: Capsule()).allowsHitTesting(false)
    }
}
