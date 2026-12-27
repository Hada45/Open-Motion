@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package android.webkit

import android.content.Context
import kotlinx.cinterop.readValue
import org.json.JSONObject
import platform.CoreGraphics.CGRectZero
import platform.WebKit.WKContentRuleListStore
import platform.WebKit.WKWebView
import platform.WebKit.WKWebViewConfiguration
import platform.WebKit.WKWebsiteDataStore

class WebSettings {
    var javaScriptEnabled = false
    var blockNetworkLoads = false
    var domStorageEnabled = false
    var mediaPlaybackRequiresUserGesture = true
    var allowFileAccess = false
    var allowContentAccess = false
    var userAgentString: String? = null
    var loadWithOverviewMode = false
    var useWideViewPort = false
    var builtInZoomControls = false
    var displayZoomControls = false
}

interface WebResourceRequest {
    val url: android.net.Uri
    val isForMainFrame: Boolean
    val method: String
    val requestHeaders: Map<String, String>
}

open class RenderProcessGoneDetail {
    fun didCrash(): Boolean = false
}

open class WebViewClient {
    open fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean = false
    open fun onPageFinished(view: WebView?, url: String?) {}
    open fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {}
    open fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean = false
}

open class WebView(context: Context) : android.view.View(context) {
    private var page: WKWebView? = WKWebView(CGRectZero.readValue(), WKWebViewConfiguration().apply { websiteDataStore = WKWebsiteDataStore.nonPersistentDataStore() })
    val settings = WebSettings()
    var webViewClient: WebViewClient = WebViewClient()

    fun loadUrl(url: String) {
        check(url == "about:blank") { "only scripts run here" }
        val rules = """[{"trigger":{"url-filter":".*"},"action":{"type":"block"}}]"""
        WKContentRuleListStore.defaultStore()?.compileContentRuleListForIdentifier("offline", rules) { list, _ ->
            if (list == null) return@compileContentRuleListForIdentifier
            page?.configuration?.userContentController?.addContentRuleList(list)
            webViewClient.onPageFinished(this, url)
        }
    }

    fun evaluateJavascript(script: String, callback: ((String) -> Unit)?) {
        page?.evaluateJavaScript(script) { value, _ -> callback?.invoke((value as? String)?.let(JSONObject::quote) ?: "null") }
    }

    fun destroy() { page = null }
}
