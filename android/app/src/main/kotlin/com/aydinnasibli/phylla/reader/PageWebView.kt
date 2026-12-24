// The WebView the book page runs in. It serves only the page (page.html and
// the fonts from the APK's assets) and the open book's own folder (chunks'
// pictures), through WebViewAssetLoader on https://appassets.androidplatform.net,
// with file and content access off. The page selects text itself, with its own
// handles: the WebView's long press, text selection and its action menu are
// all switched off.
package com.aydinnasibli.phylla.reader

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.ActionMode
import android.view.View
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewAssetLoader
import com.aydinnasibli.phylla.BuildConfig
import java.io.File

const val PAGE_HOST = "appassets.androidplatform.net"
private const val PAGE_URL = "https://$PAGE_HOST/assets/reader/page.html"
private const val BOOK_PATH = "/book/"

/** Where the WebView loads an APK asset from (fonts). */
fun assetUrl(assetPath: String): String = "https://$PAGE_HOST/assets/$assetPath"

/** Where the WebView loads a file of the book's folder from (pictures), or a file URL that won't load if it isn't in it. */
fun bookFileUrl(bookDir: File, file: File): String {
    val rel = file.relativeToOrNull(bookDir)?.invariantSeparatorsPath
    if (rel == null || rel.startsWith("..")) return "about:blank"
    val b = Uri.Builder().scheme("https").authority(PAGE_HOST).appendPath(BOOK_PATH.trim('/'))
    rel.split('/').forEach { b.appendPath(it) }
    return b.build().toString()
}

/** A WebView with no selection menu of its own, that doesn't scroll itself in page mode (the page turns its pages). */
class PageWebView(context: Context) : WebView(context) {
    var scrollLocked = false

    override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
        if (scrollLocked && (l != 0 || t != 0)) scrollTo(0, 0) else super.onScrollChanged(l, t, oldl, oldt)
    }

    override fun startActionMode(callback: ActionMode.Callback?): ActionMode? = null

    override fun startActionMode(callback: ActionMode.Callback?, type: Int): ActionMode? = null
}

private class Bridge(private val onMessage: (String) -> Unit) {
    private val main = Handler(Looper.getMainLooper())

    @JavascriptInterface
    fun postMessage(data: String) {
        main.post { onMessage(data) }
    }
}

/** Make the page's WebView for `ctl`, loading the page. */
@SuppressLint("SetJavaScriptEnabled")
fun makePageWebView(context: Context, bookDir: File, ctl: PageController, background: Int): PageWebView {
    WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG)
    val loader = WebViewAssetLoader.Builder()
        .setDomain(PAGE_HOST)
        .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(context))
        .addPathHandler(BOOK_PATH, WebViewAssetLoader.InternalStoragePathHandler(context, bookDir))
        .build()
    val web = PageWebView(context)
    web.setBackgroundColor(background)
    web.settings.apply {
        javaScriptEnabled = true
        allowFileAccess = false
        allowContentAccess = false
        textZoom = 100
        setSupportZoom(false)
        builtInZoomControls = false
        displayZoomControls = false
        setSupportMultipleWindows(false)
        javaScriptCanOpenWindowsAutomatically = false
        mediaPlaybackRequiresUserGesture = true
    }
    web.isVerticalScrollBarEnabled = false
    web.isHorizontalScrollBarEnabled = false
    web.overScrollMode = View.OVER_SCROLL_NEVER
    web.isLongClickable = false
    web.isHapticFeedbackEnabled = false
    web.setOnLongClickListener { true }
    val evaluate: (String) -> Unit = { script -> web.evaluateJavascript(script, null) }
    // A page replaced (its renderer died) may still have messages on their way: only the current one is heard.
    web.addJavascriptInterface(Bridge { if (ctl.evaluate === evaluate) ctl.onMessage(it) }, "PhyllaHost")
    web.webViewClient = object : WebViewClient() {
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
            loader.shouldInterceptRequest(request.url)

        // Nothing in a book navigates away: the page handles its own links.
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = request.url.host != PAGE_HOST

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            ctl.rendererGone(detail.didCrash())
            return true
        }
    }
    ctl.evaluate = evaluate
    ctl.pageLoading()
    web.loadUrl(PAGE_URL)
    return web
}

/** The page's WebView is gone from the screen. */
fun releasePageWebView(web: WebView) {
    web.removeJavascriptInterface("PhyllaHost")
    web.stopLoading()
    web.destroy()
}
