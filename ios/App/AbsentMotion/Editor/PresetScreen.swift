import AmApp
import SwiftUI

private let rowShape = RoundedRectangle(cornerRadius: 12, style: .continuous)

private final class PresetSurface: UIView {
    private let picture = MetalView()
    private let host: PresetHost
    private var started = false

    init(_ host: PresetHost) {
        self.host = host
        super.init(frame: .zero)
        clipsToBounds = true
        backgroundColor = UIColor(argb: AmApp.Am.shared.PreviewBg.argb)
        addSubview(picture)
    }

    required init?(coder: NSCoder) { nil }

    override func layoutSubviews() {
        super.layoutSubviews()
        picture.frame = bounds
        let scale = window?.screen.scale ?? UIScreen.main.scale
        guard bounds.width > 0, bounds.height > 0 else { return }
        picture.metal.contentsScale = scale
        picture.metal.drawableSize = CGSize(width: bounds.width * scale, height: bounds.height * scale)
        if !started {
            started = true
            host.start(layer: Int64(Int(bitPattern: Unmanaged.passUnretained(picture.metal).toOpaque())))
        }
        host.attach(width: Int32(bounds.width * scale), height: Int32(bounds.height * scale))
    }
}

private struct PresetPicture: UIViewRepresentable {
    let host: PresetHost
    func makeUIView(context: Context) -> UIView { PresetSurface(host) }
    func updateUIView(_ view: UIView, context: Context) {}
}

struct PresetScreen: View {
    let state: EditorState

    var body: some View {
        Hosted(make: { PresetHost(state: state) }, stop: { $0.stop() }) { host in
            if host.base != nil { PresetBody(state: state, host: host).modifier(SwipeBack { state.presetsOpen = false }) } else { Color.clear.onAppear { state.presetsOpen = false } }
        }
    }
}

private struct PresetBody: View {
    let state: EditorState
    let host: PresetHost
    @Environment(\.wide) private var wide
    @State private var menuFor: String?
    @State private var spots: [String: CGRect] = [:]
    @State private var renaming: SavedPreset?
    @State private var deleting: SavedPreset?
    @State private var savedNew: SavedPreset?

    private func timecode(_ ms: Int32) -> String { TimelineMath.shared.timecode(frame: Int32((Double(ms) * Double(host.fps) / 1000).rounded()), fps: host.fps) }

    var body: some View {
        let current = host.chosen
        ZStack {
            Am.TopBar.ignoresSafeArea()
            VStack(spacing: 0) {
                Color.clear.frame(height: 16)
                header(current)
                HStack(spacing: 8) { savePill; loadPill }.padding(.top, 4).padding(.bottom, 12)
                if wide {
                    HStack(spacing: 0) {
                        VStack(spacing: 0) { preview(fill: true); scrubber }.frame(maxWidth: .infinity)
                        list.frame(maxWidth: .infinity)
                    }
                } else {
                    preview(fill: false); scrubber; list
                }
            }
        }
        .layer(savedNew) { preset in PresetSavedDialog(preset: preset, store: host.store) { savedNew = nil; host.reload() } }
        .layer(renaming) { preset in RenamePresetDialog(title: preset.title, onDone: { host.rename(id: preset.id, title: $0); renaming = nil }) { renaming = nil } }
        .layer(deleting) { preset in
            AppDialog(cancel: { deleting = nil }, fill: Am.Field, title: { label(tr(R.template_delete_preset), 19, Am.OnDark, .semibold) }, content: { EmptyView() }, buttons: {
                DialogPill(tr(R.cancel), primary: false, editor: true) { deleting = nil }
                DialogPill(tr(R.delete)) { deleting = nil; host.delete(id: preset.id) }
            })
        }
        .layer(menuFor) { id in
            let menuAt = spots[id] ?? .zero
            Popup(at: CGRect(x: menuAt.maxX - 250, y: menuAt.minY, width: 250, height: menuAt.height), width: 250) { menuFor = nil } content: {
                let preset = (host.presets ?? []).first { $0.id == id }
                MenuRow(tr(R.rename)) { menuFor = nil; renaming = preset }
                MenuRow(tr(R.delete)) { menuFor = nil; deleting = preset }
            }
        }
    }

