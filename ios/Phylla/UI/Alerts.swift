import SwiftUI
import UIKit

// Native alerts, prompts and the share sheet, shown over whatever is on top
// (the library, the reader, a sheet), so the stores' notices and the screens'
// menus can use them from anywhere. Alerts wait their turn: a second one is
// shown once the first is answered.

struct AlertButton {
    enum Role { case normal, cancel, destructive }

    let title: String
    let role: Role
    let action: (() -> Void)?

    init(_ title: String, _ role: Role = .normal, _ action: (() -> Void)? = nil) {
        self.title = title
        self.role = role
        self.action = action
    }

    static let ok = AlertButton("OK", .cancel)

    fileprivate var style: UIAlertAction.Style {
        switch role {
        case .normal: .default
        case .cancel: .cancel
        case .destructive: .destructive
        }
    }
}

enum Alerts {
    private static var queue: [UIAlertController] = []
    private static var showing: UIAlertController?

    static func alert(_ title: String, _ message: String? = nil, _ buttons: [AlertButton] = [.ok]) {
        let a = UIAlertController(title: title, message: message, preferredStyle: .alert)
        for b in buttons {
            a.addAction(UIAlertAction(title: b.title, style: b.style) { _ in done(b.action) })
        }
        enqueue(a)
    }

    /// A one-line text prompt. `allowEmpty`: an empty answer is submitted too (removing an author).
    static func prompt(
        _ title: String, message: String? = nil, initial: String = "", placeholder: String? = nil, confirm: String = "OK", allowEmpty: Bool = false,
        onSubmit: @escaping (String) -> Void
    ) {
        let a = UIAlertController(title: title, message: message, preferredStyle: .alert)
        a.addTextField { f in
            f.text = initial
            f.placeholder = placeholder
            f.autocapitalizationType = .sentences
            f.clearButtonMode = .whileEditing
        }
        a.addAction(UIAlertAction(title: "Cancel", style: .cancel) { _ in done(nil) })
        a.addAction(
            UIAlertAction(title: confirm, style: .default) { [weak a] _ in
                let text = (a?.textFields?.first?.text ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
                done(text.isEmpty && !allowEmpty ? nil : { onSubmit(text) })
            })
        enqueue(a)
    }

    private static func done(_ action: (() -> Void)?) {
        showing = nil
        action?()
        // The alert is still leaving the screen: the next one comes after it.
        Task { @MainActor in
            try? await Task.sleep(for: .milliseconds(350))
            showNext()
        }
    }

    private static func enqueue(_ a: UIAlertController) {
        queue.append(a)
        showNext()
    }

    private static func showNext() {
        guard showing == nil, !queue.isEmpty else { return }
        guard let top = topController(), !top.isBeingDismissed, !top.isBeingPresented else {
            Task { @MainActor in
                try? await Task.sleep(for: .milliseconds(300))
                showNext()
            }
            return
        }
        let a = queue.removeFirst()
        showing = a
        top.present(a, animated: true)
    }

    /// The share sheet for text or files.
    static func share(_ items: [Any]) {
        guard let top = topController() else { return }
        let vc = UIActivityViewController(activityItems: items, applicationActivities: nil)
        if let pop = vc.popoverPresentationController {
            pop.sourceView = top.view
            pop.sourceRect = CGRect(x: top.view.bounds.midX, y: top.view.bounds.midY, width: 0, height: 0)
            pop.permittedArrowDirections = []
        }
        top.present(vc, animated: true)
    }

    /// Text shared as a file named `fileName` (so it can be saved to Files, mailed...), written to a temporary folder.
    static func shareFile(_ fileName: String, _ text: String) throws {
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent("shared", isDirectory: true)
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        let url = dir.appendingPathComponent(fileName)
        try Data(text.utf8).write(to: url, options: .atomic)
        share([url])
    }

    static func topController() -> UIViewController? {
        let scenes = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }
        let windows = scenes.filter { $0.activationState == .foregroundActive }.flatMap(\.windows) + scenes.flatMap(\.windows)
        guard var top = (windows.first { $0.isKeyWindow } ?? windows.first)?.rootViewController else { return nil }
        while let next = top.presentedViewController, !next.isBeingDismissed { top = next }
        return top
    }
}

enum Clipboard {
    static func copy(_ text: String) { UIPasteboard.general.string = text }
}

/// Light haptic ticks, as the other apps give them.
enum Haptics {
    /// A tick, for picking an option.
    static func select() { UISelectionFeedbackGenerator().selectionChanged() }
    /// A tap, for actions that change something.
    static func light() { UIImpactFeedbackGenerator(style: .light).impactOccurred() }
    /// A firmer bump: a long press that started something (selecting text).
    static func heavy() { UIImpactFeedbackGenerator(style: .medium).impactOccurred() }
}
