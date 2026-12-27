import AmApp
import SwiftUI

enum Droid {
    static var context: DroidContext { Desk.shared.context }
}

func matches(_ query: String, _ texts: String...) -> Bool {
    SearchFieldKt.matchesSearch(query: query, texts: KotlinArray<NSString>(size: Int32(texts.count)) { texts[$0.intValue] as NSString })
}

func clock(_ ms: Int64) -> String {
    let s = ms / 1000
    return s >= 3600 ? String(format: "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60) : String(format: "%02d:%02d", s / 60, s % 60)
}

private struct Debounce: ViewModifier {
    let text: String
    @Binding var settled: String

    func body(content: Content) -> some View {
        content.task(id: text) {
            if !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty { try? await Task.sleep(for: .milliseconds(250)) }
            if !Task.isCancelled { settled = text }
        }
    }
}

extension View {
    func debounce(_ text: String, into settled: Binding<String>) -> some View { modifier(Debounce(text: text, settled: settled)) }
}

struct MediaPicture: View {
    let file: DeviceMedia
    let revision: Int32
    var fit = false
    @State private var image: UIImage?

    private struct Key: Equatable { let uri: String; let modified: Int64; let revision: Int32 }

    var body: some View {
        ZStack {
            if let image {
                if fit { Image(uiImage: image).resizable().scaledToFit() } else { Color.clear.overlay { Image(uiImage: image).resizable().scaledToFill() }.clipped() }
            }
        }
        .task(id: Key(uri: "\(file.uri)", modified: file.modified, revision: revision)) {
            image = image ?? MediaLibraryKt.cachedMediaThumbnail(uri: file.uri)?.picture()
            if let bitmap = try? await MediaLibraryKt.mediaThumbnail(context: Droid.context, uri: file.uri, video: KotlinBoolean(bool: file.video)), let made = bitmap.picture() { image = made }
        }
    }
}

struct MediaGridIcon: View {
    var size: CGFloat = 24
    var body: some View { Drawing { $0.drawMediaGrid() }.box(size) }
}

struct AccessNotice: View {
    let blocked: Bool
    let ask: () -> Void
    var text = R.sounds_permission_body
    var allow = R.sounds_permission_allow

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            label(tr(text), 11, Am.OnDark).lineLimit(6).multilineTextAlignment(.leading)
            Spacer(minLength: 4)
            Press(action: ask) {
                label(tr(blocked ? R.camera_open_settings : allow), 13, Am.OnAccent, .medium).lineLimit(1).frame(maxWidth: .infinity, minHeight: 32).background(Am.Accent, in: Capsule())
            }
            .accessibilityLabel(tr(blocked ? R.camera_open_settings : allow))
        }
        .padding(8).background(Am.Well, in: RoundedRectangle(cornerRadius: 4, style: .continuous))
    }
}

struct LaneGrid<Cell: Identifiable, Content: View>: View {
    let cells: [Cell]
    let axis: Axis
    let count: Int
    let spans: (Cell) -> Bool
    @ViewBuilder let content: (Cell) -> Content

    private var lanes: [[Cell]] {
        var out: [[Cell]] = [], open: [Cell] = []
        for cell in cells {
            if spans(cell) {
                if !open.isEmpty { out.append(open); open = [] }
                out.append([cell])
            } else {
                open.append(cell)
                if open.count == count { out.append(open); open = [] }
            }
        }
        if !open.isEmpty { out.append(open) }
        return out
    }

    var body: some View {
        let lanes = lanes
        if axis == .horizontal {
            ScrollView(.horizontal, showsIndicators: false) {
                LazyHStack(alignment: .top, spacing: 0) { ForEach(lanes, id: \.first!.id) { lane in VStack(spacing: 0) { ForEach(lane) { content($0) } } } }.scrollTargetLayout()
            }
        } else {
            ScrollView(.vertical, showsIndicators: false) {
                LazyVStack(alignment: .leading, spacing: 0) { ForEach(lanes, id: \.first!.id) { lane in HStack(spacing: 0) { ForEach(lane) { content($0) } } } }.scrollTargetLayout()
            }
        }
    }
}

