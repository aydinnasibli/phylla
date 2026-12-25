import Foundation

// Background marks (highlights, search hits) over a block's text. The reader
// page draws them.

public struct Mark: Sendable, Equatable, Codable {
    /// [s, e) in the block's own text (without the indent prefix).
    public var s: Int
    public var e: Int
    public var color: String
    /// A tap on it is told.
    public var id: String?
    /// The line under it, when something is written on it.
    public var line: String?
    /// Drawn in the margin beside its end.
    public var badge: PageBadge?

    public init(s: Int, e: Int, color: String, id: String? = nil, line: String? = nil, badge: PageBadge? = nil) {
        self.s = s
        self.e = e
        self.color = color
        self.id = id
        self.line = line
        self.badge = badge
    }
}
