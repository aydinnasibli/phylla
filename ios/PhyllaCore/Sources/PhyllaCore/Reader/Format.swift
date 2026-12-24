import Foundation

// Numbers as the app shows them.

public func formatBytes(_ n: Int) -> String {
    if n >= 1024 * 1024 {
        let mb = Double(n) / 1024 / 1024
        return n >= 100 * 1024 * 1024 ? "\(Int(jsRound(mb))) MB" : "\(String(format: "%.1f", mb)) MB"
    }
    return "\(max(1, Int(jsRound(Double(n) / 1024)))) KB"
}

/// "< 1 min", "3 min", "1 h 20 min".
public func formatMinutes(_ min: Double) -> String {
    if min < 0.5 { return "< 1 min" }
    let m = max(1, Int(jsRound(min)))
    if m < 60 { return "\(m) min" }
    let h = m / 60
    let r = m % 60
    return r != 0 ? "\(h) h \(r) min" : "\(h) h"
}

/// "1 highlight", "3 highlights".
public func plural(_ n: Int, _ one: String, _ many: String) -> String { "\(n) \(n == 1 ? one : many)" }

/// "27 October 2026", in the phone's language.
public func formatLongDate(_ ms: Double, locale: Locale = .current) -> String {
    let f = DateFormatter()
    f.locale = locale
    f.setLocalizedDateFormatFromTemplate("dMMMMy")
    return f.string(from: Date(timeIntervalSince1970: ms / 1000))
}