struct Shade: ViewModifier {
    let vertical: Bool
    var depth: CGFloat = 28
    var color = Color.black.opacity(0.55)
    @State private var back = false
    @State private var forward = false

    func body(content: Content) -> some View {
        tracked(content)
            .overlay(alignment: vertical ? .top : .leading) { ramp(back, reverse: false) }
            .overlay(alignment: vertical ? .bottom : .trailing) { ramp(forward, reverse: true) }
            .animation(.fast, value: back).animation(.fast, value: forward)
    }

    @ViewBuilder private func tracked(_ content: Content) -> some View {
        if #available(iOS 18, *) {
            content.onScrollGeometryChange(for: [Bool].self) { g in
                let at = vertical ? g.contentOffset.y : g.contentOffset.x
                let end = vertical ? g.contentSize.height - g.containerSize.height : g.contentSize.width - g.containerSize.width
                return [at > 0.5, at < end - 0.5]
            } action: { _, now in back = now[0]; forward = now[1] }
        } else { content }
    }

    private func ramp(_ on: Bool, reverse: Bool) -> some View {
        LinearGradient(colors: reverse ? [.clear, color] : [color, .clear], startPoint: vertical ? .top : .leading, endPoint: vertical ? .bottom : .trailing)
            .frame(width: vertical ? nil : depth, height: vertical ? depth : nil).opacity(on ? 1 : 0).allowsHitTesting(false)
    }
}

extension View {
    func scrollShade(vertical: Bool = true, depth: CGFloat = 28) -> some View { modifier(Shade(vertical: vertical, depth: depth)) }
}

struct MediaSheet<Content: View>: View {
    let close: () -> Void
    var clear = false
    @ViewBuilder let content: () -> Content
    @Environment(\.tablet) private var tablet

    var body: some View { SheetStage(centred: tablet, dim: clear ? 0 : 0.5, close: close) { content().padding(.horizontal, 16) } }
}

struct MediaAction: View {
    let text: String
    var primary = false
    var enabled = true
    let action: () -> Void

    var body: some View {
        Press(text, enabled: enabled, scale: 0.96, action: action) {
            label(text, 15, primary ? Am.OnAccent : Am.OnDark, .bold).multilineTextAlignment(.center).padding(.horizontal, 8).frame(maxWidth: .infinity, minHeight: 40)
                .background(primary ? Am.Accent : Am.Button, in: RoundedRectangle(cornerRadius: 6, style: .continuous))
        }
        .dimmed(!enabled).tutorialGuard()
    }
}

struct MediaLine<Control: View>: View {
    let text: String
    @ViewBuilder let control: () -> Control

    var body: some View {
        HStack(spacing: 0) {
            label(text, 14, Am.OnDark).lineLimit(2).frame(maxWidth: .infinity, alignment: .leading)
            control()
        }
        .frame(minHeight: 44)
    }
}

struct MediaSteps: View {
    let state: EditorState
    let name: String
    let value: Int
    let range: ClosedRange<Int>
    let step: Int
    let unit: String
    let change: (Int) -> Void
    @State private var keypad: KeypadRequest?

    var body: some View {
        ThinSlider(Float(value), range: Float(range.lowerBound)...Float(range.upperBound), track: Am.Field) { change(Int((($0 / Float(step)).rounded()) * Float(step))) }.frame(width: 180).accessibilityLabel(name).accessibilityValue("\(value)\(unit)")
        label("\(value)\(unit)", 14, Am.OnDark).lineLimit(1).frame(width: 44, alignment: .trailing).contentShape(Rectangle())
            .twoTaps { keypad = numberKeys([field("", Float(value), unit, min: Float(range.lowerBound), max: Float(range.upperBound))]) { v in change(min(max(Int(v[0].rounded()), range.lowerBound), range.upperBound)) } }
            .accessibilityLabel("\(value)\(unit)").keypad($keypad)
    }
}
