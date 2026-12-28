import AmApp
import SwiftUI

struct TileRules: Equatable {
    var blocked: String?
    var layerKind: String?
    var importer = false
    var all = false
}

private struct TileRulesKey: EnvironmentKey { static let defaultValue = TileRules() }

private struct TileFillsKey: EnvironmentKey { static let defaultValue = false }

extension EnvironmentValues {
    var tileFills: Bool { get { self[TileFillsKey.self] } set { self[TileFillsKey.self] = newValue } }
    var tileRules: TileRules { get { self[TileRulesKey.self] } set { self[TileRulesKey.self] = newValue } }
}

let effectTileShape = RoundedRectangle(cornerRadius: 6, style: .continuous)
let effectThumbShape = RoundedRectangle(cornerRadius: 5, style: .continuous)

struct NeonLabel: View {
    let text: String
    let size: CGFloat
    let outline: CGFloat
    @Environment(\.displayScale) private var scale

    var body: some View {
        let font = UiType.font(size, .black)
        let offsets: [CGSize] = (0..<8).map { i in
            let angle = Double(i) * .pi / 4
            return CGSize(width: cos(angle) * outline / scale / 2, height: sin(angle) * outline / scale / 2)
        }
        ZStack {
            ForEach(0..<8, id: \.self) { i in Text(verbatim: text).font(font).foregroundStyle(.black).offset(offsets[i]) }
            Text(verbatim: text).font(font)
                .foregroundStyle(LinearGradient(colors: [Color(argb: Int32(bitPattern: 0xFFFF7A1A)), Color(argb: Int32(bitPattern: 0xFFFF2D95)), Color(argb: Int32(bitPattern: 0xFFB84DFF))], startPoint: .leading, endPoint: .trailing))
                .shadow(color: Color(argb: Int32(bitPattern: 0x99FF2D95)), radius: 5 / scale)
        }
        .lineLimit(1).fixedSize().accessibilityHidden(true)
    }
}

struct SlidingNewLabel: View {
    let text: String
    let size: CGFloat
    let outline: CGFloat
    @Environment(\.displayScale) private var scale
    @State private var phase: CGFloat = 0

    var body: some View {
        let font = UiType.font(size, .black)
        let colors = [Am.Accent, Am.AccentLit, Am.AccentGlow, Am.AccentLit, Am.Accent]
        let offsets: [CGSize] = (0..<8).map { i in
            let angle = Double(i) * .pi / 4
            return CGSize(width: cos(angle) * outline / scale / 2, height: sin(angle) * outline / scale / 2)
        }
        ZStack {
            ForEach(0..<8, id: \.self) { i in Text(verbatim: text).font(font).foregroundStyle(.black).offset(offsets[i]) }
            Text(verbatim: text).font(font).foregroundStyle(.white)
                .overlay {
                    GeometryReader { space in
                        let span = max(space.size.width, 1) * 2
                        LinearGradient(colors: colors + colors.dropFirst() + colors.dropFirst(), startPoint: .leading, endPoint: .trailing)
                            .frame(width: span * 3).offset(x: (phase - 2) * span)
                    }
                    .mask(Text(verbatim: text).font(font))
                }
        }
        .shadow(color: Am.Accent.opacity(0.55), radius: 5 / scale)
        .lineLimit(1).fixedSize()
        .onAppear { withAnimation(.linear(duration: 7.2)) { phase = 2 } }
        .accessibilityLabel(text)
    }
}

struct AddedBadge: View {
    var size: CGFloat = 16

    var body: some View { Icon(EffectIcons.shared.Added, size, Am.OnDark).accessibilityLabel(tr(R.added_effect_badge)) }
}

struct AddedCorner: View {
    var body: some View {
        AddedBadge().padding(2).background(Am.PanelInset, in: RoundedRectangle(cornerRadius: 4, style: .continuous)).padding(4)
    }
}

struct FolderCorner: View {
    var size: CGFloat = 18

    var body: some View {
        Icon(HomeIcons.shared.Folder, size, Am.OnDark).box(24).background(Am.PanelInset, in: RoundedRectangle(cornerRadius: 4, style: .continuous)).padding(4)
    }
}

struct TileText: View {
    let text: String
    var size: CGFloat = 8
    var line: CGFloat = 9

    var body: some View {
        label(text, size, Am.OnDark).multilineTextAlignment(.center).lineLimit(2).lineSpacing(max(line - size * 1.2, -2))
            .frame(maxWidth: .infinity).padding(.top, 4)
    }
}

final class Spot { var frame = CGRect.zero }

struct TileFrame<Content: View>: View {
    let width: CGFloat
    var dim = false
    var name: String?
    let tap: () -> Void
    var hold: ((CGRect) -> Void)?
    @ViewBuilder let content: () -> Content
    @State private var spot = Spot()
    @Environment(\.tileFills) private var fills

