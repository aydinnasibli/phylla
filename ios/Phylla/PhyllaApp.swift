import PhyllaCore
import SwiftUI
import UIKit

final class AppDelegate: NSObject, UIApplicationDelegate {
    /// The reader's rotation lock; free rotation everywhere else.
    static var orientations: UIInterfaceOrientationMask = UIDevice.current.userInterfaceIdiom == .pad ? .all : .allButUpsideDown

    func application(_ application: UIApplication, supportedInterfaceOrientationsFor window: UIWindow?) -> UIInterfaceOrientationMask {
        Self.orientations
    }
}

@main
struct PhyllaApp: App {
    @UIApplicationDelegateAdaptor(AppDelegate.self) private var delegate
    @Environment(\.scenePhase) private var phase
    @State private var noted = false

    init() {
        let model = AppModel.shared
        CrashGuard.install(model.storage)
        CrashGuard.noteLastRun(model.crashLog)
        model.start()
    }

    var body: some Scene {
        WindowGroup {
            RootView()
                .onOpenURL { url in
                    if let id = WidgetSnapshot.bookId(url) {
                        // Already open: it stays as it is.
                        if AppModel.shared.book(id) != nil, Router.shared.reader?.bookId != id { Router.shared.openReader(id, once: false) }
                    } else if url.scheme == "phylla" {
                        Friends.shared.open(url)
                    } else {
                        OpenWith.open(url)
                    }
                }
        }
        .onChange(of: phase) { _, now in
            let model = AppModel.shared
            switch now {
            case .active:
                CrashGuard.setActive(true)
                model.library.countAttempt(true)
                Friends.shared.refresh()
                if !noted {
                    noted = true
                    CrashDialogs.noteLastCrash()
                }
            case .inactive:
                // Swiping the app away in the app switcher ends it from here, without a background step.
                CrashGuard.setActive(false)
                Task {
                    await Task.yield()
                    model.flushAll()
                }
            case .background:
                CrashGuard.setActive(false)
                model.library.countAttempt(false)
                // The system may end the app any time in the background: what's pending is saved,
                // after the reader has saved its place (it hears of this too).
                Task {
                    await Task.yield()
                    model.flushAll()
                }
            @unknown default:
                break
            }
        }
    }
}

struct RootView: View {
    @Environment(\.colorScheme) private var scheme
    @State private var router = Router.shared

    var body: some View {
        let c = AppColors.of(scheme)
        NavigationStack(path: $router.path) {
            Home()
                .navigationDestination(for: Route.self) { r in
                    switch r {
                    case .book(let id): BookDetailsView(id: id)
                    case .notes(let id, let f): NotesView(only: id, start: f)
                    case .shelf(let f): ShelfView(filter: f)
                    case .catalog: CatalogView()
                    case .finished(let id): FinishedView(id: id)
                    case .year(let y): YearView(year: y)
                    case .friend(let id): FriendView(id: id)
                    case .together(let id): TogetherView(id: id)
                    case .pickFriends(let p): PickFriendsView(pick: p)
                    }
                }
        }
        .tint(c.text)
        .onChange(of: router.screenPath, initial: true) { _, p in AppModel.shared.crashLog.screen = p }
    }
}

/// The four main screens, and the bar to go from one to another.
private struct Home: View {
    @Environment(\.colorScheme) private var scheme
    @State private var typing = false
    private let router = Router.shared

    var body: some View {
        let c = AppColors.of(scheme)
        let tab = router.tab
        ZStack {
            // Kept, with its place on the shelves.
            LibraryView().opacity(tab == .library ? 1 : 0).allowsHitTesting(tab == .library).accessibilityHidden(tab != .library)
            switch tab {
            case .library: EmptyView()
            case .friends: FriendsView()
            case .notes: NotesView()
            case .you: YouView()
            }
        }
        .safeAreaInset(edge: .bottom, spacing: 0) { if !typing { TabBar(c: c) } }
        .background(c.bg)
        .toolbar(.hidden, for: .navigationBar)
        .onReceive(NotificationCenter.default.publisher(for: UIResponder.keyboardWillShowNotification)) { _ in typing = true }
        .onReceive(NotificationCenter.default.publisher(for: UIResponder.keyboardWillHideNotification)) { _ in typing = false }
    }
}

private struct TabBar: View {
    let c: AppColors
    private let router = Router.shared

    var body: some View {
        let tabs = Tab.allCases.filter { $0 != .friends || Friends.shared.on }
        HStack(spacing: 0) {
            ForEach(tabs, id: \.self) { t in
                if t != tabs.first { Spacer(minLength: 0) }
                item(t)
            }
        }
        .frame(maxWidth: 460)
        .padding(.horizontal, WALL).padding(.top, 8).padding(.bottom, 4)
        .frame(maxWidth: .infinity)
        .background(c.card, ignoresSafeAreaEdges: [.bottom, .horizontal])
        .accessibilityElement(children: .contain)
        .accessibilityAddTraits(.isTabBar)
    }

    private func item(_ t: Tab) -> some View {
        let on = router.tab == t
        let (icon, label) = face(t)
        return Button {
            if !on { Haptics.select() }
            router.tab = t
        } label: {
            HStack(spacing: 9) {
                Image(systemName: icon).font(.system(size: 19, weight: .semibold))
                if on { Text(label).font(.app(17, .semibold)).lineLimit(1).fixedSize() }
            }
            .foregroundStyle(on ? c.bg : c.text)
            .padding(.horizontal, on ? 19 : 0)
            .frame(minWidth: 52, minHeight: 48)
            .background(on ? c.text : .clear, in: Capsule())
            .contentShape(Capsule())
        }
        .buttonStyle(CardPress())
        .accessibilityLabel(label)
        .accessibilityAddTraits(on ? .isSelected : [])
    }

    private func face(_ t: Tab) -> (String, String) {
        switch t {
        case .library: ("book", "Library")
        case .friends: ("person.2", "Friends")
        case .notes: ("pencil", "Notes")
        case .you: ("person", "You")
        }
    }
}
