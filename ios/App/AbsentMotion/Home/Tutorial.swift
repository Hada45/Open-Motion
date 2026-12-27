import AmApp
import SwiftUI

private enum TourHolder {
    private static var flow: TourFlow?

    static func of(_ app: IosAppState) -> TourFlow {
        if let flow { return flow }
        let made = TourHostKt.tourFlow(app: app)
        flow = made
        return made
    }
}

struct TutorialHost: View {
    let app: IosAppState
    let homeFree: Bool
    private let flow: TourFlow

    init(app: IosAppState, homeFree: Bool) {
        self.app = app
        self.homeFree = homeFree
        flow = TourHolder.of(app)
    }

    var body: some View {
        let editor = app.editor
        let stage = flow.stage(editor: editor, homeFree: homeFree)
        let dark = editor != nil
        ZStack {
            if stage == TourStage.run, let tour = Tutorial.shared.tour, let editor {
                TourRunner(tour: tour, editor: editor, settings: app.settings, flow: flow).id("\(ObjectIdentifier(tour).hashValue)-\(ObjectIdentifier(editor).hashValue)")
            }
            if stage == TourStage.paused { PausedBanner(flow: flow).transition(.opacity) }
        }
        .onChange(of: Tutorial.shared.running, initial: true) { _, on in TourLive.shared.on = on }
        .onChange(of: Tutorial.shared.request != nil, initial: true) { _, asked in if asked { Task { try? await flow.answer() } } }
        .onChange(of: "\(flow.afterClose?.course ?? "")|\(editor == nil)", initial: true) { flow.settleClose(editorOpen: app.editor != nil) }
        .task(id: "\(flow.replaced?.projectId ?? "")|\(editor?.projectId ?? "")") { try? await flow.settleReplaced(openId: app.editor?.projectId) }
        .task(id: "\(flow.deleting ?? "")|\(editor == nil)") { try? await flow.settleDeleting(editorOpen: app.editor != nil) }
        .layer(stage == TourStage.offer) { OfferDialog(flow: flow) }
        .layer(flow.switchTo != nil) {
            Question(dark: dark, title: R.tutorial_switch_title, text: R.tutorial_switch_body, yes: R.tutorial_switch_yes, no: R.cancel, onYes: flow.switchYes, onNo: flow.switchNo)
        }
        .layer(flow.exitAsk) {
            Question(dark: dark, title: R.tutorial_exit_title, text: R.tutorial_exit_body, yes: R.tutorial_exit_leave, no: R.tutorial_exit_stay, onYes: flow.leave, onNo: flow.stay)
        }
        .layer(flow.deleteAsk != nil) {
            Question(dark: dark, title: R.tutorial_delete_title, text: R.tutorial_delete_body, yes: R.delete, no: R.tutorial_delete_keep, onYes: flow.deleteYes, onNo: flow.deleteKeep)
        }
    }
}

private struct Question: View {
    let dark: Bool
    let title: Int32
    let text: Int32
    let yes: Int32
    let no: Int32
    let onYes: () -> Void
    let onNo: () -> Void

    var body: some View {
        let ink = dark ? Am.OnDark : Am.HomeInk
        AppDialog(cancel: onNo, fill: dark ? Am.Field : Am.Card, title: { Text(verbatim: tr(title)).foregroundStyle(ink) }, content: { Text(verbatim: tr(text)).foregroundStyle(ink) }, buttons: {
            DialogPill(tr(no), primary: false, editor: dark, action: onNo)
            DialogPill(tr(yes), action: onYes)
        })
    }
}

private struct PausedBanner: View {
    let flow: TourFlow

    var body: some View {
        VStack {
            Spacer()
            HStack(spacing: 8) {
                label(tr(R.tutorial_paused), 15, Am.HomeInk).lineSpacing(2).multilineTextAlignment(.leading).wide(.leading)
                AccentPill(tr(R.tutorial_paused_exit), primary: false, ink: Am.Navy, action: flow.askExit)
                AccentPill(tr(R.tutorial_paused_continue), action: flow.continueTour)
            }
            .padding(EdgeInsets(top: 8, leading: 16, bottom: 8, trailing: 8))
            .frame(maxWidth: 480)
            .background(Am.Card, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
            .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).strokeBorder(Am.HomeLine, lineWidth: 1))
            .shadow(color: .black.opacity(0.25), radius: 8, y: 3)
            .padding(.horizontal, 16).padding(.bottom, 104)
        }
    }
}

