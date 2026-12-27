import AmApp
import SwiftUI

enum VectorPathParser {
    static func path(_ text: String) -> CGPath {
        let out = CGMutablePath()
        let chars = Array(text.utf8)
        var i = 0
        var at = CGPoint.zero, start = CGPoint.zero, control = CGPoint.zero
        var command: UInt8 = 0, last: UInt8 = 0

        func number() -> CGFloat? {
            while i < chars.count, chars[i] == 32 || chars[i] == 44 || chars[i] == 10 || chars[i] == 9 || chars[i] == 13 { i += 1 }
            let from = i
            if i < chars.count, chars[i] == 45 || chars[i] == 43 { i += 1 }
            var dot = false
            while i < chars.count {
                let c = chars[i]
                if c >= 48, c <= 57 { i += 1 } else if c == 46, !dot { dot = true; i += 1 } else if c == 101 || c == 69 {
                    i += 1
                    if i < chars.count, chars[i] == 45 || chars[i] == 43 { i += 1 }
                } else { break }
            }
            return i == from ? nil : Double(String(decoding: chars[from..<i], as: UTF8.self)).map { CGFloat($0) }
        }
        func flag() -> CGFloat? {
            while i < chars.count, chars[i] == 32 || chars[i] == 44 { i += 1 }
            guard i < chars.count, chars[i] == 48 || chars[i] == 49 else { return nil }
            let on = chars[i] == 49
            i += 1
            if i < chars.count, chars[i] == 46 {
                i += 1
                while i < chars.count, chars[i] == 48 { i += 1 }
            }
            return on ? 1 : 0
        }

        while true {
            while i < chars.count, chars[i] == 32 || chars[i] == 44 || chars[i] == 10 || chars[i] == 9 || chars[i] == 13 { i += 1 }
            guard i < chars.count else { break }
            let c = chars[i]
            if c >= 65, c <= 90 || c >= 97, c <= 122 { command = c; i += 1 }
            let relative = command >= 97
            let base = relative ? at : .zero
            func point() -> CGPoint? {
                guard let x = number(), let y = number() else { return nil }
                return CGPoint(x: base.x + x, y: base.y + y)
            }
            let upper = relative ? command - 32 : command
            switch upper {
            case 77:
                guard let p = point() else { return out }
                out.move(to: p); at = p; start = p
                command = relative ? 108 : 76
            case 76:
                guard let p = point() else { return out }
                out.addLine(to: p); at = p
            case 72:
                guard let x = number() else { return out }
                at.x = base.x + x; out.addLine(to: at)
            case 86:
                guard let y = number() else { return out }
                at.y = base.y + y; out.addLine(to: at)
            case 67:
                guard let a = point(), let b = point(), let p = point() else { return out }
                out.addCurve(to: p, control1: a, control2: b); control = b; at = p
            case 83:
                guard let b = point(), let p = point() else { return out }
                let a = last == 67 || last == 83 ? CGPoint(x: 2 * at.x - control.x, y: 2 * at.y - control.y) : at
                out.addCurve(to: p, control1: a, control2: b); control = b; at = p
            case 81:
                guard let a = point(), let p = point() else { return out }
                out.addQuadCurve(to: p, control: a); control = a; at = p
            case 84:
                guard let p = point() else { return out }
                let a = last == 81 || last == 84 ? CGPoint(x: 2 * at.x - control.x, y: 2 * at.y - control.y) : at
                out.addQuadCurve(to: p, control: a); control = a; at = p
            case 65:
                guard let rx = number(), let ry = number(), let turn = number(), let large = flag(), let sweep = flag(), let p = point() else { return out }
                arc(out, from: at, to: p, rx: rx, ry: ry, degrees: turn, large: large == 1, sweep: sweep == 1); at = p
            case 90:
                out.closeSubpath(); at = start
            default: return out
            }
            last = upper
        }
        return out
    }