    var body: some View {
        Press(name, scale: 0.93, long: hold.map { hold in { hold(spot.frame) } }, action: tap) {
            VStack(spacing: 0, content: content).padding(5).frame(width: fills ? nil : width).frame(maxWidth: fills ? .infinity : nil).contentShape(effectTileShape)
        }
        .dimmed(dim)
        .onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { spot.frame = $0 }
    }
}

struct EffectTile: View {
    let catalog: EffectCatalog
    let effect: EffectDefinition
    var width: CGFloat = 100
    var favourite = false
    var preset: EffectPreset?
    var recommended = false
    let tap: () -> Void
    let hold: (CGRect) -> Void
    @Environment(\.tileRules) private var rules
    @Environment(\.tileFills) private var fills

    private var usable: Bool { effect.usable(blocked: rules.blocked, layerKind: rules.layerKind) }

    var body: some View {
        let side = width - (fills ? 7 : 10)
        TileFrame(width: width, dim: !usable, name: nil, tap: tap, hold: hold) {
            ZStack {
                EffectThumb(catalog: catalog, path: preset.map { effect.thumbnail(preset: $0) } ?? effect.thumbnail).frame(width: side, height: side).clipShape(effectThumbShape)
                if effect.isAdded { AddedCorner().frame(width: side, height: side, alignment: .bottomLeading) }
                if favourite { Icon(PanelIcons.shared.StarFilled, 14, Am.Favorite).frame(width: side, height: side, alignment: .topTrailing) }
                if preset == nil, catalog.isNew(effect: effect) {
                    NeonLabel(text: tr(R.t_new), size: 8, outline: 3.5).padding(.horizontal, 4).padding(.vertical, 3).frame(width: side, height: side, alignment: .topLeading)
                }
            }
            .frame(width: side, height: side)
            TileText(text: preset?.name ?? effect.name, size: recommended || width > 100 ? 10 : 8, line: recommended ? 12 : 9)
        }
        .accessibilityElement(children: .ignore).accessibilityLabel(preset?.name ?? effect.name).accessibilityAddTraits(.isButton)
    }
}

struct PlainTile<Picture: View>: View {
    let title: String
    var size: CGFloat = 8
    var line: CGFloat = 9
    var width: CGFloat = 100
    var dim = false
    let tap: () -> Void
    var hold: ((CGRect) -> Void)?
    @ViewBuilder let picture: () -> Picture
    @Environment(\.tileFills) private var fills

    var body: some View {
        let side = width - (fills ? 7 : 10)
        TileFrame(width: width, dim: dim, tap: tap, hold: hold) {
            picture().frame(width: side, height: side).background(Am.PanelInset).clipShape(effectThumbShape)
            TileText(text: title, size: size, line: line)
        }
        .accessibilityElement(children: .ignore).accessibilityLabel(title).accessibilityAddTraits(.isButton)
    }
}

struct FolderTile: View {
    let catalog: EffectCatalog
    let name: String
    let count: Int
    let picture: String?
    let tap: () -> Void

    var body: some View {
        PlainTile(title: "\(name) (\(count))", tap: tap) {
            ZStack(alignment: .bottomTrailing) {
                if let picture { EffectThumb(catalog: catalog, path: picture) }
                FolderCorner()
            }
        }
    }
}

struct CreatorTile: View {
    let catalog: EffectCatalog
    let name: String
    let picture: String?
    let tap: () -> Void
    let hold: (CGRect) -> Void

    var body: some View {
        PlainTile(title: name, tap: tap, hold: hold) {
            ZStack {
                if let picture { EffectThumb(catalog: catalog, path: picture) }
                FolderCorner().frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottomTrailing)
                AddedCorner().frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottomLeading)
            }
        }
    }
}

struct PackTile: View {
    let group: OfficialPackGroup
    let slugs: [String]
    let add: () -> Void
    let open: () -> Void
    let hold: (CGRect) -> Void
    @State private var logo: UIImage?

    var body: some View {
        PlainTile(title: group.title, tap: open, hold: slugs.isEmpty ? nil : hold) {
            ZStack {
                if let logo { Image(uiImage: logo).resizable().scaledToFill() } else { Icon(HomeIcons.shared.Folder, 30, Am.OnDark) }
                if !slugs.isEmpty {
                    HStack(spacing: 4) {
                        Press(tr(R.added_effect_add), scale: 1, action: add) {
                            Icon(ChromeIcons.shared.Plus, 16, Am.OnDark).box(24).background(Am.PanelInset, in: RoundedRectangle(cornerRadius: 4, style: .continuous))
                        }
                        Icon(HomeIcons.shared.Folder, 18, Am.OnDark).box(24).background(Am.PanelInset, in: RoundedRectangle(cornerRadius: 4, style: .continuous))
                    }
                    .padding(4).frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottomTrailing)
                }
            }
            .clipped()
        }
        .task(id: group.name) {
            logo = await Task.detached { EffectBrowserSupport.logo(group.name) }.value
        }
    }
}

struct AddTile: View {
    var width: CGFloat = 100
    let tap: () -> Void

