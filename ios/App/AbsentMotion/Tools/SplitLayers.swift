import AmApp
import SwiftUI

private let tileShape = RoundedRectangle(cornerRadius: 12, style: .continuous)
private let buttonShape = RoundedRectangle(cornerRadius: 10, style: .continuous)

struct SplitLayersHost: View {
    let state: EditorState
    let id: Int64

    var body: some View {
        if LongJobsHostKt.splitSource(state: state, id: id) != nil {
            SplitLayersContent(make: { SplitJob.companion.forLayer(state: state, id: id) { state.splitLayer = nil } }).id(id)
        } else {
            Color.clear.onAppear { state.splitLayer = nil }
        }
    }
}

struct SplitLayersScreen: View {
    var state: EditorState?
    let close: () -> Void

    var body: some View {
        SplitLayersContent(make: { SplitJob(editor: state, origin: nil, resetAdd: true, close: close) })
    }
}

private struct SplitLayersContent: View {
    let make: () -> SplitJob

    var body: some View {
        Hosted(make: make, start: { $0.start() }, stop: { $0.stop() }) { job in SplitSheet(job: job) }
    }
}

private struct SplitSheet: View {
    let job: SplitJob

    var body: some View {
        ToolSheet(tr(R.split_layers_title), scrollable: job.editSession == nil, back: job.back, bottom: { bottom }) {
            if let session = job.editSession {
                SplitPartEditor(job: job, session: session)
            } else {
                Color.clear.frame(height: 16)
                label(tr(R.split_layers_about), 15, Am.HomeDim).lineSpacing(2.1).wide(.leading)
                Color.clear.frame(height: 12)
                if !job.modelReady {
                    SplitModelCard(job: job)
                    Color.clear.frame(height: 12)
                }
                if job.origin == nil {
                    PickCard(picked: job.picked, unreadable: job.unreadable, enabled: job.modelReady && !job.running && !job.adding && !job.openingEdit, pick: R.split_pick, action: job.pickPicture)
                }
                if job.source != nil, let result = job.done { SplitPartsView(job: job, result: result) }
                Color.clear.frame(height: 24)
            }
        }
    }

    private var bottom: some View {
        VStack(spacing: 0) {
            if job.editSession != nil {
                HStack(spacing: 12) {
                    BigButton(tr(R.cancel), primary: false, enabled: !job.committingEdit, action: job.cancelEdit)
                    BigButton(tr(R.done), enabled: !job.committingEdit, action: job.commitEdit)
                }
                .fixedSize(horizontal: false, vertical: true)
            } else if job.running {
                label(tr(R.split_running, Int(job.percent)), 15, Am.Navy).lineLimit(1).wide(.leading)
                ProgressLine(value: Double(job.percent) / 100).background(Am.Navy.opacity(0.12), in: Capsule()).clipShape(Capsule()).padding(.top, 10).padding(.bottom, 12)
                BigButton(tr(R.cancel), primary: false, action: job.cancelRun)
            } else if job.done != nil {
                HStack(spacing: 12) {
                    BigButton(tr(R.split_try_again), primary: false, enabled: !job.adding && !job.openingEdit, action: job.again)
                    BigButton(tr(job.savedAll ? R.split_add_all : R.split_save_all, job.kept.count), icon: HomeIcons.shared.Plus, enabled: !job.kept.isEmpty && !job.adding && !job.openingEdit, action: job.addAll)
                }
                .fixedSize(horizontal: false, vertical: true)
            } else {
                if job.kind == 3 { label(job.failure, 15, Am.Accent).lineLimit(3).wide(.leading).padding(.bottom, 10) }
                BigButton(tr(R.start), enabled: job.modelReady && job.source != nil, action: job.begin)
            }
        }
        .padding(16).background(Am.Card)
    }
}

private struct SplitModelCard: View {
    let job: SplitJob

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            label(tr(R.ai_model_split), 17, Am.Navy, .bold)
            Color.clear.frame(height: 4)
            label(tr(R.ai_download_once, ExportOptionsKt.formatBytes(bytes: job.modelBytes)), 14, Am.HomeDim).lineSpacing(1.3)
            Color.clear.frame(height: 12)
            if job.modelKind == 2 {
                HStack {
                    label(tr(R.downloader_engine_getting, Int(job.modelPercent)), 15, Am.Navy).lineLimit(1)
                    Spacer(minLength: 0)
                    Press(scale: 1, action: job.cancelInstall) { label(tr(R.cancel), 13, Am.Accent, .bold).padding(.horizontal, 8).padding(.vertical, 4) }
                }
                ProgressLine(value: Double(job.modelPercent) / 100).background(Am.Navy.opacity(0.12), in: Capsule()).clipShape(Capsule()).padding(.top, 10)
            } else {
                BigButton(tr(R.downloader_engine_get), icon: HomeIcons.shared.Download, action: job.installModel)
            }
            if job.modelKind == 3 { label(job.modelFailure, 14, Am.Accent).lineSpacing(0.3).padding(.top, 8) }
        }
        .padding(16).wide(.leading).background(Am.Card, in: tileShape)
    }
}

