import Foundation

// Platform-neutral I/O contracts, so the engine runs the same in the app and
// in tests. Conversion runs on a background thread: where the TypeScript
// version paused to let the UI breathe, this one only checks whether it has
// been cancelled.

// Numbers read out of file headers: ZIP stores them little-endian, Palm
// databases (MOBI) and most picture formats big-endian. A byte past the end
// reads as 0, which the formats' checks then reject.

@inline(__always) func byteAt(_ b: [UInt8], _ o: Int) -> Int { o >= 0 && o < b.count ? Int(b[o]) : 0 }
@inline(__always) func le16(_ b: [UInt8], _ o: Int) -> Int { byteAt(b, o) | (byteAt(b, o + 1) << 8) }
@inline(__always) func le32(_ b: [UInt8], _ o: Int) -> Int {
    byteAt(b, o) | (byteAt(b, o + 1) << 8) | (byteAt(b, o + 2) << 16) | (byteAt(b, o + 3) << 24)
}
@inline(__always) func le64(_ b: [UInt8], _ o: Int) -> Int { le32(b, o) + le32(b, o + 4) * 0x1_0000_0000 }
@inline(__always) func be16(_ b: [UInt8], _ o: Int) -> Int { (byteAt(b, o) << 8) | byteAt(b, o + 1) }
@inline(__always) func be32(_ b: [UInt8], _ o: Int) -> Int {
    (byteAt(b, o) << 24) | (byteAt(b, o + 1) << 16) | (byteAt(b, o + 2) << 8) | byteAt(b, o + 3)
}

/// Random-access bytes of a book file.
public protocol ByteSource: AnyObject {
    var size: Int { get }
    /// Read up to `length` bytes at `offset` (fewer past the end).
    func read(_ offset: Int, _ length: Int) -> [UInt8]
}

/// Bytes held in memory (tests, small files).
public final class MemoryByteSource: ByteSource, @unchecked Sendable {
    public let bytes: [UInt8]
    public init(_ bytes: [UInt8]) { self.bytes = bytes }
    public convenience init(_ data: Data) { self.init([UInt8](data)) }
    public var size: Int { bytes.count }
    public func read(_ offset: Int, _ length: Int) -> [UInt8] {
        let a = max(0, min(offset, bytes.count))
        let b = max(a, min(bytes.count, offset + max(0, length)))
        return Array(bytes[a..<b])
    }
}

/// Random-access reads through a file handle; nothing is loaded up front.
public final class FileByteSource: ByteSource, @unchecked Sendable {
    private let handle: FileHandle
    public let size: Int

    public init(url: URL) throws {
        handle = try FileHandle(forReadingFrom: url)
        let end = try handle.seekToEnd()
        size = Int(end)
    }

    // pread, not FileHandle.read: each FileHandle read returns an autoreleased
    // NSData, and a conversion is one long job whose thread never drains its
    // pool, so a 600 MB book kept every byte it read alive until the end.
    public func read(_ offset: Int, _ length: Int) -> [UInt8] {
        let n = max(0, min(length, size - offset))
        if n == 0 || offset < 0 { return [] }
        let fd = handle.fileDescriptor
        var out = [UInt8](repeating: 0, count: n)
        var got = 0
        out.withUnsafeMutableBytes { buf in
            while got < n {
                let r = pread(fd, buf.baseAddress! + got, n - got, off_t(offset + got))
                if r > 0 {
                    got += r
                } else if r < 0 && errno == EINTR {
                    continue
                } else {
                    break
                }
            }
        }
        if got < n { out.removeSubrange(got...) }
        return out
    }

    public func close() {
        try? handle.close()
    }

    deinit {
        try? handle.close()
    }
}

/// Where a chunk sits in the book, reported as soon as it's written.
public struct ChunkInfo: Sendable, Equatable {
    public var firstBlock: Int
    public var firstChar: Int
    public var blocks: Int
    public var chars: Int
    /// Page space the chunk takes (see Manifest.weights).
    public var weight: Int?
    /// The chunk starts a chapter (see Manifest.opens).
    public var opens: Bool
}

/// Where a conversion's output goes.
public protocol BookSink: AnyObject {
    func writeChunk(_ index: Int, json: Data, info: ChunkInfo) throws
    func writeImage(_ name: String, data: Data) throws
    func writeImageBase64(_ name: String, base64: String) throws
}

public struct BookMeta: Sendable, Equatable {
    public var title: String?
    public var author: String?
    /// File name of the extracted cover image.
    public var coverFile: String?
}

/// What a conversion reads from and reports to.
public struct IngestContext {
    public var src: ByteSource
    public var sink: BookSink
    /// Fraction 0..1 of the work done.
    public var progress: (Double) -> Void
    /// Called between slices of work: throws (CancelledError) to stop the conversion.
    public var checkpoint: () throws -> Void
    /// Fallback title when the file carries none (usually the file name).
    public var fallbackTitle: String
    /// Called as soon as title/author/cover are known, before the text is done.
    public var meta: ((BookMeta) -> Void)?

    public init(
        src: ByteSource, sink: BookSink, fallbackTitle: String, progress: @escaping (Double) -> Void = { _ in },
        checkpoint: @escaping () throws -> Void = {}, meta: ((BookMeta) -> Void)? = nil
    ) {
        self.src = src
        self.sink = sink
        self.progress = progress
        self.checkpoint = checkpoint
        self.fallbackTitle = fallbackTitle
        self.meta = meta
    }
}

/// A problem with the book itself, already worded for the reader: shown as is.
public struct BookError: Error, LocalizedError, Equatable, Sendable {
    public let message: String
    /// Raised by the Kindle (MOBI/AZW3) reader (MobiError in the TypeScript).
    public let kindle: Bool
    public init(_ message: String, kindle: Bool = false) {
        self.message = message
        self.kindle = kindle
    }
    public var errorDescription: String? { message }
}

public struct CancelledError: Error, Sendable {
    public init() {}
}

/// The title of a book whose file gives no name (e.g. shared from a chat app).
public let UNTITLED = "Untitled"

/// A book whose file stops partway (a download that didn't finish), in the same words for every format.
public let CUT_SHORT = "This book is damaged: the file is cut short (its download may not have finished)."

/// Why a copy-protected book can't be opened, in the same words for every format.
public let DRM_MESSAGE = "This book is copy-protected (DRM), so it can only be read in the app of the store it came from."

/// Bytes read per slice. Big enough to be efficient, small enough to stay responsive.
public let READ_SLICE = 64 * 1024
