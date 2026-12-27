import AmApp
import SwiftUI

struct ToolBadges: View {
    var body: some View {
        Hosted(make: { ToolBadgesHost() }, start: { $0.start() }, stop: { $0.stop() }) { host in
            HStack(spacing: 0) {
                ForEach(host.badges, id: \.self) { text in
                    label(text, 12, Am.OnDark, .bold).lineLimit(1).padding(.horizontal, 6).padding(.vertical, 3)
                        .background(Am.Field, in: RoundedRectangle(cornerRadius: 6, style: .continuous)).padding(.horizontal, 2)
                }
            }
            .padding(.horizontal, 4)
        }
    }
}
