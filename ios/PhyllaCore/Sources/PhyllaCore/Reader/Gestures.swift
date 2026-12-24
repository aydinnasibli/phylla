import Foundation

// How taps and swipes on a page are read.

/// Fraction of the screen width at each side that turns pages; the middle opens the menu.
public let TAP_EDGE = 0.25

public enum TapZone: String, Sendable { case prev, menu, next }

/// Which zone a tap at `x` (screen coordinates) falls in.
public func tapZone(_ x: Double, _ width: Double) -> TapZone {
    if x < width * TAP_EDGE { return .prev }
    if x > width * (1 - TAP_EDGE) { return .next }
    return .menu
}

/// Movement below this (points) is a tap that wobbled, not a swipe.
public let TAP_SLOP = 24.0

public enum SwipeOutcome: String, Sendable { case next, prev, tap, none }

/// What a horizontal drag that ended with movement `dx` and velocity `vx`
/// (points/ms) means. A swipe has to travel: a short, fast flick of a tapping
/// finger used to turn pages by accident.
public func swipeOutcome(_ dx: Double, _ vx: Double, _ width: Double) -> SwipeOutcome {
    let dist = abs(dx)
    if dist < TAP_SLOP { return .tap }
    let far = dist > max(48, width * 0.12)
    let flick = dist >= 32 && abs(vx) > 0.5 && jsSign(vx) == jsSign(dx)
    if !far && !flick { return .none }
    return dx < 0 ? .next : .prev
}

private func jsSign(_ x: Double) -> Double { x > 0 ? 1 : x < 0 ? -1 : 0 }
