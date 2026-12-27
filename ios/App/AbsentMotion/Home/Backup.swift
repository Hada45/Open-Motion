import AmApp
import SwiftUI

struct BackupRows: View {
    let settings: AppSettings
    let restored: () -> Void

    var body: some View {
        Hosted(make: { BackupHost(onRestored: restored) }, stop: { $0.stop() }) { host in BackupContent(settings: settings, host: host) }
    }
}

private struct BackupContent: View {
    let settings: AppSettings
    let host: BackupHost
    @State private var webdav = false
    @State private var url = ""
    @State private var user = ""
    @State private var password = ""

    var body: some View {
        VStack(spacing: 0) {
            PrefAction(tr(R.backup_all_projects), action: host.backUpNow)
            PrefDivider()
            PrefAction(tr(R.backup_webdav)) { webdav = true }
            PrefDivider()
            PrefAction(tr(R.backup_restore), action: host.restore)
            PrefDivider()
            PrefSwitch(tr(R.backup_weekly), settings.weeklyBackup) { settings.weeklyBackup = $0 }
            if settings.weeklyBackup && settings.autoBackupFailed {
                label(tr(R.backup_weekly_failed), 12, Am.HomeMid).lineSpacing(2).wide(.leading).padding(.horizontal, 15).padding(.bottom, 8).multilineTextAlignment(.leading)
            }
        }
        .layer(host.task) { current in BackupProgress(task: current, host: host) }
        .layer(webdav) { webdavDialog }
    }

    private var webdavDialog: some View {
        AppDialog(cancel: dismiss, title: { Text(verbatim: tr(R.backup_webdav)) }, content: {
            VStack(spacing: 8) {
                field(tr(R.backup_webdav_url)) { TextField("", text: $url).keyboardType(.URL).textContentType(.URL) }
                field(tr(R.backup_webdav_user)) { TextField("", text: $user).keyboardType(.emailAddress).textContentType(.username) }
                field(tr(R.backup_webdav_password)) { SecureField("", text: $password).textContentType(.password) }
            }
        }, buttons: {
            DialogPill(tr(R.cancel), primary: false, action: dismiss)
            DialogPill(tr(R.backup_webdav_upload)) {
                guard !url.trimmingCharacters(in: .whitespaces).isEmpty else { return }
                let (folder, name, secret) = (url, user, password)
                dismiss()
                host.upload(url: folder, user: name, password: secret)
            }
        })
    }

    private func field<Input: View>(_ title: String, @ViewBuilder _ input: () -> Input) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            label(title, 12, Am.HomeMid)
            input().autocorrectionDisabled().textInputAutocapitalization(.never).font(UiType.font(16)).foregroundStyle(Am.HomeInk).tint(Am.HomeAccent).modifier(DoneKeyboard())
        }
        .padding(.horizontal, 14).padding(.vertical, 6).frame(minHeight: 52).background(Am.HomeBg, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
    }

    private func dismiss() { webdav = false; password = "" }
}

private struct BackupProgress: View {
    let task: BackupTask
    let host: BackupHost

    var body: some View {
        let result = task.result
        AppDialog(title: { Text(verbatim: (result == nil ? task.title : task.finished).shown) }, content: {
            ZStack(alignment: .topLeading) {
                if let result { ScrollView { label(result.map(\.shown).joined(separator: " "), 15, Am.Navy).wide(.leading).multilineTextAlignment(.leading) } }
                else {
                    VStack(alignment: .leading, spacing: 12) {
                        ProgressLine(value: Double(task.progress)).padding(.top, 8)
                        label("\(Int(task.progress * 100))%", 15, Am.Navy)
                    }
                }
            }
            .frame(height: 168, alignment: .topLeading)
        }, buttons: {
            if result == nil { DialogPill(tr(R.stop), primary: false) { host.stopTask() } } else { DialogPill(tr(R.ok)) { host.dismiss() } }
        })
    }
}
