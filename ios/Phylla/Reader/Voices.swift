import Foundation
import Network
import Observation
import PhyllaCore

// Listen mode's own voice on this phone: whether it can be offered, its
// download (by itself on Wi-Fi, the first time someone listens) and whether
// it's wanted.

let NATURAL_VOICE = "Man 1"

@Observable final class Voices {
    static let shared = Voices()

    @ObservationIgnored private let pack = VoicePack(root: AppModel.shared.storage.root, config: VoiceConfig.read(AppModel.shared.assetsDir))
    /// It has the memory for it beside a book.
    @ObservationIgnored private let fits = ProcessInfo.processInfo.physicalMemory > 3_400_000_000

    /// How far the download is (0 to 1); nil: none going on.
    private(set) var progress: Double?
    /// It's all here. Kept, not looked up: the menu asks on every redraw.
    private(set) var ready = false
    /// The phone can't make speech as fast as it's played: not offered again.
    private(set) var slow = UserDefaults.standard.bool(forKey: SLOW)
    @ObservationIgnored private var job: Task<Void, Never>?

    /// Told when it's here (the reader that's listening takes it up).
    @ObservationIgnored var onReady: (() -> Void)?

    /// This build has it.
    var on: Bool { pack.config.on }
    var dir: URL { pack.dir }
    var size: String { voiceSize(pack.config.size) }

    private init() { ready = pack.ready }

    /// The voice speaks this language and could be used here.
    func offered(_ lang: String) -> Bool { pack.config.on && fits && !slow && voiceLang(lang) != nil }

    /// It's used unless one of the phone's voices was picked instead.
    func wanted(_ lang: String) -> Bool { UserDefaults.standard.object(forKey: "listenNatural.\(lang)") as? Bool ?? true }

    func setWanted(_ lang: String, _ on: Bool) { UserDefaults.standard.set(on, forKey: "listenNatural.\(lang)") }

    func tooSlow() {
        slow = true
        UserDefaults.standard.set(true, forKey: Self.SLOW)
    }

    /// Someone listens without it: fetched by itself on Wi-Fi, asked about once on mobile data.
    func fetchIfFree() {
        guard !ready, job == nil, !UserDefaults.standard.bool(forKey: Self.BY_HAND) else { return }
        let monitor = NWPathMonitor()
        monitor.pathUpdateHandler = { @Sendable path in
            let (on, metered) = (path.status == .satisfied, path.isExpensive || path.isConstrained)
            monitor.cancel()
            Task { @MainActor in
                if on { metered ? Voices.shared.askOnce() : Voices.shared.fetch(byHand: false) }
            }
        }
        monitor.start(queue: .global())
    }

    private func askOnce() {
        guard !UserDefaults.standard.bool(forKey: Self.ASKED) else { return }
        UserDefaults.standard.set(true, forKey: Self.ASKED)
        Alerts.alert(
            "A more natural voice", "Phylla has its own voice for listening, \(NATURAL_VOICE). It’s \(size), once, and works offline after that. You’re on mobile data now.",
            [AlertButton("Wait for Wi-Fi", .cancel), AlertButton("Download now") { self.fetch(byHand: true) }])
    }

    func fetch(byHand: Bool) {
        guard !ready, job == nil else { return }
        progress = 0
        if byHand { UserDefaults.standard.set(false, forKey: Self.BY_HAND) }
        let pack = pack
        job = Task {
            var problem: VoiceProblem?
            do {
                try await pack.fetch(progress: { p in Task { @MainActor in if Voices.shared.progress != nil { Voices.shared.progress = p } } })
            } catch { problem = error as? VoiceProblem ?? .offline }
            job = nil
            progress = nil
            ready = pack.ready
            if problem == nil {
                onReady?()
            } else if byHand, let problem, problem != .cancelled {
                // One that started by itself goes on the next time someone listens.
                Alerts.alert("Couldn’t get \(NATURAL_VOICE)", problem.rawValue)
            }
        }
    }

    /// Stopped by the person: it doesn't start by itself again.
    func stopFetching() {
        job?.cancel()
        UserDefaults.standard.set(true, forKey: Self.BY_HAND)
    }

    func delete() {
        UserDefaults.standard.set(true, forKey: Self.BY_HAND)
        ready = false
        pack.delete()
    }

    func showLicense() {
        let text = (try? String(contentsOf: AppModel.shared.assetsDir.appendingPathComponent("voice-licenses.txt"), encoding: .utf8)) ?? ""
        Alerts.alert("Voice license", text, [AlertButton("Close", .cancel)])
    }

    private static let BY_HAND = "listenNaturalByHand"
    private static let ASKED = "listenNaturalAsked"
    private static let SLOW = "listenNaturalSlow"
}
