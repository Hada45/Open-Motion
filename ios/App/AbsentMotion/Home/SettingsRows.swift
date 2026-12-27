import AmApp
import SwiftUI

struct SettingsBubble<Content: View>: View {
    @ViewBuilder let content: () -> Content

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: 22, style: .continuous)
        VStack(spacing: 0, content: content).environment(\.bubble, true).wide().background(Am.Card, in: shape).overlay { shape.strokeBorder(Am.HomeLine.opacity(0.45), lineWidth: 1) }.clipShape(shape)
    }
}

struct ThemeRow: View {
    let settings: AppSettings
    let host: SettingsHost
    @State private var making = false
    @State private var browsing = false

    var body: some View {
        PrefPickerRow(title: tr(R.theme_select)) { wide in
            PrefMenu(text: settings.themeLabel.shown, wide: wide, width: 150) {
                ForEach(settings.menuThemes, id: \.first) { pair in
                    let id = pair.first as String? ?? ""
                    PrefChoice(text: pair.second?.shown ?? "", on: id == settings.theme) { if id != settings.theme { settings.theme = id } }
                }
                Divider()
                Button(tr(R.settings_import_theme)) { host.pickTheme() }
                Button(tr(R.theme_create)) { making = true }
                Button(tr(R.home_more)) { browsing = true }
            }
        }
        .layer(browsing) { ThemesPage(settings: settings, host: host) { browsing = false } }
        .layer(making) { ThemeMaker(settings: settings) { making = false } }
    }
}

struct AccentRow: View {
    let settings: AppSettings
    @State private var picking = false

    private var names: [Int32] { [R.accent_blue, R.accent_green, R.accent_purple, R.accent_pink] }
    private var presets: [Int32] { Accents.shared.Presets.map(\.int32Value) }
    private var current: Int32? { settings.accent?.int32Value }

    var body: some View {
        let ownColour = Color(settings.themeAccent)
        let preset = current.flatMap { presets.firstIndex(of: $0) }
        let text = current == nil ? tr(R.accent_default) : preset.map { tr(names[$0]) } ?? tr(R.accent_custom)
        PrefPickerRow(title: tr(R.settings_theme_color)) { wide in
            PrefMenu(text: text, swatch: current.map { Color(argb: $0) } ?? ownColour, wide: wide, width: 150) {
                PrefChoice(text: tr(R.accent_default), dot: settings.themeAccent.argb, showsDot: true, on: current == nil) { choose(nil) }
                ForEach(Array(presets.enumerated()), id: \.offset) { i, value in
                    PrefChoice(text: tr(names[i]), dot: value, showsDot: true, on: current == value) { choose(value) }
                }
                Divider()
                PrefChoice(text: tr(R.accent_custom), dot: current.flatMap { preset == nil ? $0 : nil }, showsDot: true, on: current != nil && preset == nil) { picking = true }
            }
        }
        .layer(picking) { AccentPicker(settings: settings, start: current ?? settings.themeAccent.argb) { picking = false } }
    }

    private func choose(_ value: Int32?) {
        guard value != current else { return }
        settings.accent = value.map { KotlinInt(int: $0) }
    }
}

struct AccentPicker: View {
    let settings: AppSettings
    @State var start: Int32
    let close: () -> Void
    @State private var latest: Int32?

    var body: some View {
        FullColorPicker(settings: settings, color: FullColor(start: start, sampled: nil) { c, _ in
            let argb = c.int32Value | Int32(bitPattern: 0xFF000000)
            latest = argb
            settings.showAccent(value: argb)
        }) {
            if let latest { settings.accent = KotlinInt(int: latest) }
            close()
        }
        .darkPage()
    }
}

struct FontRow: View {
    let settings: AppSettings
    let host: SettingsHost
    @State private var fonts: [FontChoice] = []

