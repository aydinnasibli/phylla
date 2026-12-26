import AVFoundation
import PhyllaCore
import Synchronization

// The player of Listen mode's own voice (VoiceModel). Sentences are made ahead
// of the one being said, on a queue of their own, and played one after another
// with silence in between.

/// `n` is the piece's own number.
enum SpeakerEvent {
    case began(Int)
    /// The word at this place in the piece's text is being said.
    case said(Int, Int)
    case ended(Int)
    /// Nothing to play yet: the next sentence is still being made (true), or it goes on (false).
    case waiting(Bool)
    /// Seconds of speech made so far, and how long that took.
    case pace(made: Double, took: Double)
    case failed
}

/// A stretch of sound: `n`'s text from `from` on.
nonisolated private struct Clip: Sendable {
    let n: Int
    let from: Int
    let text: String
    let sound: [Float]
    let first: Bool
    let last: Bool
}

/// What's played, shared by the maker, the sound's own thread and the screen.
nonisolated private final class Tape: Sendable {
    struct State: Sendable {
        /// Goes up when what was asked for no longer matters.
        var run = 0
        var clips: [Clip] = []
        /// How far the first one is.
        var at = 0
        var done: [Clip] = []
    }

    let state = Mutex(State())

    func stale(_ run: Int) -> Bool { state.withLock { $0.run != run } }

    /// The next samples; silence when there's nothing to say.
    func play(_ out: UnsafeMutablePointer<Float>, _ count: Int) {
        state.withLock { s in
            var k = 0
            while k < count, let c = s.clips.first {
                let n = min(count - k, c.sound.count - s.at)
                c.sound.withUnsafeBufferPointer { if let p = $0.baseAddress { (out + k).update(from: p + s.at, count: n) } }
                k += n
                s.at += n
                if s.at >= c.sound.count {
                    s.done.append(s.clips.removeFirst())
                    s.at = 0
                }
            }
            if k < count { (out + k).update(repeating: 0, count: count - k) }
        }
    }
}

/// Makes the sentences, on its queue.
nonisolated private final class Maker: @unchecked Sendable {
    private let queue = DispatchQueue(label: "voice", qos: .userInitiated)
    private let tape: Tape
    private let dir: URL
    private let lang: String
    private var model: VoiceModel?
    private var index: [Int32] = []
    private var opened = false
    /// What was made last, so going a sentence back or on doesn't wait for it again.
    private var kept: [(text: String, sound: [Float])] = []
    private var made = 0.0
    private var took = 0.0

    /// Two and a half minutes of sound: 26 MB.
    private static let KEPT = VOICE_RATE * 150

    init(tape: Tape, dir: URL, lang: String) {
        self.tape = tape
        self.dir = dir
        self.lang = lang
    }

    /// `then`: how it goes so far (made, took), or nil when it can't be done.
    func make(_ run: Int, _ n: Int, _ text: String, _ pause: Double, then: @escaping @Sendable ((made: Double, took: Double)?) -> Void) {
        queue.async { [self] in
            if tape.stale(run) { return }
            guard open() else { return then(nil) }
            let parts = voiceSegments(text)
            for (k, r) in parts.enumerated() {
                let part = text.jsSlice(r.lowerBound, r.upperBound)
                guard let sound = sound(part, run) else {
                    if !tape.stale(run) { then(nil) }
                    return
                }
                let quiet = [Float](repeating: 0, count: Int((k == 0 ? pause : 0.1) * Double(VOICE_RATE)))
                let clip = Clip(n: n, from: r.lowerBound, text: part, sound: quiet + sound, first: k == 0, last: k == parts.count - 1)
                tape.state.withLock { if $0.run == run { $0.clips.append(clip) } }
            }
            then((made, took))
        }
    }

    private func open() -> Bool {
        if !opened {
            opened = true
            model = VoiceModel(folder: dir.path)
            index = (try? JSONDecoder().decode([Int32].self, from: Data(contentsOf: dir.appendingPathComponent("unicode_indexer.json")))) ?? []
        }
        return model != nil && !index.isEmpty
    }

    private func sound(_ text: String, _ run: Int) -> [Float]? {
        if let k = kept.firstIndex(where: { $0.text == text }) {
            let had = kept.remove(at: k)
            kept.append(had)
            return had.sound
        }
        let from = ContinuousClock.now
        let ids = voiceIds(voiceText(text, lang), index).withUnsafeBytes { Data($0) }
        guard let d = model?.sayIds(ids, stopped: { [tape] in tape.stale(run) }) else { return nil }
        let sound = trimSilence(d.withUnsafeBytes { Array($0.bindMemory(to: Float.self)) })
        made += Double(sound.count) / Double(VOICE_RATE)
        took += (ContinuousClock.now - from) / .seconds(1)
        kept.append((text, sound))
        while kept.count > 1, kept.reduce(0, { $0 + $1.sound.count }) > Self.KEPT { kept.removeFirst() }
        return sound
    }
}

