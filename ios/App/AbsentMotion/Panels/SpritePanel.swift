import AmApp
import SwiftUI

struct SpriteControllerPanel: View {
    let state: EditorState
    let layer: Layer

    var body: some View {
        if layer.spriteEffectIndex < 0 { Color.clear.task { state.panel = .effects } }
        else { Hosted(make: { SpriteHost(state: state) }, stop: { $0.close() }) { host in SpriteBody(state: state, layer: layer, host: host) } }
    }
}

private enum SpriteLook {
    static let padLeast: CGFloat = 132
}

private struct SpriteBody: View {
    let state: EditorState
    let layer: Layer
    let host: SpriteHost
    @State private var advanced = false

    var body: some View {
        GeometryReader { space in
            let most = max(space.size.height - 104, SpriteLook.padLeast), pad = min(max(CGFloat(SpriteInput.shared.padHeight), 0), most)
            let full = max(pad, SpriteLook.padLeast), stick = min(full - 16, space.size.width * 0.55)
            VStack(spacing: 0) {
                TimeBar(state: state, layer: layer, recording: host.recording)
                if pad > 0 { SteerPad(layer: layer, recording: host.recording, height: full, stick: stick) { host.toggle(id: layer.id) }.frame(height: pad, alignment: .bottom).clipped() }
                SizeHandle(pad: pad, most: most)
                ScrollView(showsIndicators: false) { SpriteSetup(state: state, layer: layer, host: host, advanced: advanced) { advanced.toggle() }.frame(maxWidth: .infinity) }
            }
            .coordinateSpace(name: "spritePanel")
        }
        .background(Am.Panel)
        .onChange(of: layer.id) { host.reset() }
    }
}

private struct SizeHandle: View {
    let pad: CGFloat
    let most: CGFloat
    @State private var start: CGFloat?
    @State private var moved = false

    var body: some View {
        Capsule().fill(Am.Caption).frame(width: 36, height: 4).frame(maxWidth: .infinity).frame(height: 24).contentShape(Rectangle())
            .gesture(DragGesture(minimumDistance: 0, coordinateSpace: .named("spritePanel")).onChanged { drag in
                if start == nil { start = pad; moved = false }
                if abs(drag.translation.height) > 6 { moved = true }
                if moved, let start { SpriteInput.shared.padHeight = Float(min(max(start + drag.translation.height, 0), most)) }
            }.onEnded { _ in
                let shared = SpriteInput.shared
                if moved {
                    let now = CGFloat(shared.padHeight)
                    shared.padHeight = Float(now < SpriteLook.padLeast * 0.5 ? 0 : min(max(now, SpriteLook.padLeast), most))
                    if shared.padHeight > 0 { shared.padOpen = shared.padHeight }
                } else {
                    shared.padHeight = pad > 0 ? 0 : Float(min(max(CGFloat(shared.padOpen), SpriteLook.padLeast), most))
                }
                start = nil
            })
            .accessibilityLabel(tr(R.drag_to_adjust)).accessibilityAddTraits(.isButton)
    }
}

private struct FrameCode: View {
    let state: EditorState
    let last: Int32
    let fps: Int32

    var body: some View { label(TimelineMath.shared.timecode(frame: min(max(state.playheadFrame, 0), last), fps: fps), 13, Am.OnDark).monospacedDigit().lineLimit(1).frame(width: 68) }
}

private struct TimeBar: View {
    let state: EditorState
    let layer: Layer
    let recording: Bool

    var body: some View {
        let scene = state.scene, last = max(scene.lastFrame, 1), playing = state.playing || state.countInRemaining > 0
        HStack(spacing: 0) {
            Press(tr(playing ? R.play_pause : R.play_play), enabled: !recording, action: { state.togglePlayback() }) {
                Icon(playing ? ChromeIcons.shared.Pause : ChromeIcons.shared.Play, 22, recording ? Am.Caption : Am.OnDark).frame(width: 36, height: 36)
            }
            FrameCode(state: state, last: last, fps: scene.fps)
            PadSurface(make: { SpriteTimePad(state: state, layer: layer, recording: recording, last: last, density: $0) }) { pad in
                pad.layer = layer
                pad.recording = recording
            }
            .id("\(recording)|\(last)").frame(maxHeight: .infinity)
            label(TimelineMath.shared.timecode(frame: last, fps: scene.fps), 13, Am.Caption).monospacedDigit().lineLimit(1).frame(width: 68)
        }
        .padding(.horizontal, 6).frame(height: 40)
    }
}

