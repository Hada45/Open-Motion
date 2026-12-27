import AmApp
import SwiftUI

struct StretchSheet: View {
    let state: EditorState
    let ids: Set<Int64>
    let close: () -> Void
    @State private var percent: Int32 = 100
    @State private var keypad: KeypadRequest?

    private let least: Int32 = 25, most: Int32 = 400

    var body: some View {
        let title = tr(R.multi_stretch_timing), shorter = tr(R.multi_stretch_shorter), longer = tr(R.multi_stretch_longer)
        MotionSheet(title: title, close: close) {
            VStack(spacing: 0) {
                label(trn(AmApp.R.plurals.shared.structure_layers_selected, Int32(ids.count), "\(ids.count)"), 13, Am.OnDarkDim).lineLimit(1).wide(.leading).padding(.top, 4).padding(.bottom, 12)
                HStack(spacing: 0) {
                    Press(shorter, action: { set(Float((percent - 1) / 10 * 10)) }) { Icon(ChromeIcons.shared.Minus, 20, Am.Accent).frame(width: 56).tall() }
                    label("\(percent)%", 22, Am.OnDark).lineLimit(1).fill().contentShape(Rectangle())
                        .twoTaps(type: { keypad = numberKeys([field(title, Float(percent), "%", min: Float(least), max: Float(most))]) { set($0[0]) } })
                        .keypad($keypad)
                    Press(longer, action: { set(Float((percent / 10 + 1) * 10)) }) { Icon(ChromeIcons.shared.Plus, 20, Am.Accent).frame(width: 56).tall() }
                }
                .frame(height: 52).background(Am.Field).rounded(6)
                ThinSlider(log(Float(percent) / 100) / log(4), range: -1...1, track: Am.Field) { set(100 * pow(4, $0)) }.accessibilityLabel(title).accessibilityValue("\(percent)%").padding(.top, 8)
                HStack(spacing: 0) {
                    label(shorter, 13, Am.OnDarkDim).lineLimit(1).wide(.leading)
                    label(longer, 13, Am.OnDarkDim).lineLimit(1)
                }
                label(tr(R.multi_stretch_note), 13, Am.OnDark).lineSpacing(1.5).wide(.leading).padding(.vertical, 12)
                HStack(spacing: 10) {
                    DialogPill(tr(R.cancel), primary: false, editor: true, action: close).frame(maxWidth: .infinity)
                    DialogPill(tr(R.apply), editor: true) {
                        let ids = Set(ids.map { KotlinLong(value: $0) })
                        state.edit(key: nil, pivot: nil) { $0.stretchedTiming(ids: ids, percent: percent) }
                        close()
                    }
                    .frame(maxWidth: .infinity)
                }
                .padding(.bottom, 16)
            }
        }
    }

    private func set(_ value: Float) { percent = min(max(Int32(value.rounded()), least), most) }
}
