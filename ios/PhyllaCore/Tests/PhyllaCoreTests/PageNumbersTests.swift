import Foundation
import Testing
@testable import PhyllaCore

/// Repeatable pseudo-random numbers in [0, 1).
private final class Random {
    var seed: Double
    init(_ seed: Double) { self.seed = seed }
    func next() -> Double {
        seed = (seed * 1103515245 + 12345).truncatingRemainder(dividingBy: 2147483648)
        return seed / 2147483648
    }
}

/// A book of chapters of many lengths (a chunk each, long ones split in
/// pieces), and the pages each chunk really takes when laid out: every chunk
/// starts on a new page, and pages hold `spread` more or less from chunk to
/// chunk (dialogue, headings, pictures).
private func book(_ seed: Double, chapters: Int = 120, perPage: Double = 20, spread: Double = 0.05) -> (weights: [Double], pages: [Int]) {
    let r = Random(seed)
    var weights: [Double] = []
    for _ in 0..<chapters {
        var left = jsRound(perPage * (1 + r.next() * 14))
        while left > 0 {
            let take = min(left, perPage * 12)
            weights.append(take)
            left -= take
        }
    }
    let pages = weights.map { w in max(1, Int((w / (perPage * (1 + (r.next() * 2 - 1) * spread))).rounded(.up))) }
    return (weights, pages)
}

private func S(_ w: Double, _ p: Int) -> Sample { Sample(weight: w, pages: p) }

@Suite struct MeasuringALayoutTests {
    @Test func takesTheMedianOverChunksWithEnoughInThem() {
        // 380 lines on 20 pages, 400 on 21, and a cover of 12 lines on one page.
        let per = measure([S(380, 20), S(12, 1), S(400, 21)], 390)!
        #expect(abs(per - (380 / 19.5 + 400 / 20.5) / 2) < 0.005)
        #expect(measure([S(12, 1)], 390) == nil)
        // A chunk far smaller than most (a short preface) says little about a full page.
        #expect(measure([S(60, 3)], 390) == nil)
        #expect(roughMeasure([S(60, 3)]) == 20)
    }

    @Test func aTypicalChunkTheMedianWithoutTheShortLastOne() {
        #expect(typicalWeight([300, 10, 400, 350, 5]) == 350)
        #expect(typicalWeight([]) == 0)
    }

    @Test func chunksToMeasureOn() {
        // 20 chunks of 30,000 characters weighing 900 lines each, but for a
        // contents list (0), a chunk of pictures (9) and a small one (13).
        var chars = [Double](repeating: 30000, count: 20)
        var weights = [Double](repeating: 900, count: 20)
        weights[0] = 2000
        weights[9] = 1500
        chars[13] = 8000
        weights[13] = 240
        #expect(typicalChunks(weights, chars) == [5, 10, 15])
        // A book of a few chunks has none: the chunks laid out are all there is.
        #expect(typicalChunks([900, 900, 300], [30000, 30000, 10000]) == [])
    }
}

@Suite struct PageNumbersTests {
    @Test func chunksGetThePagesTheirWeightFills() {
        // 20 lines a page: 390 lines take 20 pages, 400 take 20, 10 take 1.
        let n = PageNumbers([390, 400, 10], perPage: 20, complete: true)
        #expect([n.first(0), n.first(1), n.first(2)] as [Int] == [1, 21, 41])
        #expect(n.total == 41)
        #expect(n.number(0, 0, 20) == 1)
        #expect(n.number(0, 19, 20) == 20)
        #expect(n.number(1, 0, 20) == 21)
        // More pages than its share: the last number repeats. Fewer: the rest are skipped.
        #expect(n.number(0, 20, 21) == 20)
        #expect(n.number(1, 18, 19) == 39)
    }

    @Test func theBooksLastPageHasTheLastNumber() {
        let n = PageNumbers([390, 400, 100], perPage: 20, complete: true)
        #expect(n.total == 45)
        // The last chunk came out a page short: its last page is still 45.
        #expect(n.number(2, 3, 4) == 45)
        #expect(n.number(2, 2, 4) == 43)
        #expect(n.find(45) == PagePlace(c: 2, index: 4, last: true))
        let far = n.find(99)
        #expect(far?.c == 2 && far?.last == true)
    }