    var body: some View {
        let current = settings.uiFont
        let text = current.flatMap { name in fonts.first { $0.xml == name }?.label } ?? tr(R.ui_font_default)
        PrefPickerRow(title: tr(R.settings_app_font)) { wide in
            PrefMenu(text: text, wide: wide, width: 150) {
                PrefChoice(text: tr(R.ui_font_default), on: current == nil) { settings.uiFont = nil }
                Divider()
                ForEach(fonts, id: \.xml) { font in PrefChoice(text: font.label, on: font.xml == current) { settings.uiFont = font.xml } }
            }
        }
        .onAppear {
            fonts = host.fonts()
            if let current = settings.uiFont, !fonts.contains(where: { $0.xml == current }) { settings.uiFont = nil }
        }
    }
}

struct DurationRow: View {
    let settings: AppSettings
    @Environment(\.bubble) private var bubble

    var body: some View {
        HStack(spacing: 0) {
            label(tr(R.new_layer_length), bubble ? 15 : 12, Am.HomeInk, bubble ? .medium : .bold).wide(.leading).padding(.trailing, 8).multilineTextAlignment(.leading)
            PrefMenu(text: "\(settings.defaultLayerDuration)s", width: 90, size: 16) {
                ForEach(AppSettings.companion.LAYER_DURATIONS, id: \.int32Value) { seconds in
                    PrefChoice(text: "\(seconds.int32Value)s", on: seconds.int32Value == settings.defaultLayerDuration) { settings.defaultLayerDuration = seconds.int32Value }
                }
            }
        }
        .padding(.horizontal, bubble ? 18 : 15).padding(.vertical, bubble ? 8 : 4).frame(minHeight: bubble ? 52 : 44)
    }
}

struct HomePictureRows: View {
    let settings: AppSettings
    let host: SettingsHost
    @State private var picture: UIImage?
    @State private var typing = false

    var body: some View {
        let chosen = settings.homePicture != nil
        let shape = RoundedRectangle(cornerRadius: 10, style: .continuous)
        VStack(spacing: 0) {
            HStack(spacing: 8) {
                label(tr(R.settings_home_picture), 12, Am.HomeInk, .bold).wide(.leading).multilineTextAlignment(.leading)
                if chosen { Pill(text: tr(R.added_effect_remove), fill: Am.Card, ink: Am.HomeInk, padding: 12) { settings.chooseHomePicture(name: nil) } }
                Press(tr(R.settings_home_picture), scale: 0.97, action: host.pickHomePicture) {
                    ZStack {
                        if let picture { Image(uiImage: picture).resizable().scaledToFill() } else if !chosen { label(tr(R.tools_convert_pick), 14, Am.Navy).lineLimit(1) }
                    }
                    .frame(width: 190, height: chosen ? 107 : 34).background(Am.Card).clipShape(shape).overlay { shape.strokeBorder(Am.HomeLine, lineWidth: 1) }
                }
            }
            .padding(.horizontal, 15).padding(.vertical, 4).frame(minHeight: 44)
            if chosen { opacity }
            if chosen { PrefSwitch(tr(R.settings_timeline_picture), settings.timelinePicture) { settings.timelinePicture = $0 } }
        }
        .task(id: settings.homePicture?.path) { picture = try? await HomeHostKt.homePicture(file: settings.homePicture) }
        .layer(typing) {
            NamePrompt(title: tr(R.draw_opacity), start: "\(settings.homePictureOpacity)", hint: "%", limit: 3, close: { typing = false }) { text in
                typing = false
                if let value = Int32(text.filter(\.isNumber)) { settings.homePictureOpacity = min(max(value, 0), 100) }
            }
        }
    }

    private var opacity: some View {
        HStack(spacing: 0) {
            label(tr(R.draw_opacity), 12, Am.HomeInk, .bold).wide(.leading).padding(.trailing, 8)
            ThinSlider(Float(settings.homePictureOpacity) / 100, tint: Am.HomeAccent, glass: true) { settings.homePictureOpacity = Int32((Double($0) * 100).rounded()) }.frame(width: 146).accessibilityLabel(tr(R.draw_opacity))
            Press(tr(R.draw_opacity), scale: 0.97, action: { typing = true }) { label("\(settings.homePictureOpacity)%", 14, Am.HomeMid).lineLimit(1).frame(width: 44, alignment: .trailing) }
        }
        .padding(.horizontal, 15).frame(minHeight: 44)
    }
}

