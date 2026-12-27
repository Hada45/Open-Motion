import AmApp
import SwiftUI

private var send: DeviceSend { .shared }
private var link: LiveLinkPhone { .shared }
private var desk: DroidContext { Desk.shared.context }

struct DeviceLinks: View {
    var body: some View {
        Color.clear.allowsHitTesting(false)
            .layer(send.view == .code) { CodePage() }
            .layer(send.view == .scan) { ScanPage() }
            .layer(send.view == .moving) { MovingDialog() }
            .layer(send.view == .done) { SentDialog() }
            .layer(send.view == .problem ? send.problem : nil) { SendProblemDialog(problem: $0) }
            .layer(link.view == .list) { ComputerList() }
            .layer(link.view == .scan) { ComputerScan() }
            .layer(link.view == .type) { ComputerCode() }
            .layer(link.view == .connecting) { ComputerConnecting() }
            .layer(link.view == .problem) { AppDialog(tr(link.problem), cancel: link.close) { DialogPill(tr(R.ok), action: link.close) } }
    }
}

private func facts() -> String {
    if send.size <= 0 { return tr(R.ai_preparing) }
    let size = ExportOptionsKt.formatBytes(bytes: send.size)
    return send.pictures <= 0 ? size : size + "  ·  " + trn(P.send_pictures, send.pictures)
}

private struct ProjectLine: View {
    let title: String
    let thumb: File?
    var dark = false

    var body: some View {
        HStack(spacing: 12) {
            ZStack {
                dark ? Am.FieldHi : Am.HomeLine
                if let picture = thumb.flatMap({ UIImage(contentsOfFile: $0.path) }) { Image(uiImage: picture).resizable().scaledToFit() }
                else { Icon(HomeIcons.shared.ProjectsTabOff, 20, dark ? Am.OnDarkDim : Am.HomeMid) }
            }
            .box(44).rounded(8).accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 2) {
                label(title, 16, dark ? Am.OnDark : Am.Navy, .bold).lineLimit(1)
                label(facts(), 13, dark ? Am.OnDarkDim : Am.HomeMid).monospacedDigit().lineLimit(1)
            }
            .wide(.leading)
        }
        .padding(10).background(dark ? Am.Field : Am.HomeBg, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
    }
}

private struct PlanLine: View {
    var body: some View {
        if let line = send.line {
            HStack(spacing: 10) {
                Icon(HomeIcons.shared.Replace, 20, Am.Navy)
                label(line, 14, Am.HomeInk).wide(.leading)
            }
            .padding(12).background(Am.HomeBg, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
        }
    }
}

private struct LinkPage<Inside: View, Pills: View>: View {
    let title: String
    @ViewBuilder let inside: () -> Inside
    @ViewBuilder let pills: () -> Pills
    @Environment(\.tablet) private var tablet

