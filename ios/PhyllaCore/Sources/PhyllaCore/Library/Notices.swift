import Foundation

// What the data modules have to tell the person (a save that keeps failing, a
// book that needs its file again), said in one place rather than from inside
// the stores. The app sets the handler that shows them.

public enum Notices {
    public typealias Show = @Sendable (_ title: String, _ message: String) -> Void

    nonisolated(unsafe) private static var show: Show = { _, _ in }
    private static let lock = NSLock()

    public static func notice(_ title: String, _ message: String) {
        let s = lock.withLock { show }
        s(title, message)
    }

    /// Show notices this way (the app's own dialogs); returns a function that puts the previous handler back.
    @discardableResult
    public static func setHandler(_ handler: @escaping Show) -> () -> Void {
        let before = lock.withLock {
            let b = show
            show = handler
            return b
        }
        return { lock.withLock { show = before } }
    }
}

func notice(_ title: String, _ message: String) { Notices.notice(title, message) }
