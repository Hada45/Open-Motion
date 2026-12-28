import AmApp
import SwiftUI

struct RootView: View {
    let app: IosAppState
    @State private var once: Once<HomeHost>
    @State private var room = CGSize.zero
    private var home: HomeHost { once.value }
    @Environment(\.scenePhase) private var phase

    init(app: IosAppState) {
        self.app = app
        _once = State(initialValue: Once { HomeHost(app: app) })
    }

    var body: some View {
        GeometryReader { space in
            let room = room == .zero ? space.size : room
            LayerHost { Stage(app: app, home: home) }.background {
                EdgeBack(right: Strings.shared.rtl)
                KeyBoardKeys(app: app) { Task { try? await app.close() } }
            }
                .environment(\.wide, WideEditorKt.tabletEditor(smallestWidthDp: Int32(min(room.width, room.height)), widthDp: Int32(room.width)))
                .environment(\.tablet, app.isPad)
                .onChange(of: room, initial: true) { _, now in if app.isPad { IosDesk.shared.resize(width: now.width, height: now.height) } }
        }
        .background { Color.clear.onGeometryChange(for: CGSize.self) { $0.size } action: { room = $0 }.ignoresSafeArea(.keyboard) }
        #if DEBUG
        .modifier(PadTrial())
        .onAppear { if UserDefaults.standard.bool(forKey: "touch") { DeskLayout.shared.allowed = false } }
        #endif
        .id(Strings.shared.revision)
        .environment(\.layoutDirection, Strings.shared.rtl ? .rightToLeft : .leftToRight)
        .preferredColorScheme(PageLook.shared.pages.last?.light ?? light ? .light : .dark)
        .onChange(of: phase, initial: true) { _, now in LocalNetwork.shared.asking = now == .inactive; AppLifecycle.shared.lifecycle.move(state: now == .active ? .resumed : now == .inactive ? .started : .created); MenusHostKt.appHidden(hidden: now == .background) }
        .task(id: phase) {
            while phase != .background, !Task.isCancelled {
                let dark = IosOs.shared.systemDark()
                if app.settings.systemDark != dark { app.settings.systemDark = dark }
                try? await Task.sleep(for: .seconds(2))
            }
        }
        .onChange(of: app.settings.allowLandscape) { Orientation.refresh() }
        .persistentSystemOverlays(app.editor == nil ? .automatic : .hidden)
        #if DEBUG
        .task { if let title = UserDefaults.standard.string(forKey: "openProject"), let project = app.store.list(includeDamaged: false).first(where: { $0.title == title }) { try? await app.open(id: project.id) } }
        #endif
    }

    private var light: Bool { app.editor == nil ? AmApp.Am.shared.homeIsLight : AmApp.Am.shared.editorIsLight }
}

#if DEBUG
private struct PadTrial: ViewModifier {
    private let sides = UserDefaults.standard.string(forKey: "pad")?.split(separator: "x").compactMap { Double($0) } ?? []

    func body(content: Content) -> some View {
        if sides.count == 2 {
            GeometryReader { space in
                let fit = min(space.size.width / sides[0], space.size.height / sides[1])
                content.frame(width: sides[0], height: sides[1]).clipped().scaleEffect(fit).position(x: space.size.width / 2, y: space.size.height / 2)
            }
            .ignoresSafeArea()
        } else { content }
    }
}
#endif

@Observable final class PageLook {
    static let shared = PageLook()
    var pages: [(id: UUID, light: Bool)] = []
}

private struct PageLookSetter: ViewModifier {
    let light: Bool
    let bar: Bool
    @State private var id = UUID()

    func body(content: Content) -> some View {
        content.environment(\.colorScheme, light ? .light : .dark)
            .onAppear { if bar { PageLook.shared.pages.append((id, light)) } }
            .onChange(of: light) { if let i = PageLook.shared.pages.firstIndex(where: { $0.id == id }) { PageLook.shared.pages[i].light = light } }
            .onDisappear { PageLook.shared.pages.removeAll { $0.id == id } }
    }
}

extension View {
    func pageLook(light: Bool, bar: Bool = true) -> some View { modifier(PageLookSetter(light: light, bar: bar)) }
    func darkPage(_ on: Bool = true) -> some View { pageLook(light: !on) }
}

struct Stage: View {
    let app: IosAppState
    let home: HomeHost

