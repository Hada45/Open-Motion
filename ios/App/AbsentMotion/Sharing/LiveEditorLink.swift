import AmApp
import SwiftUI

private final class PendingRun {
    let run: LiveClientRun?
    init(_ id: String) { run = LiveLinkPhone.shared.takePending(projectId: id) }
}

struct LiveEditorLink: View {
    let state: EditorState

    var body: some View {
        ZStack {
            Hosted(make: { PendingRun(state.projectId) }, start: { $0.run?.attach(target: state) }, stop: { $0.run?.stop() }) { _ in Color.clear.allowsHitTesting(false) }
            VStack(spacing: 0) {
                if let lock = state.liveLock { LockBanner(lock: lock) } else if let active = state.liveActive { ActiveChip(active: active) }
            }
            .padding(.leading, 60).padding(.trailing, 8).padding(.top, 56).wide(.center).fill(.top)
        }
    }
}

private struct BannerShell<Inside: View>: View {
    @ViewBuilder let inside: () -> Inside

    var body: some View {
        HStack(spacing: 10, content: inside)
            .padding(.horizontal, 14).padding(.vertical, 8).frame(maxWidth: 520)
            .pane(20, Am.TopBar.opacity(0.86))
            .overlay { RoundedRectangle(cornerRadius: 20, style: .continuous).stroke(Am.FieldHi, lineWidth: 1) }
    }
}

private struct BannerButton: View {
    let text: String
    let action: () -> Void

    var body: some View {
        Press(action: action) {
            label(text, 13, Am.OnDark).lineLimit(1).padding(.horizontal, 12).frame(minHeight: 32).background(Am.FieldHi, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
        }
        .accessibilityLabel(text)
    }
}

private struct LockBanner: View {
    let lock: LiveLock

    var body: some View {
        BannerShell {
            VStack(alignment: .leading, spacing: 0) {
                label(tr(lock.reconnecting ? R.live_banner_reconnecting : R.live_banner_editing, lock.peerName), 14, Am.OnDark, .medium).lineLimit(1)
                if lock.mediaTotalBytes > 0 && lock.mediaDoneBytes < lock.mediaTotalBytes {
                    label(tr(R.update_progress, ExportOptionsKt.formatBytes(bytes: lock.mediaDoneBytes), ExportOptionsKt.formatBytes(bytes: lock.mediaTotalBytes)), 12, Am.OnDarkDim).lineLimit(1)
                }
            }
            .frame(maxWidth: 260, alignment: .leading)
            BannerButton(text: tr(lock.isComputer ? R.live_take_control : R.live_take_back)) { lock.onTakeControl() }
            BannerButton(text: tr(R.live_leave)) { lock.onLeave() }
        }
    }
}

private struct ActiveChip: View {
    let active: LiveActive

    var body: some View {
        BannerShell {
            label(active.peerName, 13, Am.OnDark).lineLimit(1).frame(maxWidth: 200, alignment: .leading)
            BannerButton(text: tr(R.live_hand_over)) { active.onHandOver() }
            BannerButton(text: tr(R.live_leave)) { active.onLeave() }
        }
    }
}