    var body: some View {
        PhoneScreen(width: 560, height: 760, back: send.cancel) {
            VStack(spacing: 0) {
                ZStack {
                    label(title, 18, Am.OnDark, .bold).lineLimit(1).minimumScaleFactor(0.7).padding(.horizontal, 60).accessibilityAddTraits(.isHeader)
                    GlassButton(ExportIcons.shared.Back, tr(R.home_back), ink: Am.OnDark, action: send.cancel).wide(.leading)
                }
                .padding(.horizontal, 12).frame(height: 52)
                inside().fill()
                VStack(spacing: 14) {
                    if let info = send.project { ProjectLine(title: info.title, thumb: info.thumbnail, dark: true) }
                    HStack(spacing: 10, content: pills)
                }
                .padding(16)
            }
            .fill().background(Am.PreviewBg.ignoresSafeArea()).environment(\.darkDialog, true)
        }
        .pageLook(light: false, bar: !tablet)
    }
}

private final class Listening {
    var listener: Listener?
}

private struct CodePage: View {
    var body: some View {
        LinkPage(title: tr(R.send_show_code)) {
            Hosted(make: { Listening() }, start: { $0.listener = send.listen(context: desk) }, stop: { $0.listener?.stop() }) { _ in
                ScrollView {
                    VStack(spacing: 20) {
                        ZStack {
                            if let code = send.code { QrPicture(text: code.text()) }
                            else { RoundedRectangle(cornerRadius: 14, style: .continuous).fill(.white).aspectRatio(1, contentMode: .fit).overlay { Spinner(size: 32) } }
                        }
                        .frame(maxWidth: 280)
                        label(tr(R.send_scan_with, tr(R.tools_send)), 16, Am.OnDark, .medium).multilineTextAlignment(.center)
                    }
                    .padding(.horizontal, 32).padding(.vertical, 24).wide()
                }
            }
        } pills: {
            DialogPill(tr(R.send_scan_instead), primary: false, editor: true) { send.scan(context: desk, project: send.project) }
            DialogPill(tr(R.cancel), primary: false, editor: true, action: send.cancel)
        }
    }
}

private struct ScanPage: View {
    var body: some View {
        LinkPage(title: tr(R.send_scan_title)) {
            QrScanner { _ = send.scanned(context: desk, text: $0) }.rounded(18).padding(16)
        } pills: {
            DialogPill(tr(R.send_show_code), primary: false, editor: true) { send.showCode(context: desk, project: send.project, inline: false) }
            DialogPill(tr(R.cancel), primary: false, editor: true, action: send.cancel)
        }
    }
}

private struct MovingDialog: View {
    var body: some View {
        let total = send.size, part = total > 0 ? min(max(Double(send.moved) / Double(total), 0), 1) : 0
        AppDialog(title: { Text(verbatim: tr(send.sending ? R.send_sending_to : R.send_receiving_from, send.peer)) }, content: {
            VStack(spacing: 14) {
                ProjectLine(title: send.title.isEmpty ? "…" : send.title, thumb: send.project?.thumbnail)
                if total > 0 {
                    ProgressLine(value: part)
                    HStack {
                        label(tr(R.update_progress, ExportOptionsKt.formatBytes(bytes: send.moved), ExportOptionsKt.formatBytes(bytes: total)), 13, Am.HomeMid).monospacedDigit().wide(.leading)
                        label("\(Int(part * 100))%", 13, Am.HomeMid).monospacedDigit()
                    }
                } else { ProgressView().progressViewStyle(.linear).tint(Am.Accent) }
                PlanLine()
            }
        }, buttons: { DialogPill(tr(R.cancel), primary: false, action: send.cancel) })
        .onAppear { UIApplication.shared.isIdleTimerDisabled = true }
        .onDisappear { UIApplication.shared.isIdleTimerDisabled = false }
    }
}

private struct SentDialog: View {
    var body: some View {
        let received = send.result
        AppDialog(cancel: send.close, title: { Text(verbatim: tr(send.sending ? R.send_sent_to : R.send_received_from, send.peer)) }, content: {
            VStack(spacing: 14) {
                ProjectLine(title: send.title, thumb: received.map { ProjectStore(context: desk).thumbnailFile(id: $0) } ?? send.project?.thumbnail)
                PlanLine()
            }
        }, buttons: {
            if send.sending { DialogPill(tr(R.done), action: send.close) }
            else {
                DialogPill(tr(R.send_stay), primary: false, action: send.close)
                DialogPill(tr(R.template_keep_editing), action: send.keepEditing)
            }
        })
    }
}

private struct SendProblemDialog: View {
    let problem: SendProblem

    var body: some View {
        AppDialog(cancel: send.close, title: { Text(verbatim: problem.title) }, content: { if let body = problem.body { Text(verbatim: body) } }, buttons: {
            if problem.wifi { DialogPill(tr(R.camera_open_settings), primary: false, action: openAppSettings) }
            else if problem.again { DialogPill(tr(R.cancel), primary: false, action: send.close) }
            if problem.again { DialogPill(tr(send.scanning ? R.send_scan_again : R.community_try_again)) { send.retry(context: desk) } }
            else { DialogPill(tr(R.ok), action: send.close) }
        })
    }
}

struct SendScreen: View {
    let app: IosAppState
    let close: () -> Void
    @State private var projects: [ProjectInfo] = []
    @State private var chosen: String?