    var body: some View {
        ZStack {
            if app.editor == nil { Am.HomeBg.toolBackdrop().ignoresSafeArea() } else { Am.TopBar.ignoresSafeArea() }
            if let editor = app.editor {
                ZStack {
                    EditorScreen(state: editor) { close() }.environment(\.layoutDirection, .leftToRight).unread(editor.exportOpen || EmbedRequest.shared.templateId != nil)
                    if let id = EmbedRequest.shared.templateId { TemplateEditor(id: id, app: app, into: editor) { EmbedRequest.shared.templateId = nil }.modalPage().transition(.move(edge: .bottom).combined(with: .opacity)) }
                    if editor.exportOpen { ExportScreen(app: app, scene: editor.exportScene, frame: Int(editor.exportFrame), fromList: false, group: editor.inGroup) { editor.exportOpen = false }.modalPage().transition(.move(edge: .bottom).combined(with: .opacity)) }
                }
                .id(ObjectIdentifier(editor)).transition(.opacity).animation(.enter, value: editor.exportOpen).animation(.enter, value: EmbedRequest.shared.templateId).onDisappear { EmbedRequest.shared.templateId = nil }
            } else if let first = app.firstRun {
                Onboarding(app: app, first: first) { app.onboarded() }.transition(.opacity)
            } else {
                HomeScreen(app: app, host: home).transition(.opacity).unread(app.editingTemplate != nil || app.exportingFromList != nil || PresetSharing.shared.preset != nil)
                if let id = app.editingTemplate { TemplateEditor(id: id, app: app) { app.editingTemplate = nil }.modalPage().transition(.move(edge: .bottom).combined(with: .opacity)) }
                if let scene = app.exportingFromList { ExportScreen(app: app, scene: scene, frame: 0, fromList: true, group: false) { app.exportingFromList = nil }.modalPage().transition(.move(edge: .bottom).combined(with: .opacity)) }
                if let preset = PresetSharing.shared.preset { ExportScreen(app: app, scene: nil, frame: 0, fromList: true, group: false, preset: preset) { PresetSharing.shared.preset = nil }.modalPage().transition(.move(edge: .bottom).combined(with: .opacity)) }
            }
            Color.clear.allowsHitTesting(false).modifier(MenuPages(app: app, restored: home.reload))
            Questions(app: app, host: home)
            ToastHost(bottom: app.editor == nil ? 100 : app.editor?.exportOpen == true && !app.isPad ? -20 : 48)
        }
        .environment(\.deskMenu, home.menu).onAppear { KeyView.menu = home.menu }
        .animation(.enter, value: app.editor == nil).animation(.enter, value: app.firstRun == nil).animation(.enter, value: app.editingTemplate).animation(.enter, value: app.exportingFromList == nil).animation(.enter, value: PresetSharing.shared.preset == nil)
    }

    private func close() { Task { try? await app.close() } }
}

private struct Questions: View {
    let app: IosAppState
    let host: HomeHost
    @State private var crash: CrashRow?
    @State private var reporting = false

