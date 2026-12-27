import AmApp
import SwiftUI

struct HomeTitle: View {
    @State private var began: Date?

    var body: some View {
        label(TitleTrick.shared.WORD, 22, Am.Navy, .medium).lineLimit(1).minimumScaleFactor(0.6)
            .opacity(began == nil ? 1 : 0)
            .overlay {
                if let began {
                    SwiftUI.TimelineView(.animation) { timeline in
                        Canvas { context, size in paint(context, size, Float(timeline.date.timeIntervalSince(began) * 1000)) }
                    }
                    .padding(.vertical, -8).allowsHitTesting(false)
                }
            }
            .contentShape(Rectangle()).onTapGesture(perform: start)
    }

    private func start() {
        guard began == nil else { return }
        began = Date()
        Task {
            try? await Task.sleep(for: .milliseconds(Int(TitleTrick.shared.LENGTH_MS)))
            began = nil
        }
    }

    private func paint(_ canvas: GraphicsContext, _ size: CGSize, _ ms: Float) {
        let trick = TitleTrick.shared
        let word = Array(trick.WORD), short = Array(trick.SHORT)
        let kept = trick.Kept.map(\.intValue)
        let all = CGSize(width: CGFloat.greatestFiniteMagnitude, height: .greatestFiniteMagnitude)
        func glyph(_ text: String) -> GraphicsContext.ResolvedText { canvas.resolve(label(text, 22, Am.Navy, .medium)) }
        func width(_ text: String) -> CGFloat { glyph(text).measure(in: all).width }
        let whole = width(trick.WORD)
        let fit = min(1, size.width / max(whole, 1))
        let gathered = CGFloat(trick.gathered(ms: ms)), folded = CGFloat(trick.folded(ms: ms)), leaving = CGFloat(trick.leaving(gathered: Float(gathered)))
        var context = canvas
        let grow = fit * (1 - 0.5 * folded)
        context.translateBy(x: size.width / 2, y: size.height / 2)
        context.scaleBy(x: grow, y: grow)
        let tight = short.map { width(String($0)) }
        let left = -tight.reduce(0, +) / 2
        func near(_ slot: Int) -> CGFloat { left + tight.prefix(slot).reduce(0, +) }
        if folded < 1 {
            for (i, letter) in word.enumerated() {
                let text = glyph(String(letter)), slot = kept.firstIndex(of: i), swaps = slot == 1
                let goal = slot.map(near) ?? near(i < kept[2] ? 2 : 3) - text.measure(in: all).width / 2
                let from = width(String(word[0..<i])) - whole / 2
                let at = CGPoint(x: from + (goal - from) * gathered, y: 0)
                var one = context
                one.opacity = Double((slot != nil && !swaps ? 1 : leaving) * (1 - folded))
                one.draw(text, at: at, anchor: .leading)
                if swaps {
                    one.opacity = Double(gathered * (1 - folded))
                    one.draw(glyph(String(short[1])), at: at, anchor: .leading)
                }
            }
        }
        logo(canvas, CGPoint(x: size.width / 2, y: size.height / 2), ms)
    }

    private func logo(_ canvas: GraphicsContext, _ center: CGPoint, _ ms: Float) {
        let trick = TitleTrick.shared
        let drawn = CGFloat(trick.drawn(ms: ms))
        guard drawn > 0 else { return }
        let whole = CGFloat(trick.LOGO_DP), dot = CGFloat(trick.dot(ms: ms)), ink = GraphicsContext.Shading.color(Am.Navy)
        func round(_ x: CGFloat, _ y: CGFloat, _ radius: CGFloat) -> Path { Path(ellipseIn: CGRect(x: x - radius, y: y - radius, width: radius * 2, height: radius * 2)) }
        var context = canvas
        context.translateBy(x: center.x, y: center.y)
        context.fill(round(0, 0, CGFloat(trick.DOT) * whole * dot), with: ink)
        context.rotate(by: .degrees(Double(trick.turn(ms: ms))))
        context.fill(round(CGFloat(trick.SPARK_X) * whole, CGFloat(trick.SPARK_Y) * whole, CGFloat(trick.SPARK) * whole * dot), with: ink)
        context.opacity = Double(min(drawn * 3, 1))
        for arc in trick.Arcs {
            let from = Double(arc.get(index: 0)), sweep = Double(arc.get(index: 1)) * Double(drawn)
            let line = Path { $0.addArc(center: .zero, radius: CGFloat(trick.RADIUS) * whole, startAngle: .degrees(from), endAngle: .degrees(from + sweep), clockwise: false) }
            context.stroke(line, with: ink, style: StrokeStyle(lineWidth: CGFloat(trick.STROKE) * whole, lineCap: .round))
        }
    }
}