    private static func arc(_ out: CGMutablePath, from: CGPoint, to: CGPoint, rx: CGFloat, ry: CGFloat, degrees: CGFloat, large: Bool, sweep: Bool) {
        var rx = abs(rx), ry = abs(ry)
        if from == to { return }
        if rx == 0 || ry == 0 { return out.addLine(to: to) }
        let turn = degrees * .pi / 180
        let c = cos(turn), s = sin(turn)
        let dx = (from.x - to.x) / 2, dy = (from.y - to.y) / 2
        let x1 = c * dx + s * dy, y1 = -s * dx + c * dy
        let over = x1 * x1 / (rx * rx) + y1 * y1 / (ry * ry)
        if over > 1 { rx *= sqrt(over); ry *= sqrt(over) }
        let below = rx * rx * y1 * y1 + ry * ry * x1 * x1
        let k = (large == sweep ? -1 : 1) * sqrt(max(0, (rx * rx * ry * ry - below) / below))
        let cx1 = k * rx * y1 / ry, cy1 = -k * ry * x1 / rx
        let centre = CGPoint(x: c * cx1 - s * cy1 + (from.x + to.x) / 2, y: s * cx1 + c * cy1 + (from.y + to.y) / 2)
        let a0 = atan2((y1 - cy1) / ry, (x1 - cx1) / rx)
        var sweepBy = atan2((-y1 - cy1) / ry, (-x1 - cx1) / rx) - a0
        if sweep, sweepBy < 0 { sweepBy += 2 * .pi } else if !sweep, sweepBy > 0 { sweepBy -= 2 * .pi }
        let t = CGAffineTransform(translationX: centre.x, y: centre.y).rotated(by: turn).scaledBy(x: rx, y: ry)
        out.addRelativeArc(center: .zero, radius: 1, startAngle: a0, delta: sweepBy, transform: t)
    }
}

enum Vectors {
    private struct Key: Hashable { let id: ObjectIdentifier; let w: CGFloat; let h: CGFloat }
    private static var images: [Key: UIImage] = [:]
    private static var kept: [ImageVector] = []

    static func image(_ vector: ImageVector, _ size: CGSize) -> UIImage {
        let key = Key(id: ObjectIdentifier(vector), w: size.width, h: size.height)
        if let done = images[key] { return done }
        let image = UIGraphicsImageRenderer(size: size).image { draw(vector, in: $0.cgContext, CGRect(origin: .zero, size: size), tint: nil) }
        images[key] = image
        kept.append(vector)
        return image
    }

    static func draw(_ vector: ImageVector, in c: CGContext, _ rect: CGRect, tint: CGColor?) {
        c.saveGState()
        defer { c.restoreGState() }
        let own = CGSize(width: CGFloat(vector.defaultWidth.value), height: CGFloat(vector.defaultHeight.value)), fit = min(rect.width / own.width, rect.height / own.height)
        c.translateBy(x: rect.midX - own.width * fit / 2, y: rect.midY - own.height * fit / 2)
        c.scaleBy(x: own.width * fit / CGFloat(vector.viewportWidth), y: own.height * fit / CGFloat(vector.viewportHeight))
        for p in vector.paths {
            c.saveGState()
            c.translateBy(x: CGFloat(p.moveX + p.pivotX), y: CGFloat(p.moveY + p.pivotY))
            c.rotate(by: CGFloat(p.rotate) * .pi / 180)
            c.scaleBy(x: CGFloat(p.scaleX), y: CGFloat(p.scaleY))
            c.translateBy(x: -CGFloat(p.pivotX), y: -CGFloat(p.pivotY))
            let shape = VectorPathParser.path(p.data)
            if p.filled {
                c.setFillColor((tint ?? UIColor(argb: p.fill).cgColor).copy(alpha: CGFloat(p.fillAlpha) * (tint?.alpha ?? UIColor(argb: p.fill).cgColor.alpha))!)
                c.addPath(shape)
                c.fillPath(using: p.evenOdd ? .evenOdd : .winding)
            }
            if p.stroked {
                c.setStrokeColor((tint ?? UIColor(argb: p.stroke).cgColor).copy(alpha: CGFloat(p.strokeAlpha) * (tint?.alpha ?? UIColor(argb: p.stroke).cgColor.alpha))!)
                c.setLineWidth(CGFloat(p.strokeWidth))
                c.setLineCap(p.roundCap ? .round : p.squareCap ? .square : .butt)
                c.setLineJoin(p.roundJoin ? .round : p.bevelJoin ? .bevel : .miter)
                c.addPath(shape)
                c.strokePath()
            }
            c.restoreGState()
        }
    }
}

struct Icon: View {
    let vector: ImageVector
    var size: CGSize
    var tint: Color?

    init(_ vector: ImageVector, _ size: CGFloat = 24, _ tint: Color? = Am.OnDark) {
        self.vector = vector
        self.size = CGSize(width: size, height: size)
        self.tint = tint
    }

    init(_ vector: ImageVector, width: CGFloat, height: CGFloat, _ tint: Color? = Am.OnDark) {
        self.vector = vector
        self.size = CGSize(width: width, height: height)
        self.tint = tint
    }

    var body: some View {
        let drawn = Vectors.image(vector, size)
        (drawn.cgImage.map { Image(decorative: $0, scale: drawn.scale) } ?? Image(uiImage: drawn))
            .renderingMode(tint == nil ? .original : .template)
            .foregroundStyle(tint ?? .primary)
            .flipsForRightToLeftLayoutDirection(vector.autoMirror)
            .accessibilityHidden(true)
    }
}
