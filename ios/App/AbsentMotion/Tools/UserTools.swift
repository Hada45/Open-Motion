import AmApp
import SwiftUI

private let danger = Color(red: 0xD6 / 255, green: 0x3A / 255, blue: 0x3A / 255)
private let cardShape = RoundedRectangle(cornerRadius: 12, style: .continuous)
private let swatches = ["#FFFFFF", "#111318", "#E8508F", "#FF7A45", "#FFC53D", "#22A861", "#13C2C2", "#3B82F6", "#9B6BFF", "#5B2BE0"]

private func text(_ bytes: KotlinByteArray) -> String { String(decoding: EffectBrowserHostKt.dataOf(bytes: bytes) ?? Data(), as: UTF8.self) }

private func failure(_ error: Error) -> String {
    if let problem = (error as NSError).userInfo["KotlinException"] as? ToolProblem { return problem.text.resolve(context: nil) }
    return error.localizedDescription
}

private func hex(_ text: String) -> Color { Color(argb: Int32(truncatingIfNeeded: 0xFF000000 | (Int(text.dropFirst(), radix: 16) ?? 0))) }

private struct ToolLogoIcon: View {
    let logo: ImageVector?
    let size: CGFloat

    var body: some View { Icon(logo ?? HomeIcons.shared.ToolsTab, size / 2, Am.OnNavy).box(size).background(Am.Navy, in: Circle()) }
}

private struct ToolHeader: View {
    let manifest: ToolManifest
    let logo: ImageVector?

    var body: some View {
        HStack(spacing: 12) {
            ToolLogoIcon(logo: logo, size: 48)
            VStack(alignment: .leading, spacing: 0) {
                label(manifest.name, 18, Am.Navy, .bold).lineLimit(2)
                label(tr(R.ctool_by, manifest.creator), 14, Am.HomeDim).lineLimit(1)
                label(tr(R.ctool_version, manifest.versionName), 13, Am.HomeDim).lineLimit(1)
            }
            .wide(.leading)
        }
    }
}

private struct TrustLine: View {
    let signed: Bool

    var body: some View {
        HStack(spacing: 6) {
            if signed {
                Icon(PanelIcons.shared.Check, 14, Am.OnNavy).box(18).background(Am.Navy, in: Circle())
                label(tr(R.ctool_signed), 14, Am.Navy, .bold)
            } else {
                label(tr(R.ctool_unchecked), 14, danger, .bold)
            }
        }
        .padding(.top, 10)
    }
}

private struct PermLine: View {
    let text: String
    var color = Am.Navy
    var new = false

    var body: some View {
        HStack(alignment: .top, spacing: 0) {
            label("•", 14, color).frame(width: 14, alignment: .leading)
            label(text, 14, color).lineSpacing(2.3).wide(.leading)
            if new { label(tr(R.ctool_new), 11, Am.OnAccent, .bold).padding(.horizontal, 6).padding(.vertical, 1).background(Am.Accent, in: RoundedRectangle(cornerRadius: 6, style: .continuous)).padding(.leading, 6) }
        }
        .padding(.vertical, 3)
    }
}

struct ToolPermissions: View {
    let manifest: ToolManifest
    var added: Set<Perm> = []
    var addedHosts: [String] = []
    var newParts: Set<String> = []

    private func text(_ perm: Perm) -> String {
        switch perm {
        case .media: return tr(R.ctool_perm_media)
        case .storage: return tr(R.ctool_perm_storage)
        case .project: return tr(R.ctool_perm_project)
        case .theme: return tr(R.ctool_perm_theme)
        case .haptics: return tr(R.ctool_perm_haptics)
        case .network: return tr(R.ctool_perm_network)
        case .download: return tr(R.ctool_perm_download, manifest.downloadMb)
        case .clipboard: return tr(R.ctool_perm_clipboard)
        case .save: return tr(R.ctool_perm_save)
        case .ai: return tr(R.ctool_perm_ai)
        default: return ""
        }
    }

