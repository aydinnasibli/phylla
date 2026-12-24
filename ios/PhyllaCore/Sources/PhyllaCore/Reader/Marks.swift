import Foundation

// Background marks (highlights, search hits) over a block's text. The reader
// page draws them.

public struct Mark: Sendable, Equatable, Codable {
    /// [s, e) in the block's own text (without the indent prefix).
    public var s: Int
    public var e: Int
    public var color: String

    public init(s: Int, e: Int, color: String) {
        self.s = s
        self.e = e
        self.color = color
    }
}
