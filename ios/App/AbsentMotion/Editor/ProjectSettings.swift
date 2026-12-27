import AmApp
import SwiftUI

private func choices(_ list: [KotlinPair<NSString, KotlinInt>]) -> [(key: String, name: Int32)] { list.map { (($0.first ?? "") as String, $0.second?.int32Value ?? 0) } }

private let fieldShape = RoundedRectangle(cornerRadius: 10, style: .continuous)

struct ProjectSettingsPopup: View {
    let state: EditorState
    let close: () -> Void
    @Environment(\.wide) private var wide

    var body: some View {
        SheetStage(centred: wide, width: 420, dim: 0.3, fill: Am.Field, close: close) {
            if state.inGroup { GroupSettings(state: state, close: close) } else { Settings(state: state, close: close) }
        }
    }
}

struct ProjectSettingsRows: View {
    let state: EditorState
    var body: some View { if state.inGroup { GroupSettings(state: state) } else { Settings(state: state) } }
}

private struct CloseRow: View {
    let close: () -> Void
    var body: some View { Press(tr(R.action_close), action: close) { Icon(ChromeIcons.shared.Close, 24).frame(width: 40, height: 40) }.wide(.leading) }
}

private struct GroupSettings: View {
    let state: EditorState
    var close: (() -> Void)?

    var body: some View {
        let options = [(key: "off", name: R.group_retime_off)] + choices(ElementUiKt.RetimingOptions)
        VStack(alignment: .leading, spacing: 0) {
            if let close { CloseRow(close: close) }
            SettingRow(label: tr(R.menu_retiming)) {
                Dropdown(text: tr((options.first { $0.key == state.scene.retime } ?? options[0]).name)) { done in
                    ForEach(options.indices, id: \.self) { i in
                        PickRow(text: tr(options[i].name), divider: i < options.count - 1) { state.setElementOption(attr: "retime", value: options[i].key); done() }
                    }
                }
            }
        }
    }
}

private struct Settings: View {
    let state: EditorState
    let close: (() -> Void)?
    @State private var custom: Bool
    @State private var advanced = false

    init(state: EditorState, close: (() -> Void)? = nil) {
        self.state = state
        self.close = close
        _custom = State(initialValue: EditorMenusKt.aspectOf(width: state.scene.width, height: state.scene.height) == EditorMenusKt.CUSTOM)
    }

    private func change(width: Int32? = nil, height: Int32? = nil, fps: Int32? = nil, bgColor: Int32? = nil) {
        let scene = state.scene
        state.changeSettings(width: width ?? scene.width, height: height ?? scene.height, fps: fps ?? scene.fps, bgColor: bgColor ?? scene.bgColor)
    }

    private func pickColour(_ start: Int32) {
        let state = state
        state.fullColor = FullColor(start: start, sampled: nil) { colour, drag in
            state.edit(key: drag.boolValue ? "desk-background" : nil, pivot: nil) { $0.withSettings(width: $0.width, height: $0.height, fps: $0.fps, bgColor: colour.int32Value) }
        }
    }

    private func resize(_ ratio: Aspect, _ short: Int32) {
        guard let size = EditorMenusKt.sizeFor(aspect: ratio, resolution: short) as KotlinPair<KotlinInt, KotlinInt>?, let w = size.first?.int32Value, let h = size.second?.int32Value else { return }
        change(width: w, height: h)
    }