    var body: some View {
        let perms = Perm.entries.filter { (manifest.perms as NSSet).contains($0) }
        let extras: [(String, Bool)] = [manifest.buttons.isEmpty ? nil : (tr(R.ctool_adds_buttons, manifest.buttons.map(\.label).joined(separator: ", ")), newParts.contains("buttons")), manifest.badge || manifest.ticks ? (tr(R.ctool_runs_while_editing), newParts.contains("running")) : nil].compactMap { $0 }
        VStack(alignment: .leading, spacing: 0) {
            heading(tr(R.ctool_can_do))
            if perms.isEmpty && extras.isEmpty { PermLine(text: tr(R.ctool_perm_none)) }
            ForEach(extras, id: \.0) { PermLine(text: $0.0, new: $0.1) }
            ForEach(perms, id: \.self) { perm in PermLine(text: text(perm), color: perm.sensitive ? danger : Am.Navy, new: added.contains(perm) || (perm == .download && newParts.contains("download"))) }
            if !manifest.hosts.isEmpty {
                heading(tr(R.ctool_connects_to))
                ForEach(manifest.hosts, id: \.self) { PermLine(text: $0, new: addedHosts.contains($0)) }
            }
            if !manifest.models.isEmpty {
                heading(tr(R.ctool_ai_models))
                ForEach(manifest.models, id: \.id) { m in
                    PermLine(text: tr(R.ctool_ai_model_info, m.name, shownBytes(m.bytes), m.host), new: newParts.contains("model:" + m.id))
                    PermLine(text: tr(R.ctool_ai_licence, m.licence))
                }
            }
        }
        .wide(.leading)
    }

    private func heading(_ text: String) -> some View { label(text, 13, Am.HomeMid, .bold).padding(.top, 14).padding(.bottom, 4) }
}

struct ToolReviewDialog: View {
    let review: Review
    let done: (InstalledTool?) -> Void
    @State private var busy = false

    init(review: Review, done: @escaping (InstalledTool?) -> Void) {
        self.review = review
        self.done = done
    }

    var body: some View {
        let update = review.previous != nil
        let logo = review.files["logo.svg"].flatMap { ToolLogo.shared.parse(text: text($0)) }
        AppDialog(cancel: { if !busy { review.discard(); done(nil) } }, title: { Text(verbatim: tr(update ? R.ctool_update_title : R.ctool_add_title)) }, content: {
            ScrollView {
                VStack(alignment: .leading, spacing: 0) {
                    ToolHeader(manifest: review.manifest, logo: logo)
                    TrustLine(signed: review.signed_)
                    if !review.manifest.description_.isEmpty { label(review.manifest.description_, 14, Am.Navy).lineSpacing(2.3).padding(.top, 10) }
                    ToolPermissions(manifest: review.manifest, added: Set(review.added.compactMap { $0 as? Perm }), addedHosts: review.addedHosts, newParts: Set(review.newParts.compactMap { $0 as? String }))
                }
                .wide(.leading)
            }
            .capped(460)
        }, buttons: {
            DialogPill(tr(R.cancel), primary: false, enabled: !busy) { review.discard(); done(nil) }
            DialogPill(tr(update ? R.ctool_update : R.community_add), enabled: !busy, action: install)
        })
    }

    private func install() {
        busy = true
        Task {
            do {
                let tool = try await ToolScreensHostKt.installTool(review: review)
                ToolsChanged.shared.bump()
                toast(tr(R.ctool_added, review.manifest.name))
                done(tool)
            } catch {
                if (error as NSError).userInfo["KotlinException"] is ToolProblem { toast(failure(error), long: true) } else { toast(tr(R.ctool_write_failed), long: true) }
            }
            busy = false
        }
    }
}

private func status(_ tool: InstalledTool, enabled: Bool? = nil) -> String? {
    if tool.revoked { return tr(R.ctool_revoked) }
    if tool.changed { return tr(R.ctool_changed) }
    if !tool.signed_ && !ToolVerification.shared.off { return tr(R.ctool_not_signed) }
    if !(enabled ?? tool.enabled) { return tr(R.ctool_turned_off) }
    return nil
}

private func chooseToolFile(_ review: @escaping (Review) -> Void) {
    IosPick.shared.files(types: [], multiple: false) { uris in
        guard let uri = uris.first else { return }
        Task { @MainActor in
            do { review(try await ToolStore(context: Droid.context).review(context: Droid.context, uri: uri)) }
            catch { toast(failure(error), long: true) }
        }
    }
}

struct AddedToolsSection: View {
    let onOpen: (InstalledTool) -> Void
    @State private var tools: [InstalledTool] = []
    @State private var review: Review?

    init(_ onOpen: @escaping (InstalledTool) -> Void) { self.onOpen = onOpen }

