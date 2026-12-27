import AmApp
import SwiftUI

struct FacePanel: View {
    let state: EditorState
    let mode: FaceMode
    let host: DrawingHost

    var body: some View {
        VStack(spacing: 6) {
            HStack(spacing: 0) {
                TrackingStatus(progress: mode.progress, idle: mode.looking ? tr(R.face_tracking_looking) : mode.message, running: mode.running)
                ActionChip(tr(R.cancel), mode.running) { host.cancelJob() }
                ActionChip(tr(R.done), !mode.running) { state.leaveDrawing() }
            }
            .frame(height: 64)
            Spacer(minLength: 0)
        }
        .padding(.horizontal, 12).padding(.vertical, 8)
    }
}