struct CustomizationAppearanceRows: View {
    let settings: AppSettings
    let host: SettingsHost

    var body: some View {
        ThemeRow(settings: settings, host: host)
        PrefDivider()
        AccentRow(settings: settings)
        PrefDivider()
        FontRow(settings: settings, host: host)
    }
}

struct CustomizationBehaviorRows: View {
    let settings: AppSettings
    let host: SettingsHost
    let tools: () -> Void
    let quick: () -> Void
    let export: () -> Void
    @Environment(\.tablet) private var tablet

    var body: some View {
        PrefSwitch(tr(R.settings_scrim_closes), settings.scrimCloses) { settings.scrimCloses = $0 }
        if !tablet {
            PrefDivider()
            PrefSwitch(tr(R.settings_allow_landscape), settings.allowLandscape) { settings.allowLandscape = $0 }
        }
        if DeskLayout.shared.detected || !settings.computerLayout {
            PrefDivider()
            PrefSwitch(tr(R.settings_computer_layout), settings.computerLayout) { settings.computerLayout = $0 }
        }
        if !DeskLayoutKt.deskLayout {
            PrefDivider()
            PrefAction(tr(R.settings_quick_customize), action: quick)
        }
        PrefDivider()
        PrefAction(tr(R.tools_customize), action: tools)
        if tablet || settings.computerLayoutAlways {
            PrefDivider()
            PrefSwitch(tr(R.settings_computer_always), settings.computerLayoutAlways) { settings.computerLayoutAlways = $0 }
        }
        PrefDivider()
        PrefAction(tr(R.export_customize), action: export)
        PrefDivider()
        HomePictureRows(settings: settings, host: host)
        PrefDivider()
        PrefSwitch(tr(R.settings_classic_bar), settings.classicBar) { settings.classicBar = $0 }
    }
}

struct EditorBehaviorRows: View {
    let settings: AppSettings

    var body: some View {
        DurationRow(settings: settings)
        PrefDivider()
        PrefSwitch(tr(R.settings_timeline_snap), settings.timelineSnap) { settings.timelineSnap = $0 }
        PrefDivider()
        PrefSwitch(tr(R.settings_legacy_rotation_dial), settings.legacyRotationDial) { settings.legacyRotationDial = $0 }
        PrefDivider()
        PrefSwitch(tr(R.settings_vibration), settings.vibration) { settings.vibration = $0 }
        PrefDivider()
        PrefSwitch(tr(R.settings_scrub_snap), settings.scrubSnap) { settings.scrubSnap = $0 }
        PrefDivider()
        PrefSwitch(tr(R.settings_transition_in_preview), settings.transitionInPreview) { settings.transitionInPreview = $0 }
        PrefDivider()
        PrefSwitch(tr(R.settings_packs_in_categories), settings.packsInCategories) { settings.packsInCategories = $0 }
    }
}

struct EditorNewRows: View {
    let settings: AppSettings

    var body: some View {
        PrefSwitch(tr(R.settings_length_in_frames), settings.lengthInFrames) { settings.lengthInFrames = $0 }
        PrefDivider()
        PrefSwitch(tr(R.settings_audio_names), settings.audioClipNames) { settings.audioClipNames = $0 }
    }
}

struct EmojiRow: View {
    let settings: AppSettings
    let host: SettingsHost

