import Foundation

// Reader-side access to a converted book: loads chunks on demand (keeping a
// small cache), maps positions to percentages, and extracts images lazily.

private let CACHE_CHUNKS = 12

/// A converted book as the reader reads it. Not thread-safe: use it from one place (the reader's actor).
public final class BookData {
    public let id: String
    public let storage: Storage
    /// The original file (pictures are taken out of it on first use).
    public let sourceURL: URL

    public private(set) var chunks: [[Int]] = []
    /// Page space of each chunk (see Manifest.weights); nil for books converted before weights existed.
    public private(set) var weights: [Int]?
    /// The chunks that start a chapter (Manifest.opens); nil for books converted before the converter told them.
    public private(set) var opens: [Int]?
    public private(set) var totalBlocks = 0
    public private(set) var totalChars = 0
    /// True once conversion has finished.
    public private(set) var complete = false
    /// Conversion progress while processing (0..1).
    public private(set) var progress = 1.0
    public private(set) var toc: [TocEntry] = []
    public private(set) var manifest: Manifest?

    private var cache: [Int: [Block]] = [:]
    private var lru: [Int] = []
    /// Chunks the reader shows: never dropped from the cache.
    private var kept: Set<Int> = []
    private var src: FileByteSource?
    private var zip: ZipArchive??
    private var imageSizes: [String: ImageInfo?] = [:]

    public init(id: String, storage: Storage, sourceURL: URL) {
        self.id = id
        self.storage = storage
        self.sourceURL = sourceURL
    }

    public func setManifest(_ m: Manifest) {
        manifest = m
        chunks = m.chunks
        weights = m.weights?.count == m.chunks.count ? m.weights : nil
        opens = m.opens
        totalBlocks = m.totalBlocks
        totalChars = m.totalChars
        toc = m.toc
        complete = true
        progress = 1
    }

    public func setLive(_ live: LiveBook) {
        if complete { return }
        chunks = live.chunks
        weights = live.weights?.count == live.chunks.count ? live.weights : nil
        opens = live.opens
        totalBlocks = live.totalBlocks
        totalChars = live.totalChars
        progress = live.progress
    }

    public var chunkCount: Int { chunks.count }

    /// Total characters, estimated from progress while the book is still converting.
    public var estimatedChars: Double {
        if complete { return Double(totalChars) }
        return progress > 0.01 ? Double(totalChars) / progress : Double(totalChars) * 10
    }

    /// What page numbers are counted in: the converter's weights ("w"), or characters ("c") for books without them.
    public var weightUnit: String { weights != nil ? "w" : "c" }

    /// How much page space chunk `i` takes (see weightUnit).
    public func chunkWeight(_ i: Int) -> Double {
        if let w = weights { return i < w.count ? Double(w[i]) : 0 }
        return Double(chunkChars(i))
    }

    /// The weight of every chunk converted so far.
    public func chunkWeights() -> [Double] {
        weights?.map(Double.init) ?? chunks.indices.map { Double(chunkChars($0)) }
    }

    /// The whole book's weight, estimated from progress while it's still converting.
    public var estimatedWeight: Double {
        let known = chunks.indices.reduce(0.0) { $0 + chunkWeight($1) }
        if complete { return known }
        return progress > 0.01 ? known / progress : known * 10
    }

    private func first(_ i: Int) -> Int { chunks[i].first ?? 0 }
    func charsAt(_ i: Int) -> Int { chunks[i].count > 1 ? chunks[i][1] : 0 }

    public func chunkStart(_ i: Int) -> Int { i >= 0 && i < chunks.count ? first(i) : totalBlocks }

    public func chunkEnd(_ i: Int) -> Int { i + 1 < chunks.count ? first(i + 1) : totalBlocks }

    /// Characters in chunk `i`.
    public func chunkChars(_ i: Int) -> Int {
        let start = i >= 0 && i < chunks.count ? charsAt(i) : 0
        let end = i + 1 < chunks.count ? charsAt(i + 1) : totalChars
        return max(0, end - start)
    }

