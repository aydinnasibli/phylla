import Testing
@testable import PhyllaCore

private func size(_ s: String) -> [Double]? { svgSize(s).map { [$0.width, $0.height] } }

@Suite struct SvgSizeTests {
    @Test func itsWidthAndHeight() {
        #expect(size("<?xml version=\"1.0\"?>\n<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"600\" height=\"400\">") == [600, 400])
        #expect(size("<svg width='30pt' height='15pt'>") == [40, 20])
    }

    @Test func theViewBoxOrTheViewBoxWithOneOfThem() {
        #expect(size("<svg viewBox=\"0 0 1200 800\" xmlns=\"http://www.w3.org/2000/svg\">") == [1200, 800])
        #expect(size("<svg width=\"300\" viewBox=\"0,0,1200,800\">") == [300, 200])
        // A percentage says nothing about the picture: the viewBox does.
        #expect(size("<svg width=\"100%\" height=\"100%\" viewBox=\"0 0 640 480\">") == [640, 480])
    }

    @Test func nothingToGoBy() {
        #expect(size("<svg xmlns=\"http://www.w3.org/2000/svg\">") == nil)
        #expect(size("not a picture") == nil)
    }
}
