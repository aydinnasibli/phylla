// Names under the pins that show where everyone is in a book. Pure.

/// Where each name starts on a line `room` wide: centred under its pin, or moved aside where it would
/// touch the next one or the edge. `pins`: their centres, left to right. Nil: the names don't fit on one line.
public func labelPlaces(pins: [Double], widths: [Double], room: Double, gap: Double) -> [Double]? {
    if widths.reduce(0, +) + gap * Double(widths.count - 1) > room { return nil }
    var at = pins
    var from = 0.0
    for i in pins.indices {
        at[i] = max(from, pins[i] - widths[i] / 2)
        from = at[i] + widths[i] + gap
    }
    var to = room
    for i in pins.indices.reversed() {
        at[i] = min(at[i], to - widths[i])
        to = at[i] - gap
    }
    return at
}