private struct SteerPad: View {
    let layer: Layer
    let recording: Bool
    let height: CGFloat
    let stick: CGFloat
    let record: () -> Void

    var body: some View {
        let speeds = layer.spriteSpeeds
        HStack(spacing: 12) {
            PadSurface(make: { JoystickPad(density: $0) }) { $0.live = recording }.frame(width: stick, height: stick)
            VStack(spacing: 10) {
                Press(action: record) {
                    HStack(spacing: 10) {
                        (recording ? AnyShape(RoundedRectangle(cornerRadius: 2)) : AnyShape(Circle())).fill(recording ? Color.white : Color(argb: Int32(bitPattern: 0xFFE53935))).frame(width: 14, height: 14)
                        label(tr(recording ? R.stop : R.sprite_record), 16, recording ? .white : Am.OnAccent, .semibold).lineLimit(1)
                    }
                    .padding(.horizontal, 16).frame(maxWidth: .infinity).frame(height: 52).background(recording ? Am.Warning : Am.Accent, in: Capsule())
                }
                if speeds?.run != nil || speeds?.sprint != nil {
                    HStack(spacing: 10) {
                        if speeds?.run != nil { HoldButton(text: tr(R.sprite_run)) { SpriteInput.shared.run = $0 } }
                        if speeds?.sprint != nil { HoldButton(text: tr(R.sprite_sprint)) { SpriteInput.shared.sprint = $0 } }
                    }
                }
            }
        }
        .padding(.horizontal, 12).padding(.vertical, 8).frame(height: height)
    }
}

private struct HoldButton: View {
    let text: String
    let hold: (Bool) -> Void
    @State private var held = false

    var body: some View {
        label(text, 15, held ? Am.OnAccent : Am.OnDark, .medium).lineLimit(1).frame(maxWidth: .infinity).frame(height: 48).background(held ? Am.Accent : Am.Button, in: Capsule()).contentShape(Capsule())
            .gesture(DragGesture(minimumDistance: 0).onChanged { _ in if !held { held = true; hold(true) } }.onEnded { _ in held = false; hold(false) })
            .onDisappear { hold(false) }
            .accessibilityAddTraits(.isButton)
    }
}

private struct SpriteImageView: View {
    let frame: SpriteFrame
    @State private var picture: UIImage?
    private static let cache = NSCache<NSString, UIImage>()

    var body: some View {
        ZStack {
            if let shown = cropped(picture) { Image(uiImage: shown).resizable().interpolation(.none).scaledToFit() }
        }
        .task(id: frame.uri) {
            if let known = Self.cache.object(forKey: frame.uri as NSString) { picture = known; return }
            if let made = try? await PanelHostsKt.spritePicture(uri: frame.uri, side: 256) { Self.cache.setObject(made, forKey: frame.uri as NSString); if !Task.isCancelled { picture = made } }
        }
    }

    private func cropped(_ image: UIImage?) -> UIImage? {
        guard let image, let crop = frame.crop, let cg = image.cgImage else { return image }
        let iw = cg.width, ih = cg.height
        let sx = min(max(Int((crop.left * Float(iw)).rounded()), 0), iw - 1), sy = min(max(Int((crop.top * Float(ih)).rounded()), 0), ih - 1)
        let sw = min(max(Int(((crop.right - crop.left) * Float(iw)).rounded()), 1), iw - sx), sh = min(max(Int(((crop.bottom - crop.top) * Float(ih)).rounded()), 1), ih - sy)
        return cg.cropping(to: CGRect(x: sx, y: sy, width: sw, height: sh)).map { UIImage(cgImage: $0) }
    }
}

private struct SpriteSetup: View {
    let state: EditorState
    let layer: Layer
    let host: SpriteHost
    let advanced: Bool
    let toggle: () -> Void
    @State private var chosenId = ""
    @State private var frameAt = -1
    @State private var renaming = false
    @State private var sheet: MediaDeclaration?

    private var defaults: [SpriteState] {
        SpriteControllerKt.defaultSpriteStates(initialUri: layer.mediaFill?.uri, idle: tr(R.sprite_state_idle), down: tr(R.sprite_state_down), up: tr(R.sprite_state_up), left: tr(R.sprite_state_left), right: tr(R.sprite_state_right))
    }