    var body: some View {
        let off = ToolVerification.shared.off
        sectionTitle(tr(R.ctool_added_tools))
        if off { label(tr(R.ctool_verification_off), 14, danger, .bold).lineSpacing(2.3).wide(.leading).padding(.bottom, 8) }
        VStack(spacing: 8) {
            ForEach(tools, id: \.key) { tool in
                let state = status(tool)
                Press(tool.manifest.name, scale: 0.98, action: { onOpen(tool) }) {
                    HStack(spacing: 12) {
                        ToolLogoIcon(logo: UserToolsKt.toolLogo(tool: tool), size: 44)
                        VStack(alignment: .leading, spacing: 0) {
                            label(tool.manifest.name, 17, Am.Navy, .bold).lineLimit(1)
                            label(state ?? tool.manifest.description_, 14, state != nil ? Am.Accent : Am.HomeDim).lineSpacing(1.3).lineLimit(2)
                        }
                        .wide(.leading)
                        Icon(HomeIcons.shared.ChevronRight, 22, Am.HomeMid)
                    }
                    .padding(12).background(Am.Card, in: cardShape)
                }
            }
        }
        label(tr(R.ctool_get_more), 14, Am.HomeDim).lineSpacing(2.3).wide(.leading).padding(.top, 8)
        if off {
            Color.clear.frame(height: 8)
            BigButton(tr(R.ctool_add_from_file), icon: HomeIcons.shared.ImportFile, primary: false) { chooseToolFile { review = $0 } }
                .task(id: ToolsChanged.shared.revision) { tools = await Task.detached { ToolScreensHostKt.listTools() }.value }
                .layer(review) { item in ToolReviewDialog(review: item) { _ in review = nil } }
        } else {
            Color.clear.frame(height: 0).task(id: ToolsChanged.shared.revision) { tools = await Task.detached { ToolScreensHostKt.listTools() }.value }
        }
    }
}

private struct ToolModelAsk: View {
    let models: [ToolModel]
    let yes: () -> Void
    let no: () -> Void

    var body: some View {
        AppDialog(cancel: no, title: { Text(verbatim: tr(R.ctool_ai_agree_title)) }, content: {
            VStack(alignment: .leading, spacing: 8) {
                ForEach(models, id: \.id) { m in
                    VStack(alignment: .leading, spacing: 2) {
                        label(tr(R.ctool_ai_model_info, m.name, shownBytes(m.bytes), m.host), 15, Am.Navy, .bold)
                        label(tr(R.ctool_ai_licence, m.licence), 14, Am.Navy)
                    }
                }
                label(tr(R.ctool_ai_agree), 14, Am.Navy).lineSpacing(2.3)
            }
            .wide(.leading)
        }, buttons: {
            DialogPill(tr(R.cancel), primary: false, action: no)
            DialogPill(tr(R.ctool_ai_download), action: yes)
        })
    }
}

private struct ToolModelsCard: View {
    let tool: InstalledTool
    @State private var revision = 0
    @State private var asking: ToolModel?
    @State private var busy: ToolModel?
    @State private var percent = 0
    @State private var job: Task<Void, Never>?

    private let unavailable = ToolModelsKt.toolAiUnavailable(context: Droid.context)

    var body: some View {
        sectionTitle(tr(R.ctool_ai_models))
            .onDisappear { job?.cancel() }
            .layer(asking) { model in
                ToolModelAsk(models: [model], yes: {
                    asking = nil
                    guard ToolModelsKt.toolModelsAgree(context: Droid.context, tool: tool, models: [model]) else { return toast(tr(R.ai_cannot_create_model_storage), long: true) }
                    busy = model
                    percent = 0
                    job = Task { @MainActor in
                        do {
                            let stop = SwiftStop()
                            try await withTaskCancellationHandler {
                                try await ToolScreensHostKt.downloadToolModel(stop: stop, tool: tool, model: model, progress: { f in
                                    Task { @MainActor in percent = Int((f.floatValue * 100).rounded()) }
                                })
                            } onCancel: { stop.stop() }
                        } catch {
                            if !Task.isCancelled { toast(failure(error), long: true) }
                        }
                        busy = nil
                        revision += 1
                    }
                }, no: { asking = nil })
            }
        ForEach(tool.manifest.models, id: \.id) { model in
            let ready = ToolModelsKt.toolModelReady(context: Droid.context, tool: tool, model: model)
            let working = busy?.id == model.id
            let cannot = unavailable != nil && !ready
            VStack(alignment: .leading, spacing: 4) {
                label(model.name, 16, Am.Navy, .bold).lineLimit(1)
                label(tr(R.ctool_ai_source, shownBytes(model.bytes), model.host), 13, Am.HomeDim).lineLimit(2)
                label(tr(R.ctool_ai_licence, model.licence), 13, Am.HomeDim).lineLimit(2)
                label(working ? tr(R.ctool_ai_download_progress, Int32(percent)) : ready ? tr(R.ctool_ai_downloaded) : cannot ? (unavailable ?? "") : tr(R.ctool_ai_not_downloaded), 14, Am.Navy, .bold).lineLimit(2).padding(.top, 2)
                if !cannot {
                    Color.clear.frame(height: 4)
                    BigButton(working ? tr(R.cancel) : ready ? tr(R.ctool_ai_delete) : tr(R.ctool_ai_download), primary: !ready && !working, enabled: busy == nil || working) {
                        if working { job?.cancel() }
                        else if ready { ToolModelsKt.toolModelDelete(context: Droid.context, tool: tool, model: model); revision += 1 }
                        else { asking = model }
                    }
                }
            }
            .wide(.leading).padding(14).background(Am.Card, in: cardShape).padding(.bottom, 8)
            .id("\(model.id)-\(revision)-\(working)")
        }
    }
}