    @Test func goToPageNLandsOnPageNAndNumbersNeverGoBack() {
        var shares: [Double] = []
        for seed in [1.0, 7, 42, 99, 123, 555] {
            let (weights, pages) = book(seed)
            // Measured where the book was opened, from the chunks around it.
            for open in [0, weights.count / 3, weights.count / 2] {
                let strip = [open - 1, open, open + 1].filter { $0 >= 0 && $0 < weights.count }
                let per = measure(strip.map { S(weights[$0], pages[$0]) }, typicalWeight(weights))!
                let n = PageNumbers(weights, perPage: per, complete: true)
                var exact = 0
                var worst = 0
                for want in stride(from: 1, through: n.total, by: 1) {
                    let at = n.find(want)!
                    let index = at.last ? pages[at.c] - 1 : min(at.index, pages[at.c] - 1)
                    let got = n.number(at.c, index, pages[at.c])
                    if got == want { exact += 1 }
                    worst = max(worst, abs(got - want))
                }
                // A page that doesn't exist (a number skipped at the end of a chunk) is the only miss, by a page or two.
                let share = Double(exact) / Double(n.total)
                shares.append(share)
                #expect(share > 0.93)
                #expect(worst <= 3)
                var prev = 0
                for c in weights.indices {
                    for i in 0..<pages[c] {
                        let got = n.number(c, i, pages[c])
                        #expect(got >= prev)
                        prev = got
                    }
                }
                #expect(prev == n.total)
            }
        }
        #expect(shares.reduce(0, +) / Double(shares.count) > 0.97)
    }

    @Test func aChapterCutInTwoForSizeGoesOnOnTheSamePage() {
        // 310 lines and 290 more of one chapter: 30 pages in all, the 16th shared.
        let joined = PageNumbers([310, 290, 100], perPage: 20, complete: true, estimatedWeight: 0, joins: { $0 == 1 })
        #expect([joined.first(0), joined.share(0), joined.first(1), joined.share(1), joined.first(2)] as [Int] == [1, 16, 17, 14, 31])
        #expect(joined.total == 35)
        #expect(joined.find(17) == PagePlace(c: 1, index: 0))
        // Apart, the first chunk's last page would be part empty: a page more.
        #expect(PageNumbers([310, 290, 100], perPage: 20, complete: true).first(2) == 32)
        // A place early in the second chunk is on the page they share.
        #expect(joined.at(1, 0) == 16)
    }

    @Test func aShortChunkGoingOnFromTheOneBeforeCanHaveNoPageOfItsOwn() {
        let n = PageNumbers([310, 5, 200], perPage: 20, complete: true, estimatedWeight: 0, joins: { $0 == 1 })
        #expect(n.share(1) == 0)
        #expect(n.find(16) == PagePlace(c: 0, index: 15))
        #expect(n.find(17) == PagePlace(c: 2, index: 0))
        #expect(n.at(1, 0.5) == 16)
    }

    @Test func whileConvertingTheTotalIsAnEstimate() {
        // Two chunks of an estimated ten converted.
        let n = PageNumbers([400, 400], perPage: 20, complete: false, estimatedWeight: 4000)
        #expect(n.ready == 40)
        #expect(n.total == 200)
        #expect(n.find(40) == PagePlace(c: 1, index: 19))
        #expect(n.find(41) == nil)
        // Numbers of what's converted don't depend on the estimate.
        #expect(PageNumbers([400, 400, 400], perPage: 20, complete: false, estimatedWeight: 5000).find(40) == PagePlace(c: 1, index: 19))
    }

    @Test func aPlaceInsideAChunkBeforeItIsLaidOut() {
        let n = PageNumbers([400, 400], perPage: 20, complete: true)
        #expect(n.at(1, 0) == 21)
        #expect(n.at(1, 0.5) == 31)
        #expect(n.at(1, 1) == 40)
    }

    @Test func theSliderShowsThePageYouAreOn() {
        // Page 23 of 5698 at 0.3% (the front pages hold less text than most).
        let (a, m, z) = (Position(b: 1, o: 5), Position(b: 2, o: 0), Position(b: 2, o: 40))
        #expect(pageBeside(8, at: m, a, z, 7, 7) == 7)
        #expect(pageBeside(7, at: z, a, z, 7, 7) == 7)
        #expect(pageBeside(9, at: z, a, z, 7, 7) == 9)
        #expect(pageBeside(9, at: a, m, z, 7, 7) == 7)
        #expect(pageBeside(4, at: a, m, z, 7, 7) == 4)
        #expect(pageBeside(8, at: m, a, z, 7, 8) == 8)
        #expect(pageBeside(5, at: z, a, nil, 7, 7) == 7)
        #expect(pageAtFraction(0.003, 0.003, 23, 5698) == 23)
        #expect(pageAtFraction(0.0031, 0.003, 23, 5698) == 24)
        #expect(pageAtFraction(0.0015, 0.003, 23, 5698) == 12)
        #expect(pageAtFraction(0, 0.003, 23, 5698) == 1)
        #expect(pageAtFraction(1, 0.003, 23, 5698) == 5698)
        #expect(pageAtFraction(0.5, 0, 1, 100) == 51)
        #expect(pageAtFraction(0.5, 1, 100, 100) == 51)
    }
}
