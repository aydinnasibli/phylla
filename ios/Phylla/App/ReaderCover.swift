import SwiftUI
import UIKit

// The reader over the whole app: in from the right, and out to the right, the
// way the swipe from the left edge that closes it goes. SwiftUI's full-screen
// cover only comes up from the bottom, so UIKit presents this one.

@MainActor final class ReaderCover {
    static let shared = ReaderCover()

    private var wanted: ReaderRoute?
    private var shown: ReaderRoute?
    private var host: UIHostingController<ReaderScreen>?
    /// On its way in or out: what's asked for meanwhile comes after.
    private var moving = false
    private var waiting = false
    private let slide = ReaderSlide()

    /// The reader to have on screen (nil: none).
    func show(_ route: ReaderRoute?) {
        wanted = route
        update()
    }

    /// Put the covered screen back behind the reader: UIKit takes it out of the window, and SwiftUI holds back
    /// changes to its navigation until it returns. Closing the reader puts it there anyway.
    func wakeBeneath() {
        guard !moving, let host, let box = host.view.superview, let under = host.presentingViewController?.view, under.window == nil else { return }
        under.frame = box.bounds
        box.insertSubview(under, belowSubview: host.view)
    }

    private func update() {
        guard !moving, wanted != shown else { return }
        if let host {
            moving = true
            self.host = nil
            shown = nil
            guard let under = host.presentingViewController else { return moved() }
            // Another book instead of this one: straight away, the new one slides in.
            under.dismiss(animated: wanted == nil) { self.moved() }
            return
        }
        guard let wanted else { return }
        // Opened from a sheet, a menu or an alert still leaving, or before the app has its window: once that's done.
        guard let window = Self.window, let root = window.rootViewController, root.presentedViewController == nil else { return later() }
        moving = true
        let host = UIHostingController(rootView: ReaderScreen(route: wanted, systemDark: Self.dark(window)))
        host.modalPresentationStyle = .fullScreen
        host.transitioningDelegate = slide
        self.host = host
        shown = wanted
        follow(window)
        root.present(host, animated: true) { self.moved() }
    }

    private func moved() {
        moving = false
        update()
    }

    private func later() {
        guard !waiting else { return }
        waiting = true
        Task {
            try? await Task.sleep(for: .milliseconds(50))
            waiting = false
            update()
        }
    }

    // MARK: - the phone's light or dark

    private weak var followed: UIWindow?

    /// The reader's own colours are set on it alone: the window keeps the phone's.
    private func follow(_ window: UIWindow) {
        guard followed !== window else { return }
        followed = window
        window.registerForTraitChanges([UITraitUserInterfaceStyle.self]) { [weak self] (w: UIWindow, _: UITraitCollection) in
            guard let self, let host = self.host, let shown = self.shown else { return }
            host.rootView = ReaderScreen(route: shown, systemDark: Self.dark(w))
        }
    }

    private static func dark(_ window: UIWindow) -> Bool { window.traitCollection.userInterfaceStyle == .dark }

    private static var window: UIWindow? {
        let windows = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.flatMap(\.windows)
        return windows.first { $0.isKeyWindow } ?? windows.first
    }
}

/// In from the right over the screen before it, which moves aside a little; out the same way, quicker.
private final class ReaderSlide: NSObject, UIViewControllerTransitioningDelegate {
    func animationController(forPresented presented: UIViewController, presenting: UIViewController, source: UIViewController) -> (any UIViewControllerAnimatedTransitioning)? {
        SlideAnimator(opening: true)
    }

    func animationController(forDismissed dismissed: UIViewController) -> (any UIViewControllerAnimatedTransitioning)? {
        SlideAnimator(opening: false)
    }
}

private final class SlideAnimator: NSObject, UIViewControllerAnimatedTransitioning {
    let opening: Bool

    init(opening: Bool) { self.opening = opening }

    private var still: Bool { UIAccessibility.isReduceMotionEnabled }

    func transitionDuration(using ctx: (any UIViewControllerContextTransitioning)?) -> TimeInterval {
        still ? 0.2 : opening ? 0.35 : 0.28
    }

    func animateTransition(using ctx: any UIViewControllerContextTransitioning) {
        guard let from = ctx.viewController(forKey: .from), let to = ctx.viewController(forKey: .to) else { return ctx.completeTransition(false) }
        let box = ctx.containerView
        if let v = ctx.view(forKey: .to) {
            v.frame = ctx.finalFrame(for: to)
            if opening { box.addSubview(v) } else { box.insertSubview(v, at: 0) }
        }
        let reader: UIView = opening ? to.view : from.view
        let under: UIView = opening ? from.view : to.view
        let width = box.bounds.width
        let still = still
        func place(open: Bool) {
            if still {
                reader.alpha = open ? 1 : 0
            } else {
                reader.transform = open ? .identity : CGAffineTransform(translationX: width, y: 0)
                under.transform = open ? CGAffineTransform(translationX: -width * 0.3, y: 0) : .identity
            }
        }
        let opening = opening
        place(open: !opening)
        UIView.animate(withDuration: transitionDuration(using: ctx), delay: 0, usingSpringWithDamping: 1, initialSpringVelocity: 0) {
            place(open: opening)
        } completion: { _ in
            under.transform = .identity
            ctx.completeTransition(!ctx.transitionWasCancelled)
        }
    }
}