final class NaturalSpeaker {
    private let onEvent: (SpeakerEvent) -> Void
    private let tape = Tape()
    private let maker: Maker
    private let engine = AVAudioEngine()
    private let pitch = AVAudioUnitTimePitch()
    private var timer: Timer?
    private var changed: NSObjectProtocol?
    private var paused = false
    private var closed = false

    /// Pieces asked for and not heard to the end yet.
    private var open = 0
    private var current: Int?
    private var lastWord: (Int, Int)?
    private var told: Bool?

    init(dir: URL, lang: String, speed: Double, onEvent: @escaping (SpeakerEvent) -> Void) {
        self.onEvent = onEvent
        maker = Maker(tape: tape, dir: dir, lang: lang)
        let format = AVAudioFormat(standardFormatWithSampleRate: Double(VOICE_RATE), channels: 1)!
        let source = Self.source(tape, format)
        engine.attach(source)
        engine.attach(pitch)
        engine.connect(source, to: pitch, format: format)
        engine.connect(pitch, to: engine.mainMixerNode, format: format)
        pitch.rate = Float(speed)
        // The sound goes elsewhere (headphones, a speaker): the engine stops by itself then.
        changed = NotificationCenter.default.addObserver(forName: .AVAudioEngineConfigurationChange, object: engine, queue: .main) { [weak self] _ in
            MainActor.assumeIsolated { if let self, !self.paused { self.play() } }
        }
        let t = Timer(timeInterval: 0.06, repeats: true) { [weak self] _ in MainActor.assumeIsolated { self?.watch() } }
        RunLoop.main.add(t, forMode: .common)
        timer = t
        play()
    }

    /// Outside the class's main actor: the sound's thread calls it.
    nonisolated private static func source(_ tape: Tape, _ format: AVAudioFormat) -> AVAudioSourceNode {
        AVAudioSourceNode(format: format) { _, _, frames, buffers in
            for b in UnsafeMutableAudioBufferListPointer(buffers) {
                if let p = b.mData?.assumingMemoryBound(to: Float.self) { tape.play(p, Int(frames)) }
            }
            return noErr
        }
    }

    func say(_ n: Int, _ text: String, pause: Double) {
        open += 1
        let run = tape.state.withLock { $0.run }
        maker.make(run, n, text, pause) { [weak self] pace in
            Task { @MainActor in
                guard let self, !self.closed, !self.tape.stale(run) else { return }
                self.onEvent(pace.map { .pace(made: $0.made, took: $0.took) } ?? .failed)
            }
        }
    }

    /// Everything asked for is dropped.
    func clear() {
        tape.state.withLock { $0 = Tape.State(run: $0.run + 1) }
        pitch.reset()
        open = 0
        current = nil
        lastWord = nil
        tell(false)
    }

    func pause() {
        paused = true
        engine.pause()
    }

    func resume() {
        paused = false
        play()
    }

    func setSpeed(_ s: Double) { pitch.rate = Float(s) }

    func close() {
        guard !closed else { return }
        closed = true
        clear()
        timer?.invalidate()
        changed.map(NotificationCenter.default.removeObserver)
        engine.stop()
    }

    private func play() {
        guard !closed, !engine.isRunning else { return }
        do { try engine.start() } catch { Task { if !closed { onEvent(.failed) } } }
    }

    /// What's being heard now, told as it goes.
    private func watch() {
        guard !paused, !closed else { return }
        let (run, done, now, at) = tape.state.withLock { s in
            defer { s.done = [] }
            return (s.run, s.done, s.clips.first, s.at)
        }
        for c in done {
            begin(c)
            if tape.stale(run) { return }
            if c.last {
                open -= 1
                current = nil
                onEvent(.ended(c.n))
            }
            if tape.stale(run) { return }
        }
        if let c = now {
            begin(c)
            if tape.stale(run) { return }
            let word = (c.n, c.from + wordAt(c.text, Double(at) / Double(c.sound.count)))
            if lastWord.map({ $0 == word }) != true {
                lastWord = word
                onEvent(.said(word.0, word.1))
            }
        }
        if !tape.stale(run) { tell(now == nil && open > 0) }
    }

    private func begin(_ c: Clip) {
        guard c.first, current != c.n else { return }
        current = c.n
        onEvent(.began(c.n))
    }

    private func tell(_ waiting: Bool) {
        guard told != waiting else { return }
        told = waiting
        onEvent(.waiting(waiting))
    }
}
