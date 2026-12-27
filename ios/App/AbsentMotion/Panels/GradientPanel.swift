import AmApp
import SwiftUI

struct GradientPanel: View {
    let state: EditorState
    let layer: Layer
    @State private var editing = -1
    private let types = ["linear", "radial", "sweep"]
    private let names = [R.gradient_type_linear, R.gradient_type_radial, R.gradient_type_sweep]

    private func change(_ next: GradientStyle, _ key: String? = nil) { state.edit(key) { $0.withGradient(g: next) } }

    var body: some View {
        let g = layer.gradient
        ZStack(alignment: .topLeading) {
            HStack(spacing: px(3)) {
                ForEach(0..<3, id: \.self) { i in
                    let on = types[i] == g.type
                    Press(tr(names[i]), scale: 1, action: { change(g.doCopy(type: types[i], startColor: g.startColor, endColor: g.endColor, x0: g.x0, y0: g.y0, x1: g.x1, y1: g.y1)) }) {
                        TypePicture(type: types[i]).frame(width: px(63), height: px(47)).fill().background(on ? Am.PanelInset : Am.Field)
                    }.accessibilityAddTraits(on ? .isSelected : [])
                }
            }
            .rounded(4).at(198, 205, 513, 77)
            LinearGradient(colors: [Color(argb: g.startColor), Color(argb: g.endColor)], startPoint: .leading, endPoint: .trailing).at(97, 384, 718, 34)
            ColourSwatch(g.startColor, px(69)) { editing = 0 }.offset(x: px(42), y: px(367))
            ColourSwatch(g.endColor, px(69)) { editing = 1 }.offset(x: px(801), y: px(367))
            if editing >= 0 {
                Color.clear.contentShape(Rectangle()).onTapGesture { editing = -1 }
                ColourPicker(state: state, layer: layer, argb: editing == 0 ? g.startColor : g.endColor) { c, key in
                    change(editing == 0 ? g.doCopy(type: g.type, startColor: c, endColor: g.endColor, x0: g.x0, y0: g.y0, x1: g.x1, y1: g.y1) : g.doCopy(type: g.type, startColor: g.startColor, endColor: c, x0: g.x0, y0: g.y0, x1: g.x1, y1: g.y1), key)
                }
                .id(editing).offset(x: px(28))
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
    }
}

private struct TypePicture: View {
    let type: String

    var body: some View {
        Canvas { c, size in
            let u = px(1), rect = CGRect(x: u, y: u, width: size.width - 2 * u, height: size.height - 2 * u), shape = Path(roundedRect: rect, cornerRadius: 6 * u)
            let centre = CGPoint(x: size.width / 2, y: size.height / 2)
            switch type {
            case "linear": c.fill(shape, with: .linearGradient(Gradient(colors: [Am.OnDark, Am.Chosen]), startPoint: CGPoint(x: 0, y: rect.minY), endPoint: CGPoint(x: 0, y: rect.maxY)))
            case "radial":
                c.fill(shape, with: .color(Am.OnDark))
                c.fill(Path(ellipseIn: CGRect(x: centre.x - 21 * u, y: centre.y - 21 * u, width: 42 * u, height: 42 * u)), with: .radialGradient(Gradient(colors: [Am.FieldHi, Am.OnDark]), center: centre, startRadius: 0, endRadius: 21 * u))
            default: c.fill(shape, with: .conicGradient(Gradient(colors: [Am.FieldHi, Am.OnDark]), center: centre, angle: .zero))
            }
            if type != "radial" { c.stroke(shape, with: .color(Am.OnDark), lineWidth: 2 * u) }
        }
    }
}
