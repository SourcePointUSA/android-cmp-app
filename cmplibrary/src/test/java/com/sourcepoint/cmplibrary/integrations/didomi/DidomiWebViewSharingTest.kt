package com.sourcepoint.cmplibrary.integrations.didomi

import android.webkit.WebView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito.`when`
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify

class DidomiWebViewSharingTest {

    private class RecordingScripts : DocumentStartScripts {
        val registered = mutableMapOf<WebView, Pair<String, Set<String>>>()
        val removals = mutableListOf<WebView>()

        override fun replace(webView: WebView, script: String, origins: Set<String>) {
            registered[webView] = script to origins
        }

        override fun remove(webView: WebView) {
            removals += webView
            registered.remove(webView)
        }
    }

    private var collect = false
    private var generated = 0
    private val scripts = RecordingScripts()
    private val sharing = WebViewConsentSharing(
        shouldCollectConsent = { collect },
        javaScript = { "didomi-script-${++generated}" },
        scripts = scripts,
    )

    private fun webViewAt(url: String?): WebView = mock(WebView::class.java).also { `when`(it.url).thenReturn(url) }

    // 1. The consent of the app reaches the page, before the page decides about its notice

    @Test
    fun `the page that is loaded now runs Didomi's script`() {
        val webView = webViewAt("https://www.example.com/login")
        sharing.share(webView, null)
        verify(webView).evaluateJavascript("didomi-script-1", null)
    }

    @Test
    fun `later pages of the origin of the page run the script before their own scripts`() {
        val webView = webViewAt("https://www.example.com:8443/login?_sp_pass_consent=true")
        sharing.share(webView, null)
        assertEquals("didomi-script-1" to setOf("https://www.example.com:8443"), scripts.registered[webView])
    }

    @Test
    fun `explicit origins are used instead of the origin of the page`() {
        val webView = webViewAt("https://www.example.com/login")
        val origins = setOf("https://www.example.com", "https://account.example.com")
        sharing.share(webView, origins)
        assertEquals("didomi-script-1" to origins, scripts.registered[webView])
        verify(webView).evaluateJavascript("didomi-script-1", null)
    }

    @Test
    fun `without a page of a known origin only the loaded page is served, never every site`() {
        listOf(null, "about:blank", "data:text/html,hello", "file:///android_asset/page.html").forEach { url ->
            val webView = webViewAt(url)
            sharing.share(webView, null)
            assertEquals("no origin to scope the script to for $url", emptySet<String>(), scripts.registered[webView]?.second)
            verify(webView).evaluateJavascript("didomi-script-$generated", null)
        }
    }

    // 2. Nothing is shared when the app has no consent: hiding the notice would leave the web user unasked

    @Test
    fun `nothing runs while the app still has to collect consent`() {
        collect = true
        val webView = webViewAt("https://www.example.com/login")
        sharing.share(webView, null)
        verify(webView, never()).evaluateJavascript("didomi-script-1", null)
        assertEquals("Didomi's script is not even generated", 0, generated)
        assertTrue(scripts.registered.isEmpty())
    }

    @Test
    fun `a script of an earlier call is dropped when the consent is gone`() {
        val webView = webViewAt("https://www.example.com/login")
        sharing.share(webView, null)
        assertEquals(1, scripts.registered.size)
        collect = true // expired, or cleared by clearLocalData
        sharing.share(webView, null)
        assertTrue("later pages must not get a choice that is gone", scripts.registered.isEmpty())
        assertEquals(listOf(webView), scripts.removals)
    }

    // 3. Every call replaces the previous one: the script carries the consent as it was when it was generated

    @Test
    fun `a new call replaces the script of the WebView`() {
        val webView = webViewAt("https://www.example.com/login")
        sharing.share(webView, null)
        sharing.share(webView, null)
        assertEquals("didomi-script-2", scripts.registered[webView]?.first)
        assertEquals(1, scripts.registered.size)
    }

    @Test
    fun `each WebView has its own script`() {
        val first = webViewAt("https://www.example.com/login")
        val second = webViewAt("https://offers.example.com/upsell")
        sharing.share(first, null)
        sharing.share(second, null)
        assertEquals(setOf("https://www.example.com"), scripts.registered[first]?.second)
        assertEquals(setOf("https://offers.example.com"), scripts.registered[second]?.second)
    }

    // 4. Origins

    @Test
    fun `origin is the scheme, host and a non default port`() {
        assertEquals("https://www.example.com", WebViewConsentSharing.originOf("https://www.example.com/a/b?x=1#y"))
        assertEquals("http://localhost:8080", WebViewConsentSharing.originOf("http://localhost:8080/"))
        assertEquals("https://www.example.com", WebViewConsentSharing.originOf("HTTPS://www.example.com"))
    }

    @Test
    fun `pages without an origin have none`() {
        listOf(null, "", "about:blank", "data:text/html,hello", "file:///android_asset/page.html", "https:///nohost", "not a url")
            .forEach { assertNull("origin of $it", WebViewConsentSharing.originOf(it)) }
    }
}