    var body: some View {
        let shown = settings.effectiveEmojiStyle == EmojiStyle.custom ? settings.customEmojiName : nil
        PrefBlock(title: tr(R.settings_emoji), note: nil) {
            PrefChoices(labels: [tr(R.settings_emoji_system), tr(R.settings_emoji_android), tr(R.settings_emoji_custom)], chosen: Int(settings.effectiveEmojiStyle.ordinal)) { host.chooseEmoji(index: Int32($0)) }
            if let shown {
                HStack(spacing: 8) {
                    label(shown, 12, Am.HomeMid).lineLimit(1).wide(.leading)
                    Press(tr(R.settings_emoji_change), enabled: !host.importingEmoji, scale: 0.97, action: host.pickEmoji) {
                        label(tr(R.settings_emoji_change), 12, Am.HomeAccent, .medium).lineLimit(1).padding(.horizontal, 8).padding(.vertical, 4)
                    }
                }
                .padding(.horizontal, 10).padding(.top, 8)
            }
        }
        .onChange(of: settings.emojiStyle.ordinal) { host.checkEmoji() }
        .onChange(of: settings.customEmojiFileName) { host.checkEmoji() }
        .onAppear { host.checkEmoji() }
    }
}

struct PreviewRows: View {
    let settings: AppSettings

    var body: some View {
        PrefBlock(title: tr(R.preview_quality)) {
            PrefChoices(labels: PreviewQuality.entries.map { tr($0.label) }, chosen: Int(settings.previewQuality.ordinal)) { settings.previewQuality = PreviewQuality.entries[$0] }
        }
        PrefDivider(inset: 10)
        PrefSwitch(tr(R.settings_background_preview), settings.backgroundPreview) { settings.backgroundPreview = $0 }
    }
}

struct ProxyRows: View {
    let settings: AppSettings
    let host: SettingsHost
    @State private var asking = false

    var body: some View {
        let sizes = ProxyRules.shared.SHORT_SIDES.map(\.int32Value), limits = VideoProxies.shared.LIMITS_GB.map(\.int32Value)
        PrefSwitch(tr(R.settings_auto_proxies), settings.previewCopies) { settings.previewCopies = $0 }
        PrefDivider()
        PrefBlock(title: tr(R.settings_proxy_size)) {
            PrefChoices(labels: [tr(R.settings_proxy_360), tr(R.settings_proxy_540), tr(R.settings_proxy_720)], chosen: sizes.firstIndex(of: settings.proxySize) ?? -1) { settings.proxySize = sizes[$0] }
        }
        PrefDivider()
        PrefBlock(title: tr(R.settings_proxy_limit)) {
            PrefChoices(labels: [tr(R.settings_proxy_1gb), tr(R.settings_proxy_2gb), tr(R.settings_proxy_5gb), tr(R.settings_proxy_10gb), tr(R.settings_proxy_20gb)], chosen: limits.firstIndex(of: settings.proxyLimitGb) ?? -1) { settings.proxyLimitGb = limits[$0] }
        }
        PrefDivider()
        PrefAction(tr(R.settings_delete_proxies), value: host.sizeText(bytes: host.proxyBytes), chevron: false) { asking = true }
            .layer(asking ? true : nil) { (_: Bool) in
                AppDialog(tr(R.settings_delete_proxies_title), cancel: { asking = false }) {
                    DialogPill(tr(R.cancel), primary: false) { asking = false }
                    DialogPill(tr(R.delete)) { asking = false; host.deleteProxies() }
                }
            }
    }
}

struct PlaybackAdvancedRows: View {
    let settings: AppSettings

    var body: some View {
        PrefSwitch(tr(R.settings_model_detail), settings.highDetailModels) { settings.highDetailModels = $0 }
        PrefNote(text: tr(R.settings_model_detail_note, ModelsKt.triangles(count: ModelsKt.MODEL_HIGH_DETAIL_BUDGET), ModelsKt.triangles(count: ModelsKt.MODEL_TRIANGLE_BUDGET)))
        PrefDivider(inset: 10).padding(.top, 8)
        PrefBlock(title: tr(R.playback_resampling)) {
            PrefChoices(labels: [tr(R.settings_level_low), tr(R.settings_level_high), tr(R.settings_level_ultra)], chosen: Int(settings.audioResampling)) { settings.audioResampling = Int32($0) }
        }
    }
}

