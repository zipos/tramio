import XCTest

/// Rides tram 13 in the simulator, which moves along the line (see .github/workflows/build.yml).
final class RideTest: XCTestCase {
    private let app = XCUIApplication()
    private let shots = ProcessInfo.processInfo.environment["SHOTS"] ?? NSTemporaryDirectory()

    override func setUp() { continueAfterFailure = false }

    private func shot(_ name: String) {
        let picture = XCUIScreen.main.screenshot()
        try? picture.pngRepresentation.write(to: URL(fileURLWithPath: "\(shots)/\(name).png"))
        let kept = XCTAttachment(screenshot: picture)
        kept.name = name
        kept.lifetime = .keepAlways
        add(kept)
    }

    private func find(_ label: String, _ seconds: TimeInterval = 20) -> XCUIElement {
        let one = app.descendants(matching: .any).matching(NSPredicate(format: "label == %@", label)).firstMatch
        XCTAssertTrue(one.waitForExistence(timeout: seconds), "no \"\(label)\" on the screen:\n\(app.debugDescription.prefix(6000))")
        return one
    }

    /// A tap in the middle, once the button has come to rest: cards slide in, and Compose draws the
    /// button, so XCTest does not wait for it.
    private func tap(_ label: String, _ seconds: TimeInterval = 20) {
        let button = find(label, seconds)
        var frame = button.frame
        for _ in 0..<20 {
            sleep(1)
            if button.frame == frame { break }
            frame = button.frame
        }
        button.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).tap()
    }

    /// The way for riders who know better.
    private func choose(_ line: String, towards headsign: String) {
        tap("Wybierz linię")
        tap("Numer linii")
        app.typeText(line + "\n")
        tap(line)
        let way = find(headsign, 10)
        let buttons = app.descendants(matching: .any).matching(NSPredicate(format: "label == %@", "Jadę teraz")).allElementsBoundByIndex
        guard let button = buttons.filter({ $0.frame.minY > way.frame.minY }).min(by: { $0.frame.minY < $1.frame.minY }) else { return XCTFail("no way to \(headsign)") }
        button.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).tap()
    }

    func testRide() {
        app.launchArguments = ["-AppleLanguages", "(pl)", "-AppleLocale", "pl_PL"]
        app.launch()
        _ = find("Wybierz linię", 60)
        sleep(6)
        shot("1-looking")

        // Moving along with the tram, the app must name some line by itself. Which one is up to the
        // city: the real trams and buses are on the map too, and none of them drives with this one.
        _ = find("Zacznij", 240)
        sleep(2)
        shot("2-found")
        choose("13", towards: "Kawęczyńska - Bazylika")
        sleep(3)
        shot("3-riding")

        // "Opowieść 1 z 25" and a running clock: a story is being told.
        let telling = app.descendants(matching: .any).matching(NSPredicate(format: "label BEGINSWITH 'Opowieść '")).firstMatch
        XCTAssertTrue(telling.waitForExistence(timeout: 240), "no story was told")
        sleep(4)
        shot("4-story")
        let sheet = telling.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5))
        sheet.press(forDuration: 0.05, thenDragTo: sheet.withOffset(CGVector(dx: 0, dy: -420)))
        // The handle now offers to fold it. (A list of what comes next is there only if something does.)
        _ = find("Zwiń", 10)
        shot("5-text")

        // Locked in a pocket, then taken out again: the ride is still there.
        XCUIDevice.shared.press(.home)
        sleep(20)
        app.activate()
        sleep(3)
        shot("6-back")
        XCTAssertEqual(app.state, .runningForeground)
    }
}
