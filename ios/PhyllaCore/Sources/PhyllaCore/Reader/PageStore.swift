import Foundation

// The page size measured for each layout a book was read in (see
// PageNumbers), kept in books/<id>/pages.json: the same settings give the
// same page numbers every time the book is opened. The library deletes the
// file when the book is converted again.

/// Layouts remembered per book: plenty for the settings anyone switches between.
private let KEEP = 40

/// Layout key -> weight a page holds, most recently measured last.
public typealias PageSizes = [(key: String, perPage: Double)]

public func pagesFile(_ storage: Storage, _ id: String) -> URL {
    storage.bookDir(id).appendingPathComponent("pages.json")
}

/// The page sizes saved for a book; `weight`: its total weight now, if it's complete.
public func loadPageSizes(_ storage: Storage, _ id: String, weight: Double? = nil) -> PageSizes {
    guard let s = readJson(pagesFile(storage, id))?.objectValue, s["v"]?.numberValue == 1, let layouts = s["layouts"]?.objectValue else { return [] }
    if let weight, let saved = s["weight"]?.numberValue, abs(saved - weight) > 0.5 { return [] }
    // (A dictionary has no order: the saved order is read from the file's text below.)
    var out: PageSizes = []
    for key in orderedKeys(of: pagesFile(storage, id), in: layouts) {
        if let v = layouts[key]?.numberValue, v > 0 { out.append((key, v)) }
    }
    return out
}

/// The layouts' keys in the order the file has them (most recent last).
private func orderedKeys(of file: URL, in layouts: [String: JSONValue]) -> [String] {
    guard let data = try? Data(contentsOf: file), let text = String(data: data, encoding: .utf8), let start = text.range(of: "\"layouts\"") else {
        return layouts.keys.sorted()
    }
    // Each key's first place after "layouts": keys are JSON strings, so a quoted key is found as written.
    let rest = text[start.upperBound...]
    var placed: [(Int, String)] = []
    for key in layouts.keys {
        var quoted = ""
        writeJSONString(key, to: &quoted)
        if let r = rest.range(of: quoted + ":") { placed.append((rest.distance(from: rest.startIndex, to: r.lowerBound), key)) } else { placed.append((Int.max, key)) }
    }
    return placed.sorted { $0.0 < $1.0 }.map(\.1)
}

public func savePageSizes(_ storage: Storage, _ id: String, _ sizes: PageSizes, weight: Double? = nil) {
    // Written by hand so the layouts keep their order (most recent last).
    var json = "{\"v\":1"
    if let weight { json += ",\"weight\":\(jsNumberString(weight))" }
    json += ",\"layouts\":{"
    var seen = Set<String>()
    var kept: PageSizes = []
    // A key measured again moves to the end, as Map.set on an existing key does not: the first place stays.
    for (k, v) in sizes {
        if seen.contains(k) {
            if let i = kept.firstIndex(where: { $0.key == k }) { kept[i].perPage = v }
        } else {
            seen.insert(k)
            kept.append((k, v))
        }
    }
    for (i, (k, v)) in kept.suffix(KEEP).enumerated() {
        if i > 0 { json += "," }
        writeJSONString(k, to: &json)
        json += ":\(jsNumberString(v))"
    }
    json += "}}"
    // Not saved: the numbers are measured again next time.
    try? writeJson(pagesFile(storage, id), Data(json.utf8))
}
