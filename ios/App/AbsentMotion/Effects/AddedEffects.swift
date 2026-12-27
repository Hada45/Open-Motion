import AmApp
import SwiftUI

struct AddedEffectDialogs: View {
    let importer: AddedEffectImport
    let showImport: Bool
    var pick: (() -> Void)?

    private func choose() { if let pick { pick() } else { EffectBrowserHostKt.pickAddedEffectFiles(importer: importer) } }

    var body: some View {
        let previews = importer.previews
        let error = importer.error
        let loading = importer.loading
        let prompt = importer.projectPrompt
        let showFiles = showImport || prompt is ProjectEffectPromptMissing
        ZStack {
            if showFiles && !previews.isEmpty { PreviewDialog(importer: importer, previews: previews, error: error) }
            else if showFiles, let loading { LoadingDialog(importer: importer, loading: loading) }
            else if showFiles, let error {
                AppDialog(cancel: { importer.dismissError() }, title: { EmptyView() }, content: { label(error.resolve(context: nil), 15, Am.Navy) }, buttons: {
                    DialogPill(tr(R.done)) { importer.dismissError() }
                })
            } else if let prompt { ProjectPromptDialog(importer: importer, prompt: prompt, pick: choose) }
            if let effect = importer.removing { RemoveEffectDialog(importer: importer, effect: effect) }
        }
    }
}

private struct PreviewDialog: View {
    let importer: AddedEffectImport
    let previews: [AddedEffectPreview]
    let error: UiText?

    var body: some View {
        let catalog = ClockKt.live(flow: importer.engine.effects) as! EffectCatalog
        let working = previews.filter { $0.works }
        let actions = Array(Set(working.map { catalog.action(effect: $0.effect).name }))
        let action = [AddedEffectAction.replace, AddedEffectAction.update, AddedEffectAction.addagain].first { actions.contains($0.name) } ?? AddedEffectAction.add
        let categories = Dictionary(texts(catalog.categories as! [KotlinPair<NSString, NSString>]), uniquingKeysWith: { first, _ in first })
        AppDialog(cancel: { if !importer.busy { importer.dismissPreview() } }, title: { label(tr(AddedEffectDialogsKt.addedEffectQuestion(count: Int32(previews.count))), 19, Am.Navy, .semibold) }, content: {
            VStack(alignment: .leading, spacing: 10) {
                if previews.count > 1 && !working.isEmpty { EffectTotal(count: working.count, adding: action == AddedEffectAction.add) }
                ScrollView {
                    LazyVStack(alignment: .leading, spacing: 16) {
                        ForEach(previews.indices, id: \.self) { index in
                            PreviewRow(preview: previews[index], categories: categories, installed: catalog.find(id: previews[index].effect.definition.id), mixed: actions.count > 1)
                        }
                        if let error { label(error.resolve(context: nil), 15, Am.HomeMid) }
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                }
                .when(previews.count > 6) { $0.frame(height: 420) }.when(previews.count <= 6) { $0.capped(420) }
            }
        }, buttons: {
            DialogPill(tr(R.cancel), primary: false, enabled: !importer.busy) { importer.dismissPreview() }
            DialogPill(tr(action.label(count: Int32(previews.count))), enabled: !working.isEmpty && !importer.busy) { Task { try? await importer.install() } }
        })
    }
}

private struct PreviewRow: View {
    let preview: AddedEffectPreview
    let categories: [String: String]
    let installed: EffectDefinition?
    let mixed: Bool
    @State private var image: UIImage?

    var body: some View {
        let effect = preview.effect
        let definition = effect.definition
        let version = installed?.addedVersion
        let author = definition.addedAuthor.trimmingCharacters(in: .whitespaces)
        let installedAuthor = installed?.addedAuthor.trimmingCharacters(in: .whitespaces)
        let other = installedAuthor.flatMap { $0.caseInsensitiveCompare(author) == .orderedSame ? nil : $0 }
        HStack(alignment: .top, spacing: 12) {
            if preview.picture != nil { ZStack { if let image { Image(uiImage: image).resizable().scaledToFit() } }.frame(width: 92, height: 92) }
            VStack(alignment: .leading, spacing: 3) {
                label(definition.name, 15, Am.Navy)
                if !effect.author.isEmpty { label(tr(R.added_effect_author, effect.author), 15, Am.HomeMid) }
                label(tr(R.added_effect_version, definition.addedVersion), 15, Am.HomeMid)
                if let category = definition.category.flatMap({ categories[$0] }) { label(category, 15, Am.HomeMid) }
                label(tr(R.added_effect_settings, definition.params.count), 15, Am.HomeMid)
                if !effect.licence.isEmpty { label(effect.licence, 15, Am.HomeMid) }
                if !definition.description_.isEmpty { label(definition.description_, 15, Am.HomeMid) }
                label(tr(preview.works ? R.added_effect_works : R.added_effect_does_not_work), 15, Am.Navy)
                outcome(definition, version, other)
            }
        }
        .accessibilityElement(children: .combine)
        .task { image = preview.pictureData().flatMap { UIImage(data: $0) } }
    }

