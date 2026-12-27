import AmApp
import SwiftUI

struct CommunitySheet<Content: View, Side: View, Bottom: View>: View {
    let title: String
    var closeButton = false
    var hasSide = false
    let back: () -> Void
    @ViewBuilder let bottom: () -> Bottom
    @ViewBuilder let side: () -> Side
    @ViewBuilder let content: () -> Content
    @Environment(\.tablet) private var tablet

    var body: some View {
        GeometryReader { area in
            let framed = hasSide && area.size.width - 48 >= 720
            PhoneScreen(width: framed ? 1040 : 680, height: framed ? 780 : 820, back: back) { sheet }
        }
        .pageLook(light: AmApp.Am.shared.homeIsLight, bar: !tablet)
    }

    private var sheet: some View {
        GeometryReader { space in
            VStack(spacing: 0) {
                PageBar(title: title, closing: closeButton, back: back) { EmptyView() }.background(.bar)
                if hasSide && space.size.width >= 720 { columns } else { single }
            }
            .background(Am.SheetBg.ignoresSafeArea())
        }
    }

    private var columns: some View {
        HStack(spacing: 24) {
            ScrollView { VStack(alignment: .leading, spacing: 0, content: content).wide(.leading) }.padding(.leading, 16).fill(.top)
            VStack(spacing: 0) {
                ScrollView { VStack(alignment: .leading, spacing: 0, content: side).wide(.leading).padding(.trailing, 16) }.fill(.top)
                bottom()
            }
            .fill(.top)
        }
        .fill(.top)
    }

    private var single: some View {
        VStack(spacing: 0) {
            ScrollView { VStack(alignment: .leading, spacing: 0) { content(); side() }.wide(.leading).padding(.horizontal, 16) }.fill(.top)
            bottom()
        }
    }
}

extension CommunitySheet where Side == EmptyView, Bottom == EmptyView {
    init(_ title: String, closeButton: Bool = false, back: @escaping () -> Void, @ViewBuilder content: @escaping () -> Content) {
        self.init(title: title, closeButton: closeButton, hasSide: false, back: back, bottom: { EmptyView() }, side: { EmptyView() }, content: content)
    }
}

extension CommunitySheet {
    init(_ title: String, back: @escaping () -> Void, @ViewBuilder bottom: @escaping () -> Bottom, @ViewBuilder side: @escaping () -> Side, @ViewBuilder content: @escaping () -> Content) {
        self.init(title: title, closeButton: false, hasSide: true, back: back, bottom: bottom, side: side, content: content)
    }
}

struct DownloadBar: View {
    let downloading: Bool
    let addText: String
    let icon: ImageVector?
    let enabled: Bool
    let cancel: () -> Void
    let add: () -> Void

    var body: some View {
        VStack(spacing: 0) {
            VStack(alignment: .leading, spacing: 10) {
                if downloading {
                    label(tr(R.community_adding), 15, Am.Navy).lineLimit(1)
                    ProgressView().progressViewStyle(.linear).tint(Am.Accent).clipShape(Capsule())
                }
            }
            .wide(.leading).frame(height: 48)
            Color.clear.frame(height: 10)
            HStack(spacing: 12) {
                BigButton(tr(R.cancel), primary: false, action: cancel)
                BigButton(addText, icon: icon, enabled: enabled, action: add)
            }
        }
        .padding(16).background(Am.Card)
    }
}

struct Checkered: View {
    let cell: CGFloat

    var body: some View { Canvas { c, size in checkerboard(&c, CGRect(origin: .zero, size: size), cell) } }
}

struct Skeleton: View {
    var body: some View {
        TimelineView(.animation) { timeline in
            let t = timeline.date.timeIntervalSinceReferenceDate.truncatingRemainder(dividingBy: 1.4) / 1.4
            ZStack {
                Am.Card
                Am.Navy.opacity(0.09)
                LinearGradient(colors: [.clear, Am.Card.opacity(0.7), .clear], startPoint: UnitPoint(x: t * 3 - 1.5, y: 0.4), endPoint: UnitPoint(x: t * 3 - 0.5, y: 0.6))
            }
        }
    }
}

struct PackEffectTile<Picture: View>: View {
    let title: String
    @ViewBuilder let picture: () -> Picture

    var body: some View {
        VStack(spacing: 4) {
            Am.HomePanel.aspectRatio(1, contentMode: .fit).overlay { picture() }.rounded(8)
            label(title, 12, Am.Navy).lineLimit(2).multilineTextAlignment(.center).wide()
        }
    }
}

struct EffectFilePicture: View {
    let load: () async -> String?
    @State private var path: String?
    @State private var settled = false

    var body: some View {
        ZStack {
            if let path { EffectPicture(catalog: CommunityTabKt.communityFiles, path: path, crop: true) } else if !settled { Skeleton() }
        }
        .task {
            path = await load()
            settled = true
        }
    }
}

struct ThemeSketch: View {
    let colours: ThemeColours

    var body: some View {
        Canvas { c, size in
            let w = size.width, h = size.height
            func fill(_ path: Path, _ argb: Int32) { c.fill(path, with: .color(Color(argb: argb))) }
            fill(Path(CGRect(origin: .zero, size: size)), colours.previewBg)
            fill(Path(CGRect(x: 0, y: 0, width: w, height: h * 0.14)), colours.topBar)
            fill(Path(ellipseIn: CGRect(x: w * 0.5 - h * 0.1, y: h * 0.33 - h * 0.1, width: h * 0.2, height: h * 0.2)), colours.accent)
            fill(Path(CGRect(x: 0, y: h * 0.52, width: w, height: h * 0.48)), colours.timelineBg)
            let bars: [(Int32, CGFloat)] = [(colours.layerBar, 0.78), (colours.textBar, 0.6), (colours.audioBar, 0.7)]
            for (i, bar) in bars.enumerated() {
                fill(Path(roundedRect: CGRect(x: w * 0.08, y: h * (0.59 + CGFloat(i) * 0.12), width: w * bar.1, height: h * 0.08), cornerRadius: h * 0.02), bar.0)
            }
            fill(Path(CGRect(x: w * 0.45, y: h * 0.54, width: h * 0.012, height: h * 0.44)), colours.accent)
        }
        .accessibilityHidden(true)
    }
}

func downloadsText(_ count: Int64) -> String {
    let number = NumberFormatter.localizedString(from: NSNumber(value: count), number: .decimal)
    return trn(P.community_download_count, Int32(clamping: count), number)
}
