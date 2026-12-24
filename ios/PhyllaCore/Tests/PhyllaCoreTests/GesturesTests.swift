import Testing
@testable import PhyllaCore

// An iPhone's width in points.
private let W = 390.0

@Suite struct GesturesTests {
    @Test func tapZonesLeftBackMiddleMenuRightForward() {
        #expect(tapZone(20, W) == .prev)
        #expect(tapZone(W * 0.24, W) == .prev)
        #expect(tapZone(W * 0.26, W) == .menu)
        #expect(tapZone(W * 0.5, W) == .menu)
        // "A bit right of the middle", and well beyond, is still the menu.
        #expect(tapZone(W * 0.6, W) == .menu)
        #expect(tapZone(W * 0.74, W) == .menu)
        #expect(tapZone(W * 0.76, W) == .next)
    }

    @Test func aWobblingTapIsATapNotAPageTurn() {
        // 9–20 pt in a few ms used to turn the page (velocity alone was enough).
        #expect(swipeOutcome(-9, -0.9, W) == .tap)
        #expect(swipeOutcome(-20, -1.2, W) == .tap)
        #expect(swipeOutcome(15, 0.8, W) == .tap)
    }

    @Test func aRealSwipeTurnsThePage() {
        // Slow but long.
        #expect(swipeOutcome(-120, -0.2, W) == .next)
        #expect(swipeOutcome(90, 0.1, W) == .prev)
        // Short but a deliberate flick.
        #expect(swipeOutcome(-40, -0.9, W) == .next)
    }

    @Test func aHesitantDragThatComesBackDoesNothing() {
        #expect(swipeOutcome(-30, 0.3, W) == SwipeOutcome.none)
        // Flicked back the other way.
        #expect(swipeOutcome(-40, 0.9, W) == SwipeOutcome.none)
    }
}
