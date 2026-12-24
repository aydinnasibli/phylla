import Foundation

// What the home screen widget shows: the book being read. The app writes it,
// with a small cover, into the folder both share; the widget only reads it.

public let WIDGET_GROUP = "group.com.aydinnasibli.phylla"

public struct WidgetSnapshot: Codable, Sendable, Equatable {
    public var id: String
    public var title: String
    public var author: String
    public var percent: Double
    /// The generated cover's colour, 0xRRGGBB, for a book without a cover.
    public var color: UInt32
    /// Goes up with every new cover file.
    public var cover: String?

    public init(id: String, title: String, author: String, percent: Double, color: UInt32, cover: String? = nil) {
        self.id = id
        self.title = title
        self.author = author
        self.percent = percent
        self.color = color
        self.cover = cover
    }

    /// The folder shared with the widget; nil when the app isn't signed for it.
    public static var folder: URL? { FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: WIDGET_GROUP) }

    public static func read(_ folder: URL) -> WidgetSnapshot? {
        guard let d = try? Data(contentsOf: folder.appendingPathComponent("widget.json")) else { return nil }
        return try? JSONDecoder().decode(WidgetSnapshot.self, from: d)
    }

    /// `nil`: no book is being read.
    public static func write(_ s: WidgetSnapshot?, _ folder: URL) throws {
        let f = folder.appendingPathComponent("widget.json")
        if let s { try JSONEncoder().encode(s).write(to: f, options: .atomic) } else if FileManager.default.fileExists(atPath: f.path) { try FileManager.default.removeItem(at: f) }
    }

    public var url: URL { URL(string: "phylla://book/\(id)")! }

    /// The book a link from the widget opens.
    public static func bookId(_ url: URL) -> String? {
        guard url.scheme == "phylla", url.host() == "book" else { return nil }
        let id = url.lastPathComponent
        return id.isEmpty || id == "/" ? nil : id
    }
}