private struct SplitPartsView: View {
    let job: SplitJob
    let result: SplitResult
    @Environment(\.displayScale) private var scale
    @State private var image: UIImage?
    @State private var touched: Int?

    private var shown: Int? { job.shown?.intValue }
    private var parts: [SplitPart] { result.parts }

    var body: some View {
        if let preview = job.preview {
            heading
            canvas(preview)
            Color.clear.frame(height: 12)
        }
        tiles
    }

    private var heading: some View {
        let selected = shown.flatMap { parts.indices.contains($0) ? parts[$0] : nil }
        let all = tr(R.split_show_all)
        return HStack(spacing: 8) {
            label(selected?.name ?? all, 17, Am.Navy, .bold).lineLimit(1).wide(.leading).id(selected?.name ?? all).transition(.opacity)
            if selected != nil {
                Press(all, scale: 1, action: { job.select(index: nil) }) {
                    label(all, 12, Am.Navy, .medium).lineLimit(1).padding(.horizontal, 10).padding(.vertical, 4)
                        .background(Am.Card, in: Capsule()).overlay { Capsule().strokeBorder(Am.HomeLine, lineWidth: 1) }
                }
            } else {
                label(tr(R.split_tap_part), 13, Am.HomeDim).lineLimit(1)
            }
        }
        .animation(.fast, value: selected?.name)
        .padding(.top, 16).padding(.bottom, 8)
    }

    private func canvas(_ preview: SplitPreview) -> some View {
        let ratio = CGFloat(preview.width) / CGFloat(max(preview.height, 1))
        let name = shown.flatMap { parts.indices.contains($0) ? parts[$0].name : nil } ?? tr(R.split_show_all)
        return GeometryReader { space in
            let width = min(space.size.width, 500 * ratio)
            ZStack {
                Drawing { [scale] in $0.drawSplitChecker(c: Float(8 * scale), light: AmApp.Am.shared.homeIsLight) }
                if let image { Image(uiImage: image).resizable().interpolation(.none).transition(.opacity) }
            }
            .frame(width: width, height: width / ratio).clipShape(tileShape).overlay { tileShape.strokeBorder(Am.HomeLine, lineWidth: 1) }
            .contentShape(tileShape)
            .gesture(SpatialTapGesture().onEnded { tap in
                let picked = preview.partAt(u: Float(tap.location.x / width), v: Float(tap.location.y / (width / ratio)))?.intValue
                job.select(index: (picked == nil || picked == shown) ? nil : picked.map { KotlinInt(value: Int32($0)) })
            })
            .touchSpot { spot in touched = preview.partAt(u: Float(spot.x / width), v: Float(spot.y / (width / ratio)))?.intValue }
            .contextMenu { editItem }
            .accessibilityElement(children: .ignore).accessibilityLabel(name)
            .frame(maxWidth: .infinity)
        }
        .frame(height: min(Room.size.width - 32, 500 * ratio) / ratio)
        .animation(.fast, value: job.displaySerial)
        .onChange(of: job.displaySerial, initial: true) { image = job.displayed?.picture() }
    }

    @ViewBuilder private var editItem: some View {
        if job.canEdit {
            MenuItem(tr(R.history_edit), icon: HomeIcons.shared.Pencil) { if let part = touched, parts.indices.contains(part) { job.startEdit(part: Int32(part)) } }
        }
    }

    private func tile(_ i: Int) -> some View {
        let part = parts[i]
        let kept = job.keep.contains(KotlinInt(value: Int32(i)))
        let edit: (() -> Void)? = job.canEdit ? { job.startEdit(part: Int32(i)) } : nil
        return PartTile(name: part.name, thumb: part.thumb, selected: shown == i, kept: kept, onKeep: { job.toggleKeep(i: Int32(i)) }, onEdit: edit) {
            job.select(index: shown == i ? nil : KotlinInt(value: Int32(i)))
        }
    }

    private var tiles: some View {
        ScrollViewReader { proxy in
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 10) {
                    PartTile(name: tr(R.split_show_all), thumb: nil, selected: shown == nil, kept: nil, onKeep: {}, onEdit: nil) { job.select(index: nil) }.id(-1)
                    ForEach(parts.indices, id: \.self) { i in tile(i).id(i) }
                }
                .padding(.vertical, 12).padding(.trailing, 11)
            }
            .padding(.vertical, -12)
            .onChange(of: shown) { _, target in
                if let target, parts.indices.contains(target) { withAnimation(.easeOut(duration: 0.25)) { proxy.scrollTo(target, anchor: .center) } }
            }
        }
    }
}

private struct PartTile: View {
    let name: String
    let thumb: Bitmap?
    let selected: Bool
    let kept: Bool?
    let onKeep: () -> Void
    let onEdit: (() -> Void)?
    let select: () -> Void
    @State private var image: UIImage?

