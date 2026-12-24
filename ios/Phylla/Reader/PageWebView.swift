import PhyllaCore
import SwiftUI
import UIKit
import UniformTypeIdentifiers
import WebKit

// The web view the book page runs in. It serves only the page (page.html and
// the fonts from the app's assets) and the open book's own folder (chunks'
// pictures), through its own URL scheme; nothing else can be loaded. The page
// selects text itself, with its own handles: the web view's selection, loupe,
// edit menu (Copy, Look Up, Speak, Share...), link previews and drags are all
// switched off.

private let PAGE_URL = URL(string: PAGE_ORIGIN + "reader/page.html")!

/// A web view with no text interaction, edit menu or context menu of its own.
final class PageWebView: WKWebView {
    override func canPerformAction(_ action: Selector, withSender sender: Any?) -> Bool { false }

    override func buildMenu(with builder: any UIMenuBuilder) {
        let ids: [UIMenu.Identifier] = [
            .standardEdit, .lookup, .share, .replace, .speech, .learn, .format, .textStyle, .spelling, .substitutions, .transformations,
            .writingDirection, .autoFill,
        ]
        for id in ids { builder.remove(menu: id) }
    }

    override func didMoveToWindow() {
        super.didMoveToWindow()
        stripInteractions()
    }

    /// WebKit's content view brings its own edit menu, context menu and drag and drop: taken away (they
    /// would only get in the way of the page's own long press and selection).
    func stripInteractions() {
        func strip(_ v: UIView) {
            for i in v.interactions where i is UIEditMenuInteraction || i is UIContextMenuInteraction || i is UIDragInteraction || i is UIDropInteraction {
                v.removeInteraction(i)
            }
            for s in v.subviews { strip(s) }
        }
        strip(self)
    }
}

/// Serves the page, the reading fonts and the open book's folder, read off the main actor.
final class PageSchemeHandler: NSObject, WKURLSchemeHandler {
    private let assetsDir: URL
    private let bookDir: URL
    /// Requests still wanted: WebKit must not be answered after it called one off.
    private var live = Set<ObjectIdentifier>()

    init(assetsDir: URL, bookDir: URL) {
        self.assetsDir = assetsDir.standardizedFileURL
        self.bookDir = bookDir.standardizedFileURL
    }

    /// The file a request is for, only inside the folders the page may read.
    private func file(for url: URL) -> URL? {
        guard url.scheme == PAGE_SCHEME, url.host == "app" else { return nil }
        let path = url.path
        func inside(_ dir: URL, _ rel: Substring) -> URL? {
            let f = dir.appendingPathComponent(String(rel)).standardizedFileURL
            return f.path.hasPrefix(dir.path + "/") ? f : nil
        }
        if path == "/reader/page.html" { return assetsDir.appendingPathComponent("reader/page.html") }
        if path.hasPrefix("/fonts/") { return inside(assetsDir.appendingPathComponent("fonts", isDirectory: true).standardizedFileURL, path.dropFirst(7)) }
        if path.hasPrefix("/book/") { return inside(bookDir, path.dropFirst(6)) }
        return nil
    }

    func webView(_ webView: WKWebView, start task: any WKURLSchemeTask) {
        let id = ObjectIdentifier(task)
        guard let url = task.request.url, let f = file(for: url) else {
            task.didFailWithError(URLError(.fileDoesNotExist))
            return
        }
        live.insert(id)
        Task { [weak self] in
            let data = await Task.detached(priority: .userInitiated) { try? Data(contentsOf: f, options: .mappedIfSafe) }.value
            guard let self, self.live.remove(id) != nil else { return }
            guard let data else {
                task.didFailWithError(URLError(.fileDoesNotExist))
                return
            }
            let mime = UTType(filenameExtension: f.pathExtension)?.preferredMIMEType ?? "application/octet-stream"
            let headers = ["Content-Type": mime, "Content-Length": "\(data.count)", "Cache-Control": "no-store"]
            let response = HTTPURLResponse(url: url, statusCode: 200, httpVersion: "HTTP/1.1", headerFields: headers)!
            task.didReceive(response)
            task.didReceive(data)
            task.didFinish()
        }
    }

    func webView(_ webView: WKWebView, stop task: any WKURLSchemeTask) {
        live.remove(ObjectIdentifier(task))
    }
}