    var body: some View {
        let scene = state.scene, settings = state.settings
        let derived = EditorMenusKt.aspectOf(width: scene.width, height: scene.height)
        let aspect = custom ? EditorMenusKt.CUSTOM : derived, resolution = min(scene.width, scene.height)
        VStack(alignment: .leading, spacing: 0) {
            if let close { CloseRow(close: close) }
            AspectRow(selected: aspect) { Focus.drop(); custom = false; resize($0, resolution) } custom: { Focus.drop(); custom = true }
            Color.clear.frame(height: 10)
            SettingRow(label: tr(scene.isElement ? R.menu_asset_resolution : R.menu_resolution)) {
                if aspect == EditorMenusKt.CUSTOM {
                    CustomSize(width: scene.width, height: scene.height, change: { change(width: $0, height: $1) }) {
                        SavedSizesButton(settings: settings, width: scene.width, height: scene.height) { change(width: $0, height: $1) }
                    }
                } else if let ratio = EditorMenusKt.Aspects.first(where: { $0.key == aspect }) {
                    let sizes = EditorMenusKt.Resolutions
                    Dropdown(text: "\(resolution)p") { done in
                        ForEach(sizes.indices, id: \.self) { i in
                            PickRow(text: (sizes[i].second ?? "") as String, divider: i < sizes.count - 1) { resize(ratio, sizes[i].first!.int32Value); done() }
                        }
                    }
                }
            }
            Color.clear.frame(height: 10)
            SettingRow(label: tr(R.menu_frame_rate)) {
                Dropdown(text: "\(scene.fps) fps") { done in
                    let rates = EditorMenusKt.FrameRates
                    ForEach(rates.indices, id: \.self) { i in PickRow(text: "\(rates[i]) fps", divider: i < rates.count - 1) { change(fps: rates[i].int32Value); done() } }
                }
            }
            Color.clear.frame(height: 10)
            SettingRow(label: tr(R.menu_background)) {
                let backgrounds = EditorMenusKt.Backgrounds
                let current = backgrounds.first { $0.argb == scene.bgColor || (UInt32(bitPattern: $0.argb) >> 24 == 0 && UInt32(bitPattern: scene.bgColor) >> 24 == 0) }
                Dropdown(text: tr(current?.name ?? R.menu_custom), swatch: scene.bgColor) { done in
                    ForEach(backgrounds.indices, id: \.self) { i in
                        PickRow(text: tr(backgrounds[i].name), swatch: backgrounds[i].argb, divider: i < backgrounds.count - 1 || DeskLayoutKt.deskLayout) { change(bgColor: backgrounds[i].argb); done() }
                    }
                    if DeskLayoutKt.deskLayout { PickRow(text: tr(R.menu_custom), swatch: scene.bgColor, divider: false) { done(); close?(); pickColour(scene.bgColor) } }
                }
            }
            if DeskLayoutKt.deskLayout {
                SettingRow(label: tr(R.desk_duration)) { label(TimelineMath.shared.timecode(frame: scene.lastFrame + 1, fps: scene.fps), 15, Am.OnDark).monospacedDigit().padding(.leading, 10).fill(.leading) }.padding(.top, 10)
            }
            Color.clear.frame(height: 10)
            SettingRow(label: tr(R.version_history)) {
                Press(tr(R.earlier_versions), action: { close?(); state.historyOpen = true }) {
                    HStack(spacing: 0) {
                        label(tr(R.earlier_versions), 15, Am.Navy).lineLimit(1).wide(.leading)
                        Icon(ChromeIcons.shared.ChevronRight, 24, Am.Navy)
                    }
                    .padding(.leading, 10).padding(.trailing, 4.5).fill().background(Am.Card, in: fieldShape)
                }
            }
            if scene.isElement {
                Color.clear.frame(height: 10)
                element(R.menu_precompose, choices(ElementUiKt.PrecomposeOptions), scene.precompose, "precompose")
                Color.clear.frame(height: 10)
                element(R.menu_retiming, choices(ElementUiKt.RetimingOptions), scene.retime, "retime")
            }
            fold(settings)
            if advanced { more(scene, settings) }
        }
    }

    private func element(_ name: Int32, _ options: [(key: String, name: Int32)], _ current: String, _ attr: String) -> some View {
        SettingRow(label: tr(name)) {
            Dropdown(text: tr((options.first { $0.key == current } ?? options[0]).name)) { done in
                ForEach(options.indices, id: \.self) { i in
                    PickRow(text: tr(options[i].name), divider: i < options.count - 1) { state.setElementOption(attr: attr, value: options[i].key); done() }
                }
            }
        }
    }

    private func fold(_ settings: AppSettings) -> some View {
        Press(action: { animate(.fast) { advanced.toggle() } }) {
            HStack(spacing: 0) {
                label(tr(R.settings_section_advanced), 15, Am.OnDark, .semibold).lineLimit(1)
                Am.MenuLine.frame(height: 1).padding(.horizontal, 12)
                if !advanced { label(tr(settings.previewQuality.label), 14, Am.OnDarkDim).lineLimit(1) }
                Icon(ChromeIcons.shared.ChevronDown, 20, Am.OnDark).rotationEffect(.degrees(advanced ? 180 : 0)).padding(.leading, 6)
            }
            .frame(height: 40).padding(.horizontal, 24)
        }
        .padding(.top, 8).accessibilityAddTraits(advanced ? .isSelected : [])
    }

