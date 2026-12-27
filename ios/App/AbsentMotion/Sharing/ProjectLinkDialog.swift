import AmApp
import SwiftUI

struct ProjectLinkDialog: View {
    let app: IosAppState
    let value: String
    let close: () -> Void

    var body: some View {
        Hosted(make: { ProjectLinkHost(app: app, value: value) }, start: { $0.begin() }, stop: { $0.stop() }) { host in
            LinkDialogBody(host: host, close: close)
        }
    }
}

private struct LinkDialogBody: View {
    let host: ProjectLinkHost
    let close: () -> Void
    @State private var text = ""
    @State private var synced = false

    var body: some View {
        let flow = host.flow
        let step = flow.step
        AppDialog(cancel: { if step != .running { cancelled() } }, title: { title(flow) }, content: {
            ZStack {
                switch step {
                case .input: input(flow)
                case .running: running(flow)
                case .done: done(flow)
                default: failed(flow)
                }
            }
            .id(step).transition(.opacity)
        }, buttons: {
            switch step {
            case .input:
                DialogPill(tr(R.cancel), primary: false, action: cancelled)
                DialogPill(flow.qrLinks.isEmpty ? tr(R.desk_import) : tr(R.project_link_qr_import_count, Int(host.chosenCount)), enabled: host.chosenCount > 0 && !flow.busy) { flow.startImport() }
            case .running:
                DialogPill(tr(R.cancel), primary: false, enabled: !flow.finishing, action: cancelled)
            case .done:
                if flow.importedId != nil {
                    DialogPill(tr(R.action_close), primary: false, action: close)
                    DialogPill(tr(R.open)) { close(); host.open() }
                } else { DialogPill(tr(R.action_close), primary: false, action: close) }
            default:
                DialogPill(tr(R.action_close), primary: false, action: cancelled)
                DialogPill(tr(R.community_try_again)) { flow.retry() }
            }
        })
        .animation(.fast, value: step)
        .onAppear { text = flow.value; synced = true }
    }

    private func cancelled() {
        host.flow.cancel()
        close()
    }

    @ViewBuilder private func title(_ flow: ProjectLinkFlow) -> some View {
        switch flow.step {
        case .done:
            HStack(spacing: 10) {
                Icon(PanelIcons.shared.Check, 18, Am.OnAccent).box(30).background(Am.Accent, in: Circle()).accessibilityHidden(true)
                label(flow.importedCount <= 1 ? tr(R.project_link_imported, flow.lastImportedTitle.isEmpty ? flow.activeTitle : flow.lastImportedTitle) : trn(P.project_link_imported_many, flow.importedCount), 19, Am.Navy, .semibold).lineLimit(2).multilineTextAlignment(.leading)
            }
        case .failed: label(tr(R.project_link_qr_failed), 20, Am.Navy, .semibold)
        default: label(tr(R.project_link_import), 20, Am.Navy, .semibold)
        }
    }