    @ViewBuilder private func outcome(_ definition: EffectDefinition, _ version: Int64?, _ other: String?) -> some View {
        let action = AddedEffectsKt.addedEffectAction(version: definition.addedVersion, installed: version.map { KotlinLong(value: $0) }, sameAuthor: other == nil)
        if action == AddedEffectAction.addagain { label(tr(R.added_effect_already_added), 15, Am.HomeMid) }
        else if action == AddedEffectAction.replace {
            label(other != nil ? tr(R.added_effect_replaces_other, other?.isEmpty == true ? tr(R.added_effect_other_creators) : other ?? "") : tr(R.added_effect_newer_installed, version ?? 0), 15, Am.HomeMid)
        } else if action == AddedEffectAction.update && mixed { label(tr(R.added_effect_update), 15, Am.HomeMid) }
    }
}

private struct LoadingDialog: View {
    let importer: AddedEffectImport
    let loading: PackLoading

    var body: some View {
        AppDialog(cancel: nil, title: { label(tr(AddedEffectDialogsKt.addedEffectQuestion(count: loading.count)), 19, Am.Navy, .semibold) }, content: {
            VStack(alignment: .leading, spacing: 10) {
                label(loading.title + " · " + trn(P.effects_count, loading.count, "\(loading.count)"), 15, Am.Navy)
                label(tr(R.engine_loading_effects), 15, Am.HomeMid)
                ProgressLine(value: loading.count > 0 ? Double(loading.done) / Double(loading.count) : 0)
            }
        }, buttons: {
            DialogPill(tr(R.cancel), primary: false) { importer.cancelLoading() }
            DialogPill(tr(AddedEffectAction.add.label(count: loading.count)), enabled: false) {}
        })
    }
}

private struct RemoveEffectDialog: View {
    let importer: AddedEffectImport
    let effect: EffectDefinition

    var body: some View {
        AppDialog(cancel: { importer.removing = nil }, title: { label(tr(R.added_effect_remove_question, effect.name), 19, Am.Navy, .semibold) }, content: { EmptyView() }, buttons: {
            DialogPill(tr(R.cancel), primary: false) { importer.removing = nil }
            DialogPill(tr(R.added_effect_remove)) { importer.removing = nil; Task { try? await importer.remove(effect: effect) } }
        })
    }
}

private struct ProjectPromptDialog: View {
    let importer: AddedEffectImport
    let prompt: ProjectEffectPrompt
    let pick: () -> Void

    private func answer(_ choice: ProjectEffectAnswer) { importer.answer(choice: choice) }

