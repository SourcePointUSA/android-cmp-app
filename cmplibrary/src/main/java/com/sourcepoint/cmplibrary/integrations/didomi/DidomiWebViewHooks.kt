package com.sourcepoint.cmplibrary.integrations.didomi

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.http.SslError
import android.os.Build
import android.os.Message
import android.view.KeyEvent
import android.view.View
import android.webkit.ClientCertRequest
import android.webkit.HttpAuthHandler
import android.webkit.RenderProcessGoneDetail
import android.webkit.SafeBrowsingResponse
import android.webkit.SslErrorHandler
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient

/**
 * Didomi's WebViewClient starts an `ACTION_VIEW` activity for every link that leaves the notice, without handling the
 * failure when no app can open it (a crash of the host). This client forwards everything to Didomi's own client and only
 * adds that: the failed navigation is consumed and [onNoActivity] is told the url.
 */
internal class UnopenableLinkClient(
    internal val delegate: WebViewClient,
    private val onNoActivity: (String) -> Unit,
) : WebViewClient() {

    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean =
        consumeUnopenableNavigation(request?.url?.toString().orEmpty(), onNoActivity) {
            delegate.shouldOverrideUrlLoading(view, request)
        }

    @Deprecated("Deprecated in Java")
    override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean =
        consumeUnopenableNavigation(url.orEmpty(), onNoActivity) {
            @Suppress("DEPRECATION")
            delegate.shouldOverrideUrlLoading(view, url)
        }

    override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) = delegate.onPageStarted(view, url, favicon)
    override fun onPageFinished(view: WebView?, url: String?) = delegate.onPageFinished(view, url)
    override fun onLoadResource(view: WebView?, url: String?) = delegate.onLoadResource(view, url)
    override fun onPageCommitVisible(view: WebView?, url: String?) = delegate.onPageCommitVisible(view, url)

    override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? =
        delegate.shouldInterceptRequest(view, request)

    @Deprecated("Deprecated in Java")
    override fun shouldInterceptRequest(view: WebView?, url: String?): WebResourceResponse? =
        @Suppress("DEPRECATION") delegate.shouldInterceptRequest(view, url)

    override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) =
        delegate.onReceivedError(view, request, error)

    @Deprecated("Deprecated in Java")
    override fun onReceivedError(view: WebView?, errorCode: Int, description: String?, failingUrl: String?) =
        @Suppress("DEPRECATION") delegate.onReceivedError(view, errorCode, description, failingUrl)

    override fun onReceivedHttpError(view: WebView?, request: WebResourceRequest?, errorResponse: WebResourceResponse?) =
        delegate.onReceivedHttpError(view, request, errorResponse)

    override fun onReceivedSslError(view: WebView?, handler: SslErrorHandler?, error: SslError?) =
        delegate.onReceivedSslError(view, handler, error)

    override fun onReceivedClientCertRequest(view: WebView?, request: ClientCertRequest?) =
        delegate.onReceivedClientCertRequest(view, request)

    override fun onReceivedHttpAuthRequest(view: WebView?, handler: HttpAuthHandler?, host: String?, realm: String?) =
        delegate.onReceivedHttpAuthRequest(view, handler, host, realm)

    override fun onReceivedLoginRequest(view: WebView?, realm: String?, account: String?, args: String?) =
        delegate.onReceivedLoginRequest(view, realm, account, args)

    override fun onFormResubmission(view: WebView?, dontResend: Message?, resend: Message?) =
        delegate.onFormResubmission(view, dontResend, resend)

    override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) =
        delegate.doUpdateVisitedHistory(view, url, isReload)

    override fun shouldOverrideKeyEvent(view: WebView?, event: KeyEvent?): Boolean = delegate.shouldOverrideKeyEvent(view, event)
    override fun onUnhandledKeyEvent(view: WebView?, event: KeyEvent?) = delegate.onUnhandledKeyEvent(view, event)
    override fun onScaleChanged(view: WebView?, oldScale: Float, newScale: Float) = delegate.onScaleChanged(view, oldScale, newScale)

    override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean =
        delegate.onRenderProcessGone(view, detail)

    override fun onSafeBrowsingHit(view: WebView?, request: WebResourceRequest?, threatType: Int, callback: SafeBrowsingResponse?) =
        delegate.onSafeBrowsingHit(view, request, threatType, callback)
}

/**
 * Wraps the WebViewClient of [view] (once, whatever number of times the view is handed over) so that a link no app can
 * open is reported to [onNoActivity] instead of crashing the host. `WebView.getWebViewClient()` exists from API 26: below
 * that nothing is wrapped and Didomi's behavior is unchanged. Anything unexpected (the view is not a WebView, the client
 * cannot be read) leaves the view as it was.
 * @return true when the view is (now) wrapped.
 */
internal fun reportUnopenableLinks(view: View, onNoActivity: (String) -> Unit): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false
    val webView = view as? WebView ?: return false
    return runCatching {
        val current = webView.webViewClient
        if (current is UnopenableLinkClient) return@runCatching true
        webView.webViewClient = UnopenableLinkClient(current, onNoActivity)
        true
    }.getOrDefault(false)
}

/** Calls [onInteraction] for every touch and generic motion (mouse wheel, d-pad) on [view] without consuming any. */
@SuppressLint("ClickableViewAccessibility")
internal fun watchInteraction(view: View, onInteraction: () -> Unit) {
    view.setOnTouchListener { _, _ ->
        onInteraction()
        false
    }
    view.setOnGenericMotionListener { _, _ ->
        onInteraction()
        false
    }
}