struct ToolPage: View {
    let tool: InstalledTool
    let close: () -> Void
    @State private var enabled: Bool
    @State private var removing = false
    @State private var running = false
    @State private var values: [String: Any]

    init(tool: InstalledTool, close: @escaping () -> Void) {
        self.tool = tool
        self.close = close
        _enabled = State(initialValue: tool.enabled)
        _values = State(initialValue: ToolSettings.shared.values(context: Droid.context, tool: tool))
    }

    var body: some View {
        if running {
            UserToolOpener(tool: tool) { running = false }
        } else {
            page
        }
    }

    private var page: some View {
        let state = status(tool, enabled: enabled)
        let logo = UserToolsKt.toolLogo(tool: tool)
        return ToolSheet(tool.manifest.name, back: close, content: {
            Color.clear.frame(height: 16)
            VStack(alignment: .leading, spacing: 0) {
                ToolHeader(manifest: tool.manifest, logo: logo)
                TrustLine(signed: tool.signed_)
                if !tool.manifest.description_.isEmpty { label(tool.manifest.description_, 14, Am.Navy).lineSpacing(2.3).padding(.top, 10) }
                if let state { label(state, 14, Am.Accent, .bold).padding(.top, 10) }
            }
            .wide(.leading).padding(14).background(Am.Card, in: cardShape)
            if !tool.revoked && !tool.changed {
                Color.clear.frame(height: 8)
                SwitchRow(tr(R.ctool_on), enabled, home: true) { on in
                    enabled = on
                    Task {
                        do { try await ToolScreensHostKt.setToolEnabled(tool: tool, on: on) }
                        catch {
                            if enabled == on { enabled = !on }
                            toast(tr(R.ctool_write_failed), long: true)
                            return
                        }
                        if !on && !enabled { ToolEffects.shared.forget(context: Droid.context, tool: tool.key) }
                        ToolsChanged.shared.bump()
                    }
                }
                .background(Am.Card, in: cardShape)
                if (tool.manifest.where as NSSet).contains("home") && enabled {
                    Color.clear.frame(height: 12)
                    BigButton(tr(R.ctool_open), icon: HomeIcons.shared.ToolsTab) { running = true }
                }
            }
            if !tool.manifest.settings.isEmpty {
                sectionTitle(tr(R.ctool_settings))
                ForEach(tool.manifest.settings, id: \.id) { field in
                    ToolField(input: field, value: values[field.id], enabled: true) { next in
                        values[field.id] = next
                        let saved = values
                        Task {
                            do { try await ToolScreensHostKt.saveToolSettings(tool: tool, values: saved) }
                            catch { toast(tr(R.ctool_write_failed), long: true) }
                        }
                    }
                }
            }
            if !tool.manifest.models.isEmpty && !tool.revoked && !tool.changed { ToolModelsCard(tool: tool) }
            VStack(alignment: .leading, spacing: 0) {
                ToolPermissions(manifest: tool.manifest)
                Press(tr(R.ctool_remove), scale: 0.98, action: { removing = true }) { label(tr(R.ctool_remove), 15, Am.Accent, .bold).padding(.vertical, 6) }.padding(.top, 12).padding(.bottom, 6)
            }
            .wide(.leading).padding(.horizontal, 14).padding(.vertical, 6).background(Am.Card, in: cardShape).padding(.top, 8)
            Color.clear.frame(height: 24)
        })
        .layer(removing) {
            AppDialog(tool.manifest.name, tr(R.ctool_remove_note), cancel: { removing = false }) {
                DialogPill(tr(R.cancel), primary: false) { removing = false }
                DialogPill(tr(R.ctool_remove)) {
                    removing = false
                    Task {
                        try? await ToolScreensHostKt.deleteTool(tool: tool)
                        ToolEffects.shared.forget(context: Droid.context, tool: tool.key)
                        ToolsChanged.shared.bump()
                        close()
                    }
                }
            }
        }
    }
}

