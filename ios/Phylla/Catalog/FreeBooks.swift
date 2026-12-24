import PhyllaCore
import Foundation
import Observation

// The free books' state in the app: the catalog (read the first time it's
// needed) and books being downloaded.

@Observable final class FreeBooks {
    static let shared = FreeBooks()

    private(set) var catalog: Catalog?
    /// Books on their way, by number: how much has arrived (0–1).
    private(set) var progress: [Int: Double] = [:]
    @ObservationIgnored private var loading = false
    @ObservationIgnored private var tasks: [Int: Task<Void, Never>] = [:]

    func load() async {
        guard catalog == nil, !loading else { return }
        loading = true
        let file = AppModel.shared.assetsDir.appendingPathComponent("catalog/gutenberg.bin")
        catalog = await Task.detached(priority: .userInitiated) { (try? Data(contentsOf: file)).flatMap { Catalog(packed: $0) } }.value
        loading = false
    }

    func onShelf(_ book: CatalogBook) -> BookEntry? { AppModel.shared.books.first { $0.fileName == book.fileName } }

    func cancel(_ id: Int) { tasks[id]?.cancel() }

    /// Download a book and put it on the shelf. `then`: called with the book once it’s there.
    func add(_ book: CatalogBook, then: ((BookEntry) -> Void)? = nil) {
        guard progress[book.id] == nil else { return }
        progress[book.id] = 0
        tasks[book.id] = Task {
            let dir = FileManager.default.temporaryDirectory.appendingPathComponent("free-\(book.id)", isDirectory: true)
            defer {
                progress[book.id] = nil
                tasks[book.id] = nil
                try? FileManager.default.removeItem(at: dir)
            }
            do {
                let file = try await download(book, into: dir)
                try Task.checkCancellation()
                switch await AppModel.shared.library.importSharedFile(file) {
                case .book(let b, let duplicate):
                    // Until it's converted (and says its own title) it has the catalog's.
                    if !duplicate {
                        AppModel.shared.library.update(b.id) {
                            if $0.status == .processing {
                                $0.title = book.title
                                $0.author = book.author
                            }
                        }
                    }
                    then?(b)
                case .failed(.space):
                    Alerts.alert("Not enough free space", "There isn’t enough free space on this phone for this book. Free some up, then try again.")
                default:
                    Alerts.alert("Couldn’t add this book", "What arrived isn’t a book the app can open. Try again later.")
                }
            } catch {
                if !Task.isCancelled { Alerts.alert("Couldn’t get this book", "Check the internet connection and try again.") }
            }
        }
    }

    private func download(_ book: CatalogBook, into dir: URL) async throws -> URL {
        var req = URLRequest(url: book.epubURL, timeoutInterval: 20)
        req.setValue(USER_AGENT, forHTTPHeaderField: "User-Agent")
        let watcher = ProgressWatcher { p in
            Task { @MainActor in
                if FreeBooks.shared.progress[book.id] != nil { FreeBooks.shared.progress[book.id] = p }
            }
        }
        let (tmp, res) = try await URLSession.shared.download(for: req, delegate: watcher)
        guard let http = res as? HTTPURLResponse, (200..<300).contains(http.statusCode) else { throw URLError(.badServerResponse) }
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        let file = dir.appendingPathComponent(book.fileName)
        try? FileManager.default.removeItem(at: file)
        try FileManager.default.moveItem(at: tmp, to: file)
        return file
    }
}

/// Tells how far a download is, a hundredth at a time.
nonisolated private final class ProgressWatcher: NSObject, URLSessionTaskDelegate, @unchecked Sendable {
    private let tell: @Sendable (Double) -> Void
    private var observation: NSKeyValueObservation?

    init(_ tell: @escaping @Sendable (Double) -> Void) { self.tell = tell }

    func urlSession(_ session: URLSession, didCreateTask task: URLSessionTask) {
        observation = task.progress.observe(\.fractionCompleted) { [tell] p, _ in tell((p.fractionCompleted * 100).rounded() / 100) }
    }
}