    var body: some View {
        let picked = projects.first { $0.id == chosen } ?? projects.first
        ToolSheet(tr(R.tools_send), back: close) {
            HStack(spacing: 12) {
                BigButton(tr(R.send_receive), icon: CameraIcons.shared.Camera, primary: false) { send.scan(context: desk, project: nil) }
                BigButton(tr(R.send_send), icon: HomeIcons.shared.Devices, enabled: picked != nil) { send.scan(context: desk, project: picked) }
            }
            .padding(16)
        } content: {
            LazyVStack(spacing: 8) { ForEach(projects, id: \.id) { info in SendRow(info: info, on: info.id == picked?.id) { chosen = info.id } } }.padding(.vertical, 16)
        }
        .task(id: send.view == nil) { projects = app.store.list(includeDamaged: false).filter { !$0.isElement }.sorted { $0.modified > $1.modified } }
    }
}

private struct SendRow: View {
    let info: ProjectInfo
    let on: Bool
    let choose: () -> Void

    var body: some View {
        Press(scale: 0.98, action: choose) {
            HStack(spacing: 12) {
                ZStack {
                    Am.HomeLine
                    if let picture = info.thumbnail.flatMap({ UIImage(contentsOfFile: $0.path) }) { Image(uiImage: picture).resizable().scaledToFit() }
                }
                .box(44).rounded(8)
                VStack(alignment: .leading, spacing: 2) {
                    label(info.title, 16, on ? Am.OnNavy : Am.Navy, .bold).lineLimit(1)
                    label(ExportOptionsKt.formatBytes(bytes: info.sizeBytes), 13, on ? Am.OnNavy.opacity(0.8) : Am.HomeDim)
                }
                .wide(.leading)
                Circle().fill(on ? Am.OnNavy : Am.HomeLine).overlay { Circle().fill(on ? Am.Navy : Am.Card).padding(on ? 6 : 3) }.box(22)
            }
            .padding(.horizontal, 12).padding(.vertical, 8).frame(minHeight: 64).background(on ? Am.Navy : Am.Card, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
        }
        .accessibilityLabel(info.title).accessibilityAddTraits(on ? .isSelected : [])
    }
}

private func paired(computers: Bool) -> [PairedDevice] {
    _ = LiveLinkDevice.shared.revision
    let peers = LiveLinkDevice.shared.peers(context: desk)
    return peers.list().filter { !$0.isExpired(now: Int64(Date().timeIntervalSince1970 * 1000)) && ($0.computer || !computers) }
}

private func timeLeft(_ device: PairedDevice) -> String {
    if device.expiresAt == 0 { return tr(R.live_until_removed) }
    let minutes = max((device.expiresAt - Int64(Date().timeIntervalSince1970 * 1000)) / 60_000, 1)
    if minutes >= 2 * 24 * 60 { return tr(R.live_left_days, Int32(minutes / (24 * 60))) }
    return minutes >= 120 ? tr(R.live_left_hours, Int32(minutes / 60)) : tr(R.live_left_minutes, Int32(minutes))
}

private struct ComputerList: View {
    var body: some View {
        let computers = paired(computers: true)
        AppDialog(close: link.close, cancel: link.close, title: { Text(verbatim: tr(R.live_edit_computer)) }, content: {
            VStack(spacing: 8) {
                if computers.isEmpty { label(tr(R.live_no_computers), 15, Am.HomeMid).multilineTextAlignment(.center).padding(.bottom, 4) }
                ForEach(computers, id: \.id) { device in
                    Press(scale: 0.98, action: { link.connectSaved(context: desk, device: device) }) {
                        HStack(spacing: 10) {
                            VStack(alignment: .leading, spacing: 2) {
                                label(device.name, 16, Am.Navy, .bold).lineLimit(1)
                                label(timeLeft(device), 13, Am.HomeMid)
                            }
                            .wide(.leading)
                            label(tr(R.live_connect), 14, Am.HomeAccent, .medium)
                        }
                        .padding(.horizontal, 14).padding(.vertical, 12).background(Am.HomeBg, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                    }
                }
            }
        }, buttons: {
            DialogPill(tr(R.live_scan_code), action: link.scan)
            DialogPill(tr(R.live_type_code), primary: false, action: link.type)
        })
    }
}

private struct ComputerScan: View {
    var body: some View {
        AppDialog(cancel: link.close, title: { Text(verbatim: tr(R.live_scan_code)) }, content: {
            QrScanner { _ = link.connectScanned(context: desk, text: $0) }.frame(height: 300).rounded(16)
        }, buttons: {
            DialogPill(tr(R.live_type_code), primary: false, action: link.type)
            DialogPill(tr(R.cancel), primary: false, action: link.close)
        })
    }
}

private struct ComputerCode: View {
    @State private var text = ""
    @State private var wrong = false
    @FocusState private var focused: Bool