struct UserToolOpener: View {
    let tool: InstalledTool?
    var project: (any ToolProject)?
    var onAdd: (([File]) -> Void)?
    var panel = false
    let close: () -> Void

    init(tool: InstalledTool?, project: (any ToolProject)? = nil, panel: Bool = false, onAdd: (([File]) -> Void)? = nil, close: @escaping () -> Void) {
        self.tool = tool
        self.project = project
        self.panel = panel
        self.onAdd = onAdd
        self.close = close
    }

    var body: some View {
        if let tool {
            if let state = status(tool) {
                Color.clear.task { toast(state, long: true); close() }
            } else {
                UserToolScreen(tool: tool, project: project, onAdd: onAdd, panel: panel, close: close)
            }
        }
    }
}

private enum RunStep {
    case ready
    case running(Int, String)
    case done(AmApp.ToolResult, Set<String>)
    case failed(String)

    var running: Bool { if case .running = self { return true } else { return false } }
}

private struct UserToolScreen: View {
    let tool: InstalledTool
    let project: (any ToolProject)?
    let onAdd: (([File]) -> Void)?
    let panel: Bool
    let close: () -> Void
    @State private var values: [String: Any] = [:]
    @State private var step = RunStep.ready
    @State private var job: Task<Void, Never>?
    @State private var reporting: String?
    @State private var asking: [ToolModel]?
    private let fileTypes: Set<String> = ["video", "image", "media", "audio", "videos"]

    private var needsProject: Bool { (tool.manifest.perms as NSSet).contains(Perm.project) && project == nil }

    private func filled(_ input: ToolInput) -> Bool {
        guard fileTypes.contains(input.type) else { return true }
        guard let value = values[input.id] else { return false }
        if let list = value as? [Any] { return !list.isEmpty }
        return true
    }

    var body: some View {
        let ready = !needsProject && tool.manifest.inputs.allSatisfy(filled)
        let running = step.running
        let back: () -> Void = { if running { job?.cancel() } else { close() } }
        let outputs: [ToolOutput] = { if case .done(let result, _) = step { return result.outputs.filter { o in ["video/", "image/", "audio/"].contains { o.mime.hasPrefix($0) } } } else { return [] } }()
        frame(back: back, bottom: { bottomBar(ready: ready, outputs: outputs) }) {
            Color.clear.frame(height: panel ? 4 : 16)
            if !tool.manifest.description_.isEmpty { label(tool.manifest.description_, 15, Am.HomeDim).lineSpacing(2.1).wide(.leading) }
            ForEach(tool.manifest.inputs, id: \.id) { input in
                ToolField(input: input, value: values[input.id], enabled: !running) { next in
                    values[input.id] = next
                    if !step.running { step = .ready }
                }
            }
            if case .done(let result, let saved) = step {
                sectionTitle(tr(R.compress_result))
                if let message = result.text { label(message, 14, Am.Navy).lineSpacing(2.3).textSelection(.enabled).wide(.leading).padding(14).background(Am.Card, in: cardShape).padding(.bottom, 8) }
                ForEach(result.outputs, id: \.file.path) { output in
                    OutputRow(output: output, saved: saved.contains(output.file.path), inProject: onAdd != nil) {
                        if case .done(let current, let list) = step, current === result { step = .done(current, list.union([output.file.path])) }
                    }
                }
            }
            Color.clear.frame(height: 24)
        }
        .task { for input in tool.manifest.inputs where values[input.id] == nil { if let value = input.default_ { values[input.id] = value } } }
        .layer(reporting) { text in ReportDialog(kind: text) { reporting = nil } }
        .layer(asking) { missing in
            ToolModelAsk(models: missing, yes: {
                asking = nil
                if ToolModelsKt.toolModelsAgree(context: Droid.context, tool: tool, models: missing) { begin() } else { toast(tr(R.ai_cannot_create_model_storage), long: true) }
            }, no: { asking = nil })
        }
        .onChange(of: running, initial: true) { _, on in UIApplication.shared.isIdleTimerDisabled = on }
        .onDisappear { job?.cancel(); UIApplication.shared.isIdleTimerDisabled = false }
    }

    @ViewBuilder private func frame<Bottom: View, Content: View>(back: @escaping () -> Void, @ViewBuilder bottom: @escaping () -> Bottom, @ViewBuilder content: @escaping () -> Content) -> some View {
        if panel { ToolPanel(title: tool.manifest.name, close: back, bottom: bottom, content: content) } else { ToolSheet(tool.manifest.name, back: back, bottom: bottom, content: content) }
    }