    private func header(_ current: SavedPreset?) -> some View {
        HStack(spacing: 0) {
            Press(tr(R.preset_back), action: { state.presetsOpen = false }) { Icon(ChromeIcons.shared.Back, 24).box(48) }
            label(tr(R.try_a_preset), 22, Am.OnDark, .bold).lineLimit(1).minimumScaleFactor(12.0 / 22).multilineTextAlignment(.center).padding(.horizontal, 4).frame(maxWidth: .infinity).accessibilityAddTraits(.isHeader)
            Press(tr(R.apply), enabled: current != nil, action: { host.apply() }) {
                label(tr(R.apply), 16, Am.OnAccent, .semibold).lineLimit(1).padding(.horizontal, 16).frame(minWidth: 72, minHeight: 38)
                    .background(Am.Accent, in: RoundedRectangle(cornerRadius: 8, style: .continuous)).dimmed(current == nil)
            }
            .padding(.leading, 4).padding(.trailing, 16)
        }
        .frame(height: 48)
    }

    private var savePill: some View {
        Press(tr(R.menu_save_preset), enabled: host.canSave, action: { host.save { savedNew = $0 } }) {
            HStack(spacing: 4) {
                Icon(ChromeIcons.shared.Plus, 18)
                label(tr(R.menu_save_preset), 13, Am.OnDark, .medium).lineLimit(1)
            }
            .padding(.leading, 10).padding(.trailing, 14).frame(height: 32).background(Am.Button, in: Capsule()).dimmed(!host.canSave)
        }
    }

    private var loadPill: some View {
        Press(tr(R.presets_load), action: { host.load() }) {
            label(tr(R.presets_load), 13, Am.OnDark, .medium).lineLimit(1).padding(.horizontal, 14).frame(height: 32).background(Am.Button, in: Capsule())
        }
    }

    @ViewBuilder private func preview(fill: Bool) -> some View {
        let height = min(max(Room.size.height - 420, 160), 352)
        ZStack {
            PresetPicture(host: host)
            if !host.playing {
                ZStack { Circle().fill(Color.black.opacity(0.4)); Icon(ChromeIcons.shared.Play, 32, .white) }.box(56).accessibilityHidden(true)
            }
        }
        .frame(maxWidth: .infinity).frame(height: fill ? nil : height).frame(maxHeight: fill ? .infinity : nil)
        .clipShape(rowShape).contentShape(rowShape).padding(.horizontal, 16)
        .onTapGesture { host.toggle() }
        .accessibilityElement().accessibilityLabel(tr(host.playing ? R.play_pause : R.preset_play)).accessibilityAddTraits(.isButton)
        .padding(.bottom, 16)
    }

    private var scrubber: some View {
        Scrubber(progress: CGFloat(host.pos) / CGFloat(host.length), now: timecode(host.pos), start: "00:00:00", end: timecode(host.length)) { host.seek(to: Int32((Double($0) * Double(host.length)).rounded())) }
            .padding(.horizontal, 16).frame(height: 80).padding(.bottom, 16)
    }

    private var list: some View {
        let presets = host.presets ?? []
        return ScrollView {
            LazyVStack(spacing: 0) {
                if host.presets?.isEmpty == true {
                    VStack(spacing: 0) {
                        label(tr(R.no_presets_saved_yet), 20, Am.OnDark, .bold).multilineTextAlignment(.center)
                        label(tr(R.save_a_layer_s_settings_and), 14, Am.OnDarkDim).multilineTextAlignment(.center).padding(.vertical, 12)
                    }
                    .frame(maxWidth: .infinity).padding(.top, 24)
                }
                ForEach(presets, id: \.id) { preset in
                    HStack(spacing: 0) {
                        Press(preset.title, scale: 1, action: { host.choose(preset: preset) }) {
                            label(preset.title, 18, Am.OnDark, .semibold).lineLimit(1).padding(.leading, 8).frame(maxWidth: .infinity, alignment: .leading).frame(height: 48).contentShape(Rectangle())
                        }
                        Press(tr(R.preset_more), action: { menuFor = preset.id }) { Icon(PanelIcons.shared.More, 24).box(48) }
                            .onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { spots[preset.id] = $0 }
                    }
                    .background(preset.id == host.chosen?.id ? Am.Field : Am.Button, in: rowShape).padding(.bottom, 12)
                    .accessibilityAddTraits(preset.id == host.chosen?.id ? .isSelected : [])
                }
            }
            .padding(.horizontal, 16)
        }
    }
}

