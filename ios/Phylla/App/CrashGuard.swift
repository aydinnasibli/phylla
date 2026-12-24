import PhyllaCore
import Foundation

// What the crash log learns about the app closing: an Objective-C exception
// nobody caught is written to a file as it goes down (the log itself lives on
// the main actor), and the app found to have gone away while it was in front
// of the person (a crash the system ended, or running out of memory) is noted
// when it starts again. Errors the app catches are recorded where they happen.

nonisolated(unsafe) private var crashDir: URL?

nonisolated private func pendingFile(_ dir: URL) -> URL { dir.appendingPathComponent("pending-crash.json") }
nonisolated private func markerFile(_ dir: URL) -> URL { dir.appendingPathComponent("session.json") }

nonisolated private func writeUncaught(_ e: NSException) {
    guard let dir = crashDir else { return }
    let body: [String: String] = [
        "message": "\(e.name.rawValue): \(e.reason ?? "")",
        "stack": e.callStackSymbols.joined(separator: "\n"),
    ]
    if let data = try? JSONSerialization.data(withJSONObject: body) { try? data.write(to: pendingFile(dir)) }
}

enum CrashGuard {
    private static var lastActive: Bool?

    /// First thing as the app starts, so an error while starting is recorded too.
    static func install(_ storage: Storage) {
        crashDir = storage.root
        NSSetUncaughtExceptionHandler { e in
            writeUncaught(e)
            // Going down on the main thread: what's pending is saved first.
            if Thread.isMainThread { MainActor.assumeIsolated { AppModel.shared.flushAll() } }
        }
    }

    /// What happened last time, into the crash log. Call once the log exists.
    static func noteLastRun(_ log: CrashLog) {
        guard let dir = crashDir else { return }
        let fm = FileManager.default
        if let data = try? Data(contentsOf: pendingFile(dir)), let o = try? JSONSerialization.jsonObject(with: data) as? [String: String] {
            log.record(.fatal, message: o["message"] ?? "Unknown error", stack: o["stack"])
            try? fm.removeItem(at: pendingFile(dir))
            try? fm.removeItem(at: markerFile(dir))
            return
        }
        if let data = try? Data(contentsOf: markerFile(dir)), String(decoding: data, as: UTF8.self).contains("true") {
            log.record(
                .fatal,
                message:
                    "The app closed unexpectedly while it was open (an internal error, or the phone ran out of memory).")
        }
        try? fm.removeItem(at: markerFile(dir))
    }

    /// The app is in front (true) or went to the background (false). The system may end it any
    /// time in the background, which isn't a crash.
    static func setActive(_ active: Bool) {
        guard let dir = crashDir, lastActive != active else { return }
        lastActive = active
        try? Data("{\"active\":\(active)}".utf8).write(to: markerFile(dir))
    }
}
