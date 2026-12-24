import PhyllaCore
import Foundation
import Observation
import UIKit

// The app's one library (the shelf and the stores beside it), made when the
// app starts, with the stores' state kept as observable values for the
// screens: each store says when it changed and the value here is read again.

@MainActor @Observable final class AppModel {
    static let shared = AppModel()

    @ObservationIgnored let storage: Storage
    @ObservationIgnored let library: Library
    @ObservationIgnored let settingsStore: SettingsStore
    @ObservationIgnored let collections: CollectionsStore
    @ObservationIgnored let crashLog: CrashLog
    @ObservationIgnored let hyphenation: Hyphenation
    @ObservationIgnored let lookup = Lookup()
    /// The app's bundled assets (the book page, reading fonts, hyphenation patterns).
    @ObservationIgnored let assetsDir: URL
    @ObservationIgnored let build: Int

    private(set) var books: [BookEntry] = []
    private(set) var shelves: Shelves
    private(set) var settings: ReaderSettings
    private(set) var crashes: [Crash]
    /// Conversions under way: what's been converted so far, by book.
    private(set) var live: [String: LiveBook] = [:]
    /// Goes up whenever any book's highlights or bookmarks change.
    private(set) var annotationsVersion = 0
    private(set) var statsVersion = 0
    /// Files handed over by other apps being added now.
    var addingShared = 0

    private init() {
        let fm = FileManager.default
        let support = (try? fm.url(for: .applicationSupportDirectory, in: .userDomainMask, appropriateFor: nil, create: true))
            ?? fm.temporaryDirectory
        let root = support.appendingPathComponent("Phylla", isDirectory: true)
        try? fm.createDirectory(at: root, withIntermediateDirectories: true)
        storage = Storage(root: root)
        assetsDir = Bundle.main.resourceURL!.appendingPathComponent("assets", isDirectory: true)
        build = Int(Bundle.main.object(forInfoDictionaryKey: "CFBundleVersion") as? String ?? "") ?? 0
        crashLog = CrashLog(storage: storage, build: build)
        hyphenation = Hyphenation(assets: assetsDir)
        let traits = UITraitCollection.current
        let scale = UIFontMetrics(forTextStyle: .body).scaledValue(
            for: 100, compatibleWith: UITraitCollection(preferredContentSizeCategory: UIApplication.shared.preferredContentSizeCategory)) / 100
        settingsStore = SettingsStore(storage: storage, firstRun: firstRunSettings(dark: traits.userInterfaceStyle == .dark, fontScale: Double(scale)))
        library = Library(storage: storage)
        collections = CollectionsStore(storage: storage, library: library.store)
        shelves = collections.shelves
        settings = settingsStore.settings
        crashes = crashLog.crashes

        library.recordError = { [crashLog] e in crashLog.record(.error, e) }
        library.store.onChange = { [weak self] in
            guard let self else { return }
            self.books = self.library.books
        }
        library.store.onLiveChange = { [weak self] id in
            guard let self else { return }
            self.live[id] = self.library.store.liveBook(id)
        }
        library.annotations.onChange = { [weak self] _ in
            self?.annotationsVersion += 1
            Friends.shared.highlightsChanged()
        }
        library.stats.onChange = { [weak self] _ in self?.statsVersion += 1 }
        collections.onChange = { [weak self] s in self?.shelves = s }
        settingsStore.onChange = { [weak self] s in
            Task { @MainActor in self?.settings = s }
        }
        crashLog.onChange = { [weak self] c in self?.crashes = c }
        Notices.setHandler { title, message in
            Task { @MainActor in Alerts.alert(title, message) }
        }
        let fonts = assetsDir.appendingPathComponent("fonts", isDirectory: true)
        ReadingFonts.registerAll(in: fonts)
        AppFont.register(in: fonts)
    }

    /// Read the shelf and start converting what waits. Called once the app is up.
    func start() {
        library.load()
        books = library.books
    }

    func book(_ id: String) -> BookEntry? { books.first { $0.id == id } }

    /// A book's highlights and bookmarks (read again whenever any of them change).
    func annotations(_ bookId: String) -> Annotations {
        _ = annotationsVersion
        return library.annotations.annotations(bookId)
    }

    func bookTimeMs(_ id: String) -> Double {
        _ = statsVersion
        return library.stats.bookTimeMs(id)
    }

    func setSettings(_ change: (inout ReaderSettings) -> Void) {
        settingsStore.set(change)
        settings = settingsStore.settings
    }

    /// Text and spacing back to their defaults (not colours or page options).
    func resetTextSettings() {
        settingsStore.reset()
        settings = settingsStore.settings
    }

    /// Save everything pending (the app is going to the background).
    func flushAll() {
        library.flush()
        library.stats.flush()
        WidgetData.update()
    }

    /// "iOS 18.2, iPhone", for the crash report.
    var systemText: String { "\(UIDevice.current.systemName) \(UIDevice.current.systemVersion), \(UIDevice.current.model)" }
}
