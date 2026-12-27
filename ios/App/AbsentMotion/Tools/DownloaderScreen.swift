import AmApp
import SwiftUI

private let cardShape = RoundedRectangle(cornerRadius: 12, style: .continuous)

struct DownloaderScreen: View {
    var app: IosAppState?
    var open: (String) -> Void = { _ in }
    let compress: (Uri) -> Void
    let close: () -> Void

    var body: some View {
        Hosted(make: { DownloaderWork(app: app) }, start: { $0.warmUp() }, stop: { $0.close() }) { work in
            DownloaderBody(work: work, open: open, compress: compress, close: close)
        }
    }
}

private struct DownloaderBody: View {
    let work: DownloaderWork
    let open: (String) -> Void
    let compress: (Uri) -> Void
    let close: () -> Void
    @State private var why: PartlySupported?
    @State private var background = UIBackgroundTaskIdentifier.invalid

    private var addOn: DownloaderAddOn { .shared }

    var body: some View {
        let running = work.running
        ToolSheet(tr(R.tools_downloader), back: { if running { work.cancel() } else { close() } }, bottom: {
            SaveBar(work: work, open: open, compress: compress)
        }, side: {
            ToolLabel(tr(R.downloader_what))
            ZStack(alignment: .top) {
                VStack(alignment: .leading, spacing: 0) {
                    ForEach(Array([R.downloader_video_audio, R.downloader_video_only, R.downloader_audio_only].enumerated()), id: \.offset) { i, name in
                        ToolChoiceRow(title: tr(name), selected: work.oneItem ? Int(work.save) == i : i == 0, enabled: !work.pictures && !running && work.oneItem) { work.saveAs(index: Int32(i)) }
                    }
                    ToolLabel(tr(R.downloader_quality))
                    QualityRow(work: work)
                }
                .opacity(work.pictures ? 0 : 1).accessibilityHidden(work.pictures)
                if work.pictures { label(tr(R.downloader_pictures_note), 15, Am.HomeInk).lineSpacing(2).wide(.leading).padding(16).background(Am.Card, in: cardShape) }
            }
            support.padding(.vertical, 20)
        }, content: {
            Color.clear.frame(height: 20)
            LinkField(work: work)
            label(work.pasteMissed ? tr(R.downloader_nothing_to_paste) : "", 13, Am.Accent).lineLimit(2).padding(.top, 6).frame(height: 42, alignment: .top).wide(.leading)
            LinkCard(work: work)
            if !addOn.ready { AddOnCard().padding(.top, 12) }
        })
        .onChange(of: addOn.ready) { _, on in if on { work.warmUp(); work.look() } }
        .onChange(of: running, initial: true) { _, on in hold(on) }
        .onDisappear { hold(false) }
        .layer(why) { site in
            AppDialog(site.site, tr(site.reason), cancel: { why = nil }) { DialogPill(tr(R.ok)) { why = nil } }
        }
    }

    private func hold(_ on: Bool) {
        UIApplication.shared.isIdleTimerDisabled = on
        if on && background == .invalid {
            background = UIApplication.shared.beginBackgroundTask(withName: "Download") { hold(false) }
        } else if !on && background != .invalid {
            UIApplication.shared.endBackgroundTask(background)
            background = .invalid
        }
    }

    private var support: some View {
        VStack(alignment: .leading, spacing: 8) {
            label(tr(R.downloader_supported) + " " + addOn.supported, 13, Am.HomeDim).lineSpacing(2)
            label(tr(R.downloader_partly), 13, Am.HomeDim)
            LazyVGrid(columns: [GridItem(.adaptive(minimum: 92), alignment: .leading)], alignment: .leading, spacing: 0) {
                ForEach(addOn.partly, id: \.site) { site in
                    Press(scale: 1, action: { why = site }) { label(site.site, 13, Am.Navy).underline().frame(minHeight: 36, alignment: .leading).contentShape(Rectangle()) }
                }
            }
        }
        .wide(.leading)
    }
}

private struct LinkField: View {
    let work: DownloaderWork
    @FocusState private var focused: Bool

    var body: some View {
        HStack(spacing: 0) {
            TextField("", text: Binding(get: { work.text }, set: { work.type(next: $0) }), prompt: label(tr(R.downloader_hint), 16, Am.HomeDim))
                .font(UiType.font(16)).foregroundStyle(Am.HomeInk).tint(Am.Accent).keyboardType(.URL).textInputAutocapitalization(.never).autocorrectionDisabled()
                .submitLabel(.done).focused($focused).disabled(work.running)
            Press(tr(R.downloader_clear), enabled: !work.text.isEmpty && !work.running, scale: 1, dim: 1, action: { work.type(next: "") }) { Icon(HomeIcons.shared.ClearCircle, 22, Am.HomeMid).box(44) }
                .opacity(work.text.isEmpty ? 0 : 1)
            PasteButton(payloadType: String.self) { found in
                focused = false
                let text = found.joined(separator: " ")
                Task { @MainActor in work.paste(copied: text) }
            }
            .labelStyle(.titleOnly).tint(Am.Navy).buttonBorderShape(.roundedRectangle(radius: 10)).disabled(work.running)
        }
        .padding(.leading, 16).padding(.trailing, 8).frame(height: 56).background(Am.Card, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
    }
}

private struct LinkCard: View {
    let work: DownloaderWork