struct ProjectFileRows: View {
    let settings: AppSettings

    var body: some View {
        PrefSwitch(tr(R.settings_open_xml), settings.xmlUpload) { settings.xmlUpload = $0 }
        PrefDivider()
        PrefSwitch(tr(R.settings_keep_media_copies), settings.keepMediaCopies) { settings.keepMediaCopies = $0 }
    }
}

private let defaultExports = "AbsentMotion/Exports"

@Observable final class ExportFolder {
    var name = ""
    var reachable = true

    func look(_ folder: String?) async {
        guard let folder else { name = ""; reachable = true; return }
        let context = Desk.shared.context
        (name, reachable) = await Task.detached { (IosPlatformKt.folderLabel(context: context, folder: folder), IosPlatformKt.folderReachable(context: context, folder: folder)) }.value
    }
}

func pickExportFolder(_ settings: AppSettings, _ now: String?, _ set: @escaping (String?) -> Void) {
    IosExportFolders.shared.pick { picked in
        set(picked)
        if let now, now != picked { settings.release(context: Desk.shared.context, folder: now) }
    }
}

private struct ExportFolderRow: View {
    let settings: AppSettings
    let title: Int32
    let reset: Int32
    let lost: Int32
    let folder: String?
    let set: (String?) -> Void
    @State private var found = ExportFolder()
    @Environment(\.scenePhase) private var phase

    var body: some View {
        PrefAction(tr(title), value: folder == nil ? defaultExports : found.name) { pickExportFolder(settings, folder, set) }
            .task(id: "\(folder ?? "") \(phase)") { await found.look(folder) }
        if let folder {
            if !found.reachable { label(tr(lost, defaultExports), 12, Am.HomeAccent).wide(.leading).padding(.horizontal, 18).padding(.bottom, 6) }
            PrefAction(tr(reset), chevron: false) {
                set(nil)
                settings.release(context: Desk.shared.context, folder: folder)
            }
        }
    }
}

struct ExportFolderRows: View {
    let settings: AppSettings

    var body: some View {
        ExportFolderRow(settings: settings, title: R.settings_bundles_folder, reset: R.settings_bundles_default, lost: R.bundle_folder_lost, folder: settings.bundlesFolder) { settings.bundlesFolder = $0 }
        PrefDivider()
        ExportFolderRow(settings: settings, title: R.settings_video_folder, reset: R.settings_folder_default, lost: R.export_folder_lost, folder: settings.videoFolder) { settings.videoFolder = $0 }
        PrefDivider()
        ExportFolderRow(settings: settings, title: R.settings_sound_folder, reset: R.settings_folder_default, lost: R.export_folder_lost, folder: settings.soundFolder) { settings.soundFolder = $0 }
    }
}

struct SaveInField: View {
    let settings: AppSettings
    @State private var found = ExportFolder()
    @Environment(\.scenePhase) private var phase

    var body: some View {
        let folder = settings.bundlesFolder
        VStack(alignment: .leading, spacing: 6) {
            Press(scale: 0.98, action: { pickExportFolder(settings, folder) { settings.bundlesFolder = $0 } }) {
                HStack(spacing: 10) {
                    Icon(HomeIcons.shared.Folder, 20, Am.Navy)
                    label(folder == nil ? tr(R.bundle_pick_folder) : found.name, 15, Am.Navy).lineLimit(2).wide(.leading)
                    Icon(HomeIcons.shared.ChevronRight, 20, Am.HomeMid)
                }
                .padding(.horizontal, 14).padding(.vertical, 6).frame(minHeight: 46).background(Am.Card, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
            }
            .accessibilityLabel(tr(R.bundle_save_in)).accessibilityValue(folder == nil ? "" : found.name)
            if folder == nil { label(tr(R.bundle_for_now, defaultExports), 13, Am.HomeMid).wide(.leading) }
            else if !found.reachable { label(tr(R.bundle_folder_lost, defaultExports), 13, Am.HomeAccent).wide(.leading) }
        }
        .task(id: "\(folder ?? "") \(phase)") { await found.look(folder) }
    }
}

struct DemoModeRow: View {
    let settings: AppSettings
    let changed: (Bool) -> Void

