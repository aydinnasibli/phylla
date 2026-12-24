import AVFoundation
import PhyllaCore
import MediaPlayer
import Observation

// Listen mode: the book read aloud by the phone's own voices, with the page
// following along. It goes on with the screen locked or in other apps, with
// play and pause on the lock screen and headphones, until it's stopped or the
// book is closed.

let LISTEN_SPEEDS = [0.75, 1, 1.25, 1.5, 1.75, 2]

/// "1×", "1.25×".
func speedLabel(_ s: Double) -> String { "\(s.formatted(.number.precision(.fractionLength(0...2))))×" }

@Observable final class Listener: NSObject {
    @ObservationIgnored private let id: String
    @ObservationIgnored private let book: BookData
    @ObservationIgnored private let place: ReadingPlace
    /// Turn to the next page (page mode).
    @ObservationIgnored private let onTurn: () -> Void
    @ObservationIgnored private let synth = AVSpeechSynthesizer()
    @ObservationIgnored private let script: ListenScript

    /// nil: off.
    private(set) var playing: Bool?
    /// The sentence being said.
    private(set) var current: SpokenPiece?
    private(set) var speed: Double
    private(set) var voiceId: String?

    @ObservationIgnored var lang: String?
    @ObservationIgnored var pageMode = true
    @ObservationIgnored private var active = true
    /// Pieces handed to the voice and not said yet, the one being said first.
    @ObservationIgnored private var queue: [(piece: SpokenPiece, utterance: AVSpeechUtterance)] = []
    /// No more text after the queue.
    @ObservationIgnored private var ended = false
    @ObservationIgnored private var word: Position?
    @ObservationIgnored private var startedInStory = true
    /// A page asked for: from which page, and when.
    @ObservationIgnored private var asked: (from: Position, at: Date)?
    @ObservationIgnored private var moved: Cancellable?
    @ObservationIgnored private var saidSince: Date?
    @ObservationIgnored private var observers: [NSObjectProtocol] = []

    private static let SPEED = "listenSpeed"
    private static func voiceKey(_ lang: String) -> String { "listenVoice.\(lang)" }

    init(id: String, book: BookData, place: ReadingPlace, onTurn: @escaping () -> Void) {
        self.id = id
        self.book = book
        self.place = place
        self.onTurn = onTurn
        script = ListenScript(
            block: { b in
                guard let blocks = try? book.loadChunk(book.chunkOf(b)) else { return nil }
                let k = b - book.chunkStart(book.chunkOf(b))
                return blocks.indices.contains(k) ? blocks[k] : nil
            }, count: { book.totalBlocks })
        let saved = UserDefaults.standard.double(forKey: Self.SPEED)
        speed = LISTEN_SPEEDS.contains(saved) ? saved : 1
        super.init()
        synth.delegate = self
    }

    // MARK: - voices

    /// The phone's voices for the book's language, the best first.
    var voices: [AVSpeechSynthesisVoice] {
        let l = code
        return AVSpeechSynthesisVoice.speechVoices().filter { $0.language.lowercased().hasPrefix(l) && !$0.voiceTraits.contains(.isNoveltyVoice) }
            .sorted { ($0.quality.rawValue, $1.name) > ($1.quality.rawValue, $0.name) }
    }

    private var code: String { (lang ?? Locale.current.language.languageCode?.identifier ?? "en").lowercased() }

    private func pickVoice() -> AVSpeechSynthesisVoice? {
        if let saved = UserDefaults.standard.string(forKey: Self.voiceKey(code)), let v = AVSpeechSynthesisVoice(identifier: saved) { return v }
        // The phone's own choice for the language when it's as good as any.
        let own = AVSpeechSynthesisVoice(language: Locale.preferredLanguages.first { $0.lowercased().hasPrefix(code) } ?? code)
        guard let best = voices.first else { return own }
        return own.map { $0.quality.rawValue >= best.quality.rawValue ? $0 : best } ?? best
    }

    func setVoice(_ v: AVSpeechSynthesisVoice) {
        UserDefaults.standard.set(v.identifier, forKey: Self.voiceKey(code))
        voiceId = v.identifier
        again()
    }

    func setSpeed(_ s: Double) {
        UserDefaults.standard.set(s, forKey: Self.SPEED)
        speed = s
        again()
    }

    /// From the word being said, with the new voice or speed.
    private func again() {
        guard playing != nil else { return }
        begin(at: word ?? place.pos, play: playing == true)
    }

    // MARK: - playing

    func start() {
        guard let v = pickVoice() else {
            Alerts.alert(
                "No voice for this book’s language", "Add one in Settings → Accessibility → Read & Speak → Voices. If the language is wrong, change it in the book’s details.")
            return
        }
        voiceId = v.identifier
        do {
            try AVAudioSession.sharedInstance().setCategory(.playback, mode: .spokenAudio)
            try AVAudioSession.sharedInstance().setActive(true)
        } catch {
            Alerts.alert("Couldn’t start listening", "Another app may be using the sound. Try again in a moment.")
            return
        }
        startedInStory = place.storyEndsAt.map { place.pos.b < $0 } ?? true
        remote(true)
        begin(at: place.pos, play: true)
    }

