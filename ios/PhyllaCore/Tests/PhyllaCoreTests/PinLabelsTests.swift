import Testing

@testable import PhyllaCore

@Suite struct PinLabelsTests {
    @Test func namesStandUnderTheirPins() {
        #expect(labelPlaces(pins: [100, 200], widths: [40, 40], room: 300, gap: 10) == [80, 180])
    }

    @Test func namesStayOnTheLine() {
        #expect(labelPlaces(pins: [5, 295], widths: [40, 40], room: 300, gap: 10) == [0, 260])
    }

    @Test func namesThatWouldTouchMoveAside() {
        #expect(labelPlaces(pins: [100, 105], widths: [40, 40], room: 300, gap: 10) == [80, 130])
        #expect(labelPlaces(pins: [295, 300], widths: [40, 40], room: 300, gap: 10) == [210, 260])
    }

    @Test func moreNamesThanFit() {
        #expect(labelPlaces(pins: [10, 20], widths: [60, 60], room: 100, gap: 10) == nil)
        #expect(labelPlaces(pins: [], widths: [], room: 100, gap: 10) == [])
    }
}