    public func chunkOf(_ block: Int) -> Int {
        var lo = 0
        var hi = chunks.count - 1
        while lo < hi {
            let mid = (lo + hi + 1) >> 1
            if first(mid) <= block { lo = mid } else { hi = mid - 1 }
        }
        return max(0, lo)
    }

    /// Whether chunk `i` goes on from the one before on its last page (page
    /// mode): the two were cut apart only for size, in the middle of a chapter.
    public func joins(_ i: Int) -> Bool {
        joinsBefore(i, chars: { self.chunkChars($0) }, blocks: { self.chunkEnd($0) - self.chunkStart($0) }, opens: opens)
    }

    /// The chunk holding character `n` of the book.
    public func chunkOfChar(_ n: Double) -> Int {
        var lo = 0
        var hi = chunks.count - 1
        while lo < hi {
            let mid = (lo + hi + 1) >> 1
            if Double(charsAt(mid)) <= n { lo = mid } else { hi = mid - 1 }
        }
        return max(0, lo)
    }

    /// How far into its chunk a position is (0..1), in characters.
    public func fractionInChunk(_ pos: Position) -> Double {
        let c = chunkOf(pos.b)
        let chars = chunkChars(c)
        guard chars > 0 else { return 0 }
        let start = c < chunks.count ? charsAt(c) : 0
        return min(1, max(0, Double(charOffset(pos) - start) / Double(chars)))
    }

    /// The block at a fraction of the book, at once, without reading anything:
    /// exact to the chunk, estimated inside it.
    public func blockAtFraction(_ fraction: Double) -> Int {
        if chunks.isEmpty { return 0 }
        let target = max(0, min(Double(totalChars - 1), fraction * estimatedChars))
        let c = chunkOfChar(target)
        let chars = chunkChars(c)
        let blocks = chunkEnd(c) - chunkStart(c)
        let f = chars > 0 ? (target - Double(charsAt(c))) / Double(chars) : 0
        return chunkStart(c) + min(max(0, blocks - 1), Int((f * Double(blocks)).rounded(.down)))
    }

    public func cached(_ i: Int) -> [Block]? { cache[i] }

    public func block(_ b: Int) -> Block? {
        let i = chunkOf(b)
        guard let blocks = cache[i] else { return nil }
        let k = b - chunkStart(i)
        return k >= 0 && k < blocks.count ? blocks[k] : nil
    }

    /// The chunks the reader shows now: kept in memory until it shows others.
    public func keep<S: Sequence>(_ chunks: S) where S.Element == Int { kept = Set(chunks) }

    /// Load a chunk (from the cache if it's there). Throws if its file can't be read (a damaged book).
    public func loadChunk(_ i: Int) throws -> [Block] {
        if let hit = cache[i] {
            // refresh LRU order
            if let at = lru.firstIndex(of: i) { lru.remove(at: at) }
            lru.append(i)
            return hit
        }
        let data = try Data(contentsOf: storage.chunkFile(id, i))
        let blocks = try ChunkJSON.decode(data)
        cache[i] = blocks
        lru.append(i)
        trim()
        return blocks
    }

    /// Drop the chunks used longest ago, beyond the cache's size; never the ones the reader shows.
    private func trim() {
        var k = 0
        while cache.count > CACHE_CHUNKS && k < lru.count {
            let c = lru[k]
            if kept.contains(c) {
                k += 1
            } else {
                cache[c] = nil
                lru.remove(at: k)
            }
        }
    }

    /// Characters before a position. Needs the position's chunk loaded.
    public func charOffset(_ pos: Position) -> Int {
        let i = chunkOf(pos.b)
        var n = i < chunks.count ? charsAt(i) : 0
        guard let blocks = cache[i] else { return n }
        let start = chunkStart(i)
        var b = start
        while b < pos.b && b - start < blocks.count {
            n += blocks[b - start].length
            b += 1
        }
        let k = pos.b - start
        if k >= 0 && k < blocks.count { n += min(pos.o, blocks[k].length) }
        return n
    }

