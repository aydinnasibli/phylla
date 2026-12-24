import Foundation

// Text folded for matching what someone typed against a book, a title or a
// note: capitals, accents and the Turkish dotted and dotless i make no
// difference, so "kirmizi" finds "Kırmızı", "istanbul" finds "İstanbul" and
// "ILIK" finds "ılık". Every UTF-16 unit folds to exactly one unit, so a
// match's offsets in the folded text are its offsets in the original. Text
// is expected in composed form (NFC): the converter stores it that way.

private let foldTable: [UInt16] = {
    var t = [UInt16](repeating: 0, count: 0x10000)
    for u in 0..<0x10000 {
        let c = UInt16(u)
        if u < 0x80 {
            t[u] = (u >= 65 && u <= 90) ? c + 32 : c
            continue
        }
        // Turkish: I/ı and İ/i are separate pairs; matching treats all four alike.
        if c == 0x131 || c == 0x130 {
            t[u] = 0x69
            continue
        }
        guard let scalar = Unicode.Scalar(u) else {
            t[u] = c
            continue
        }
        // The letter without its accents (é → e, ş → s, ğ → g, ё → е), in lower case.
        let base = String(scalar).decomposedStringWithCanonicalMapping.utf16.first ?? c
        guard let bs = Unicode.Scalar(base) else {
            t[u] = base
            continue
        }
        let lower = Array(String(bs).lowercased().utf16)
        t[u] = lower.count == 1 ? lower[0] : base
    }
    return t
}()

/// `text` folded for matching, unit by unit.
public func foldUnits(_ units: [UInt16]) -> [UInt16] {
    var out = units
    foldTable.withUnsafeBufferPointer { t in
        for i in out.indices { out[i] = t[Int(out[i])] }
    }
    return out
}

/// One UTF-16 unit folded.
@inline(__always) public func foldUnit(_ u: UInt16) -> UInt16 { foldTable[Int(u)] }

/// `text` folded for matching; the same UTF-16 length as `text`.
public func fold(_ text: String) -> String {
    String(decoding: foldUnits(Array(text.utf16)), as: UTF16.self)
}