    var body: some View {
        let home = app.editor == nil
        let free = home && app.firstRun == nil && !app.opening && app.editingTemplate == nil && app.exportingFromList == nil && PresetSharing.shared.preset == nil && app.imported.isEmpty && app.projectLinkInput == nil && app.importFailed == nil && app.openFailed == nil && app.recovered == nil && app.historyFor == nil
        ZStack {
            Color.clear.allowsHitTesting(false).addedEffectDialogs(app.addedEffects, showImport: app.firstRun == nil)
            ToolHost()
            if home { DeviceLinks() }
            TutorialHost(app: app, homeFree: free && app.whatsNew == nil)
            if app.opening && !app.addedEffects.handlingProject { OpeningOverlay().transition(.opacity) }
        }
        .animation(.fast, value: app.opening)
        .layer(home && !app.opening && (app.recovered != nil || app.crashed != nil)) {
            let offer = app.recovered, log = app.crashed
            AppDialog(cancel: offer == nil ? { app.crashSeen() } : nil, title: { Text(verbatim: tr(R.absentmotion_closed_unexpectedly)) }, content: {
                VStack(alignment: .leading, spacing: 12) {
                    if let log { Text(verbatim: log.sentence) }
                    NewerHint(app: app)
                    if let offer { Text(verbatim: tr(R.safety_recovery_body, offer.title.isEmpty ? tr(R.recovery_your_project) : offer.title)) }
                }
            }, buttons: {
                if let log { DialogPill(tr(R.report_button), primary: false) { crash = log } }
                if let offer {
                    DialogPill(tr(R.discard), primary: false) { app.crashSeen(); app.answerRecovery(offer: offer, restore: false) }
                    DialogPill(tr(R.restore)) { app.crashSeen(); app.answerRecovery(offer: offer, restore: true) }
                } else { DialogPill(tr(R.ok)) { app.crashSeen() } }
            })
        }
        .layer(crash) { log in CrashReportDialog(log: log) { crash = nil } }
        .layer(free && app.whatsNew == nil && !HomeChrome.shared.covered && !app.sharedFiles.isEmpty) { SharedFilesDialog(app: app, host: host) }
        .layer(free && app.addedEffects.idle && !HomeChrome.shared.covered ? app.whatsNew : nil) { notes in WhatsNewDialog(notes: notes) { app.readNews() } }
        .layer(app.projectLinkInput) { value in ProjectLinkDialog(app: app, value: value) { app.projectLinkInput = nil } }
        .layer(app.editor?.historyOpen == true) {
            if let editor = app.editor { VersionHistory(app: app, target: HistoryFor(id: editor.projectId, title: editor.project.title, damaged: false), editor: true) { editor.historyOpen = false } }
        }
        .layer(app.historyFor) { target in VersionHistory(app: app, target: target) { app.historyFor = nil } }
        .layer(app.importFailed) { reason in AppDialog(tr(R.home_import_failed, reason), cancel: { app.importFailed = nil }) { DialogPill(tr(R.ok)) { app.importFailed = nil } } }
        .layer(app.openFailed != nil) {
            AppDialog(cancel: { app.openFailed = nil }, title: { Text(verbatim: tr(R.could_not_open_this_project)) }, content: {
                VStack(alignment: .leading, spacing: 12) {
                    Text(verbatim: tr(R.safety_open_failed_with_history))
                    NewerHint(app: app)
                }
            }, buttons: {
                DialogPill(tr(R.version_history), primary: false) {
                    if let id = app.openFailed { app.historyFor = HistoryFor(id: id, title: "", damaged: false) }
                    app.openFailed = nil
                }
                DialogPill(tr(R.report_button), primary: false) { reporting = true }
                DialogPill(tr(R.ok)) { app.openFailed = nil }
            })
        }
        .layer(reporting) { ReportDialog(kind: tr(R.report_open_failed)) { reporting = false } }
        .layer(MobileData.shared.question != nil) {
            AppDialog(tr(R.mobile_data_title), tr(R.mobile_data_body), cancel: { MobileData.shared.answer(yes: false) }) {
                DialogPill(tr(R.update_not_now), primary: false) { MobileData.shared.answer(yes: false) }
                DialogPill(tr(R.mobile_data_use)) { MobileData.shared.answer(yes: true) }
            }
        }
        .layer(app.saveFailed && !home) {
            AppDialog(tr(R.home_close_save_failed), cancel: { app.saveFailed = false }) {
                DialogPill(tr(R.home_save_failed_leave), primary: false, editor: true) { app.closeAnyway = true; retry() }
                DialogPill(tr(R.home_save_failed_retry)) { retry() }
            }
        }
        .modifier(UpdateNews(app: app, on: app.firstRun == nil && app.whatsNew == nil))
    }

    private func retry() {
        app.saveFailed = false
        Task { try? await app.close() }
    }
}

private struct NewerHint: View {
    let app: IosAppState
    @Environment(\.openURL) private var openURL

    var body: some View {
        if let found = app.outdated() {
            VStack(alignment: .trailing, spacing: 8) {
                Text(verbatim: tr(R.update_outdated, found.installed, found.newest)).wide(.leading)
                DialogPill(tr(R.update_open_website), primary: false) { openURL(URL(string: "https://absentmotion.com/")!) }
            }
        }
    }
}

private struct SharedFilesDialog: View {
    let app: IosAppState
    let host: HomeHost

