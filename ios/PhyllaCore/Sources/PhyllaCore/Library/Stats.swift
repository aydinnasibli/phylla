import Foundation

// Reading time and speed. The reader reports how many characters were read
// over how much time (idle time capped), which gives time-left estimates and
// daily totals.

public struct BookStats: Codable, Sendable, Equatable {
    /// Time spent reading (breaks capped, background and flipping excluded).
    public var ms: Double
    /// Older versions' character count (its speed was skewed by fast flipping; unused).
    public var chars: Double?
    /// Speed sample: only page turns read at a believable pace.
    public var sMs: Double?
    public var sChars: Double?

    public init(ms: Double, chars: Double? = nil, sMs: Double? = nil, sChars: Double? = nil) {
        self.ms = ms
        self.chars = chars
        self.sMs = sMs
        self.sChars = sChars
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        ms = (try? c.decode(Double.self, forKey: .ms)) ?? 0
        chars = try? c.decodeIfPresent(Double.self, forKey: .chars)
        sMs = try? c.decodeIfPresent(Double.self, forKey: .sMs)
        sChars = try? c.decodeIfPresent(Double.self, forKey: .sChars)
    }
}

public struct ReadingStats: Codable, Sendable, Equatable {
    /// Local date "YYYY-MM-DD" -> milliseconds read.
    public var days: [String: Double] = [:]
    public var books: [String: BookStats] = [:]

    public init() {}

    public init(from decoder: Decoder) throws {
        let raw = (try? JSONValue(from: decoder))?.objectValue ?? [:]
        for (k, v) in raw["days"]?.objectValue ?? [:] { if let n = v.numberValue { days[k] = n } }
        for (k, v) in raw["books"]?.objectValue ?? [:] {
            if let data = try? JSONEncoder().encode(v), let s = try? JSONDecoder().decode(BookStats.self, from: data) { books[k] = s }
        }
    }
}

/// Roughly 200 words per minute until we know better.
public let DEFAULT_CHARS_PER_MIN = 1200.0
/// Below this much measured reading, estimates use the default/global speed.
public let MIN_SAMPLE_MS = 3.0 * 60_000
/// Faster than this (about 900 words a minute) is flipping through, not reading.
public let MAX_CHARS_PER_MIN = 5400.0
/// A step this long, too fast to read, is a page flipped (smaller ones are scroll bursts).
private let FLIP_CHARS = 1000.0
/// About one screen of text, the least a step's break cap allows for.
private let SCREEN_CHARS = 1500.0
/// Shorter stretches of reading aren't used for speed.
private let MIN_RUN_MS = 20_000.0

public func dayKey(_ d: Date = Date(), calendar: Calendar = .current) -> String {
    let c = calendar.dateComponents([.year, .month, .day], from: d)
    return String(format: "%04d-%02d-%02d", c.year ?? 0, c.month ?? 0, c.day ?? 0)
}

@MainActor public final class StatsStore {
    public let file: URL
    public private(set) var stats: ReadingStats
    private var saveTask: Task<Void, Never>?
    public var onChange: ((ReadingStats) -> Void)?

    public init(storage: Storage) {
        file = storage.file("stats.json")
        stats = readJson(file, as: ReadingStats.self) ?? ReadingStats()
    }

    /// Add reading to the totals: `ms` of reading time, and a speed sample of
    /// `sChars` characters read in `sMs` (a subset of that time).
    public func recordReading(_ bookId: String, _ ms: Double, _ sMs: Double = 0, _ sChars: Double = 0, now: Date = Date()) {
        if ms <= 0 && sMs <= 0 { return }
        let day = dayKey(now)
        stats.days[day, default: 0] += ms
        var b = stats.books[bookId] ?? BookStats(ms: 0)
        b.ms += ms
        b.sMs = (b.sMs ?? 0) + sMs
        b.sChars = (b.sChars ?? 0) + sChars
        stats.books[bookId] = b
        onChange?(stats)
        if saveTask == nil {
            saveTask = Task { [weak self] in
                try? await Task.sleep(for: .seconds(2))
                guard let self, !Task.isCancelled else { return }
                self.saveTask = nil
                self.flush()
            }
        }
    }

    /// Save pending reading time now (the app is going to the background).
    public func flush() {
        saveTask?.cancel()
        saveTask = nil
        saveJson(file, encoding: stats)
    }

    private func replace(_ next: ReadingStats) {
        stats = next
        saveJson(file, encoding: stats)
        onChange?(stats)
    }

    // Stats from a backup: per day and per book, the larger of the two, so that
    // restoring onto the phone the backup came from doesn't count anything twice.

    public func mergeDays(_ days: [String: Double]) {
        var s = stats
        for (day, ms) in days { s.days[day] = max(s.days[day] ?? 0, ms) }
        replace(s)
    }

    public func mergeBookStats(_ bookId: String, _ saved: BookStats) {
        if let here = stats.books[bookId], here.ms >= saved.ms { return }
        var s = stats
        s.books[bookId] = saved
        replace(s)
    }

