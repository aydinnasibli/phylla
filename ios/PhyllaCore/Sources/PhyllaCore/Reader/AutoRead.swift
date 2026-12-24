import Foundation

// Auto page turn / auto-scroll timing.

/// Characters per word, to talk about speed in words per minute.
public let CHARS_PER_WORD = 6.0
public let MIN_WPM = 60.0
public let MAX_WPM = 1000.0

/// Speed steps for the − / + buttons: about 10% each, rounded to 10 wpm.
public func stepWpm(_ wpm: Double, _ dir: Int) -> Double {
    let next = jsRound((wpm * (dir > 0 ? 1.1 : 1 / 1.1)) / 10) * 10
    let moved = next == wpm ? wpm + Double(dir) * 10 : next
    return min(MAX_WPM, max(MIN_WPM, moved))
}

/// How long a page of `chars` characters stays before turning, in ms (at least 2 s).
public func pageDelay(_ chars: Double, _ wpm: Double) -> Double {
    max(2000, (chars / (wpm * CHARS_PER_WORD)) * 60_000)
}

/// Scroll speed in points per second for a reading speed, from the text size:
/// characters per line (roughly half an em each) over the line height.
public func scrollSpeed(_ wpm: Double, _ textWidth: Double, _ fontSize: Double, _ lineHeight: Double) -> Double {
    let charsPerLine = max(10, textWidth / (fontSize * 0.5))
    let charsPerSecond = (wpm * CHARS_PER_WORD) / 60
    return (charsPerSecond / charsPerLine) * lineHeight
}