    private func start() {
        guard !step.running, !needsProject else { return }
        let missing = ToolModelsKt.toolModelsToAsk(context: Droid.context, tool: tool)
        if missing.isEmpty { begin() } else { asking = missing }
    }

    private func begin() {
        step = .running(0, "")
        let sent = values
        job = Task { @MainActor in
            do {
                let stop = SwiftStop()
                let end = try await withTaskCancellationHandler {
                    try await ToolScreensHostKt.runUserTool(stop: stop, tool: tool, values: sent, project: project, progress: { f in
                        Task { @MainActor in if case .running(_, let text) = step { step = .running(Int((f.floatValue * 100).rounded()), text) } }
                    }, status: { s in
                        Task { @MainActor in if case .running(let percent, _) = step { step = .running(percent, s) } }
                    })
                } onCancel: { stop.stop() }
                if let done = end as? ToolEndDone { step = .done(done.result, []) }
                else if let failed = end as? ToolEndFailed { step = .failed(String(failed.message.split(separator: "\n", omittingEmptySubsequences: false).first ?? "")) }
                else { step = .ready }
            } catch {
                step = Task.isCancelled ? .ready : .failed(failure(error))
            }
        }
    }

    private func bottomBar(ready: Bool, outputs: [ToolOutput]) -> some View {
        VStack(spacing: 0) {
            ZStack(alignment: .leading) {
                Color.clear.frame(height: 48)
                switch step {
                case .running(let percent, let text):
                    VStack(alignment: .leading, spacing: 10) {
                        label(text.isEmpty ? tr(R.ctool_running, Int32(percent)) : text, 15, Am.Navy).lineLimit(1)
                        ProgressLine(value: Double(percent) / 100).background(Am.Navy.opacity(0.12), in: Capsule()).clipShape(Capsule())
                    }
                case .failed(let message): label(tr(R.tools_failed, message), 15, Am.Accent).lineLimit(3)
                default: if needsProject { label(tr(R.ctool_needs_project), 15, Am.Accent) }
                }
            }
            .wide(.leading)
            Color.clear.frame(height: 10)
            HStack(spacing: 12) {
                switch step {
                case .running: BigButton(tr(R.cancel), primary: false) { job?.cancel() }
                case .failed(let message):
                    BigButton(tool.manifest.run.isEmpty ? tr(R.ctool_run) : tool.manifest.run, enabled: ready, action: start)
                    BigButton(tr(R.report_button), primary: false) { reporting = tr(R.tools_failed, message) }
                case .done where onAdd != nil && !outputs.isEmpty:
                    BigButton(tr(R.tools_add_to_project), icon: HomeIcons.shared.Plus) { onAdd?(outputs.map(\.file)) }
                    BigButton(tool.manifest.run.isEmpty ? tr(R.ctool_run) : tool.manifest.run, primary: false, enabled: ready, action: start)
                default: BigButton(tool.manifest.run.isEmpty ? tr(R.ctool_run) : tool.manifest.run, enabled: ready, action: start)
                }
            }
            .fixedSize(horizontal: false, vertical: true)
        }
        .padding(16).background(Am.Card)
    }
}

private struct OutputRow: View {
    let output: ToolOutput
    let saved: Bool
    let inProject: Bool
    let onSaved: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            label(output.file.name, 15, Am.Navy, .bold).lineLimit(1)
            label(shownBytes(output.file.length()), 13, Am.HomeDim)
            Color.clear.frame(height: 8)
            HStack(spacing: 8) {
                BigButton(tr(saved ? R.compress_saved : R.tools_save), icon: HomeIcons.shared.Download, primary: !inProject, enabled: !saved) {
                    Task {
                        do {
                            let place = try await CompressorKt.saveToGallery(context: Droid.context, result: output.compressed())
                            onSaved()
                            toast(tr(R.compress_saved_to, place))
                        } catch {
                            toast(tr(R.compress_save_failed, error.localizedDescription), long: true)
                        }
                    }
                }
                BigButton(tr(R.compress_share), icon: ExportIcons.shared.Share, primary: false) { CompressorKt.shareCompressed(context: Droid.context, result: output.compressed()) }
            }
        }
        .padding(12).wide(.leading).background(Am.Card, in: cardShape).padding(.bottom, 8)
    }
}

private struct ToolField: View {
    let input: ToolInput
    let value: Any?
    let enabled: Bool
    let change: (Any?) -> Void
    @State private var picked: PickedMedia?
    @State private var unreadable = false
    @State private var colourText: String?