    var body: some View {
        AppDialog(cancel: link.close, title: { Text(verbatim: tr(R.live_type_code)) }, content: {
            VStack(spacing: 10) {
                label(tr(R.live_type_hint), 14, Am.HomeMid)
                TextField("", text: $text).font(.system(size: 18, design: .monospaced)).foregroundStyle(Am.Navy).tint(Am.HomeAccent).multilineTextAlignment(.center)
                    .textInputAutocapitalization(.characters).autocorrectionDisabled().submitLabel(.done).onSubmit(connect).focused($focused)
                    .padding(14).background(Am.HomeBg, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                    .overlay { RoundedRectangle(cornerRadius: 14, style: .continuous).strokeBorder(wrong ? Am.Accent : .clear, lineWidth: 1) }
                    .onChange(of: text) { _, now in wrong = false; if now.count > 40 { text = String(now.prefix(40)) } }
                    .accessibilityLabel(tr(R.live_type_code))
                if wrong { label(tr(R.live_code_wrong), 13, Am.Accent) }
            }
        }, buttons: {
            DialogPill(tr(R.cancel), primary: false, action: link.close)
            DialogPill(tr(R.live_connect), action: connect)
        })
        .onAppear { focused = true }
    }

    private func connect() { if !link.connectTyped(context: desk, text: text) { wrong = true } }
}

private struct ComputerConnecting: View {
    var body: some View {
        AppDialog(title: { Text(verbatim: tr(R.live_connecting, link.peer.isEmpty ? "…" : link.peer)) }, content: {
            VStack(spacing: 8) {
                if link.total > 0 {
                    ProgressLine(value: Double(link.done) / Double(link.total))
                    label(tr(R.update_progress, ExportOptionsKt.formatBytes(bytes: link.done), ExportOptionsKt.formatBytes(bytes: link.total)), 13, Am.HomeMid).monospacedDigit().wide(.leading)
                } else { ProgressView().progressViewStyle(.linear).tint(Am.Accent) }
            }
        }, buttons: { DialogPill(tr(R.cancel), primary: false, action: link.close) })
    }
}

struct LiveLinkRow: View {
    @State private var open = false

    var body: some View {
        PrefAction(tr(R.live_settings_row)) { open = true }.layer(open) { PairedDialog { open = false } }
    }
}

private struct PairedDialog: View {
    let close: () -> Void

    var body: some View {
        let devices = paired(computers: false)
        AppDialog(cancel: close, title: { Text(verbatim: tr(R.live_settings_title)) }, content: {
            VStack(spacing: 8) {
                label(tr(R.live_paired_devices), 13, Am.HomeMid).wide(.leading)
                if devices.isEmpty { label(tr(R.live_none_paired), 15, Am.HomeInk).wide(.leading) }
                ForEach(devices, id: \.id) { device in
                    HStack(spacing: 0) {
                        VStack(alignment: .leading, spacing: 2) {
                            label(device.name, 15, Am.Navy, .bold).lineLimit(1)
                            label(timeLeft(device), 12, Am.HomeMid)
                        }
                        .wide(.leading)
                        Press(action: { LiveLinkDevice.shared.remove(context: desk, id: device.id) }) { label(tr(R.live_remove), 14, Am.HomeAccent, .medium).padding(.horizontal, 12).frame(minHeight: 44) }.accessibilityLabel(tr(R.live_remove))
                    }
                    .padding(.leading, 14).padding(.vertical, 4).padding(.trailing, 4).background(Am.HomeBg, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                }
            }
        }, buttons: { DialogPill(tr(R.ok), action: close) })
    }
}