private struct Scrubber: View {
    let progress: CGFloat
    let now: String
    let start: String
    let end: String
    let seek: (CGFloat) -> Void
    private let thumb: CGFloat = 10

    var body: some View {
        GeometryReader { space in
            let room = max(space.size.width - thumb, 1), left = progress * room, chip: CGFloat = 58
            ZStack(alignment: .topLeading) {
                Canvas { context, size in
                    let y: CGFloat = 40
                    context.stroke(Path { $0.move(to: CGPoint(x: 3, y: y)); $0.addLine(to: CGPoint(x: size.width - 3, y: y)) }, with: .color(Am.Accent), style: StrokeStyle(lineWidth: 6, lineCap: .round))
                    context.fill(Path(roundedRect: CGRect(x: left, y: y - 15.5, width: thumb, height: 31), cornerRadius: 5), with: .color(Am.Caption))
                    for i in 0..<3 {
                        let x = left + 2.2 + 2.8 * CGFloat(i)
                        context.stroke(Path { $0.move(to: CGPoint(x: x, y: y - 8)); $0.addLine(to: CGPoint(x: x, y: y + 8)) }, with: .color(Am.TopBar), lineWidth: 1)
                    }
                }
                label(now, 13, Am.TopBar).lineLimit(1).frame(width: chip, height: 16).background(Am.OnDark, in: RoundedRectangle(cornerRadius: 4, style: .continuous))
                    .offset(x: min(max(left + thumb / 2 - chip / 2, 0), max(space.size.width - chip, 0)), y: 4)
                label(start, 13, Am.OnDarkDim).frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottomLeading)
                label(end, 13, Am.OnDarkDim).frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottomTrailing)
            }
            .contentShape(Rectangle())
            .gesture(DragGesture(minimumDistance: 0).onChanged { seek(min(max(($0.location.x - thumb / 2) / room, 0), 1)) })
        }
        .accessibilityElement().accessibilityLabel(now).accessibilityAdjustableAction { direction in
            let step: CGFloat = direction == .increment ? 0.05 : -0.05
            seek(min(max(progress + step, 0), 1))
        }
    }
}

struct PresetSavedDialog: View {
    let preset: SavedPreset
    let store: PresetStore
    let close: () -> Void
    @State private var renaming = false

    var body: some View {
        if renaming {
            RenamePresetDialog(title: preset.title, onDone: { title in
                Task { try? await PresetScreenKt.renamePresetReported(store: store, context: Desk.shared.context, id: preset.id, title: title); close() }
            }, onDismiss: close)
        } else {
            AppDialog(cancel: close, fill: Am.Field, title: { label(tr(R.preset_stored), 19, Am.OnDark, .semibold) }, content: { EmptyView() }, buttons: {
                DialogPill(tr(R.action_close), primary: false, editor: true, action: close)
                DialogPill(tr(R.name_it)) { renaming = true }
            })
        }
    }
}

struct RenamePresetDialog: View {
    let title: String
    let onDone: (String) -> Void
    let onDismiss: () -> Void
    @State private var text: String
    @FocusState private var focused: Bool

    init(title: String, onDone: @escaping (String) -> Void, onDismiss: @escaping () -> Void) {
        self.title = title
        self.onDone = onDone
        self.onDismiss = onDismiss
        _text = State(initialValue: title)
    }

    var body: some View {
        AppDialog(cancel: onDismiss, fill: Am.Field, title: { label(tr(R.rename_preset), 19, Am.OnDark, .semibold) }, content: {
            TextField("", text: $text, prompt: Text(verbatim: title).foregroundStyle(Am.OnDarkDim)).font(UiType.font(16)).foregroundStyle(Am.OnDark).tint(Am.Accent)
                .focused($focused).submitLabel(.done).onSubmit { onDone(text.isEmpty ? title : text) }
                .padding(12).background(Am.Panel, in: RoundedRectangle(cornerRadius: 6, style: .continuous))
        }, buttons: {
            DialogPill(tr(R.cancel), primary: false, editor: true, action: onDismiss)
            DialogPill(tr(R.done)) { onDone(text.trimmingCharacters(in: .whitespaces).isEmpty ? title : text) }
        })
        .onAppear { focused = true }
    }
}