    var body: some View {
        if settings.demoModeShown { PrefSwitch(tr(R.settings_demo_mode), settings.demoMode) { settings.demoMode = $0; changed($0) } }
    }
}

struct AiRows: View {
    let settings: AppSettings
    let host: SettingsHost
    @State private var deleting: DeleteTarget?

    var body: some View {
        if host.captionBytes > 0 { PrefAction(tr(R.remove_caption_model), value: shownBytes(host.captionBytes), chevron: false) { deleting = .caption } }
        if host.cutoutKept { cutout }
        ForEach(host.models, id: \.self) { model in
            PrefAction(tr(R.ai_delete_model, tr(model.title)), value: shownBytes(host.modelBytes[model]?.int64Value ?? 0), chevron: false) { deleting = .model(model) }
        }
        if DownloaderAddOn.shared.ready {
            PrefAction(tr(R.ai_delete_model, tr(R.downloader_engine_name)), value: shownBytes(DownloaderAddOn.shared.bytes), chevron: false) { deleting = .downloader }
                .onAppear { DownloaderAddOn.shared.measure() }
        }
        Color.clear.frame(height: 0)
            .layer(deleting) { target in
                AppDialog(tr(R.settings_delete_model_title, target.name), tr(R.settings_delete_model_text), cancel: { deleting = nil }) {
                    DialogPill(tr(R.cancel), primary: false) { deleting = nil }
                    DialogPill(tr(R.delete)) { deleting = nil; remove(target) }
                }
            }
    }

    @ViewBuilder private var cutout: some View {
        PrefDivider(inset: 10)
        PrefBlock(title: tr(R.settings_cutout_quality)) {
            ForEach(host.cutoutQualities, id: \.self) { quality in
                PrefRadio(text: tr(quality.title), on: quality == host.cutoutChosen) { host.chooseCutout(quality: quality) }
            }
        }
        PrefDivider(inset: 10)
        if host.cutoutBytes > 0 { PrefAction(tr(R.ai_delete_model, tr(AiModel.cutout.title)), value: shownBytes(host.cutoutBytes), chevron: false) { deleting = .cutout } }
    }

    private func remove(_ target: DeleteTarget) {
        switch target {
        case .caption: host.deleteCaption()
        case .cutout: host.deleteCutout()
        case .model(let model): host.deleteModel(model: model)
        case .downloader: DownloaderAddOn.shared.remove()
        }
    }
}

enum DeleteTarget: Equatable {
    case caption
    case cutout
    case model(AiModel)
    case downloader

    var name: String {
        switch self {
        case .caption: return tr(R.caption_model)
        case .cutout: return tr(AiModel.cutout.title)
        case .model(let model): return tr(model.title)
        case .downloader: return tr(R.downloader_engine_name)
        }
    }
}

struct AiGpuRow: View {
    let host: SettingsHost
    @State private var asking = false

    var body: some View {
        if host.gpuAvailable {
            if host.gpuKnown {
                PrefSwitch(tr(R.settings_ai_gpu), host.gpuOn) { if $0 && host.gpuRisky { asking = true } else { host.setGpu(on: $0) } }
                    .layer(asking) {
                        AppDialog(tr(R.settings_ai_gpu), tr(R.ai_gpu_warning), cancel: { asking = false }) {
                            DialogPill(tr(R.cancel), primary: false) { asking = false }
                            DialogPill(tr(R.audiofx_turn_on)) { asking = false; host.setGpu(on: true) }
                        }
                    }
            } else if !host.gpuLoaded { Color.clear.frame(height: 44) }
        }
    }
}
