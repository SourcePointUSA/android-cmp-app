package com.sourcepoint.cmplibrary.util.extensions

import android.webkit.WebView
import com.sourcepoint.cmplibrary.integrations.didomi.DidomiIntegration
import com.sourcepoint.cmplibrary.model.exposed.SPConsents

/**
 * Shares the consent of the app with the page of this [WebView], so the notice of the Didomi Web SDK is not shown again.
 *
 * The page has to run the Didomi Web SDK (a web property migrated to Didomi); a page that still runs the Sourcepoint Web SDK
 * does not get the consent. The consent that is shared is the one Didomi holds in the app. Nothing is shared while the app has
 * no valid consent, so the page asks the user.
 *
 * The page that is loaded now gets the consent, and so does every page that this WebView loads later from the same origin
 * (before its own scripts run, so the notice is not decided without it). Use the overload with `allowedOrigins` for pages of
 * other origins, or when no page is loaded yet. Call it again when the consent of the app changes, and for every WebView.
 *
 * JavaScript has to be enabled on the WebView (and DOM storage, for some setups, e.g. a custom domain). May be called from
 * any thread. Waits for Didomi when it is not ready.
 */
fun WebView.preloadConsent() = DidomiIntegration.obtain().shareConsentWithWebView(this, null)

/**
 * Same as [preloadConsent], for the pages of [allowedOrigins] (`https://www.example.com`, scheme and host with an optional
 * port, no path). Only those origins get the consent before their own scripts run; the page loaded now gets it whatever its
 * origin.
 */
fun WebView.preloadConsent(allowedOrigins: Set<String>) =
    DidomiIntegration.obtain().shareConsentWithWebView(this, allowedOrigins)

/**
 * The consent is read from Didomi, [spConsents] is not used. Kept so existing calls compile; use [preloadConsent].
 */
@Deprecated(
    message = "The consent is read from Didomi, the argument is not used.",
    replaceWith = ReplaceWith("preloadConsent()"),
)
@Suppress("UNUSED_PARAMETER")
fun WebView.preloadConsent(spConsents: SPConsents) = preloadConsent()

/**
 * The consent is read from Didomi, [spConsents] is not used. Kept so existing calls compile; use [preloadConsent] with
 * `allowedOrigins`.
 */
@Deprecated(
    message = "The consent is read from Didomi, the SPConsents argument is not used.",
    replaceWith = ReplaceWith("preloadConsent(allowedOrigins)"),
)
@Suppress("UNUSED_PARAMETER")
fun WebView.preloadConsent(spConsents: SPConsents, allowedOrigins: Set<String>) = preloadConsent(allowedOrigins)