    var body: some View {
        if !layer.canSpriteControl {
            label(tr(R.sprite_needs_picture), 14, Am.Caption).padding(.horizontal, 16).padding(.vertical, 12).wide(.leading)
        } else {
            content(layer.spriteStates.isEmpty ? defaults : layer.spriteStates)
        }
    }

    private func edit(_ change: @escaping ([SpriteState]) -> [SpriteState]) {
        let fallback = defaults
        state.edit { $0.withSpriteStates(states: change($0.spriteStates.isEmpty ? fallback : $0.spriteStates)) }
    }

    private func editChosen(_ id: String, _ change: @escaping (SpriteState) -> SpriteState) { edit { $0.map { $0.id == id ? change($0) : $0 } } }

    private func content(_ states: [SpriteState]) -> some View {
        let chosen = states.first { $0.id == chosenId } ?? states[0]
        return VStack(spacing: 0) {
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) { ForEach(states, id: \.id) { st in StateTile(st: st, selected: st.id == chosen.id) { chosenId = st.id; frameAt = -1 } } }.padding(.horizontal, 12).padding(.vertical, 4)
            }
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    ForEach(Array(chosen.frames.enumerated()), id: \.offset) { i, frame in
                        let picked = i == frameAt
                        Press(action: { frameAt = picked ? -1 : i }) {
                            ZStack(alignment: .bottomTrailing) {
                                SpriteImageView(frame: frame).padding(5)
                                label("\(i + 1)", 11, .white).padding(.horizontal, 4).background(Color.black.opacity(0.6), in: RoundedRectangle(cornerRadius: 4)).padding(3)
                            }
                            .frame(width: 56, height: 56).background(Am.PanelInset, in: RoundedRectangle(cornerRadius: 8, style: .continuous))
                            .overlay { RoundedRectangle(cornerRadius: 8, style: .continuous).strokeBorder(picked ? Am.Accent : Am.Button, lineWidth: picked ? 2 : 1) }
                        }.accessibilityAddTraits(picked ? .isSelected : [])
                    }
                }
                .padding(.horizontal, 12).padding(.vertical, 8)
            }
            if chosen.frames.indices.contains(frameAt) { frameTools(chosen) }
            HStack(spacing: 10) {
                AccentPill(tr(R.sprite_add_frames), wide: true) { host.pickFrames(layerId: layer.id, target: chosen.id, defaults: defaults) }
                AccentPill(tr(R.sprite_slice_sheet), primary: false, wide: true) { host.pickSheet { sheet = $0 } }
            }
            .padding(.horizontal, 12).padding(.vertical, 8)
            AdvancedBar(open: advanced, action: toggle)
            if advanced { advancedRows(states, chosen) }
        }
        .onAppear { if chosenId.isEmpty { chosenId = states[0].id } }
        .onChange(of: layer.id) { chosenId = states[0].id; frameAt = -1 }
        .layer(renaming) { NamePrompt(title: tr(R.sprite_rename_state), start: chosen.name, editor: true, close: { renaming = false }) { name in
            renaming = false
            let trimmed = name.trimmingCharacters(in: .whitespacesAndNewlines)
            if !trimmed.isEmpty { editChosen(chosen.id) { $0.doCopy(id: $0.id, name: trimmed, trigger: $0.trigger, fps: $0.fps, loop: $0.loop, flipX: $0.flipX, frames: $0.frames) } }
        } }
        .layer(sheet) { media in SheetDialog(media: media, close: { sheet = nil }) { frames in
            sheet = nil
            host.addSheet(media: media, layerId: layer.id, target: chosen.id, defaults: defaults, frames: frames)
        } }
    }

    private func frameTools(_ chosen: SpriteState) -> some View {
        func replace(_ frames: [SpriteFrame]) { editChosen(chosen.id) { $0.doCopy(id: $0.id, name: $0.name, trigger: $0.trigger, fps: $0.fps, loop: $0.loop, flipX: $0.flipX, frames: frames) } }
        let at = frameAt, frames = chosen.frames
        return HStack(spacing: 8) {
            SpriteChip(text: "\u{2190}", enabled: at > 0) { var next = frames; next.insert(next.remove(at: at), at: at - 1); replace(next); frameAt = at - 1 }
            SpriteChip(text: "\u{2192}", enabled: at < frames.count - 1) { var next = frames; next.insert(next.remove(at: at), at: at + 1); replace(next); frameAt = at + 1 }
            SpriteChip(text: "+1", enabled: true) { var next = frames; next.insert(next[at], at: at + 1); replace(next); frameAt = at + 1 }
            SpriteChip(text: "\u{D7}", enabled: true) { var next = frames; next.remove(at: at); replace(next); frameAt = -1 }
        }
        .padding(.horizontal, 12)
    }

    private func advancedRows(_ states: [SpriteState], _ chosen: SpriteState) -> some View {
        let fpsLabel = tr(R.sprite_fps), forced = layer.spriteOverrideAt(timeMs: Double(state.sampleMs))
        let triggers: [(SpriteTrigger, Int32)] = [(.idle, R.sprite_state_idle), (.up, R.sprite_trigger_up), (.down, R.sprite_trigger_down), (.left, R.sprite_trigger_left), (.right, R.sprite_trigger_right), (.none, R.sprite_trigger_none)]
        func fps(_ next: Float) { editChosen(chosen.id) { $0.doCopy(id: $0.id, name: $0.name, trigger: $0.trigger, fps: next, loop: $0.loop, flipX: $0.flipX, frames: $0.frames) } }
        let ask = { state.askNumber(label: fpsLabel, value: chosen.fps, unit: fpsLabel, min: 0.5, max: 60, confirm: false) { fps(min(max($0.floatValue, 0.5), 60)) } }
        return VStack(alignment: .leading, spacing: 4) {
            SettingRow(text: fpsLabel) {
                SpriteChip(text: "\u{2212}", enabled: chosen.fps > 1) { fps(max(chosen.fps - 1, 1)) }.frame(width: 48)
                label(chosen.fps.truncatingRemainder(dividingBy: 1) == 0 ? String(format: "%.0f", chosen.fps) : String(format: "%.1f", chosen.fps), 15, Am.OnDark).frame(width: 56).padding(.vertical, 12).contentShape(Rectangle())
                    .onTapGesture(perform: ask).spoken(fpsLabel, PanelPartsKt.formatPlain(value: chosen.fps), action: ask)
                SpriteChip(text: "+", enabled: chosen.fps < 60) { fps(min(chosen.fps + 1, 60)) }.frame(width: 48)
            }
            SettingRow(text: tr(R.sprite_loop)) { ThinSwitch(chosen.loop, name: tr(R.sprite_loop)) { on in editChosen(chosen.id) { $0.doCopy(id: $0.id, name: $0.name, trigger: $0.trigger, fps: $0.fps, loop: on, flipX: $0.flipX, frames: $0.frames) } } }
            SettingRow(text: tr(R.sprite_flip_h)) { ThinSwitch(chosen.flipX, name: tr(R.sprite_flip_h)) { on in editChosen(chosen.id) { $0.doCopy(id: $0.id, name: $0.name, trigger: $0.trigger, fps: $0.fps, loop: $0.loop, flipX: on, frames: $0.frames) } } }
            label(tr(R.sprite_trigger), 13, Am.Caption).padding(.top, 6)
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    ForEach(triggers, id: \.1) { trigger, name in
                        SpriteChoice(text: tr(name), on: chosen.trigger == trigger) { editChosen(chosen.id) { $0.doCopy(id: $0.id, name: $0.name, trigger: trigger, fps: $0.fps, loop: $0.loop, flipX: $0.flipX, frames: $0.frames) } }
                    }
                }
            }
            HStack(spacing: 8) {
                SpriteChip(text: tr(R.rename), enabled: true) { renaming = true }.frame(maxWidth: .infinity)
                SpriteChip(text: tr(R.delete), enabled: states.count > 1) {
                    let gone = chosen.id, position = states.firstIndex { $0.id == gone } ?? 0, fallback = defaults
                    state.edit { $0.spriteStates.isEmpty ? $0.withSpriteStates(states: fallback.filter { $0.id != gone }) : $0.withoutSpriteState(position: Int32(position)) }
                    chosenId = states.first { $0.id != gone }?.id ?? ""
                }
                .frame(maxWidth: .infinity)
                SpriteChip(text: tr(R.sprite_add_state), enabled: true) {
                    let made = SpriteState(id: "state_\(Int(Date().timeIntervalSince1970 * 1000) % 100000)_\(states.count + 1)", name: "\(tr(R.sprite_state_action)) \(states.count + 1)", trigger: .none, fps: 8, loop: true, flipX: false, frames: [])
                    edit { $0 + [made] }
                    chosenId = made.id
                }
                .frame(maxWidth: .infinity)
            }
            .padding(.top, 8)
            label(tr(R.sprite_override_label), 13, Am.Caption).padding(.top, 10)
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    SpriteChoice(text: tr(R.sprite_auto), on: forced <= 0) { state.edit { $0.withSpriteOverride(index: 0) } }
                    ForEach(Array(states.enumerated()), id: \.offset) { i, st in SpriteChoice(text: st.name, on: forced == Int32(i + 1)) { state.edit { $0.withSpriteOverride(index: Int32(i + 1)) } } }
                }
            }
            .padding(.bottom, 10)
        }
        .padding(.horizontal, 12).padding(.vertical, 6)
    }
}