    public func fraction(_ pos: Position) -> Double {
        let total = estimatedChars
        return total > 0 ? min(1, Double(charOffset(pos)) / total) : 0
    }

    /// `fraction` at once also where the position's chunk isn't loaded: estimated inside it then.
    public func roughFraction(_ pos: Position) -> Double {
        let c = chunkOf(pos.b)
        if cache[c] != nil { return fraction(pos) }
        let start = chunkStart(c)
        let inside = Double(pos.b - start) / Double(max(1, chunkEnd(c) - start))
        let total = estimatedChars
        return total > 0 && c < chunks.count ? min(1, (Double(charsAt(c)) + inside * Double(chunkChars(c))) / total) : 0
    }

    /// Position at a fraction of the book (progress slider, go to page), down to the character.
    public func positionAt(_ fraction: Double) throws -> Position {
        if chunks.isEmpty { return Position(b: 0, o: 0) }
        let target = max(0, min(Double(totalChars - 1), fraction * estimatedChars))
        let lo = chunkOfChar(target)
        let blocks = try loadChunk(lo)
        var n = Double(charsAt(lo))
        for (k, blk) in blocks.enumerated() {
            let len = Double(blk.length)
            // Inside a long paragraph, the page with that character, not the one where the paragraph starts.
            if n + len > target { return Position(b: first(lo) + k, o: Int((target - n).rounded(.down))) }
            n += len
        }
        return Position(b: first(lo) + blocks.count - 1, o: 0)
    }

    /// The language of the book's text, guessed from the chunk at `at` (books
    /// converted before languages were worked out); nil when the text doesn't tell.
    public func guessLanguage(at: Position) -> String? {
        if chunks.isEmpty { return nil }
        guard let blocks = try? loadChunk(min(chunkOf(at.b), chunks.count - 1)) else { return nil }
        var sample = ""
        var len = 0
        for b in blocks {
            if len > 6000 { break }
            if b.r != nil {
                let t = b.text + "\n"
                sample += t
                len += t.utf16.count
            }
        }
        return PhyllaCore.guessLanguage(sample)
    }

    /// The table of contents entry a block falls under.
    public func chapterAt(_ block: Int) -> TocEntry? {
        var found: TocEntry?
        for t in toc {
            if t.b <= block { found = t } else { break }
        }
        return found
    }

    /// Known size of an image (after imageInfo found it), for synchronous layout.
    public func knownImage(_ key: String) -> ImageInfo?? { imageSizes[key] }

    /// An image key's file and pixel size, extracting it on first use. While
    /// the book is still being converted a picture may not be there yet (FB2
    /// keeps them at the end of the file): that isn't remembered, so it's
    /// looked for again next time. `between`: called between slices of a big
    /// one taken out of the book's ZIP (to give way, or throw to stop).
    public func imageInfo(_ key: String, between: (() throws -> Void)? = nil) -> ImageInfo? {
        if let known = imageSizes[key] { return known }
        let final = complete
        let info = (try? resolveImage(key, between)).flatMap { $0 }.flatMap(sizeOf)
        if info != nil || final { imageSizes[key] = .some(info) }
        return info
    }

    private func write(_ url: URL, _ bytes: [UInt8]) throws {
        try ensureDir(url.deletingLastPathComponent())
        try Data(bytes).write(to: url)
    }

