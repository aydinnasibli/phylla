import Foundation

// A book's new conversion (by a newer converter, complete in next/) put in
// place of its old one, its marks and reading place moved along (Remap).
// The swap is planned in next/commit.json first, so that a swap cut short by
// the app being killed is finished at the next start (Library.load).

/// Read access to a conversion in `root` (a book's folder or its next/).
public func conversionAt(_ root: URL, _ m: Manifest) -> Conversion {
    Conversion(chunks: m.chunks, totalBlocks: m.totalBlocks, totalChars: m.totalChars) { i in
        try ChunkJSON.decode(try Data(contentsOf: root.appendingPathComponent("c").appendingPathComponent("\(i).json")))
    }
}

/// What finishSwap() does, saved before it starts so that it can be finished after a restart.
struct SwapPlan: Codable {
    struct Patch: Codable {
        var position: Position?
        var percent: Double?
        var title: String?
        var author: String?
        var format: BookFormat?
        var coverFile: String?
    }

    /// Converter versions of the conversion replaced and of the one taking over.
    var from: Int?
    var to: Int
    var annotations: Annotations
    var patch: Patch
    /// The marks (marksKey) and reading place the plan was made from, and the marks it makes.
    var basis: String
    var place: Position?
    var result: String
}

/// A book's marks as one value, to tell whether they are still what a plan was made from.
func marksKey(_ a: Annotations) -> String {
    func lines<T: Encodable>(_ list: [T]) -> String {
        list.compactMap { x -> String? in
            guard let data = try? JSONEncoder().encode(x), let v = JSONValue.parse(data) else { return nil }
            return v.serialized()
        }.sorted().joined(separator: "\n")
    }
    return hashBytes(Array("\(lines(a.highlights))\n--\n\(lines(a.bookmarks))".utf8))
}

extension Library {
    /// Read access to a book's conversion (for finding its marks by their text), if it has one.
    public func bookConversion(_ id: String, _ manifest: Manifest? = nil) -> Conversion? {
        guard let m = manifest ?? store.loadManifest(id) else { return nil }
        return conversionAt(storage.bookDir(id), m)
    }

    /// The reader's page numbers for a book, worked out for the conversion it has.
    func pagesJson(_ id: String) -> URL { pagesFile(storage, id) }

    /// Keep a copy of a book's annotations as they are, just before they are
    /// moved off conversion version `v` (annotations.v1.json).
    func keepAnnotations(_ id: String, _ v: Int?) {
        let dir = storage.bookDir(id)
        let ann = dir.appendingPathComponent("annotations.json")
        guard fileExists(ann) else { return }
        let copy = dir.appendingPathComponent("annotations.v\(v ?? 1).json")
        // The copy is a precaution; the marks themselves move on.
        try? FileManager.default.removeItem(at: copy)
        try? FileManager.default.copyItem(at: ann, to: copy)
    }

    /// The conversion in next/, if one by this converter is complete there (its manifest is written last).
    func finishedNext(_ id: String) -> Manifest? {
        guard let m = store.readManifest(storage.nextDir(id).appendingPathComponent("manifest.json")), m.v == ENGINE_VERSION else { return nil }
        return m
    }

    func dropNext(_ id: String) {
        try? FileManager.default.removeItem(at: storage.nextDir(id))
    }

    private func planFile(_ id: String) -> URL { storage.nextDir(id).appendingPathComponent("commit.json") }

