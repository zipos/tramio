import XCTest

/// Rides tram 13 in the simulator, which moves along the line (see .github/workflows/build.yml).
final class RideTest: XCTestCase {
    private let app = XCUIApplication()
    private let shots = ProcessInfo.processInfo.environment["SHOTS"] ?? NSTemporaryDirectory()

    override func setUp() { continueAfterFailure = false }

    /// A picture for whoever looks into this later. The Mac takes it (see build.yml): XCTest would fail
    /// the whole ride when a busy simulator is late with one.
    private func shot(_ name: String) {
        let wish = "\(shots)/\(name).wanted"
        FileManager.default.createFile(atPath: wish, contents: nil)
        for _ in 0..<20 where FileManager.default.fileExists(atPath: wish) { sleep(1) }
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
        // The card may change under the finger while the app is still finding out. Then one taps again.
        let field = app.descendants(matching: .any).matching(NSPredicate(format: "label == %@", "Numer linii")).firstMatch
        for _ in 0..<5 {
            tap("Wybierz linię")
            if field.waitForExistence(timeout: 6) { break }
        }
        tap("Numer linii")
        app.typeText(line + "\n")
        // The number is also in the field above, and maybe on the map behind it: only the tile is a button.
        let tile = app.buttons.matching(NSPredicate(format: "label == %@", line)).firstMatch
        XCTAssertTrue(tile.waitForExistence(timeout: 10), "no line \(line) in the list:\n\(app.debugDescription.prefix(6000))")
        sleep(1)
        tile.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).tap()
        _ = find("Właśnie jadę", 10)
        sleep(1)
        // The headsign may be on the map card too: take the pair that stands closest together.
        let all = { (label: String) in self.app.descendants(matching: .any).matching(NSPredicate(format: "label == %@", label)).allElementsBoundByIndex }
        // Now and then a slow simulator loses a tap. The page closes when it was taken.
        for _ in 0..<5 {
            let buttons = all("Właśnie jadę")
            if buttons.isEmpty { return }
            let pairs = all(headsign).flatMap { way in buttons.map { (button: $0, below: $0.frame.minY - way.frame.minY) } }
            guard let button = pairs.filter({ $0.below > 0 }).min(by: { $0.below < $1.below })?.button else { return XCTFail("no way to \(headsign)") }
            button.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).tap()
            for _ in 0..<8 {
                sleep(1)
                if all("Właśnie jadę").isEmpty { return }
            }
        }
        XCTFail("the ride does not begin:\n\(app.debugDescription.prefix(6000))")
    }

    /// From the last trams to the first ones. The simulator has the clock of the Mac, which nobody sets.
    private var night: Bool {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(identifier: "Europe/Warsaw")!
        let now = calendar.dateComponents([.hour, .minute], from: Date())
        return (10..<330).contains(now.hour! * 60 + now.minute!)
    }

    func testRide() {
        app.launchArguments = ["-AppleLanguages", "(pl)", "-AppleLocale", "pl_PL"]
        app.launch()
        _ = find("Wybierz linię", 60)
        sleep(6)
        shot("1-looking")

        // Moving along with the tram, the app must name some line by itself. Which one is up to the
        // city: the real trams and buses are on the map too, and none of them drives with this one.
        // At night the city sleeps: no line is due on this road, and the app is right to name none.
        if night {
            print("Night in Warsaw: whether the app finds a line by itself is not tested")
            sleep(60)
        } else {
            _ = find("Start", 240)
            sleep(2)
        }
        shot("2-found")
        choose("13", towards: "Kawęczyńska - Bazylika")
        sleep(3)
        shot("3-riding")

        // "Miejsce 1 z 25" and a running clock: a story is being told.
        let telling = app.descendants(matching: .any).matching(NSPredicate(format: "label BEGINSWITH 'Miejsce '")).firstMatch
        let fold = app.descendants(matching: .any).matching(NSPredicate(format: "label == %@", "Zwiń")).firstMatch
        let rider = app.descendants(matching: .any).matching(NSPredicate(format: "label == %@", "Moja lokalizacja")).firstMatch
        for _ in 0..<4 {
            XCTAssertTrue(telling.waitForExistence(timeout: 240), "no story was told:\n\(app.debugDescription.prefix(6000))")
            // A slow simulator may take longer to look than the story to end. Then the next one will do.
            guard let frame = try? telling.snapshot().frame else { continue }
            let sheet = app.coordinate(withNormalizedOffset: .zero).withOffset(CGVector(dx: frame.midX, dy: frame.midY))
            sheet.press(forDuration: 0.05, thenDragTo: sheet.withOffset(CGVector(dx: 0, dy: -420)))
            // The handle now offers to fold it. (A list of what comes next is there only if something does.)
            if fold.waitForExistence(timeout: 10) { break }
            // The finger came too late and has moved the map instead, which sends the sheet down.
            if rider.exists { rider.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).tap() }
        }
        XCTAssertTrue(fold.exists, "the sheet does not open:\n\(app.debugDescription.prefix(6000))")
        shot("5-text")

        // Locked in a pocket, then taken out again: the ride is still there.
        XCUIDevice.shared.press(.home)
        sleep(20)
        app.activate()
        XCTAssertTrue(app.wait(for: .runningForeground, timeout: 30), "the app did not come back")
        sleep(3)
        shot("6-back")
    }
}