private struct AdvancedBar: View {
    let open: Bool
    let action: () -> Void
    @Environment(\.rail) private var rail

    var body: some View {
        VStack(spacing: 0) {
            Color(argb: 0x40000000).frame(height: 1)
            Press(action: action) {
                HStack(spacing: 8) {
                    Icon(open ? EffectIcons.shared.Expanded : EffectIcons.shared.Expand, rail ? 20 : 18, Am.OnDark)
                    label(tr(R.shape_param_advanced), rail ? 15 : 14, Am.OnDark).lineLimit(1).wide(.leading)
                }
                .padding(.horizontal, rail ? 12 : 8).frame(height: rail ? 44 : 37).background(Color(argb: 0x1F000000))
            }
            .accessibilityAddTraits(.isButton).accessibilityValue(open ? "1" : "0")
        }
    }
}

private struct StateTile: View {
    let st: SpriteState
    let selected: Bool
    let action: () -> Void

    var body: some View {
        Press(action: action) {
            VStack(spacing: 4) {
                ZStack {
                    if let first = st.frames.first { SpriteImageView(frame: first).padding(4) } else { label("+", 22, Am.Caption) }
                }
                .frame(width: 52, height: 52).background(Am.PanelInset, in: RoundedRectangle(cornerRadius: 8, style: .continuous))
                label(st.name, 13, selected ? Am.Accent : Am.OnDark, .medium).lineLimit(1).truncationMode(.tail)
            }
            .padding(6).frame(width: 86).background(selected ? Am.Field : Am.Button, in: RoundedRectangle(cornerRadius: 10, style: .continuous))
            .overlay { if selected { RoundedRectangle(cornerRadius: 10, style: .continuous).strokeBorder(Am.Accent, lineWidth: 2) } }
        }
    }
}