    /// Put a book's new conversion (complete in next/) in place of its old one,
    /// its marks moved along. Marks are found on both conversions in the
    /// background; the swap itself is done in one go after checking that nothing
    /// changed meanwhile. Not while the book is open (.open: once it's closed).
    func swapIn(_ id: String, _ m: Manifest, _ pause: @escaping Pause) async throws -> SwapResult {
        let fresh = conversionAt(storage.nextDir(id), m)
        for _ in 0..<3 {
            guard let book = book(id) else { return .done }
            if store.isBookOpen(id) || store.swapsAreHeld { return .open }
            let ann = annotations.annotations(id)
            let version = annotations.version
            let old = store.loadManifest(id)
            let oldConv = old.map { conversionAt(storage.bookDir(id), $0) }
            let set = try await ownMarks(oldConv, ann, book.position, book.percent, pause)
            let moved = try await moveMarks(set, fresh, toc: m.toc, pause: pause)
            guard let now = self.book(id) else { return .done }
            if store.isBookOpen(id) || store.swapsAreHeld { return .open }
            // A note edited or the place saved meanwhile: found again with the change.
            if annotations.version != version || annotations.annotations(id) != ann || now.position != book.position { continue }
            let place = movedPlace(position: now.position, percent: now.percent, openedAt: now.openedAt, set, moved)
            let result = withMoved(ann, set, moved)
            var patch = SwapPlan.Patch(format: m.format)
            if let place {
                patch.position = place.position
                patch.percent = place.percent
            }
            if now.titleEdited != true {
                patch.title = m.title
                patch.author = m.author
            }
            if let c = m.cover, case .file(let name)? = m.images[c] { patch.coverFile = name }
            let plan = SwapPlan(
                from: old?.v ?? now.engine, to: m.v, annotations: result, patch: patch, basis: marksKey(ann), place: now.position, result: marksKey(result))
            // The manifest is complete (it may still be the .tmp of a save cut short): in place under its name.
            let nm = storage.nextDir(id).appendingPathComponent("manifest.json")
            if !fileExists(nm) { try writeJson(nm, encoding: m) }
            try writeJson(planFile(id), encoding: plan)
            if try finishSwap(id) { return .done }
        }
        // Its marks keep changing (edited in Highlights & notes): another time.
        return .busy
    }

    /// Carry out a swap planned in next/commit.json. Every step can run again:
    /// the app may close at any point, and this runs again at the next start
    /// before anything reads the book. Once the library says the book has the
    /// new conversion, the rest was done before, so a plan is never carried out
    /// twice; and it is only carried out on the marks and place it was made
    /// from (or once its marks are saved). False: there was no plan to carry out.
    @discardableResult
    func finishSwap(_ id: String) throws -> Bool {
        guard readJson(planFile(id), valid: isPlan) != nil, let plan = readJson(planFile(id), as: SwapPlan.self) else { return false }
        if let book = book(id), book.engine != plan.to {
            let fm = FileManager.default
            let dir = storage.bookDir(id)
            let next = storage.nextDir(id)
            let marks = marksKey(annotations.annotations(id))
            // Saved before the app closed: the rest follows.
            let saved = marks == plan.result
            if !saved && (marks != plan.basis || book.position != plan.place) {
                removeJson(planFile(id))
                return false
            }
            if !saved {
                keepAnnotations(id, plan.from)
                do {
                    // The moved marks first: if they can't be saved (the phone is
                    // full), nothing else has changed, and the plan is made again another time.
                    try annotations.replace(id, plan.annotations)
                } catch {
                    removeJson(planFile(id))
                    throw error
                }
            }
            for name in ["c", "img"] {
                let fresh = next.appendingPathComponent(name)
                if !fileExists(fresh) { continue }
                let old = dir.appendingPathComponent(name)
                if fileExists(old) { try fm.removeItem(at: old) }
                try fm.moveItem(at: fresh, to: old)
            }
            let nm = next.appendingPathComponent("manifest.json")
            if fileExists(nm) {
                // The old manifest's saved copies must not be read for the new chunks.
                for f in savedCopies(storage.manifestFile(id)) where fileExists(f) { try fm.removeItem(at: f) }
                if fileExists(storage.manifestFile(id)) { try fm.removeItem(at: storage.manifestFile(id)) }
                try fm.moveItem(at: nm, to: storage.manifestFile(id))
            }
            for f in savedCopies(pagesJson(id)) + [pagesJson(id)] where fileExists(f) { try fm.removeItem(at: f) }
            let p = plan.patch
            update(id) {
                if let pos = p.position { $0.position = pos }
                if let pct = p.percent { $0.percent = pct }
                if let t = p.title { $0.title = t }
                if let a = p.author { $0.author = a }
                if let f = p.format { $0.format = f }
                $0.coverFile = p.coverFile
                $0.upgradeFailed = nil
                $0.engine = plan.to
            }
            store.flush()
        }
        // Done: the plan goes first (with its saved copies), so it can't be carried out again.
        removeJson(planFile(id))
        dropNext(id)
        return true
    }
}

enum SwapResult { case done, open, busy }

private func isPlan(_ v: JSONValue) -> Bool {
    guard let o = v.objectValue, o["to"]?.numberValue != nil, o["basis"]?.stringValue != nil, o["result"]?.stringValue != nil, o["patch"]?.objectValue != nil,
        let a = o["annotations"]?.objectValue, a["highlights"]?.arrayValue != nil, a["bookmarks"]?.arrayValue != nil
    else { return false }
    return true
}