    @ViewBuilder private func more(_ scene: Scene, _ settings: AppSettings) -> some View {
        let on = tr(R.audio_choice_on), off = tr(R.audio_choice_off)
        Color.clear.frame(height: 10)
        SettingRow(label: tr(R.preview_quality)) {
            Dropdown(text: tr(settings.previewQuality.label)) { done in
                let list = PreviewQuality.entries
                ForEach(list.indices, id: \.self) { i in PickRow(text: tr(list[i].label), divider: i < list.count - 1) { settings.previewQuality = list[i]; done() } }
            }
        }
        if DeskLayoutKt.deskLayout {
            Color.clear.frame(height: 10)
            SettingRow(label: tr(R.timeline_auto_scroll)) {
                Dropdown(text: settings.timelineAutoScroll ? on : off) { done in
                    PickRow(text: on, divider: true) { settings.timelineAutoScroll = true; done() }
                    PickRow(text: off, divider: false) { settings.timelineAutoScroll = false; done() }
                }
            }
        }
        Color.clear.frame(height: 10)
        SettingRow(label: tr(R.timeline_style)) {
            Dropdown(text: tr(scene.tracksTimeline ? R.timeline_style_tracks : R.timeline_style_layers)) { done in
                PickRow(text: tr(R.timeline_style_layers), divider: true) { state.edit(key: nil, pivot: nil) { $0.withTracksTimeline(on: false) }; done() }
                PickRow(text: tr(R.timeline_style_tracks), divider: false) { state.edit(key: nil, pivot: nil) { $0.withTracksTimeline(on: true) }; done() }
            }
        }
        Color.clear.frame(height: 10)
        SettingRow(label: tr(R.settings_safe_zones)) {
            Dropdown(text: settings.safeZones ? on : off) { done in
                PickRow(text: on, divider: true) { settings.safeZones = true; done() }
                PickRow(text: off, divider: false) { settings.safeZones = false; done() }
            }
        }
        Color.clear.frame(height: 10)
        SettingRow(label: tr(R.timeline_row_height)) {
            let choices = [R.timeline_row_normal, R.timeline_row_tall, R.timeline_row_extra_tall]
            Dropdown(text: tr(choices[Int(settings.timelineRows)])) { done in
                ForEach(choices.indices, id: \.self) { i in PickRow(text: tr(choices[i]), divider: i < choices.count - 1) { settings.timelineRows = Int32(i); done() } }
            }
        }
        Color.clear.frame(height: 10)
        SettingRow(label: tr(R.preview_3d_space)) {
            Dropdown(text: state.spaceView != nil ? on : off) { done in
                PickRow(text: on, divider: true) { if state.spaceView == nil { state.toggleSpaceView() }; done() }
                PickRow(text: off, divider: false) { if state.spaceView != nil { state.toggleSpaceView() }; done() }
            }
        }
        Color.clear.frame(height: 64)
    }
}

private struct SettingRow<Field: View>: View {
    let label: String
    @ViewBuilder let field: () -> Field

    var body: some View {
        HStack(spacing: 0) {
            settingLabel(label).wide(.leading).padding(.trailing, 6)
            field().frame(width: 180, height: 37)
        }
        .padding(.horizontal, 24).frame(height: 37)
    }
}

private func settingLabel(_ text: String) -> some View { label(text, 15, Am.OnDark).lineLimit(2).minimumScaleFactor(10.0 / 15) }

private struct AspectRow: View {
    let selected: String
    let pick: (Aspect) -> Void
    let custom: () -> Void

    var body: some View {
        HStack(spacing: 0) {
            ForEach(EditorMenusKt.Aspects, id: \.key) { a in
                let on = a.key == selected
                AspectButton(width: CGFloat(a.boxW.value), height: CGFloat(a.boxH.value), selected: on, name: a.key, action: { pick(a) }) { label(a.key, 10, on ? Am.OnAccent : Am.Navy).lineLimit(1) }
            }
            let on = selected == EditorMenusKt.CUSTOM
            AspectButton(width: 31, height: 31, selected: on, name: tr(R.menu_custom_aspect_ratio), action: custom) { Icon(ChromeIcons.shared.Pencil, 16, on ? Am.OnAccent : Am.HomeDim) }
        }
        .wide().frame(height: 56)
    }
}

private struct AspectButton<Inside: View>: View {
    let width: CGFloat
    let height: CGFloat
    let selected: Bool
    let name: String
    let action: () -> Void
    @ViewBuilder let inside: () -> Inside

    var body: some View {
        Press(name, scale: 1, action: action) {
            let shape = RoundedRectangle(cornerRadius: 2, style: .continuous)
            inside().frame(width: width, height: height).background(selected ? Am.Accent : Am.Card, in: shape)
                .overlay { if selected { shape.stroke(Am.Navy, lineWidth: 1) } }
                .padding(.horizontal, 10).frame(maxHeight: .infinity)
        }
        .accessibilityAddTraits(selected ? .isSelected : [])
    }
}

private struct Dropdown<Rows: View>: View {
    let text: String
    var swatch: Int32?
    @ViewBuilder let rows: (@escaping () -> Void) -> Rows
    @State private var open = false
    @State private var at = CGRect.zero