    private func input(_ flow: ProjectLinkFlow) -> some View {
        VStack(spacing: 12) {
            HStack(spacing: 0) {
                TextField("", text: $text, prompt: label(tr(R.project_link_url), 15, Am.HomeMid))
                    .font(UiType.font(15)).foregroundStyle(flow.busy ? Am.HomeMid : Am.HomeInk).tint(Am.Navy).keyboardType(.URL).textInputAutocapitalization(.never).autocorrectionDisabled()
                    .environment(\.layoutDirection, .leftToRight).disabled(flow.busy).padding(.leading, 14)
                    .onChange(of: text) { _, now in if synced && now != flow.value { host.typed(text: now) } }
                    .onChange(of: flow.value) { _, now in if now != text { text = now } }
                Press(tr(R.project_link_paste), enabled: !flow.busy, action: { flow.paste(clipboardText: UIPasteboard.general.string ?? "") }) { Icon(ChromeIcons.shared.Paste, 20, Am.Navy).box(44) }
            }
            .frame(minHeight: 56).background(Am.HomeBg, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
            .overlay { RoundedRectangle(cornerRadius: 16, style: .continuous).stroke(flow.failure != nil || (!flow.value.isEmpty && !host.linked) ? Am.Navy : Am.HomeMid.opacity(0.65), lineWidth: 1) }
            if let title = host.previewTitle { LinkCard(title: title, detail: host.previewDetail, picture: flow.picture?.picture()) }
            if let failure = flow.failure { label(failure, 15, Am.HomeInk).wide(.leading) }
            if flow.scanning || flow.lookingUp { ProgressView().progressViewStyle(.linear).tint(Am.Accent).wide() }
            if host.failureCount > 0 {
                VStack(alignment: .leading, spacing: 4) {
                    label(tr(R.project_link_qr_failed), 15, Am.Navy, .semibold)
                    ForEach(0..<Int(host.failureCount), id: \.self) { failureRows($0, 12) }
                }
                .wide(.leading)
            }
            if host.qrCount > 0 {
                label(tr(R.project_link_qr_found, Int(host.qrCount)), 15, Am.Navy, .semibold).wide(.leading)
                ForEach(0..<Int(host.qrCount), id: \.self) { QrRow(host: host, index: $0, enabled: !flow.busy) }
            }
        }
    }

    private func failureRows(_ index: Int, _ size: CGFloat) -> some View {
        VStack(alignment: .leading, spacing: 0) {
            label(host.failureLink(index: Int32(index)), 13, Am.HomeInk).lineLimit(2)
            label(host.failureReason(index: Int32(index)), size, Am.HomeMid)
        }
        .wide(.leading)
    }

    private func running(_ flow: ProjectLinkFlow) -> some View {
        let progress = min(max(Double(flow.progress), 0), 1)
        let left = flow.batchCount > 1 ? "\(flow.batchIndex + 1) / \(flow.batchCount)" : flow.downloadTotal > 0 && flow.progress < 0.65 ? tr(R.update_progress, ExportOptionsKt.formatBytes(bytes: flow.downloadDone), ExportOptionsKt.formatBytes(bytes: flow.downloadTotal)) : ""
        return VStack(spacing: 14) {
            LinkCard(title: flow.activeTitle.isEmpty ? "…" : flow.activeTitle, detail: flow.activeDetail, picture: flow.activePicture?.picture())
            VStack(spacing: 8) {
                GeometryReader { space in
                    ZStack(alignment: .leading) {
                        Capsule().fill(Am.HomeLine)
                        Capsule().fill(Am.Accent).frame(width: space.size.width * progress).animation(.fast, value: progress)
                    }
                }
                .frame(height: 8)
                HStack(spacing: 0) {
                    label(left, 13, Am.HomeMid).lineLimit(1).wide(.leading)
                    label("\(Int((progress * 100).rounded()))%", 14, Am.Navy, .medium).accessibilityAddTraits(.updatesFrequently)
                }
            }
        }
    }

    private func done(_ flow: ProjectLinkFlow) -> some View {
        VStack(spacing: 12) {
            LinkCard(title: flow.lastImportedTitle.isEmpty ? (flow.activeTitle.isEmpty ? "…" : flow.activeTitle) : flow.lastImportedTitle, detail: flow.activeDetail, picture: flow.activePicture?.picture())
            if !flow.reports.isEmpty { ScrollView { ImportReportList(reports: flow.reports) }.capped(300) }
        }
    }

    private func failed(_ flow: ProjectLinkFlow) -> some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 8) {
                if host.failureCount > 0 { ForEach(0..<Int(host.failureCount), id: \.self) { failureRows($0, 13) } }
                else if let failure = flow.failure { label(failure, 15, Am.HomeInk) }
            }
            .wide(.leading)
        }
        .capped(300)
    }
}

private struct QrRow: View {
    let host: ProjectLinkHost
    let index: Int
    let enabled: Bool

    var body: some View {
        let on = host.qrTicked(index: Int32(index))
        Press(action: { host.tick(index: Int32(index), checked: !on) }) {
            HStack(spacing: 8) {
                Icon(on ? PanelIcons.shared.Check : HomeIcons.shared.Close, 18, on ? Am.OnNavy : .clear).box(22).background(on ? Am.Navy : .clear, in: RoundedRectangle(cornerRadius: 4, style: .continuous))
                    .overlay { RoundedRectangle(cornerRadius: 4, style: .continuous).stroke(on ? Am.Navy : Am.HomeMid, lineWidth: 2) }
                if let picture = host.qrPicture(index: Int32(index))?.picture() { Image(uiImage: picture).resizable().scaledToFit().box(42).rounded(6) }
                label(host.qrTitle(index: Int32(index)), 14, Am.HomeInk).lineLimit(2).wide(.leading)
            }
            .padding(.horizontal, 8).padding(.vertical, 4).frame(minHeight: 44).background(Am.HomeBg, in: RoundedRectangle(cornerRadius: 10, style: .continuous))
        }
        .disabled(!enabled).accessibilityAddTraits(on ? .isSelected : [])
    }
}

private struct LinkCard: View {
    let title: String
    let detail: String?
    let picture: UIImage?

    var body: some View {
        HStack(spacing: 12) {
            Group {
                if let picture { Image(uiImage: picture).resizable().scaledToFit() }
                else { Icon(HomeIcons.shared.Link, 24, Am.HomeMid).fill().background(Am.HomePanel) }
            }
            .box(76).rounded(10)
            VStack(alignment: .leading, spacing: 4) {
                label(title, 16, Am.HomeInk, .semibold).lineLimit(2)
                if let detail { label(detail, 12, Am.HomeMid).lineLimit(3) }
            }
            .wide(.leading)
        }
        .padding(10).background(Am.HomeBg, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
    }
}
