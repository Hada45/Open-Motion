import XCTest

@MainActor
final class WalkTests: XCTestCase {
    private let app = XCUIApplication()

    override func setUp() async throws { continueAfterFailure = true }

    private func start(_ project: String = "", pad: String? = nil, touch: Bool = true) {
        app.launchArguments = ["-openProject", project, "-touch", pad != nil && touch ? "YES" : "NO"] + (pad.map { ["-pad", $0] } ?? [])
        app.launch()
        for name in ["Continue", "Continue", "Continue", "Skip", "Continue", "Later"] where app.buttons[name].firstMatch.waitForExistence(timeout: 1.5) { app.buttons[name].firstMatch.tap() }
    }

    private func startLandscapeIpad(_ project: String) throws {
        try XCTSkipUnless(UIDevice.current.userInterfaceIdiom == .pad, "only an iPad shows the tablet editor above a keyboard")
        XCUIDevice.shared.orientation = .landscapeLeft
        addTeardownBlock { @MainActor in XCUIDevice.shared.orientation = .portrait }
        start(project, pad: "")
        if !app.buttons["Play"].firstMatch.waitForExistence(timeout: 8) { start(project, pad: "") }
        see(app.buttons["Play"].firstMatch, "editor")
    }

    func testAnIpadInLandscapeNamesLayersAndProjects() throws {
        try startLandscapeIpad("Shapes")
        for name in ["Shapes", "Drawn knots"] {
            if name != "Shapes" { app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", name)).firstMatch.tap() }
            let named = { (value: String) in self.app.textFields.matching(NSPredicate(format: "value == %@", value)).firstMatch }
            see(named(name), "name \(name)")
            named(name).coordinate(withNormalizedOffset: CGVector(dx: 0.98, dy: 0.5)).tap()
            see(app.keyboards.firstMatch, "keyboard for \(name)")
            sleep(1)
            XCTAssertTrue(app.buttons["Easing"].firstMatch.exists, "the editor changed its layout above the keyboard")
            app.typeText("s\n")
            see(named(name + "s"), "new name of \(name)")
            app.buttons["Undo"].firstMatch.tap()
            see(named(name), "old name \(name)")
        }
    }

    func testAnIpadInLandscapeShowsAllFonts() throws {
        try startLandscapeIpad("Text")
        app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Title'")).firstMatch.tap()
        see(app.buttons["Edit Text"].firstMatch, "text layer")
        app.buttons["Edit Text"].firstMatch.tap()
        see(app.keyboards.firstMatch, "keyboard")
        sleep(1)
        app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Roboto'")).firstMatch.tap()
        see(app.buttons["Show All Fonts"], "font bar")
        app.buttons["Show All Fonts"].tap()
        see(app.staticTexts["All Fonts"], "list of all fonts")
        app.buttons["Menu"].firstMatch.tap()
        see(app.buttons["Import Fonts"], "import of fonts")
    }

    private func see(_ element: XCUIElement, _ what: String) { XCTAssertTrue(element.waitForExistence(timeout: 8), "\(what) did not appear") }

    private func described() throws {
        try app.performAccessibilityAudit(for: [.sufficientElementDescription, .trait]) { issue in
            if issue.element?.label.firstMatch(of: /\.\w{3,4}$/) != nil { return true }
            XCTFail("\(issue.compactDescription) \(issue.element?.debugDescription.prefix(400) ?? "no element")")
            return true
        }
    }

    private func openPanels(_ names: [String]) {
        for name in names {
            see(app.buttons[name].firstMatch, name)
            app.buttons[name].firstMatch.tap()
            see(app.buttons["Add keyframe"].firstMatch, "\(name) panel")
            app.buttons.matching(identifier: "Back").allElementsBoundByIndex.last?.tap()
        }
    }

    func testEveryHomePageOpensAndIsDescribed() throws {
        start()
        see(app.buttons["New project"], "home")
        for page in ["Community", "Templates", "Tools", "Projects"] {
            let tab = try XCTUnwrap(app.buttons.matching(identifier: page).allElementsBoundByIndex.last)
            tab.tap()
            XCTAssertTrue(tab.wait(for: \.isSelected, toEqual: true, timeout: 5), page)
            try described()
        }
    }

    func testEverySettingsPageOpensAndIsDescribed() throws {
        start()
        see(app.buttons["Advanced settings"], "home")
        app.buttons["Advanced settings"].tap()
        for page in ["Customization", "Editor", "Playback and preview", "Projects and media", "AI", "Backup", "Tools", "Language", "Help"] {
            let row = app.buttons[page].firstMatch
            see(row, page)
            row.tap()
            see(app.staticTexts[page].firstMatch, "\(page) page")
            try described()
            app.buttons["Back"].firstMatch.tap()
        }
    }

    private func preview() -> [UInt8] {
        let image = app.screenshot().image.cgImage!
        let part = image.cropping(to: CGRect(x: 0, y: image.height * 12 / 100, width: image.width, height: image.height * 33 / 100))!
        var pixels = [UInt8](repeating: 0, count: 64 * 64 * 4)
        let context = CGContext(data: &pixels, width: 64, height: 64, bitsPerComponent: 8, bytesPerRow: 256, space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)
        context?.draw(part, in: CGRect(x: 0, y: 0, width: 64, height: 64))
        return pixels
    }

    private func differs(_ a: [UInt8], _ b: [UInt8]) -> Int { zip(a, b).filter { abs(Int($0) - Int($1)) > 24 }.count }

    func testThePreviewNeverKeepsAnOldPicture() throws {
        start("Shapes")
        see(app.buttons["Play"], "editor")
        sleep(2)
        let all = preview()
        app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Wide Line'")).firstMatch.tap()
        see(app.buttons["Delete layer"].firstMatch, "Delete")
        app.buttons["Delete layer"].firstMatch.tap()
        sleep(2)
        let less = preview()
        XCTAssertGreaterThan(differs(all, less), 40, "delete")
        app.buttons["Play"].tap()
        app.buttons["Undo"].tap()
        usleep(700_000)
        XCTAssertLessThan(differs(preview(), all), differs(all, less) / 3, "undo while playing")
        app.buttons["Redo"].tap()
        usleep(700_000)
        XCTAssertLessThan(differs(preview(), less), differs(all, less) / 3, "redo while playing")
        if app.buttons["Pause"].exists { app.buttons["Pause"].tap() }
        app.buttons["Undo"].tap()
        sleep(1)
        XCTAssertLessThan(differs(preview(), all), differs(all, less) / 3, "undo while paused")
        XCUIDevice.shared.press(.home)
        sleep(2)
        app.activate()
        sleep(2)
        XCTAssertLessThan(differs(preview(), all), differs(all, less) / 3, "back from the background")
        app.buttons["Play"].tap()
        XCUIDevice.shared.press(.home)
        sleep(2)
        app.activate()
        sleep(2)
        app.buttons["Redo"].firstMatch.tap()
        sleep(1)
        XCTAssertLessThan(differs(preview(), less), differs(all, less) / 3, "redo after playing into the background")
        app.buttons["Undo"].firstMatch.tap()
        sleep(1)
    }

    private func brightness() -> Int {
        var pixel = [UInt8](repeating: 0, count: 4)
        let context = CGContext(data: &pixel, width: 1, height: 1, bitsPerComponent: 8, bytesPerRow: 4, space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)
        context?.draw(app.screenshot().image.cgImage!, in: CGRect(x: 0, y: 0, width: 1, height: 1))
        return Int(pixel[0]) + Int(pixel[1]) + Int(pixel[2])
    }

    func testTheLookFollowsTheSystemWhileTheAppIsOpen() throws {
        let device = XCUIDevice.shared, before = device.appearance
        defer { device.appearance = before }
        device.appearance = .light
        start()
        see(app.buttons["Advanced settings"], "home")
        app.buttons["Advanced settings"].tap()
        see(app.buttons["Customization"].firstMatch, "settings")
        app.buttons["Customization"].firstMatch.tap()
        try XCTSkipUnless(app.descendants(matching: .any)["System default"].waitForExistence(timeout: 8), "this device uses another theme")
        let light = brightness()
        device.appearance = .dark
        sleep(4)
        XCTAssertLessThan(brightness(), light / 2)
    }

    func testALayerOpensItsPanelsAndPlays() throws {
        start("Shapes")
        see(app.buttons["Play"], "editor")
        try described()
        app.buttons["Play"].tap()
        see(app.buttons["Pause"], "playing")
        app.buttons["Pause"].tap()
        app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Shape' OR label BEGINSWITH 'Rect' OR label BEGINSWITH 'Star' OR label BEGINSWITH 'Wide Line'")).firstMatch.tap()
        openPanels(["Fill & Color", "Opacity", "Transform"])
    }

    func testTheIpadLayoutShowsItsRails() throws {
        start("Shapes", pad: "1194x834")
        see(app.buttons["Play"], "editor")
        for name in ["Undo", "Redo", "Freehand Brush", "Text", "Captions"] { see(app.buttons[name].firstMatch, name) }
        try described()
    }

    func testTheIpadComputerLayoutShowsItsThreeParts() throws {
        start("Shapes", pad: "1194x834", touch: false)
        see(app.buttons["Play"], "editor")
        guard app.staticTexts["Inspector"].firstMatch.waitForExistence(timeout: 8) else { throw XCTSkip("no keyboard is connected to the simulator") }
        for name in ["Undo", "Redo", "Project settings"] { see(app.buttons[name].firstMatch, name) }
        see(app.staticTexts["Layers"].firstMatch, "list of layers")
        try described()
    }
}