/// Messages from the page, without the content controller keeping the reader alive.
private final class MessageProxy: NSObject, WKScriptMessageHandler {
    weak var target: PageWebCoordinator?

    func userContentController(_ c: WKUserContentController, didReceive message: WKScriptMessage) {
        guard let text = message.body as? String else { return }
        target?.received(text, from: message.webView)
    }
}

final class PageWebCoordinator: NSObject, WKNavigationDelegate {
    let ctl: PageController
    weak var web: PageWebView?
    fileprivate let proxy = MessageProxy()

    init(ctl: PageController) {
        self.ctl = ctl
        super.init()
        proxy.target = self
    }

    func received(_ text: String, from web: WKWebView?) {
        guard let web, ctl.webID == ObjectIdentifier(web) else { return }
        ctl.onMessage(text)
    }

    // Nothing in a book navigates away: the page handles its own links.
    func webView(_ webView: WKWebView, decidePolicyFor action: WKNavigationAction) async -> WKNavigationActionPolicy {
        action.request.url?.scheme == PAGE_SCHEME ? .allow : .cancel
    }

    func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) {
        (webView as? PageWebView)?.stripInteractions()
    }

    func webViewWebContentProcessDidTerminate(_ webView: WKWebView) {
        guard ctl.webID == ObjectIdentifier(webView) else { return }
        ctl.rendererGone()
    }
}

/// The page's web view for `ctl`, loading the page; a new one for each `ctl.webKey`.
struct PageWebHost: UIViewRepresentable {
    let ctl: PageController
    let assetsDir: URL
    let bookDir: URL
    let background: UIColor
    /// Page mode: the page turns its own pages, the web view doesn't scroll.
    let paged: Bool

    func makeCoordinator() -> PageWebCoordinator { PageWebCoordinator(ctl: ctl) }

    func makeUIView(context: Context) -> PageWebView {
        let config = WKWebViewConfiguration()
        config.setURLSchemeHandler(PageSchemeHandler(assetsDir: assetsDir, bookDir: bookDir), forURLScheme: PAGE_SCHEME)
        config.userContentController.add(context.coordinator.proxy, name: "phylla")
        config.dataDetectorTypes = []
        config.preferences.isTextInteractionEnabled = false
        config.preferences.javaScriptCanOpenWindowsAutomatically = false
        config.mediaTypesRequiringUserActionForPlayback = .all
        config.suppressesIncrementalRendering = false
        let web = PageWebView(frame: .zero, configuration: config)
        web.isOpaque = false
        web.backgroundColor = background
        web.allowsLinkPreview = false
        web.allowsBackForwardNavigationGestures = false
        web.navigationDelegate = context.coordinator
        let sv = web.scrollView
        sv.backgroundColor = background
        sv.contentInsetAdjustmentBehavior = .never
        sv.bounces = false
        sv.alwaysBounceVertical = false
        sv.showsVerticalScrollIndicator = false
        sv.showsHorizontalScrollIndicator = false
        sv.isScrollEnabled = !paged
        sv.minimumZoomScale = 1
        sv.maximumZoomScale = 1
        sv.pinchGestureRecognizer?.isEnabled = false
        #if DEBUG
            web.isInspectable = true
        #endif
        context.coordinator.web = web
        ctl.webID = ObjectIdentifier(web)
        ctl.evaluate = { [weak web] script in web?.evaluateJavaScript(script, completionHandler: nil) }
        ctl.pageLoading()
        web.load(URLRequest(url: PAGE_URL))
        return web
    }

    func updateUIView(_ web: PageWebView, context: Context) {
        if web.backgroundColor != background {
            web.backgroundColor = background
            web.scrollView.backgroundColor = background
        }
        if web.scrollView.isScrollEnabled == paged {
            web.scrollView.isScrollEnabled = !paged
            if paged { web.scrollView.contentOffset = .zero }
        }
    }

    static func dismantleUIView(_ web: PageWebView, coordinator: PageWebCoordinator) {
        web.configuration.userContentController.removeScriptMessageHandler(forName: "phylla")
        web.navigationDelegate = nil
        web.stopLoading()
        if coordinator.ctl.webID == ObjectIdentifier(web) {
            coordinator.ctl.webID = nil
            coordinator.ctl.evaluate = nil
        }
    }
}