    var body: some View {
        HStack(spacing: 12) {
            ZStack {
                if work.known { Am.HomeLine }
                if work.busy { ProgressView().tint(Am.Accent) }
                else if let image = work.picture?.picture() { Image(uiImage: image).resizable().scaledToFill() }
                else { Icon(work.known ? (work.pictures ? ExportIcons.shared.Frame : ExportIcons.shared.Video) : HomeIcons.shared.Link, 28, work.known ? Am.Navy : Am.HomeDim) }
            }
            .frame(width: 64, height: 64).clipShape(RoundedRectangle(cornerRadius: 8, style: .continuous)).accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 2) {
                if work.known { label(work.title, 16, Am.Navy, .bold).lineLimit(2) }
                label(work.status, 14, work.warns ? Am.Accent : Am.HomeMid).lineLimit(2)
            }
            .wide(.leading)
        }
        .padding(.horizontal, 12).frame(height: 88).background(Am.Card, in: cardShape).accessibilityElement(children: .combine)
    }
}

private struct AddOnCard: View {
    private var addOn: DownloaderAddOn { .shared }

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            label(tr(R.downloader_engine_title), 17, Am.Navy, .bold)
            label(tr(R.downloader_engine_about_desktop, addOn.size), 14, Am.HomeDim).lineSpacing(1.5)
            ZStack(alignment: .leading) {
                if addOn.getting >= 0 { DownloadProgress(text: tr(R.downloader_engine_getting, addOn.getting), percent: addOn.getting) }
                else { BigButton(tr(R.downloader_engine_get), icon: HomeIcons.shared.Download) { addOn.get(tell: false) } }
            }
            .frame(height: 52).padding(.top, 8)
            if addOn.problem != 0 { label(tr(addOn.problem), 14, Am.Accent).padding(.top, 4) }
        }
        .wide(.leading).padding(16).background(Am.Card, in: cardShape)
    }
}

private struct DownloadProgress: View {
    let text: String
    let percent: Int32

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            label(text, 15, Am.Navy).lineLimit(1)
            ProgressLine(value: Double(percent) / 100, color: Am.Accent).background(Am.Navy.opacity(0.12), in: Capsule()).clipShape(Capsule())
        }
    }
}

private struct QualityRow: View {
    let work: DownloaderWork

    var body: some View {
        let names = work.qualityNames
        let usable = !names.isEmpty
        let chosen = Int(work.choice)
        Menu {
            Picker("", selection: Binding(get: { chosen }, set: { work.pick(index: Int32($0)) })) {
                ForEach(Array(names.enumerated()), id: \.offset) { i, name in Text(verbatim: name).tag(i) }
            }
        } label: {
            HStack(spacing: 8) {
                if work.busy { ProgressView().tint(Am.Accent).wide(.leading) }
                else { label(usable ? names[names.indices.contains(chosen) ? chosen : 0] : tr(work.qualityHint), 16, usable ? Am.Navy : Am.HomeDim).lineLimit(1).wide(.leading) }
                Icon(HomeIcons.shared.ChevronDown, 24, Am.Navy).opacity(usable ? 1 : 0)
            }
            .padding(.horizontal, 16).frame(height: 52).background(Am.Card, in: cardShape).opacity(usable && !work.running ? 1 : 0.6)
        }
        .disabled(!usable || work.running)
    }
}

private struct SaveBar: View {
    let work: DownloaderWork
    let open: (String) -> Void
    let compress: (Uri) -> Void
    @Environment(\.addToProject) private var add

    var body: some View {
        VStack(spacing: 8) {
            ZStack(alignment: .leading) {
                if work.running { DownloadProgress(text: tr(R.downloader_downloading, work.percent), percent: work.percent) }
                else if work.finished { label(work.savedText, 14, Am.Navy).lineLimit(2) }
                else if let failed = work.failed { label(failed, 14, Am.Accent).lineLimit(2) }
            }
            .frame(height: 44, alignment: .leading).wide(.leading)
            HStack(spacing: 12) { buttons }.fixedSize(horizontal: false, vertical: true)
            label(tr(R.downloader_rights), 13, Am.HomeDim).wide(.leading)
        }
        .padding(16).background(Am.Card)
    }

    @ViewBuilder private var buttons: some View {
        if work.running {
            BigButton(tr(R.cancel), primary: false) { work.cancel() }
        } else if let add, let any = work.savedAny {
            BigButton(tr(R.tools_add_to_project), icon: HomeIcons.shared.Plus) { add([any]) }
            if let picture = work.savedPicture { BigButton(tr(R.tools_compress), icon: HomeIcons.shared.Compress, primary: false) { compress(picture) } }
        } else if let picture = work.savedPicture {
            BigButton(tr(R.downloader_new_project), icon: HomeIcons.shared.Plus) { work.doNewProject(open: open) }
            BigButton(tr(R.tools_compress), icon: HomeIcons.shared.Compress, primary: false) { compress(picture) }
        } else {
            BigButton(tr(R.downloader_download), icon: HomeIcons.shared.Download, enabled: work.canStart) { work.start() }
        }
    }
}