    var body: some View {
        if let bundle = prompt as? ProjectEffectPromptBundle {
            AppDialog(cancel: { answer(.open) }, title: { EmptyView() }, content: {
                ScrollView { label(tr(R.added_effect_bundle_question, bundle.names.joined(separator: ", ")), 15, Am.Navy).wide(.leading) }.capped(420)
            }, buttons: {
                DialogPill(tr(R.added_effect_open_without), primary: false) { answer(.open) }
                DialogPill(tr(R.community_add)) { answer(.add) }
            })
        } else if let missing = prompt as? ProjectEffectPromptMissing { MissingDialog(prompt: missing, answer: answer, pick: pick) }
        else if prompt is ProjectEffectPromptConsent {
            AppDialog(cancel: { answer(.continue_) }, title: { label(tr(R.community_ask_title), 19, Am.Navy, .semibold) }, content: { label(tr(R.community_ask_note), 15, Am.HomeMid) }, buttons: {
                DialogPill(tr(R.cancel), primary: false) { answer(.continue_) }
                DialogPill(tr(R.community_ask_button)) { answer(.add) }
            })
        } else if let packs = prompt as? ProjectEffectPromptPacks { PacksDialog(prompt: packs, answer: answer) }
        else if let progress = prompt as? ProjectEffectPromptProgress {
            AppDialog(cancel: progress.cancellable ? { answer(.open) } : nil, title: { EmptyView() }, content: {
                HStack(spacing: 12) { Spinner(color: Am.Navy); label(progress.label.resolve(context: nil), 15, Am.Navy) }
            }, buttons: {
                if progress.cancellable { DialogPill(tr(R.cancel), primary: false) { answer(.open) } }
            })
        } else if let notice = prompt as? ProjectEffectPromptNotice {
            AppDialog(cancel: { answer(notice.canOpen ? .open : .continue_) }, title: { EmptyView() }, content: {
                ScrollView { VStack(alignment: .leading, spacing: 8) { ForEach(notice.messages.indices, id: \.self) { label(notice.messages[$0].resolve(context: nil), 15, Am.Navy) } }.wide(.leading) }.capped(420)
            }, buttons: {
                if notice.canOpen { DialogPill(tr(R.added_effect_open_without), primary: false) { answer(.open) } }
                if notice.retry { DialogPill(tr(R.aibrowser_retry)) { answer(.retry) } } else { DialogPill(tr(R.done)) { answer(.continue_) } }
            })
        }
    }
}

private struct MissingDialog: View {
    let prompt: ProjectEffectPromptMissing
    let answer: (ProjectEffectAnswer) -> Void
    let pick: () -> Void

    var body: some View {
        let updates = prompt.effects.filter { prompt.updates.contains($0.id) }
        let missing = prompt.effects.filter { !prompt.updates.contains($0.id) }
        AppDialog(cancel: nil, title: { label(tr(R.added_effect_missing), 19, Am.Navy, .semibold) }, content: {
            ScrollView {
                VStack(alignment: .leading, spacing: 8) {
                    if !missing.isEmpty { label(tr(R.added_effect_missing_body, missing.map(\.name).joined(separator: ", ")), 15, Am.HomeMid) }
                    if !updates.isEmpty { label(tr(R.added_effect_project_needs_update, updates.map(\.name).joined(separator: ", ")), 15, Am.HomeMid) }
                }
                .wide(.leading)
            }
            .capped(420)
        }, buttons: {
            if prompt.look { DialogPill(tr(R.added_effect_community_look), primary: false) { answer(.look) } }
            DialogPill(tr(R.added_effect_open_anyway), primary: false) { answer(.open) }
            DialogPill(tr(!prompt.updates.isEmpty ? R.added_effect_update : R.added_effect_from_file), action: pick)
        })
    }
}

private struct PacksDialog: View {
    let prompt: ProjectEffectPromptPacks
    let answer: (ProjectEffectAnswer) -> Void

    var body: some View {
        let packs = Array(prompt.packs.keys)
        let total = packs.reduce(0) { $0 + $1.contents.count }
        AppDialog(cancel: { answer(.open) }, title: { label(tr(R.added_effect_community_question), 19, Am.Navy, .semibold) }, content: {
          VStack(alignment: .leading, spacing: 10) {
            if total > 1 { EffectTotal(count: total, adding: !prompt.update) }
            ScrollView {
                VStack(alignment: .leading, spacing: 12) {
                    ForEach(packs.indices, id: \.self) { index in
                        let pack = packs[index]
                        let creator = pack.creator.isEmpty ? tr(R.added_effect_other_creators) : pack.creator
                        VStack(alignment: .leading, spacing: 0) {
                            label(tr(R.added_effect_community_pack, pack.title.isEmpty ? pack.name : pack.title, creator, ExportOptionsKt.formatBytes(bytes: pack.bytes)), 15, Am.Navy)
                            label((prompt.packs[pack] ?? []).map(\.name).joined(separator: ", "), 15, Am.HomeMid)
                        }
                    }
                }
                .wide(.leading)
            }
            .capped(420)
          }
        }, buttons: {
            DialogPill(tr(R.added_effect_open_without), primary: false) { answer(.open) }
            DialogPill(tr(prompt.update ? R.added_effect_update : R.update_install)) { answer(.add) }
        })
    }
}

private struct EffectTotal: View {
    let count: Int
    let adding: Bool

    var body: some View { label(trn(adding ? P.effects_will_be_added : P.effects_count, Int32(count), "\(count)"), 15, Am.Navy).wide(.leading) }
}