    private func name(_ uri: Uri, _ fallback: String) -> NSString { (uri.lastPathSegment ?? fallback) as NSString }

    var body: some View {
        if input.type != "switch" { ToolLabel(input.label) }
        switch input.type {
        case "video", "image", "media": media
        case "audio":
            BigButton(((value as? KotlinPair<Uri, NSString>)?.second as String?) ?? tr(R.compress_pick), primary: false, enabled: enabled) {
                IosPick.shared.files(types: [], multiple: false) { uris in if let uri = uris.first { change(KotlinPair(first: uri, second: name(uri, "file"))) } }
            }
        case "videos":
            let list = (value as? [Any]) ?? []
            BigButton(list.isEmpty ? tr(R.tools_choose_video) : "\(list.count) × " + tr(R.compress_change), primary: false, enabled: enabled) {
                IosPick.shared.media(kind: 1, multiple: true) { uris in if !uris.isEmpty { change(uris.map { KotlinPair(first: $0, second: name($0, "video")) }) } }
            }
        case "number": number
        case "choice": Chips(input.options, (value as? NSNumber)?.intValue ?? 0, enabled: enabled) { change(KotlinInt(int: Int32($0))) }
        case "switch": SwitchRow(input.label, (value as? NSNumber)?.boolValue == true, enabled: enabled, home: true) { change(KotlinBoolean(bool: $0)) }.background(Am.Card, in: cardShape).padding(.top, 8)
        case "text":
            TextField("", text: Binding(get: { (value as? String) ?? "" }, set: { if $0.count <= 500 { change($0) } }), axis: .vertical)
                .font(UiType.font(16)).foregroundStyle(Am.Navy).tint(Am.Accent).disabled(!enabled).padding(14).background(Am.Card, in: cardShape)
        case "colour": colour
        default: EmptyView()
        }
    }

    private var media: some View {
        PickCard(picked: value == nil ? nil : picked, unreadable: unreadable, enabled: enabled, pick: input.type == "video" ? R.tools_choose_video : R.compress_pick) {
            IosPick.shared.media(kind: input.type == "video" ? 1 : input.type == "image" ? 2 : 0, multiple: false) { uris in
                guard let uri = uris.first else { return }
                Task {
                    let found = try? await CompressorKt.readPicked(context: Droid.context, uri: uri)
                    picked = found
                    unreadable = found == nil
                    change(found.map { KotlinPair(first: uri, second: $0.name as NSString) })
                }
            }
        }
    }

    private var number: some View {
        let v = (value as? NSNumber)?.doubleValue ?? input.min
        return HStack(spacing: 0) {
            ThinSlider(Float(v), range: Float(input.min)...Float(max(input.max, input.min)), enabled: enabled, tint: Am.HomeAccent, glass: true) { f in
                let stepped = input.min + ((Double(f) - input.min) / input.step).rounded() * input.step
                change(KotlinDouble(double: min(max(stepped, input.min), input.max)))
            }
            .accessibilityLabel(input.label).accessibilityValue(v == v.rounded() ? "\(Int(v))" : String(format: "%.1f", v))
            label(v == v.rounded() ? "\(Int(v))" : String(format: "%.1f", v), 16, Am.Navy, .bold).frame(width: 56, alignment: .leading).padding(.leading, 8)
        }
    }

    private var colour: some View {
        let current = (value as? String) ?? "#FFFFFF"
        return VStack(alignment: .leading, spacing: 8) {
            FlowLayout(spacing: 8) {
                ForEach(swatches, id: \.self) { code in
                    Press(code, enabled: enabled, action: { change(code) }) {
                        Circle().fill(hex(code)).frame(width: 36, height: 36).overlay { Circle().strokeBorder(code == current ? Am.HomeAccent : Am.HomeLine, lineWidth: code == current ? 3 : 1) }
                    }
                }
            }
            TextField("", text: Binding(get: { colourText ?? current }, set: { typed in
                let text = String(typed.prefix(7))
                colourText = text
                if text.range(of: "^#[0-9A-Fa-f]{6}$", options: .regularExpression) != nil { change(text.uppercased()) }
            }))
            .font(UiType.font(16)).foregroundStyle(Am.Navy).tint(Am.Accent).textInputAutocapitalization(.never).autocorrectionDisabled().disabled(!enabled).padding(14).background(Am.Card, in: cardShape)
        }
        .onChange(of: current) { colourText = nil }
    }
}