    private func resolveImage(_ key: String, _ between: (() throws -> Void)?) throws -> URL? {
        let ref = manifest?.images[key]
        let safe = safeImageName(key)
        switch ref {
        case .file(let name)?:
            return storage.imageFile(id, name)
        case .pdb(let offset, let length, let ext)?:
            let out = storage.imageFile(id, "p_\(safe).\(ext)")
            if !fileExists(out) { try write(out, try source().read(offset, length)) }
            return out
        case .zip(let offset, let compressedSize, let size, let method, let ext)?:
            let out = storage.imageFile(id, "z_\(safe).\(ext)")
            if fileExists(out) { return out }
            if let between, let zip = archive() {
                try write(out, try unzip(zip, ZipEntry(name: key, method: method, compressedSize: compressedSize, size: size, offset: offset, encrypted: false), between))
            } else {
                try write(out, try readZipData(try source(), offset, compressedSize, size, method))
            }
            return out
        case nil:
            break
        }
        // Still converting: look the image up directly. FB2 pictures are already
        // written, named after their id.
        for ext in ["jpg", "png", "gif", "svg"] {
            let f = storage.imageFile(id, "b_\(safeChars(key)).\(ext)")
            if fileExists(f) { return f }
        }
        if let zip = archive(), let e = zip.find(key) {
            let ext = imageExtension(key) ?? "jpg"
            let out = storage.imageFile(id, "z_\(safe).\(ext)")
            if !fileExists(out) { try write(out, between != nil ? try unzip(zip, e, between!) : try zip.read(e)) }
            return out
        }
        return nil
    }

    private func source() throws -> FileByteSource {
        if let src { return src }
        let s = try FileByteSource(url: sourceURL)
        src = s
        return s
    }

    private func archive() -> ZipArchive? {
        if let zip { return zip }
        var z: ZipArchive?
        if let s = try? source() {
            let head = s.read(0, 2)
            if head.count == 2 && head[0] == 0x50 && head[1] == 0x4B { z = try? ZipArchive.open(s) }
        }
        zip = .some(z)
        return z
    }

    public func close() {
        src?.close()
        src = nil
        zip = nil
    }

    /// The manifest saved for a book, if it has a complete conversion.
    public static func manifest(_ storage: Storage, _ id: String) -> Manifest? {
        readJson(storage.manifestFile(id), as: Manifest.self)
    }
}

/// /\.([a-z0-9]{2,5})$/i, lower case.
private func imageExtension(_ key: String) -> String? {
    guard let dot = key.lastIndex(of: ".") else { return nil }
    let ext = key[key.index(after: dot)...]
    guard ext.count >= 2 && ext.count <= 5, ext.unicodeScalars.allSatisfy({ $0.isASCII && ($0.properties.isAlphabetic || ("0"..."9").contains($0)) }) else {
        return nil
    }
    return ext.lowercased()
}

/// A picture taken out of the book's ZIP a slice at a time, `between` called between them.
private func unzip(_ zip: ZipArchive, _ e: ZipEntry, _ between: () throws -> Void) throws -> [UInt8] {
    if e.size > MAX_READ_BYTES || e.compressedSize > MAX_READ_BYTES { throw EngineFailure("Picture too big: \(e.name)") }
    var out = [UInt8]()
    out.reserveCapacity(e.size)
    try withoutActuallyEscaping(between) { pause in
        try zip.stream(e, { out.append(contentsOf: $0) }, between: { _ in try pause() })
    }
    return out
}

/// A picture's size: SVGs from their own markup, others from their header.
private func sizeOf(_ url: URL) -> ImageInfo? {
    guard let h = try? FileHandle(forReadingFrom: url) else { return nil }
    defer { try? h.close() }
    let head = [UInt8]((try? h.read(upToCount: 64 * 1024)) ?? Data())
    if url.pathExtension.lowercased() == "svg" {
        let text = String(decoding: head.prefix(8192).map { $0 }, as: UTF8.self)
        guard let s = svgSize(text) else { return nil }
        return ImageInfo(uri: url.absoluteString, width: s.width, height: s.height)
    }
    guard let s = pictureSize(head) else { return nil }
    return ImageInfo(uri: url.absoluteString, width: Double(s.width), height: Double(s.height))
}
