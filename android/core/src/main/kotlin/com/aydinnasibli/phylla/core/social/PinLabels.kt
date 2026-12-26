// Names under the pins that show where everyone is in a book. Pure.
package com.aydinnasibli.phylla.core.social

/**
 * Where each name starts on a line `room` wide: centred under its pin, or
 * moved aside where it would touch the next one or the edge. `pins`: their
 * centres, left to right. Null: the names don't fit on one line.
 */
fun labelPlaces(pins: List<Double>, widths: List<Double>, room: Double, gap: Double): List<Double>? {
    if (widths.sum() + gap * (widths.size - 1) > room) return null
    val at = DoubleArray(pins.size)
    var from = 0.0
    for (i in pins.indices) {
        at[i] = maxOf(from, pins[i] - widths[i] / 2)
        from = at[i] + widths[i] + gap
    }
    var to = room
    for (i in pins.indices.reversed()) {
        at[i] = minOf(at[i], to - widths[i])
        to = at[i] - gap
    }
    return at.toList()
}
