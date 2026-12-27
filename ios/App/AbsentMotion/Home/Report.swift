import AmApp
import SwiftUI

struct ReportDialog: View {
    let kind: String
    var live = true
    let close: () -> Void
    @State private var links = ReportLinks.companion.stored(context: Desk.shared.context)
    @Environment(\.openURL) private var openURL

    var body: some View {
        AppDialog(cancel: close, title: { Text(verbatim: tr(R.report_title)) }, content: {
            VStack(spacing: 8) {
                label(tr(R.report_copied), 14, Am.Navy).lineSpacing(3).wide(.leading).multilineTextAlignment(.leading)
                button(tr(R.report_github), links.issues)
                button(tr(R.report_discord), links.discord)
                button(tr(R.report_form), links.form)
            }
        }, buttons: { DialogPill(tr(R.action_close), action: close) })
        .modifier(FreshLinks(links: $links))
        .onAppear { UIPasteboard.general.string = ReportSheetKt.reportDetails(context: Desk.shared.context, summary: kind, live: live) }
    }

    private func button(_ text: String, _ url: String) -> some View {
        Press(text, scale: 0.97, action: { openLink(url, openURL) }) {
            label(text, 15, Am.OnNavy, .medium).wide().frame(height: 40).background(Am.Navy, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
        }
    }
}

struct CrashReportDialog: View {
    let log: CrashRow
    let close: () -> Void
    @State private var detail: String?

    var body: some View {
        ZStack { if let detail { ReportDialog(kind: "\(log.sentence)\n\n\(detail)", live: false, close: close) } }
            .task { detail = (try? await SettingsHostKt.crashDetail(entry: log.entry)) ?? "" }
    }
}