private struct SettingRow<Content: View>: View {
    let text: String
    @ViewBuilder let content: () -> Content

    var body: some View {
        HStack(spacing: 0) {
            label(text, 15, Am.OnDark).lineLimit(1).truncationMode(.tail).wide(.leading)
            content()
        }
        .frame(height: 48)
    }
}

private struct SpriteChip: View {
    let text: String
    let enabled: Bool
    let action: () -> Void

    var body: some View {
        Press(enabled: enabled, action: action) { label(text, 15, enabled ? Am.OnDark : Am.Caption, .medium).lineLimit(1).truncationMode(.tail).padding(.horizontal, 8).frame(maxWidth: .infinity).frame(height: 44).background(Am.Button, in: RoundedRectangle(cornerRadius: 8, style: .continuous)) }
    }
}

private struct SpriteChoice: View {
    let text: String
    let on: Bool
    let action: () -> Void

    var body: some View {
        Press(action: action) {
            label(text, 14, on ? Am.Accent : Am.OnDark).lineLimit(1).padding(.horizontal, 14).frame(height: 40).background(on ? Am.Field : Am.Button, in: Capsule())
                .overlay { if on { Capsule().strokeBorder(Am.Accent, lineWidth: 1.5) } }
        }
    }
}

private struct SheetDialog: View {
    let media: MediaDeclaration
    let close: () -> Void
    let add: ([SpriteFrame]) -> Void
    @State private var picture: UIImage?
    @State private var cols = 4
    @State private var rows = 4
    @State private var picked: [[Int]] = []
    @State private var canvas = CGSize.zero

