import AmApp
import SwiftUI

final class KeyTaker {
    var take: (Character) -> Void = { _ in }
}

struct HardwareKeys: ViewModifier {
    let type: (Character) -> Void
    @State private var taker = KeyTaker()

    func body(content: Content) -> some View {
        let _ = taker.take = type
        content.onAppear { KeyView.takers.append(taker) }.onDisappear { KeyView.takers.removeAll { $0 === taker } }
    }
}

struct KeyBoardKeys: UIViewRepresentable {
    let app: IosAppState
    let close: () -> Void

    func makeUIView(context: Context) -> KeyView { KeyView() }

    func updateUIView(_ view: KeyView, context: Context) {
        view.app = app
        view.close = close
    }
}

final class KeyView: UIView {
    static var takers: [KeyTaker] = []
    static var escape: () -> Bool = { false }
    static var capture: ((Int64, UIKeyModifierFlags) -> Void)?
    static var menu: IosMenu?
    private static weak var current: KeyView?
    fileprivate static weak var focused: UIResponder?
    var app: IosAppState?
    var close: () -> Void = {}
    private var taken = false
    private var chords: [KeyChord] = []
    private var commands: [UIKeyCommand] = []
    private var version: Int32 = -1

    static func regain() {
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.15) {
            focused = nil
            UIApplication.shared.sendAction(#selector(UIResponder.tellFocus), to: nil, from: nil, for: nil)
            if focused == nil { current?.becomeFirstResponder() }
        }
    }

    override func resignFirstResponder() -> Bool {
        Self.regain()
        return super.resignFirstResponder()
    }

    override var canBecomeFirstResponder: Bool { true }

    override func didMoveToWindow() {
        super.didMoveToWindow()
        isUserInteractionEnabled = false
        guard window != nil else { return }
        Self.current = self
        Self.regain()
    }

    private var editor: EditorState? { app?.editor }

    override var keyCommands: [UIKeyCommand]? {
        guard Self.capture == nil, Self.takers.isEmpty, BackStack.shared.empty, editor.map({ IosKeys.shared.open(state: $0) }) ?? true else { return nil }
        let now = IosKeys.shared.version()
        if now != version {
            version = now
            chords = IosKeys.shared.chords()
            commands = chords.enumerated().compactMap { index, chord in command(chord, index) }
        }
        return editor != nil ? commands : commands.filter { chords[$0.propertyList as? Int ?? 0].action.global }
    }

    private func command(_ chord: KeyChord, _ index: Int) -> UIKeyCommand? {
        guard let input = Self.input(Int(chord.code)) else { return nil }
        var flags: UIKeyModifierFlags = []
        if chord.command { flags.insert(.command) }
        if chord.alt { flags.insert(.alternate) }
        if chord.shift { flags.insert(.shift) }
        if chord.ctrl { flags.insert(.control) }
        let made = UIKeyCommand(title: chord.title, action: #selector(run), input: input, modifierFlags: flags, propertyList: index)
        made.wantsPriorityOverSystemBehavior = true
        return made
    }

    static func input(_ code: Int) -> String? {
        let named = [-3: "+", 86: "-", 87: "+", 42: "\u{8}", 44: " ", 45: "-", 46: "=", 54: ",", 55: ".", 74: UIKeyCommand.inputHome, 76: UIKeyCommand.inputDelete, 77: UIKeyCommand.inputEnd,
                     79: UIKeyCommand.inputRightArrow, 80: UIKeyCommand.inputLeftArrow, 81: UIKeyCommand.inputDownArrow, 82: UIKeyCommand.inputUpArrow,
                     40: "\r", 43: "\t", 47: "[", 48: "]", 49: "\\", 51: ";", 52: "'", 53: "`", 56: "/", 75: UIKeyCommand.inputPageUp, 78: UIKeyCommand.inputPageDown, 84: "/", 85: "*", 98: "0", 99: "."]
        let functions = [UIKeyCommand.f1, UIKeyCommand.f2, UIKeyCommand.f3, UIKeyCommand.f4, UIKeyCommand.f5, UIKeyCommand.f6, UIKeyCommand.f7, UIKeyCommand.f8, UIKeyCommand.f9, UIKeyCommand.f10, UIKeyCommand.f11, UIKeyCommand.f12]
        switch code {
        case 4...29: return String(UnicodeScalar(UInt8(97 + code - 4)))
        case 30...38: return String(code - 29)
        case 39: return "0"
        case 58...69: return functions[code - 58]
        case 89...97: return String(code - 88)
        default: return named[code]
        }
    }

    @objc private func run(_ command: UIKeyCommand) {
        guard !taken, let index = command.propertyList as? Int, chords.indices.contains(index), Self.menu?.global(action: chords[index].action) != true, let editor else { return }
        IosKeys.shared.run(state: editor, action: chords[index].action, close: close)
    }

    override func pressesBegan(_ presses: Set<UIPress>, with event: UIPressesEvent?) {
        taken = false
        for key in presses.compactMap(\.key) where take(key, down: true) { taken = true }
        if !taken { super.pressesBegan(presses, with: event) }
    }

    override func pressesEnded(_ presses: Set<UIPress>, with event: UIPressesEvent?) {
        for key in presses.compactMap(\.key) { _ = take(key, down: false) }
        super.pressesEnded(presses, with: event)
    }

    override func pressesCancelled(_ presses: Set<UIPress>, with event: UIPressesEvent?) {
        for key in presses.compactMap(\.key) { _ = take(key, down: false) }
        super.pressesCancelled(presses, with: event)
    }

    private func take(_ key: UIKey, down: Bool) -> Bool {
        if let capture = Self.capture {
            if down { capture(Self.code(key), key.modifierFlags) }
            return true
        }
        if let taker = Self.takers.last { return down && typed(key, taker) }
        let flags = key.modifierFlags
        if BackStack.shared.empty, let editor, IosKeys.shared.draw(state: editor, code: Self.code(key), down: down, command: flags.contains(.command), alt: flags.contains(.alternate), shift: flags.contains(.shift), ctrl: flags.contains(.control)) { return true }
        return down && key.keyCode == .keyboardEscape && (BackStack.shared.back() || app?.editor != nil && Self.escape())
    }

    private func typed(_ key: UIKey, _ taker: KeyTaker) -> Bool {
        let named: [UIKeyboardHIDUsage: Character] = [.keyboardDeleteOrBackspace: "\u{8}", .keyboardReturnOrEnter: "\r", .keypadEnter: "\r", .keyboardTab: "\t"]
        if key.keyCode == .keyboardEscape { return BackStack.shared.back() }
        guard let c = named[key.keyCode] ?? key.characters.first(where: { $0.isNumber || "-.,".contains($0) }) else { return false }
        taker.take(c)
        return true
    }

    private static func code(_ key: UIKey) -> Int64 {
        let letters = key.charactersIgnoringModifiers.lowercased().unicodeScalars
        if letters.count == 1, let letter = letters.first?.value, (97...122).contains(letter) { return Int64(letter) - 93 }
        return Int64(key.keyCode.rawValue)
    }
}

private extension UIResponder {
    @objc func tellFocus() { if isFirstResponder { KeyView.focused = self } }
}