    var body: some View {
        VStack(spacing: 4) {
            ZStack(alignment: .topTrailing) {
                Press(scale: 0.96, action: select) {
                    ZStack {
                        if let image { Image(uiImage: image).resizable().scaledToFit().frame(maxHeight: 68).padding(8) } else { Icon(HomeIcons.shared.Select, 28, Am.Navy) }
                    }
                    .frame(width: 84, height: 84).background(Am.Card, in: tileShape)
                    .overlay { tileShape.strokeBorder(selected ? Am.Accent : Am.HomeLine, lineWidth: selected ? 2 : 1) }
                }
                .contextMenu { if let onEdit { MenuItem(tr(R.history_edit), icon: HomeIcons.shared.Pencil, action: onEdit) } }
                .accessibilityLabel(name).accessibilityAddTraits(selected ? .isSelected : [])
                if let kept {
                    Press(tr(R.split_keep, name), scale: 1, action: onKeep) {
                        ZStack {
                            Circle().fill(kept ? Am.Accent : Am.Card)
                            Circle().strokeBorder(kept ? Am.Accent : Am.HomeMid, lineWidth: 1.5)
                            if kept { Icon(PanelIcons.shared.Check, 16, Am.OnAccent) }
                        }
                        .frame(width: 26, height: 26).box(48)
                    }
                    .offset(x: 11, y: -11).accessibilityAddTraits(kept ? .isSelected : [])
                }
            }
            .frame(width: 84, height: 84)
            label(name, 13, Am.Navy).lineLimit(1).accessibilityHidden(true)
        }
        .frame(width: 84)
        .task(id: thumb.map { ObjectIdentifier($0) }) { image = thumb?.picture() }
    }
}

private struct SplitPartEditor: View {
    let job: SplitJob
    let session: SplitEditSession
    @State private var view: SplitEditView

    init(job: SplitJob, session: SplitEditSession) {
        self.job = job
        self.session = session
        _view = State(initialValue: LongJobsHostKt.splitEditView(session: session))
    }

    var body: some View {
        let tick = view.editTick
        let part = session.result?.parts[Int(session.partIndex)]
        let tints = job.partTints
        let tint = Color(argb: Int32(truncatingIfNeeded: tints[Int(session.partIndex) % tints.count].intValue))
        VStack(spacing: 0) {
            HStack(spacing: 0) {
                Circle().fill(tint).frame(width: 12, height: 12)
                label(part?.name ?? "", 17, Am.Navy, .bold).lineLimit(1).wide(.leading).padding(.leading, 8)
                EditorIconButton(icon: ChromeIcons.shared.Undo, name: tr(R.draw_undo), enabled: session.canUndo && tick >= 0) { if session.undo() { view.editTick += 1 } }
                Color.clear.frame(width: 4, height: 1)
                EditorIconButton(icon: ChromeIcons.shared.Redo, name: tr(R.draw_redo), enabled: session.canRedo && tick >= 0) { if session.redo() { view.editTick += 1 } }
            }
            .padding(.vertical, 8)
            PadSurface(make: { SplitEditPad(view: view, density: $0) }) { pad in
                pad.view.addMode = job.editAddMode
                pad.view.brushSize = job.editBrushSize
            }
            .fill().clipShape(tileShape).overlay { tileShape.strokeBorder(Am.HomeLine, lineWidth: 1) }
            Color.clear.frame(height: 10)
            HStack(spacing: 10) {
                ModePill(text: tr(R.palette_add), selected: job.editAddMode) { job.editAddMode = true }
                ModePill(text: tr(R.draw_erase), selected: !job.editAddMode) { job.editAddMode = false }
            }
            HStack(spacing: 10) {
                Icon(DrawingIcons.shared.SizeDot, 20, Am.Navy).accessibilityHidden(true)
                ThinSlider(job.editBrushSize, range: 0.015...0.16, tint: Am.Accent, track: Am.HomeLine) { job.editBrushSize = $0 }.accessibilityLabel(tr(R.panel_size))
            }
            .padding(.top, 8).padding(.bottom, 6)
        }
    }
}

private struct EditorIconButton: View {
    let icon: ImageVector
    let name: String
    let enabled: Bool
    let action: () -> Void

    var body: some View {
        Press(name, enabled: enabled, scale: 0.94, dim: 0.38, action: action) {
            Icon(icon, 20, Am.Navy).box(38).background(Am.Card, in: buttonShape).overlay { buttonShape.strokeBorder(Am.HomeLine, lineWidth: 1) }
        }
    }
}

private struct ModePill: View {
    let text: String
    let selected: Bool
    let action: () -> Void

    var body: some View {
        Press(scale: 0.97, action: action) {
            label(text, 14, selected ? Am.OnAccent : Am.Navy, .semibold).lineLimit(1).wide().frame(height: 38)
                .background(selected ? Am.Accent : Am.Card, in: buttonShape).overlay { buttonShape.strokeBorder(selected ? Am.Accent : Am.HomeLine, lineWidth: 1) }
        }
        .accessibilityAddTraits(selected ? .isSelected : [])
    }
}