    func toggle() {
        guard let p = playing else { return }
        p ? pause() : resume()
    }

    func pause() {
        guard playing == true else { return }
        playing = false
        count()
        synth.pauseSpeaking(at: .immediate)
        nowPlaying()
    }

    func resume() {
        guard playing == false else { return }
        try? AVAudioSession.sharedInstance().setActive(true)
        playing = true
        saidSince = Date()
        // Taken away while paused (another app spoke, a voice was picked): from the last word.
        if synth.isPaused { synth.continueSpeaking() } else { begin(at: word ?? place.pos, play: true) }
        nowPlaying()
    }

    /// A sentence back (-1) or on (1).
    func skip(_ dir: Int) {
        guard let c = current else { return }
        // Well into a sentence, back is to its beginning.
        let into = (word?.o ?? c.s) - c.s
        let to = dir > 0 ? script.after(c) : into > 25 ? c : script.before(c)
        if let to { begin(at: Position(b: to.b, o: to.s), play: playing == true) }
    }

    func stop() {
        guard playing != nil else { return }
        count()
        playing = nil
        current = nil
        word = nil
        moved?.cancel()
        queue = []
        synth.stopSpeaking(at: .immediate)
        remote(false)
        try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
    }

    private func begin(at p: Position, play: Bool) {
        count()
        queue = []
        synth.stopSpeaking(at: .immediate)
        ended = false
        word = p
        playing = play
        fill(from: p)
        guard let first = queue.first else {
            finished()
            return
        }
        current = first.piece
        if play { saidSince = Date() }
        follow(Position(b: first.piece.b, o: first.piece.s))
        nowPlaying()
    }

    /// Two pieces are always waiting, so there's no gap between sentences.
    private func fill(from p: Position? = nil) {
        guard playing == true || p != nil else { return }
        while queue.count < 3 && !ended {
            let next = queue.last.map { script.after($0.piece) } ?? p.map { script.from($0) } ?? nil
            guard let next, !(startedInStory && place.storyEndsAt.map { next.b >= $0 } == true) else {
                ended = true
                return
            }
            let u = AVSpeechUtterance(string: next.text)
            u.voice = voiceId.flatMap { AVSpeechSynthesisVoice(identifier: $0) }
            // The voices' own scale isn't a multiple: twice the speed is about a tenth more.
            let base = Double(AVSpeechUtteranceDefaultSpeechRate)
            u.rate = Float(speed < 1 ? base * (0.4 + 0.6 * speed) : base + (speed - 1) * 0.1)
            if queue.last.map({ $0.piece.b != next.b }) == true { u.preUtteranceDelay = 0.25 }
            queue.append((next, u))
            if playing == true { synth.speak(u) }
        }
    }

    private func finished() {
        let whole = book.complete && startedInStory
        stop()
        if whole { place.markFinished() }
    }

    fileprivate func utteranceBegan(_ u: ObjectIdentifier) {
        guard let k = queue.firstIndex(where: { ObjectIdentifier($0.utterance) == u }) else { return }
        queue.removeFirst(k)
        let p = queue[0].piece
        current = p
        said(Position(b: p.b, o: p.s))
        fill()
    }

    fileprivate func utteranceEnded(_ u: ObjectIdentifier) {
        guard let k = queue.firstIndex(where: { ObjectIdentifier($0.utterance) == u }) else { return }
        queue.removeFirst(k + 1)
        count()
        if playing == true { saidSince = Date() }
        if queue.isEmpty { fill(from: current.map { Position(b: $0.b, o: $0.e) }) }
        if queue.isEmpty { finished() }
    }

    fileprivate func utteranceWord(_ u: ObjectIdentifier, _ at: Int) {
        guard let q = queue.first, ObjectIdentifier(q.utterance) == u else { return }
        said(Position(b: q.piece.b, o: q.piece.s + at))
    }

    private func said(_ p: Position) {
        word = p
        follow(p)
    }

    /// Time listened with the page out of sight; in front of the reader the page's own clock runs.
    private func count() {
        guard let since = saidSince else { return }
        saidSince = nil
        if !active { AppModel.shared.library.stats.recordReading(id, min(120_000, Date().timeIntervalSince(since) * 1000), 0, 0) }
    }

    // MARK: - the page

    private func visible(_ p: Position) -> Bool {
        let a = place.pos
        let from = p.b > a.b || (p.b == a.b && p.o >= a.o)
        return from && (place.end.map { p.b < $0.b || (p.b == $0.b && p.o < $0.o) } ?? true)
    }

    /// The page shows the word being said.
    private func follow(_ p: Position) {
        guard active else {
            place.heard(p)
            return
        }
        if visible(p) {
            asked = nil
            return
        }
        if let a = asked, a.from == place.pos, Date().timeIntervalSince(a.at) < 1.5 { return }
        // Just past the page: it turns. Anywhere else (or a turn that didn't come): straight there.
        let next = pageMode && asked == nil && place.end.map { $0.b == p.b ? p.o - $0.o < 400 : p.b == $0.b + 1 } == true
        asked = (place.pos, Date())
        if next { onTurn() } else { place.goTo(p, remember: false, quiet: true) }
    }