    var body: some View {
        PlainTile(title: "", width: width, tap: tap) {
            label(tr(R.added_effect_card), 12, Am.OnDark).multilineTextAlignment(.center).padding(5)
        }
        .accessibilityLabel(tr(R.added_effect_card))
    }
}

struct EffectStar: View {
    let on: Bool
    let name: String
    var size: CGFloat = 24
    var box: CGFloat = 48
    let toggle: () -> Void
    @State private var pop: CGFloat = 1
    @State private var shown: Bool?

    var body: some View {
        Press(name, scale: 1, action: toggle) {
            Icon(on ? PanelIcons.shared.StarFilled : PanelIcons.shared.Star, size, on ? Am.Favorite : Am.OnDark).scaleEffect(pop).box(box)
        }
        .accessibilityAddTraits(on ? .isSelected : [])
        .onAppear { shown = on }
        .onChange(of: on) { _, now in
            guard shown != now else { return }
            shown = now
            withAnimation(.easeOut(duration: now ? 0.08 : 0.06)) { pop = now ? 1.3 : 0.88 }
            Task {
                try? await Task.sleep(for: .milliseconds(now ? 80 : 60))
                withAnimation(.interpolatingSpring(stiffness: 150, damping: 9)) { pop = 1 }
            }
        }
    }
}

struct EffectPageDots: View {
    let fav: Bool
    let go: (Bool) -> Void
    @Environment(\.layoutDirection) private var direction
    @State private var held = false
    @State private var anchor: CGFloat?

    var body: some View {
        let rtl = direction == .rightToLeft
        HStack(spacing: 0) {
            Press(tr(R.effectbrowser_recent), scale: 1, action: { go(false) }) {
                Icon(EffectIcons.shared.Recent, 12, !fav ? Am.Accent : Am.OnDarkDim).frame(width: 40, height: 22, alignment: .trailing)
            }
            Press(tr(R.effectbrowser_favorite), scale: 1, action: { go(true) }) {
                Icon(PanelIcons.shared.Star, 12, fav ? Am.Accent : Am.OnDarkDim).frame(width: 40, height: 22, alignment: .leading)
            }
        }
        .background(held ? Am.Button : .clear, in: RoundedRectangle(cornerRadius: 11, style: .continuous))
        .animation(.easeOut(duration: 0.12), value: held)
        .simultaneousGesture(
            LongPressGesture(minimumDuration: 0.5).sequenced(before: DragGesture(minimumDistance: 0))
                .onChanged { value in
                    guard case .second(true, let drag) = value else { return }
                    if !held { held = true; Haptic.hold() }
                    guard let drag else { return }
                    let origin = anchor ?? drag.location.x
                    anchor = origin
                    let next = EffectPages.shared.scrub(fav: fav, dx: Float(drag.location.x - origin), step: 12, rtl: rtl)
                    if next != fav { anchor = drag.location.x; go(next); Haptic.tick() }
                }
                .onEnded { _ in held = false; anchor = nil }
        )
    }
}

struct EffectPageSwipe: ViewModifier {
    let fav: Bool
    let go: (Bool) -> Void
    @Environment(\.layoutDirection) private var direction
    @State private var fired = false

    func body(content: Content) -> some View {
        let rtl = direction == .rightToLeft
        content.sideDrag(changed: { drag in
            guard !fired, let way = EffectPages.shared.swiped(dx: Float(drag.by.width), dy: Float(drag.by.height), threshold: 48) else { return }
            fired = true
            let toFav = EffectPages.shared.target(way: Int32(truncating: way), rtl: rtl)
            if toFav != fav { go(toFav) }
        }, ended: { _ in fired = false })
    }
}

extension View {
    func effectPageSwipe(_ fav: Bool, _ go: @escaping (Bool) -> Void) -> some View { modifier(EffectPageSwipe(fav: fav, go: go)) }
}

struct AiBackdropView: View {
    var action: AiAction?

    var body: some View { Drawing { $0.drawAiBackdrop(action: action) }.accessibilityHidden(true) }
}

struct AudioBackdropView: View {
    var seed: Int32

    var body: some View { Drawing { $0.drawAudioBackdrop(seed: seed) }.accessibilityHidden(true) }
}

struct SectionHeading: View {
    let name: String

    var body: some View {
        HStack(spacing: 0) {
            Rectangle().fill(Am.OnDarkDim.opacity(0.35)).frame(height: 1)
            AddedBadge().padding(.leading, 12)
            label(name, 14, Am.OnDark, .semibold).lineLimit(1).padding(.leading, 6).padding(.trailing, 12)
            Rectangle().fill(Am.OnDarkDim.opacity(0.35)).frame(height: 1)
        }
        .padding(.horizontal, 4).padding(.top, 18).padding(.bottom, 8).accessibilityElement(children: .combine).accessibilityAddTraits(.isHeader)
    }
}

enum EffectBrowserSupport {
    static func logo(_ name: String) -> UIImage? {
        (EffectBrowserHostKt.effectPackLogo(name: name) as Data?).flatMap { UIImage(data: $0) }
    }
}
