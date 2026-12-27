import AmApp
import SwiftUI

struct ExtractAudioScreen: View {
    var initial: Uri?
    let close: () -> Void

    var body: some View {
        ToolHolder { work in
            VideoPicker(initial: initial, onNew: { work.cancel(); work.reset() }) { pick in ExtractBody(work: work, pick: pick, close: close) }
        }
    }
}

private struct ExtractBody: View {
    let work: ToolWork
    let pick: VideoPick
    let close: () -> Void
    @State private var choice = ToolScreensHostKt.defaultExtract()
    @State private var tracks: [SoundTrack] = []
    @State private var chosen = 0

    var body: some View {
        let picked = pick.picked
        let source = picked?.source
        let hasSound = source?.audio == true
        let wanted = chosen < tracks.count ? [tracks[chosen]] : tracks
        let jobs = source.map { ToolPlansKt.planTracks(src: $0, choice: choice, tracks: wanted) } ?? []
        let canCopy = source.map { ToolPlansKt.canCopySound(src: $0, choice: choice, tracks: wanted) } ?? false
        let sounds = CompressPlanKt.SoundKbps.map(\.int32Value)
        let kbps = canCopy ? [0] + sounds : sounds
        let shownKbps = choice.kbps > 0 || canCopy ? choice.kbps : ToolPlansKt.FALLBACK_SOUND_KBPS
        let length = ToolPlansKt.clockWhole(us: source?.durationUs ?? 0)
        let running = work.running
        let hint: String? = {
            if picked == nil { return tr(R.tools_choose_first) }
            if !hasSound { return tr(R.tools_no_sound) }
            if let source, !jobs.isEmpty { return tr(R.tools_extract_estimate, shownBytes(jobs.reduce(0) { $0 + ToolPlansKt.estimateAudio(job: $1, durationUs: source.durationUs) }), length) }
            return nil
        }()
        let done = work.step as? ToolStepDone
        ToolSheet(tr(R.tools_extract), back: { if running { work.cancel() } else { close() } }, bottom: {
            ToolBar(work: work, hint: hint, warn: picked != nil && !hasSound, doneText: done.map { facts($0, length) } ?? "", running: R.tools_extracting, startLabel: tr(R.tools_extract_start), startIcon: HomeIcons.shared.Audio, canStart: !jobs.isEmpty) {
                if let picked { ToolScreensHostKt.startExtract(work: work, media: picked, jobs: jobs) }
            }
        }, side: {
            ToolLabel(tr(R.compress_format))
            Chips(["M4A", "MP3"], choice.mp3 ? 1 : 0, enabled: !running) { i in
                work.change { choice = choice.doCopy(mp3: i == 1, kbps: i == 1 && choice.kbps <= 0 ? sounds[1] : choice.kbps) }
            }
            ToolLabel(tr(R.compress_quality))
            Chips(kbps.map { tr($0 == 0 ? R.compress_original : $0 == sounds[0] ? R.compress_quality_small : $0 == sounds[1] ? R.compress_quality_good : R.compress_quality_best) }, kbps.firstIndex(of: shownKbps) ?? 0, enabled: !running) { i in
                work.change { choice = choice.doCopy(mp3: choice.mp3, kbps: kbps[i]) }
            }
            if !tracks.isEmpty {
                ToolLabel(tr(R.tools_sound_track))
                Chips(tracks.map { $0.title(context: Droid.context) } + [tr(R.midi_all_tracks)], chosen, enabled: !running) { i in work.change { chosen = i } }
            }
            Color.clear.frame(height: 24)
        }, content: {
            Color.clear.frame(height: 20)
            PickCard(picked: picked, unreadable: pick.problem != nil, enabled: !running, pick: R.tools_choose_video, problem: pick.problem?.int32Value ?? R.compress_unreadable) { _ = pick.launch() }
            if let done { SoundResult(result: done.result, length: length) }
        })
        .task(id: picked?.uri.description()) {
            choice = ExtractChoice(mp3: false, kbps: source?.audioAac == true ? 0 : sounds[1])
            tracks = []
            chosen = 0
            guard let picked, let found = try? await SoundTracksKt.soundTracks(context: Droid.context, uri: picked.uri.description()), !Task.isCancelled, found.count > 1 else { return }
            tracks = found
            chosen = found.firstIndex { $0.known } ?? 0
        }
    }

    private func facts(_ done: ToolStepDone, _ length: String) -> String {
        let unread = tracks.filter { track in done.result.unread.contains { $0.int32Value == track.index } }.map { $0.title(context: Droid.context) }.joined(separator: ", ")
        let text = tr(R.tools_done_facts, shownBytes(done.bytes), length)
        return unread.isEmpty ? text : text + "\n" + tr(R.sound_track_unread, unread)
    }
}