    /// The page shows another place. Not one asked for here: the person went there, and the voice follows.
    func pageMoved() {
        guard playing != nil, active, let w = word else { return }
        moved?.cancel()
        if visible(w) {
            asked = nil
            return
        }
        guard asked == nil else { return }
        moved = after(500) { [weak self] in
            guard let self, self.playing != nil, let w = self.word, !self.visible(w) else { return }
            self.begin(at: self.place.pos, play: self.playing == true)
        }
    }

    func setActive(_ on: Bool) {
        guard on != active else { return }
        if playing == true {
            count()
            saidSince = Date()
        }
        active = on
        asked = nil
        if on, playing != nil, let w = word { follow(w) }
    }

    func close() {
        stop()
        synth.delegate = nil
    }

    // MARK: - the lock screen and headphones

    private func nowPlaying() {
        guard playing != nil else { return }
        let b = AppModel.shared.book(id)
        var info: [String: Any] = [
            MPMediaItemPropertyTitle: b?.title ?? "", MPMediaItemPropertyArtist: b?.author ?? "", MPNowPlayingInfoPropertyIsLiveStream: true,
            MPNowPlayingInfoPropertyPlaybackRate: playing == true ? 1.0 : 0.0,
        ]
        if let b, let url = AppModel.shared.library.store.coverURL(b), let img = UIImage(contentsOfFile: url.path) {
            info[MPMediaItemPropertyArtwork] = MPMediaItemArtwork(boundsSize: img.size) { @Sendable _ in img }
        }
        MPNowPlayingInfoCenter.default().nowPlayingInfo = info
        MPNowPlayingInfoCenter.default().playbackState = playing == true ? .playing : .paused
    }

    private func remote(_ on: Bool) {
        let c = MPRemoteCommandCenter.shared()
        let all = [c.playCommand, c.pauseCommand, c.togglePlayPauseCommand, c.nextTrackCommand, c.previousTrackCommand]
        for cmd in all { cmd.removeTarget(nil) }
        for o in observers { NotificationCenter.default.removeObserver(o) }
        observers = []
        guard on else {
            MPNowPlayingInfoCenter.default().nowPlayingInfo = nil
            return
        }
        func handle(_ cmd: MPRemoteCommand, _ act: @escaping @MainActor (Listener) -> Void) {
            cmd.addTarget { @Sendable [weak self] _ in
                Task { @MainActor in if let self { act(self) } }
                return .success
            }
        }
        handle(c.playCommand) { $0.resume() }
        handle(c.pauseCommand) { $0.pause() }
        handle(c.togglePlayPauseCommand) { $0.toggle() }
        handle(c.nextTrackCommand) { $0.skip(1) }
        handle(c.previousTrackCommand) { $0.skip(-1) }
        let center = NotificationCenter.default
        // A call or an alarm pauses it; it goes on after if the system says so.
        observers.append(
            center.addObserver(forName: AVAudioSession.interruptionNotification, object: nil, queue: .main) { [weak self] n in
                let began = (n.userInfo?[AVAudioSessionInterruptionTypeKey] as? UInt) == AVAudioSession.InterruptionType.began.rawValue
                let goOn = AVAudioSession.InterruptionOptions(rawValue: n.userInfo?[AVAudioSessionInterruptionOptionKey] as? UInt ?? 0).contains(.shouldResume)
                MainActor.assumeIsolated { if began { self?.pause() } else if goOn { self?.resume() } }
            })
        // Headphones pulled out: it doesn't go on out loud.
        observers.append(
            center.addObserver(forName: AVAudioSession.routeChangeNotification, object: nil, queue: .main) { [weak self] n in
                let gone = (n.userInfo?[AVAudioSessionRouteChangeReasonKey] as? UInt) == AVAudioSession.RouteChangeReason.oldDeviceUnavailable.rawValue
                MainActor.assumeIsolated { if gone { self?.pause() } }
            })
    }
}

extension Listener: AVSpeechSynthesizerDelegate {
    nonisolated func speechSynthesizer(_ s: AVSpeechSynthesizer, didStart u: AVSpeechUtterance) {
        let id = ObjectIdentifier(u)
        Task { @MainActor in self.utteranceBegan(id) }
    }

    nonisolated func speechSynthesizer(_ s: AVSpeechSynthesizer, didFinish u: AVSpeechUtterance) {
        let id = ObjectIdentifier(u)
        Task { @MainActor in self.utteranceEnded(id) }
    }

    nonisolated func speechSynthesizer(_ s: AVSpeechSynthesizer, willSpeakRangeOfSpeechString r: NSRange, utterance u: AVSpeechUtterance) {
        let id = ObjectIdentifier(u)
        let at = r.location
        Task { @MainActor in self.utteranceWord(id, at) }
    }
}
