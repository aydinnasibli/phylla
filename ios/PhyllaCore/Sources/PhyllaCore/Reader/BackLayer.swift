import Foundation

// What a back gesture closes in the reader: the layers drawn over the page,
// closed one at a time, top first, before back leaves the book.

public enum BackLayer: String, Sendable, Equatable {
    case selection, display, highlight, menu, auto, guide
}

public struct Layers: Sendable, Equatable {
    /// Text selected on the page.
    public var selection = false
    public var display = false
    public var highlighting = false
    public var menu = false
    public var auto = false
    public var guide = false

    public init(selection: Bool = false, display: Bool = false, highlighting: Bool = false, menu: Bool = false, auto: Bool = false, guide: Bool = false) {
        self.selection = selection
        self.display = display
        self.highlighting = highlighting
        self.menu = menu
        self.auto = auto
        self.guide = guide
    }
}

/// The layer back should close now, or nil to leave the book.
public func backLayer(_ l: Layers) -> BackLayer? {
    if l.selection { return .selection }
    if l.display { return .display }
    if l.highlighting { return .highlight }
    if l.menu { return .menu }
    if l.auto { return .auto }
    if l.guide { return .guide }
    return nil
}