    var body: some View {
        AppDialog(cancel: close, title: { Text(verbatim: tr(R.sprite_slice_sheet)) }, content: {
            VStack(alignment: .leading, spacing: 12) {
                label(tr(R.sprite_sheet_hint), 14, Am.HomeDim)
                HStack(spacing: 10) {
                    Stepper(text: tr(R.sprite_sheet_cols), value: cols) { cols = min(max($0, 1), 32); picked.removeAll { $0[0] >= cols } }
                    Stepper(text: tr(R.sprite_sheet_rows), value: rows) { rows = min(max($0, 1), 32); picked.removeAll { $0[1] >= rows } }
                }
                if let picture {
                    let ratio = min(max(picture.size.width / max(picture.size.height, 1), 0.4), 2.5)
                    Canvas { c, size in
                        c.draw(Image(uiImage: picture).interpolation(.none), in: CGRect(origin: .zero, size: size))
                        let cw = size.width / CGFloat(cols), ch = size.height / CGFloat(rows)
                        for k in 1..<max(cols, 1) { c.stroke(Path { $0.move(to: CGPoint(x: CGFloat(k) * cw, y: 0)); $0.addLine(to: CGPoint(x: CGFloat(k) * cw, y: size.height)) }, with: .color(.white.opacity(0.45)), lineWidth: 1) }
                        for k in 1..<max(rows, 1) { c.stroke(Path { $0.move(to: CGPoint(x: 0, y: CGFloat(k) * ch)); $0.addLine(to: CGPoint(x: size.width, y: CGFloat(k) * ch)) }, with: .color(.white.opacity(0.45)), lineWidth: 1) }
                        for cell in picked {
                            let rect = CGRect(x: CGFloat(cell[0]) * cw, y: CGFloat(cell[1]) * ch, width: cw, height: ch)
                            c.fill(Path(rect), with: .color(Am.Accent.opacity(0.28)))
                            c.stroke(Path(rect), with: .color(Am.Accent), lineWidth: 2.5)
                        }
                    }
                    .aspectRatio(ratio, contentMode: .fit).background(Am.Well).clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                    .onGeometryChange(for: CGSize.self) { $0.size } action: { canvas = $0 }
                    .gesture(SpatialTapGesture().onEnded { tapCell($0.location) })
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 8) {
                            ForEach(0..<rows, id: \.self) { r in SpriteChoice(text: tr(R.sprite_sheet_row, "\(r + 1)"), on: false) { picked = (0..<cols).map { [$0, r] } } }
                        }
                    }
                }
            }
        }, buttons: {
            DialogPill(tr(R.sprite_sheet_clear), primary: false, enabled: !picked.isEmpty) { picked = [] }
            DialogPill(tr(R.cancel), primary: false, action: close)
            DialogPill(tr(R.sprite_sheet_add, "\(picked.count)"), enabled: !picked.isEmpty) {
                add(SpriteControllerKt.sheetFrames(uri: media.uri, cols: Int32(cols), rows: Int32(rows), cells: picked.map { KotlinPair(first: KotlinInt(int: Int32($0[0])), second: KotlinInt(int: Int32($0[1]))) }))
            }
        })
        .task { picture = try? await PanelHostsKt.spritePicture(uri: media.uri, side: 1024) }
    }

    private func tapCell(_ at: CGPoint) {
        guard canvas.width > 0, canvas.height > 0 else { return }
        let cell = [min(max(Int(at.x / canvas.width * CGFloat(cols)), 0), cols - 1), min(max(Int(at.y / canvas.height * CGFloat(rows)), 0), rows - 1)]
        if let found = picked.firstIndex(of: cell) { picked.remove(at: found) } else { picked.append(cell) }
    }
}

private struct Stepper: View {
    let text: String
    let value: Int
    let change: (Int) -> Void

    var body: some View {
        VStack(spacing: 4) {
            label(text, 13, Am.HomeDim).lineLimit(1)
            HStack(spacing: 6) {
                SpriteChip(text: "\u{2212}", enabled: value > 1) { change(value - 1) }.frame(width: 44)
                label("\(value)", 15, Am.HomeInk, .semibold).frame(width: 28)
                SpriteChip(text: "+", enabled: value < 32) { change(value + 1) }.frame(width: 44)
            }
        }
        .padding(8).frame(maxWidth: .infinity).background(Am.Well, in: RoundedRectangle(cornerRadius: 8, style: .continuous))
    }
}
