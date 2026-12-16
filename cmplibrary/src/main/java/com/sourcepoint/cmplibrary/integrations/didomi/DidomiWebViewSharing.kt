package com.sourcepoint.cmplibrary.integrations.didomi

import android.webkit.WebView
import androidx.webkit.ScriptHandler
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import java.net.URI
import java.util.WeakHashMap

/**
 * Where a script that runs before the scripts of a page is registered, per [WebView]. Behind an interface so the sharing
 * logic runs on the JVM.
 */
internal interface DocumentStartScripts {
    /** Runs [script] before the scripts of every page [webView] loads from [origins], instead of any earlier script of [webView]. */
    fun replace(webView: WebView, script: String, origins: Set<String>)

    /** Stops running the script of [webView], if any. */
    fun remove(webView: WebView)
}

/**
 * [DocumentStartScripts] of `androidx.webkit`. Does nothing on a WebView that cannot run document start scripts
 * (the caller still runs the script on the page that is loaded).
 */
internal class WebKitDocumentStartScripts : DocumentStartScripts {
    private val handlers = WeakHashMap<WebView, ScriptHandler>()

    override fun replace(webView: WebView, script: String, origins: Set<String>) {
        remove(webView)
        if (origins.isEmpty() || !WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) return
        handlers[webView] = WebViewCompat.addDocumentStartJavaScript(webView, script, origins)
    }

    override fun remove(webView: WebView) {
        handlers.remove(webView)?.remove()
    }
}

/**
 * Shares the consent of the app with a page that runs the Didomi Web SDK, the way Didomi documents it: the script that
 * Didomi generates (`getJavaScriptForWebView`) hides the notice and sets the user status of the Web SDK, queued in
 * `window.didomiOnReady`, so it is applied before the Web SDK decides to show its notice.
 *
 * Replaces the Sourcepoint bridge (`sp.readyForConsent` / `sp.loadConsent`), which needs the `webConsentPayload` that
 * Didomi does not have. Zero lift clients keep their calls: the web property has to run the Didomi Web SDK.
 *
 * Must be used from the main thread, with Didomi ready.
 */
internal class WebViewConsentSharing(
    private val shouldCollectConsent: () -> Boolean,
    private val javaScript: () -> String,
    private val scripts: DocumentStartScripts,
) {

    /**
     * @param allowedOrigins origins (`https://www.example.com`) whose pages get the consent before their own scripts run,
     * so the notice is not decided without it when [webView] navigates. `null` means the origin of the page of [webView]:
     * the consent is never handed to another site by default. The page that is loaded now always gets it.
     */
    fun share(webView: WebView, allowedOrigins: Set<String>?) {
        if (shouldCollectConsent()) {
            // No choice to share (never made, or expired): hiding the notice would leave the web user unasked, and a script
            // from an earlier call carries a choice that is gone
            scripts.remove(webView)
            return
        }
        val script = javaScript()
        val origins = allowedOrigins ?: setOfNotNull(originOf(webView.url))
        scripts.replace(webView, script, origins)
        webView.evaluateJavascript(script, null)
    }

    internal companion object {
        /** `scheme://host[:port]` of a web [url], or `null` when it has no origin that a script can be scoped to. */
        fun originOf(url: String?): String? {
            val uri = runCatching { URI(url ?: return null) }.getOrNull() ?: return null
            val scheme = uri.scheme?.lowercase()
            val host = uri.host
            if ((scheme != "https" && scheme != "http") || host.isNullOrEmpty()) return null
            return if (uri.port == -1) "$scheme://$host" else "$scheme://$host:${uri.port}"
        }
    }
}
