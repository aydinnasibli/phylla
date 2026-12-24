import Foundation
import Testing
@testable import PhyllaCore

private struct TypeError: Error, LocalizedError {
    let text: String
    var errorDescription: String? { text }
}

// Errors nothing else caught are kept on the device (crashes.json): kept
// across restarts and pointed out once afterwards.
@MainActor @Suite struct CrashLogs {
    private func saved(_ s: Storage) -> [Crash] { readJson(s.file("crashes.json"), as: [Crash].self) ?? [] }

    @Test func aFatalErrorIsSavedAndPointedOutOnceAfterARestart() throws {
        let storage = tempStorage()
        let log = CrashLog(storage: storage, build: 42)
        log.screen = "/reader/abc"
        log.record(.fatal, TypeError(text: "undefined is not an object (evaluating 'page.blocks')"))
        let first = try #require(saved(storage).first)
        #expect(first.kind == .fatal && first.message == "TypeError: undefined is not an object (evaluating 'page.blocks')")
        #expect(first.screen == "/reader/abc" && first.build == 42)

        // "Restart": the next launch reads it back and points it out once.
        let again = CrashLog(storage: storage, build: 42)
        #expect(again.takeUnseenFatal()?.message.contains("page.blocks") == true)
        #expect(again.takeUnseenFatal() == nil)
        let report = again.report(system: "iOS 18.2")
        #expect(report.hasPrefix("Phylla 1.0.42 · iOS 18.2\n\n--- "))
        #expect(report.contains(" · closed the app · /reader/abc\nTypeError"))
    }

    @Test func theSameErrorAgainSoonAfterIsCountedAndTheLogKeepsOnlyTheLatest30() {
        let storage = tempStorage()
        let log = CrashLog(storage: storage, build: 1)
        for _ in 0..<5 { log.record(.error, message: "Error: same") }
        #expect(saved(storage).count == 1)
        #expect(saved(storage)[0].count == 5)
        for i in 0..<40 { log.record(.screen, message: "Error: error \(i)") }
        #expect(saved(storage).count == 30)
        #expect(saved(storage)[29].message == "Error: error 39")
        log.clear()
        #expect(saved(storage).isEmpty)
    }

    @Test func readsTheFileTheOtherAppsWrite() throws {
        let storage = tempStorage()
        try Data(
            #"[{"at":1700000000000,"kind":"promise","message":"Error: Network request failed","build":7},{"kind":"fatal"},{"at":1,"kind":"screen","message":"x","build":7,"count":2,"seen":true}]"#
                .utf8
        ).write(to: storage.file("crashes.json"))
        let log = CrashLog(storage: storage, build: 8)
        #expect(log.crashes.map(\.message) == ["Error: Network request failed", "x"])
        let report = log.report(system: "iOS 18")
        #expect(report.contains("2023-11-14T22:13:20.000Z · failed in the background · build 7\nError: Network request failed"))
        #expect(report.contains("error page shown · build 7 · 2 times\nx"))
    }
}
