import Foundation
import Testing

@testable import PhyllaCore

// Search goes on past a damaged chunk file instead of stopping (with the
// search sheet spinning forever).

@Suite struct SearchDamagedTests {
    @Test func findsHitsAfterADamagedChunkAndFinishes() async {
        let files: [Int: String] = [
            0: #"{"b":[{"k":"p","r":["The whale surfaced."]}]}"#,
            // Cut off mid-write.
            1: #"{"b": [{"k": "p", "r": ["trunc"#,
            2: "null",
            3: #"{"b":[{"k":"p","r":["Another whale."]}]}"#,
        ]
        var done: SearchProgress?
        await searchChunks(
            count: 5, chunkStart: { $0 * 10 },
            load: { i in
                guard let f = files[i] else { throw CocoaError(.fileNoSuchFile) }
                return try ChunkJSON.decode(Data(f.utf8))
            }, query: "whale",
            onUpdate: { p in if p.finished { done = p } })
        #expect(done?.hits.map(\.b) == [0, 30])
    }

    @Test func hitsFromChunksSearchedSideBySideComeInBookOrderCapped() async {
        let chunk = #"{"b":[{"k":"p","r":["a whale, a whale"]},{"k":"p","r":["no"]},{"k":"p","r":["whale"]}]}"#
        var done: SearchProgress?
        await searchChunks(
            count: 200, chunkStart: { $0 * 3 }, load: { _ in try ChunkJSON.decode(Data(chunk.utf8)) }, query: "whale",
            onUpdate: { p in if p.finished { done = p } })
        var order: [Int] = []
        for c in 0..<200 { order += [c * 3, c * 3, c * 3 + 2] }
        let got: [Int] = done?.hits.map(\.b) ?? []
        #expect(got == order)
        let firstTwo: [Int] = done?.hits.prefix(2).map(\.o) ?? []
        #expect(firstTwo == [2, 11])
        await searchChunks(
            count: 600, chunkStart: { $0 * 3 }, load: { _ in try ChunkJSON.decode(Data(chunk.utf8)) }, query: "whale",
            onUpdate: { p in if p.finished { done = p } })
        #expect(done?.hits.count == MAX_HITS)
        #expect(done?.hits.last?.b == 333 * 3)
    }
}