private struct OfferDialog: View {
    let flow: TourFlow

    var body: some View {
        GeometryReader { space in
            let size = space.size
            ZStack {
                Scrim(dim: 0.6, close: flow.offerLater)
                if size.width > size.height && size.width - 48 >= 720 { wide(size) } else { narrow }
            }
        }
        .accessibilityAddTraits(.isModal)
    }

    private var heading: some View {
        VStack(alignment: .leading, spacing: 8) {
            label(tr(R.tutorial_offer_title), 20, Am.Navy, .bold).fixedSize(horizontal: false, vertical: true).accessibilityAddTraits(.isHeader)
            label(tr(R.tutorial_offer_body), 15, Am.HomeInk).lineSpacing(3).fixedSize(horizontal: false, vertical: true)
        }
        .wide(.leading)
    }

    private var actions: some View {
        VStack(spacing: 0) {
            Press(action: flow.offerStart) {
                label(tr(R.tutorial_offer_start), 16, Am.OnNavy, .medium).multilineTextAlignment(.center).padding(10).frame(maxWidth: .infinity, minHeight: 48).background(Am.Navy, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
            }
            Color.clear.frame(height: 6)
            link(tr(R.tutorial_offer_later), flow.offerLater)
            link(tr(R.tutorial_offer_never), flow.offerNever)
        }
    }

    private func link(_ text: String, _ action: @escaping () -> Void) -> some View {
        Press(action: action) { label(text, 15, Am.Navy, .medium).multilineTextAlignment(.center).padding(8).frame(maxWidth: .infinity, minHeight: 44) }
    }

    private func wide(_ size: CGSize) -> some View {
        ViewThatFits(in: .vertical) {
            HStack(alignment: .top, spacing: 32) { heading; actions.frame(maxWidth: .infinity) }
            HStack(spacing: 32) {
                ScrollView { heading }.frame(maxWidth: .infinity)
                ScrollView { actions }.frame(maxWidth: .infinity)
            }
            .frame(maxHeight: 332)
        }
        .padding(24)
        .frame(maxWidth: 900)
        .pane(30, Am.Card.opacity(0.82))
        .padding(24)
        .onTapGesture {}
    }

    private var narrow: some View {
        ViewThatFits(in: .vertical) { sheet; ScrollView { sheet } }
    }

    private var sheet: some View {
        VStack(spacing: 0) {
            heading.padding(.bottom, 18)
            actions
        }
        .padding(20)
        .frame(maxWidth: 420)
        .pane(30, Am.Card.opacity(0.82))
        .padding(.horizontal, 16)
        .onTapGesture {}
    }
}

struct TutorialRows: View {
    let settings: AppSettings
    var drawer = false
    @State private var picking = false

    var body: some View {
        Group { if drawer { LinkRow(tr(R.tutorials_title)) { picking = true } } else { PrefAction(tr(R.tutorials_title)) { picking = true } } }
            .layer(picking) { TutorialPicker(settings: settings) { picking = false } }
    }
}

private struct TutorialPicker: View {
    let settings: AppSettings
    let close: () -> Void

    var body: some View {
        AppDialog(cancel: close, title: { Text(verbatim: tr(R.tutorials_title)) }, content: { ViewThatFits(in: .vertical) { list; ScrollView { list } } }, buttons: {
            DialogPill(tr(R.cancel), primary: false, action: close)
        })
    }

    private var list: some View {
        VStack(spacing: 10) {
            if settings.tutorialStep != nil {
                DialogPill(tr(R.tutorial_settings_continue)) { close(); Tutorial.shared.start(resume: true, course: Tutorial.shared.BASICS) }
            }
            ForEach(Tutorial.shared.courses, id: \.self) { course in
                Press(action: { close(); Tutorial.shared.start(resume: false, course: course) }) {
                    VStack(alignment: .leading, spacing: 2) {
                        label(tr(TutorialHostKt.courseTitle(course: course)), 16, Am.Navy, .bold).multilineTextAlignment(.leading)
                        label(tr(TutorialHostKt.courseAbout(course: course)), 13, Am.HomeDim).multilineTextAlignment(.leading).fixedSize(horizontal: false, vertical: true)
                    }
                    .padding(.horizontal, 14).padding(.vertical, 12).wide(.leading)
                    .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).strokeBorder(Am.HomeLine, lineWidth: 1.5))
                }
            }
        }
    }
}