    var body: some View {
        Press(text, action: { Focus.drop(); open = true }) {
            HStack(spacing: 5) {
                if let swatch { Swatch(swatch, size: 24) }
                label(text, 15, Am.Navy).lineLimit(1).wide(.leading)
                Icon(ChromeIcons.shared.ChevronDown, 24, Am.Navy)
            }
            .padding(.leading, swatch == nil ? 10 : 6).padding(.trailing, 4.5).fill().background(Am.Card, in: fieldShape)
        }
        .onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { at = $0 }
        .layer(open) { Popup(at: CGRect(x: at.maxX - 180, y: at.minY, width: 180, height: at.height), width: 180) { open = false } content: { rows { open = false } } }
    }
}

private struct PickRow: View {
    let text: String
    var swatch: Int32?
    let divider: Bool
    let action: () -> Void

    var body: some View {
        VStack(spacing: 0) {
            Press(text, scale: 1, tint: Am.OnDark.opacity(0.1), action: action) {
                HStack(spacing: 8) {
                    if let swatch { Swatch(swatch, size: 24) }
                    label(text, 15, Am.OnDark).lineLimit(1)
                    Spacer(minLength: 0)
                }
                .padding(.horizontal, 16).frame(height: 48).contentShape(Rectangle())
            }
            if divider { Am.Line.frame(height: 1) }
        }
    }
}

private struct CustomSize<Trailing: View>: View {
    let width: Int32
    let height: Int32
    let change: (Int32, Int32) -> Void
    @ViewBuilder let trailing: () -> Trailing
    @State private var w = ""
    @State private var h = ""
    @State private var dirty = false

    var body: some View {
        HStack(spacing: 0) {
            SizeField(value: Binding(get: { w }, set: { w = $0; dirty = true })) { commit() }
            label("x", 15, Am.OnDark).padding(.horizontal, 8)
            SizeField(value: Binding(get: { h }, set: { h = $0; dirty = true })) { commit() }
            trailing()
        }
        .onAppear { w = "\(width)"; h = "\(height)" }
        .onChange(of: width) { _, now in w = "\(now)" }
        .onChange(of: height) { _, now in h = "\(now)" }
        .onDisappear { commit() }
    }

    private func commit() {
        let changed = dirty
        dirty = false
        let newW = Int32(w).map { min(max($0, EditorMenusKt.MIN_SIDE), EditorMenusKt.MAX_SIDE) } ?? width
        let newH = Int32(h).map { min(max($0, EditorMenusKt.MIN_SIDE), EditorMenusKt.MAX_SIDE) } ?? height
        w = "\(newW)"
        h = "\(newH)"
        if changed && (newW != width || newH != height) { change(newW, newH) }
    }
}

private struct SizeField: View {
    @Binding var value: String
    let leave: () -> Void
    @FocusState private var focused: Bool

    var body: some View {
        TextField("", text: Binding(get: { value }, set: { value = String($0.filter(\.isNumber).prefix(4)) }))
            .font(UiType.font(15)).foregroundStyle(Am.Navy).tint(Am.Navy).multilineTextAlignment(.center).keyboardType(.numberPad)
            .focused($focused).frame(maxWidth: .infinity, maxHeight: .infinity).background(Am.Card, in: fieldShape)
            .overlay { if !focused { Color.clear.contentShape(Rectangle()).onTapGesture(count: 2) { focused = true } } }
            .onChange(of: focused) { _, now in if !now { leave() } }
    }
}

private struct SavedSizesButton: View {
    let settings: AppSettings
    let width: Int32
    let height: Int32
    let pick: (Int32, Int32) -> Void
    @State private var open = false
    @State private var naming = false
    @State private var at = CGRect.zero

    var body: some View {
        let saved = settings.savedSizes
        Press(tr(R.newproject_saved_sizes), action: { Focus.drop(); open = true }) {
            Icon(ChromeIcons.shared.SavePreset, 22, Am.Navy).fill().background(Am.Card, in: fieldShape)
        }
        .frame(width: 37).padding(.leading, 6)
        .onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { at = $0 }
        .layer(open) {
            Popup(at: CGRect(x: at.maxX - 240, y: at.minY, width: 240, height: at.height), width: 240) { open = false } content: {
                PickRow(text: tr(R.newproject_save_size_title), divider: !saved.isEmpty) { open = false; naming = true }
                ForEach(saved.indices, id: \.self) { i in
                    PickRow(text: "\(saved[i].name)  \(saved[i].label)", divider: i < saved.count - 1) { open = false; pick(saved[i].width, saved[i].height) }
                }
            }
        }
        .layer(naming) {
            NamePrompt(title: tr(R.newproject_save_size_title), start: "", hint: tr(R.newproject_save_size_hint, "\(width) × \(height)"), limit: Int(SavedSizes.shared.MAX_NAME), close: { naming = false }) { name in
                naming = false
                settings.savedSizes = SavedSizes.shared.with(list: settings.savedSizes, name: name, width: width, height: height)
            }
        }
    }
}
