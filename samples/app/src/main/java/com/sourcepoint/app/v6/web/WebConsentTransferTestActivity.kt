package com.sourcepoint.app.v6.web

import android.os.Bundle
import android.util.Log
import android.view.View
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.appcompat.app.AppCompatActivity
import com.sourcepoint.app.v6.databinding.ActivityWebConsentTransferTestBinding
import com.sourcepoint.app.v6.keepConsentUiBetweenSystemBars
import com.sourcepoint.cmplibrary.SpClient
import com.sourcepoint.cmplibrary.creation.delegate.spConsentLibLazy
import com.sourcepoint.cmplibrary.integrations.didomi.DidomiConfig
import com.sourcepoint.cmplibrary.model.ConsentAction
import com.sourcepoint.cmplibrary.model.MessageLanguage
import com.sourcepoint.cmplibrary.model.exposed.SPConsents
import com.sourcepoint.cmplibrary.util.clearAllData
import com.sourcepoint.cmplibrary.util.extensions.preloadConsent
import org.json.JSONObject

class WebConsentTransferTestActivity : AppCompatActivity() {

    // Serves the test page for every path of PAGE_HOST, so the WebView navigates between real pages of one origin
    private val consentWebViewClient = object : WebViewClient() {
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
            if (request.url.host in PAGE_HOSTS) {
                WebResourceResponse("text/html", "utf-8", testPage().byteInputStream())
            } else {
                null
            }
    }
    // The notice id of the page is the one of a WEB notice: the notice of the app does not exist for the Web SDK
    private fun testPage() = assets.open("didomi_web_page.html").bufferedReader().use { it.readText() }
        .replace("{{WEB_NOTICE_ID}}", WEB_NOTICE_ID)

    private val consentWebChromeClient = object : WebChromeClient() { }

    private val spConsentLib by spConsentLibLazy {
        activity = this@WebConsentTransferTestActivity
        spClient = LocalClient()
        config {
            messLanguage = MessageLanguage.ENGLISH
            messageTimeout = 3000
            addDidomiConfig(DidomiConfig(apiKey = "eea5ad63-29d4-4552-9dac-2edebe1fe518", noticeId = "BVP3EcHb"))
        }
    }

    private lateinit var binding: ActivityWebConsentTransferTestBinding
    private var sourcePointConsent: SPConsents? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityWebConsentTransferTestBinding.inflate(layoutInflater)
        setContentView(binding.root)
        keepConsentUiBetweenSystemBars()
        initConsentWebView()
        initOnClickListeners()
    }

    override fun onDestroy() {
        super.onDestroy()
        spConsentLib.dispose()
    }

    private fun initOnClickListeners() {
        binding.webConsentClearDataButton.setOnClickListener {
            clearAllData(this)
            binding.ccpaUuidValueTextView.text = ""
            binding.gdprUuidValueTextView.text = ""
            binding.toWebViewConsentAction.isEnabled = false
        }
        binding.webConsentRefreshButton.setOnClickListener { spConsentLib.loadMessage() }
        binding.toWebViewConsentAction.setOnClickListener { transferConsent() }
    }

    private fun initConsentWebView() {
        binding.consentTransferWebView.apply {
            webViewClient = consentWebViewClient
            webChromeClient = consentWebChromeClient
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            // The page runs the Didomi Web SDK, as a web property migrated through zero lift does. The Sourcepoint query
            // parameter of the old integration stays, the Didomi Web SDK ignores it.
            loadUrl(CONSENT_TEST_URL)
        }
    }

    private fun transferConsent() {
        // The pages of the second origin get the consent before their own scripts run too
        if (sourcePointConsent != null) {
            binding.consentTransferWebView.preloadConsent(PAGE_HOSTS.map { host -> "https://$host" }.toSet())
        }
    }

    private fun processConsentResponse(sPConsents: SPConsents) {
        sourcePointConsent = sPConsents
        runOnUiThread {
            binding.ccpaUuidValueTextView.text = sPConsents.ccpa?.consent?.uuid ?: "NULL"
            binding.gdprUuidValueTextView.text = sPConsents.gdpr?.consent?.uuid ?: "NULL"
            binding.toWebViewConsentAction.isEnabled = true
        }
    }

    /**
     * Local client class
     */
    internal inner class LocalClient : SpClient {

        override fun onNoIntentActivitiesFound(url: String) {
            Log.i(this::class.java.name, "onNoIntentActivitiesFound")
        }

        override fun onUIReady(view: View) {
            spConsentLib.showView(view)
            Log.i(this::class.java.name, "onUIReady")
        }

        override fun onAction(view: View, consentAction: ConsentAction): ConsentAction {
            Log.i(this::class.java.name, "ActionType: ${consentAction.actionType}")
            return consentAction
        }

        override fun onUIFinished(view: View) {
            spConsentLib.removeView(view)
            Log.i(this::class.java.name, "onUIFinished")
        }

        override fun onError(error: Throwable) {
            error.printStackTrace()
        }

        override fun onSpFinished(sPConsents: SPConsents) {
            processConsentResponse(sPConsents)
            Log.i(this::class.java.name, "onSpFinish: $sPConsents")
            Log.i(this::class.java.name, "==================== onSpFinish ==================")
        }

        override fun onConsentReady(consent: SPConsents) {
            Log.i(this::class.java.name, "onConsentReady: $consent")
        }
    }

    companion object {
        private const val PAGE_HOST = "webview-consent-test.example.com"
        private val PAGE_HOSTS = setOf(PAGE_HOST, "webview-consent-test-2.example.com")
        // Notice of the web property that the page runs (same API key as the app, so the same vendors and purposes)
        private const val WEB_NOTICE_ID = "BVP3EcHb"
        private const val CONSENT_TEST_URL = "https://$PAGE_HOST/page1?_sp_pass_consent=true"
    }
}
