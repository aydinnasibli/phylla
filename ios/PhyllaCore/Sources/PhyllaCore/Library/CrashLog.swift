import Foundation

// Errors that closed the app or broke a screen, kept on the device in
// crashes.json so they can be read and shared later. Nothing is sent
// anywhere. The file is the same as the other apps' (the TypeScript one).

/// fatal: closed the app · screen: a screen showed its error page instead ·
/// error: reported as not fatal, the app went on · promise: a failed
/// background job nobody waited for.
public enum CrashKind: String, Codable, Sendable { case fatal, screen, error, promise }

public struct Crash: Codable, Sendable, Equatable {
    public var at: Double
    public var kind: CrashKind
    public var message: String
    public var stack: String?
    /// The screen that was open (its route).
    public var screen: String?
    public var build: Int
    /// The same error again soon after: counted instead of listed again.
    public var count: Int?
    /// Already pointed out after a restart.
    public var seen: Bool?

    public init(at: Double, kind: CrashKind, message: String, stack: String? = nil, screen: String? = nil, build: Int, count: Int? = nil, seen: Bool? = nil) {
        self.at = at
        self.kind = kind
        self.message = message
        self.stack = stack
        self.screen = screen
        self.build = build
        self.count = count
        self.seen = seen
    }
}

private let KEEP = 30
private let STACK_LIMIT = 4000
/// The same error within this time counts as a repeat.
private let REPEAT_MS = 60_000.0

private let KIND_LABELS: [CrashKind: String] = [
    .fatal: "closed the app", .screen: "error page shown", .error: "error, app kept running", .promise: "failed in the background",
]

/// "Name: message" for an error, as the log keeps it.
public func describeCrash(_ error: Error) -> String {
    let ns = error as NSError
    let name = String(describing: type(of: error))
    let text = (error as? LocalizedError)?.errorDescription ?? (ns.domain == NSCocoaErrorDomain || ns.domain == NSPOSIXErrorDomain ? ns.localizedDescription : String(describing: error))
    return "\(name): \(text)"
}

@MainActor public final class CrashLog {
    private let file: URL
    private let build: Int
    public private(set) var crashes: [Crash]
    /// The screen now open, noted with the next crash.
    public var screen: String?
    public var onChange: (([Crash]) -> Void)?

    public init(storage: Storage, build: Int) {
        file = storage.file("crashes.json")
        self.build = build
        let saved = readJson(file, valid: { $0.arrayValue != nil })?.arrayValue ?? []
        crashes = saved.compactMap { v in
            guard let o = v.objectValue, o["message"]?.stringValue != nil, o["at"]?.numberValue != nil, let data = try? JSONEncoder().encode(v) else { return nil }
            return try? JSONDecoder().decode(Crash.self, from: data)
        }
    }

    private func set(_ next: [Crash]) {
        crashes = Array(next.suffix(KEEP))
        _ = saveJson(file, encoding: crashes)
        onChange?(crashes)
    }

    /// Keep an error in the log. Never throws: it runs while the app may be going down.
    public func record(_ kind: CrashKind, message: String, stack: String? = nil, now: Double = nowMs()) {
        let entry = Crash(at: now, kind: kind, message: message, stack: stack.map { $0.jsSlice(0, STACK_LIMIT) }, screen: screen, build: build)
        if var last = crashes.last, last.kind == kind, last.message == entry.message, entry.at - last.at < REPEAT_MS {
            last.at = entry.at
            last.count = (last.count ?? 1) + 1
            set(crashes.dropLast() + [last])
        } else {
            set(crashes + [entry])
        }
    }

    public func record(_ kind: CrashKind, _ error: Error) {
        record(kind, message: describeCrash(error))
    }

    public func clear() { set([]) }

    /// The latest crash that closed the app and hasn't been pointed out yet. Marks them all as pointed out.
    public func takeUnseenFatal() -> Crash? {
        let unseen = crashes.filter { $0.kind == .fatal && $0.seen != true }
        guard let last = unseen.last else { return nil }
        set(
            crashes.map {
                var c = $0
                if c.kind == .fatal && c.seen != true { c.seen = true }
                return c
            })
        return last
    }

    /// The log as text to share, newest first. `system`: "iOS 18.2", say.
    public func report(system: String) -> String { crashReport(crashes, build: build, system: system) }
}


/// The log as text to share, newest first.
public func crashReport(_ list: [Crash], build: Int, system: String) -> String {
    let head = "Phylla 1.0.\(build) · \(system)"
    let items = list.reversed().map { c -> String in
        let meta: [String?] = [
            Date.ISO8601FormatStyle(includingFractionalSeconds: true).format(Date(timeIntervalSince1970: c.at / 1000)), KIND_LABELS[c.kind], c.screen, c.build != build ? "build \(c.build)" : nil,
            c.count.map { "\($0) times" },
        ]
        let body = c.stack.map { $0.hasPrefix(c.message) ? $0 : "\(c.message)\n\($0)" } ?? c.message
        return "--- \(meta.compactMap { $0?.isEmpty == false ? $0 : nil }.joined(separator: " · "))\n\(body)"
    }
    return ([head] + items).joined(separator: "\n\n")
}