    var body: some View {
        let projects = host.projects.filter { !$0.isElement && !$0.damaged }.sorted { $0.modified > $1.modified }
        AppDialog(cancel: { app.sharedFiles = [] }, title: { Text(verbatim: tr(R.share_add_to_project)) }, content: {
            VStack(alignment: .leading, spacing: 12) {
                Text(verbatim: trn(app.sharedCount, Int32(app.sharedFiles.count)))
                Press(tr(R.home_new_project), scale: 0.98, action: { app.openShared(project: nil) }) {
                    HStack(spacing: 8) {
                        Icon(HomeIcons.shared.Plus, 22, Am.OnNavy)
                        label(tr(R.home_new_project), 16, Am.OnNavy, .medium)
                    }
                    .wide().frame(height: 48).background(Am.Navy, in: Capsule())
                }
                if !projects.isEmpty {
                    Text(verbatim: tr(R.share_or_add_to))
                    ScrollView {
                        LazyVStack(spacing: 0) {
                            ForEach(projects, id: \.id) { info in
                                Press(info.title, scale: 1, tint: Am.PressHome, action: { app.openShared(project: info.id) }) {
                                    HStack(spacing: 10) {
                                        ProjectPicture(host: host, info: info).box(36)
                                        label(info.title, 15, Am.Navy).lineLimit(2).multilineTextAlignment(.leading).wide(.leading)
                                    }
                                    .frame(minHeight: 48).contentShape(Rectangle())
                                }
                            }
                        }
                    }
                    .frame(height: min(CGFloat(projects.count) * 48, 240)).scrollBounceBehavior(.basedOnSize)
                }
            }
        }, buttons: { DialogPill(tr(R.cancel), primary: false) { app.sharedFiles = [] } })
        .onAppear { host.reload() }
    }
}

private struct UpdateNews: ViewModifier {
    let app: IosAppState
    let on: Bool
    @Environment(\.openURL) private var openURL

    func body(content: Content) -> some View {
        content
            .onChange(of: on && app.settings.autoUpdateCheck, initial: true) { _, check in if check { Updates.shared.atStart(context: app.context, settings: app.settings); app.findPackUpdate() } }
            .layer(on && app.editor == nil && !app.settings.updatesAsked && app.recovered == nil && app.crashed == nil && app.sharedFiles.isEmpty && !HomeChrome.shared.covered) {
                AppDialog(tr(R.update_check_on_open), tr(R.update_check_note)) {
                    DialogPill(tr(R.update_not_now), primary: false) { app.settings.chooseUpdates(on: false) }
                    DialogPill(tr(R.update_turn_on)) { app.settings.chooseUpdates(on: true) }
                }
            }
            .layer(on ? Updates.shared.answer : nil) { answer in
                let close = { Updates.shared.answer = nil }
                if let newer = HomeHostKt.newerVersion(answer: answer) {
                    AppDialog(tr(R.update_available, newer), tr(R.update_ios_body), cancel: close) {
                        DialogPill(tr(R.update_later), primary: false, action: close)
                        DialogPill(tr(R.update_open_website)) { close(); openURL(URL(string: "https://absentmotion.com/")!) }
                    }
                } else { AppDialog(tr(answer is UpdateAnswerLatest ? R.update_latest : R.update_failed), cancel: close) { DialogPill(tr(R.ok), action: close) } }
            }
            .layer(on && Updates.shared.answer == nil ? app.packUpdate : nil) { found in
                AppDialog(tr(R.pack_update_title, found.item.title), trn(P.pack_update_body, Int32(found.changed.count), found.changed.count), cancel: { app.packUpdate = nil }) {
                    DialogPill(tr(R.update_later), primary: false) { app.answerPackUpdate(found: found, update: false) }
                    DialogPill(tr(R.added_effect_update)) { app.answerPackUpdate(found: found, update: true) }
                }
            }
    }
}

private struct OpeningOverlay: View {
    @State private var step = 0

    var body: some View {
        ZStack {
            Color.black.opacity(step == 0 ? 0 : step == 1 ? 0.35 : 0.6).ignoresSafeArea()
            if step > 0 {
                VStack(spacing: 16) {
                    Spinner()
                    if step == 2 { label(tr(R.still_working), 16, Am.HomeInk, .semibold).multilineTextAlignment(.center) }
                }
                .padding(24).frame(minWidth: 120).glass(RoundedRectangle(cornerRadius: 26, style: .continuous)).transition(.opacity.combined(with: .scale(scale: 0.95)))
            }
        }
        .contentShape(Rectangle()).onTapGesture {}
        .animation(.enter, value: step)
        .task {
            try? await Task.sleep(for: .milliseconds(80))
            step = 1
            try? await Task.sleep(for: .milliseconds(4920))
            if !Task.isCancelled { step = 2 }
        }
    }
}