    /// Reading speed (characters a minute) for a book, falling back to the speed
    /// over all books, then a default. `measured` is false while it's the default.
    public func readingSpeed(_ bookId: String? = nil) -> (cpm: Double, measured: Bool) {
        if let id = bookId, let b = stats.books[id], let sMs = b.sMs, sMs >= MIN_SAMPLE_MS, let sc = b.sChars, sc != 0 {
            return (sc / sMs * 60_000, true)
        }
        var ms = 0.0
        var chars = 0.0
        for x in stats.books.values {
            ms += x.sMs ?? 0
            chars += x.sChars ?? 0
        }
        if ms >= MIN_SAMPLE_MS && chars > 0 { return (chars / ms * 60_000, true) }
        return (DEFAULT_CHARS_PER_MIN, false)
    }

    public func charsPerMinute(_ bookId: String? = nil) -> Double { readingSpeed(bookId).cpm }

    public func bookTimeMs(_ bookId: String) -> Double { stats.books[bookId]?.ms ?? 0 }
}

/// Turns position changes (page turns, or paragraphs scrolling past) into
/// reading time and speed.
///
/// Time: each step counts up to a cap of about three times what reading it
/// should take; beyond that it was a break. Time in the background doesn't
/// count (pause/resume); the page open when reading stops does.
///
/// Speed comes from stretches of continuous reading: a stretch ends at a
/// break, a jump, going back, or flipping through (whole pages faster than
/// anyone reads), and only counts if its overall pace is believable.
public final class ReadingTracker {
    /// When the clock last started on the current position; nil while paused.
    private var at: Double?
    /// Time already spent on the current position before a pause.
    private var pending = 0.0
    private var char: Double?
    // The current stretch of continuous reading: where it started, and time in it.
    private var runChar: Double?
    private var runMs = 0.0
    // Totals not yet recorded.
    private var ms = 0.0
    private var sMs = 0.0
    private var sChars = 0.0
    private var flushAt: Double
    private let now: () -> Double
    private let speed: () -> Double
    private let record: (_ ms: Double, _ sMs: Double, _ sChars: Double) -> Void

    /// `record`: where the totals go (StatsStore.recordReading for the book). `now`: milliseconds.
    public init(
        now: @escaping () -> Double = { Date().timeIntervalSince1970 * 1000 }, speed: @escaping () -> Double,
        record: @escaping (_ ms: Double, _ sMs: Double, _ sChars: Double) -> Void
    ) {
        self.now = now
        self.speed = speed
        self.record = record
        let t = now()
        at = t
        flushAt = t
    }

    /// Longest believable time for a step of `chars` characters (at least a screenful).
    private func cap(_ chars: Double) -> Double {
        let expected = (max(chars, SCREEN_CHARS) / speed()) * 60_000
        return min(10 * 60_000, max(60_000, expected * 3))
    }

    /// Close the current stretch (up to the current position) and start a new one there.
    private func endRun() {
        let chars = char != nil && runChar != nil ? char! - runChar! : 0
        if runMs >= MIN_RUN_MS && chars > 0 && (chars / runMs) * 60_000 <= MAX_CHARS_PER_MIN {
            sMs += runMs
            sChars += chars
        }
        runChar = char
        runMs = 0
    }

    /// Move to `char` and start a new stretch there.
    private func restart(_ c: Double) {
        endRun()
        char = c
        runChar = c
    }

    /// Time on the current position so far, up to what a page could believably take.
    private func settle(_ t: Double) {
        if char != nil, let at { ms += max(0, min(t - at, cap(0) - pending)) }
        pending = 0
        at = t
        if t - flushAt > 30_000 { flush() }
    }

    /// A jump: the time on the page jumped from counts; start a new stretch here.
    public func reset(_ c: Double) {
        settle(now())
        restart(c)
    }

    /// A page turned (or scrolled) by auto page turn: the time counts as reading,
    /// but the pace is the machine's, so it isn't a sample of the reader's speed.
    public func autoTurn(_ c: Double) { reset(c) }

    public func turn(_ c: Double) {
        let t = now()
        // A turn while paused shouldn't happen; treat as resumed.
        if at == nil { at = t }
        guard let cur = char else {
            reset(c)
            return
        }
        let live = t - at!
        // Whole time spent on the position just left.
        let dt = pending + live
        let d = c - cur
        let cp = cap(abs(d))
        if d >= 0 && d < 12_000 {
            if d >= FLIP_CHARS && dt < (d / MAX_CHARS_PER_MIN) * 60_000 {
                // Flipping through whole pages: not reading. What came before stands.
                restart(c)
            } else if dt > cp {
                // A break: capped time; the stretch before it stands, this step isn't a sample.
                ms += max(0, min(live, cp - pending))
                restart(c)
            } else {
                ms += live
                runMs += dt
                char = c
            }
        } else if d < 0 && d > -12_000 {
            // Going back to re-read: time, but a new stretch.
            ms += max(0, min(live, cp - pending))
            restart(c)
        } else {
            restart(c)
        }
        pending = 0
        at = t
        if t - flushAt > 30_000 { flush() }
    }

    /// The app goes to the background: time so far on this page counts, the clock stops.
    public func pause() {
        guard let at else { return }
        let add = max(0, min(now() - at, cap(0) - pending))
        pending += add
        ms += add
        self.at = nil
        // Steps completed so far are a finished stretch; the open page carries over.
        endRun()
        flush()
    }

    /// Back in the app: the current page continues from now.
    public func resume() {
        if at == nil { at = now() }
    }

    /// Reading ends (the book is closed).
    public func stop() {
        pause()
        flush()
    }

    public func flush() {
        record(ms, sMs, sChars)
        ms = 0
        sMs = 0
        sChars = 0
        flushAt = now()
    }
}