struct ToolPanel<Bottom: View, Content: View>: View {
    let title: String
    let close: () -> Void
    @ViewBuilder let bottom: () -> Bottom
    @ViewBuilder let content: () -> Content
    @State private var offset = CGSize.zero
    @State private var start: CGSize?
    @Environment(\.layoutDirection) private var direction

    var body: some View {
        GeometryReader { space in
            let wide = space.size.width >= 600 && space.size.height >= 420
            let width = wide ? 380 : space.size.width
            let height = wide ? min(560, space.size.height - 32) : space.size.height * 0.5
            let roomX = max(space.size.width - width - 32, 0), roomY = max(space.size.height - height - 32, 0)
            let rtl = direction == .rightToLeft
            let shape = wide ? UnevenRoundedRectangle(topLeadingRadius: 20, bottomLeadingRadius: 20, bottomTrailingRadius: 20, topTrailingRadius: 20, style: .continuous) : UnevenRoundedRectangle(topLeadingRadius: 20, topTrailingRadius: 20, style: .continuous)
            VStack(spacing: 0) {
                HStack(spacing: 0) {
                    label(title, 17, Am.Navy, .semibold).lineLimit(1).wide(.leading)
                    Press(tr(R.action_close), action: close) { Icon(HomeIcons.shared.Close, 20, Am.Navy).box(44) }
                }
                .padding(.leading, 18).padding(.trailing, 4).frame(height: 52).contentShape(Rectangle())
                .gesture(wide ? DragGesture().onChanged { drag in
                    let from = start ?? offset
                    start = from
                    offset = CGSize(width: min(max(from.width + drag.translation.width, rtl ? 0 : -roomX), rtl ? roomX : 0), height: min(max(from.height + drag.translation.height, 0), roomY))
                }.onEnded { _ in start = nil } : nil)
                ViewThatFits(in: .vertical) {
                    VStack(alignment: .leading, spacing: 0, content: content).padding(.horizontal, 16)
                    ScrollView { VStack(alignment: .leading, spacing: 0, content: content).padding(.horizontal, 16) }
                }
                bottom()
            }
            .frame(width: width).background(Am.SheetBg).mask { shape.ignoresSafeArea(edges: wide ? [] : .bottom) }.shadow(color: .black.opacity(0.3), radius: 18)
            .contentShape(Rectangle()).onTapGesture {}
            .frame(maxHeight: height, alignment: wide ? .top : .bottom)
            .pageLook(light: AmApp.Am.shared.homeIsLight, bar: false)
            .offset(wide ? offset : .zero).padding(wide ? 16 : 0)
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: wide ? .topTrailing : .bottom)
            .accessibilityElement(children: .contain).accessibilityLabel(title).accessibilityAddTraits(.isModal)
        }
    }
}

private struct ToolBackdrop: ViewModifier {
    func body(content: Content) -> some View {
        let backdrop = ToolEffects.shared.backdrop
        content
            .overlay {
                if let backdrop, !backdrop.colours.isEmpty {
                    let turn = backdrop.angle * .pi / 180
                    LinearGradient(colors: backdrop.colours.map(hex), startPoint: UnitPoint(x: 0.5 - cos(turn) / 2, y: 0.5 - sin(turn) / 2), endPoint: UnitPoint(x: 0.5 + cos(turn) / 2, y: 0.5 + sin(turn) / 2)).ignoresSafeArea()
                }
            }
            .task { await Task.detached { ToolEffects.shared.load(context: Droid.context) }.value }
    }
}

extension View {
    func toolBackdrop() -> some View { modifier(ToolBackdrop()) }
}

struct ToolHost: View {
    @State private var shown = false

    var body: some View {
        Hosted(make: { ToolScreensHostKt.collectToolHaptics(scope: ClockKt.screenScope()) { kind in
            switch kind.intValue {
            case 0: Haptic.tick()
            case 1: Haptic.tap()
            default: Haptic.hold()
            }
        } }, stop: { $0.cancel(cause: nil) }) { _ in Color.clear }
            .frame(width: 0, height: 0)
            .layer(BuildConfig.shared.TOOL_VERIFY_OFF && !ToolWarningSeen.seen && !shown) {
                AppDialog(cancel: { ToolWarningSeen.seen = true; shown = true }, title: { Text(verbatim: BuildConfig.shared.TESTER ? "AbsentMotion Tester" : tr(R.ctool_verification_off_title)).foregroundStyle(danger) }, content: { Text(verbatim: tr(R.ctool_verification_off)) }, buttons: {
                    DialogPill(tr(R.ok)) { ToolWarningSeen.seen = true; shown = true }
                })
            }
    }
}

private enum ToolWarningSeen { static var seen = false }
