import AmApp
import SwiftUI

struct CrashLogsScreen: View {
    let close: () -> Void
    @State private var logs: [CrashRow]?
    @State private var open: CrashRow?
    @State private var asking = false

    var body: some View {
        ZStack {
            if let open { CrashDetails(log: open) { self.open = nil }.transition(.move(edge: .trailing)) }
            else { list.transition(.opacity) }
        }
        .animation(.slide, value: open == nil)
        .task { await reload() }
        .layer(asking) {
            AppDialog(cancel: { asking = false }, title: { Text(verbatim: tr(R.crash_logs_delete_all)) }, content: { EmptyView() }, buttons: {
                DialogPill(tr(R.cancel), primary: false) { asking = false }
                DialogPill(tr(R.delete)) { asking = false; Task { try? await SettingsHostKt.clearCrashes(); await reload(); open = nil } }
            })
        }
    }

    private func reload() async { logs = (try? await SettingsHostKt.crashes()) ?? [] }

    private var list: some View {
        Page(title: tr(R.crash_logs), closing: true, scrolls: false, back: close, trailing: {
            if let logs, !logs.isEmpty { GlassButton(HomeIcons.shared.Delete, tr(R.delete_all), ink: Am.Navy) { asking = true } }
        }, bottom: { EmptyView() }, content: {
            if let logs, logs.isEmpty { label(tr(R.crash_logs_empty), 14, Am.HomeMid).fill() }
            else {
                ScrollView {
                    LazyVStack(spacing: 8) {
                        ForEach(logs ?? [], id: \.entry.file.name) { log in
                            Press(log.sentence, scale: 0.98, action: { open = log }) {
                                HStack {
                                    VStack(alignment: .leading, spacing: 0) {
                                        label(log.time, 12, Am.HomeMid)
                                        label(log.sentence, 14, Am.HomeInk).lineSpacing(3).multilineTextAlignment(.leading)
                                    }
                                    .wide(.leading)
                                    Icon(HomeIcons.shared.ChevronRight, 24, Am.HomeMid)
                                }
                                .padding(EdgeInsets(top: 10, leading: 15, bottom: 10, trailing: 7)).background(Am.Card, in: RoundedRectangle(cornerRadius: 7, style: .continuous))
                            }
                        }
                    }
                    .padding(16)
                }
            }
        })
    }
}

private struct CrashDetails: View {
    let log: CrashRow
    let back: () -> Void
    @State private var detail = ""
    @State private var reporting = false

    var body: some View {
        Page(tr(R.crash_logs), back: back) {
            VStack(alignment: .leading, spacing: 0) {
                label(log.time, 13, Am.HomeMid).padding(.top, 16)
                label(log.sentence, 17, Am.Navy, .bold).lineSpacing(4).padding(.top, 2).multilineTextAlignment(.leading)
                HStack(spacing: 8) {
                    Pill(text: tr(R.crash_copy), fill: Am.Navy, ink: Am.OnNavy, padding: 18) { UIPasteboard.general.string = SettingsHostKt.scrubbed(text: "\(log.time)\n\(log.sentence)\n\n\(detail)") }
                    Pill(text: tr(R.report_button), fill: Am.Accent, ink: Am.OnAccent, padding: 18) { reporting = true }
                }
                .padding(.top, 12)
                Text(verbatim: detail).font(.system(size: 11, design: .monospaced)).foregroundStyle(Am.HomeInk).lineSpacing(4).textSelection(.enabled).wide(.leading).padding(.top, 14)
            }
        }
        .task { detail = (try? await SettingsHostKt.crashDetail(entry: log.entry)) ?? "" }
        .layer(reporting) { CrashReportDialog(log: log) { reporting = false } }
    }
}
