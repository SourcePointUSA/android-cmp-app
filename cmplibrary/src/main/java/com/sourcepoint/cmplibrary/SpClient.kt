package com.sourcepoint.cmplibrary

import android.view.View
import com.sourcepoint.cmplibrary.model.ConsentAction
import com.sourcepoint.cmplibrary.model.exposed.SPConsents

interface SpClient {

    /**
     * It is invoked when the WebView has been already loaded with all the consent Info
     */
    fun onUIReady(view: View)

    fun onAction(view: View, consentAction: ConsentAction): ConsentAction

    fun onUIFinished(view: View)
    fun onConsentReady(consent: SPConsents)
    fun onError(error: Throwable)

    /**
     * It is invoked to signaling that all the campaigns in the SDK get processed.
     */
    fun onSpFinished(sPConsents: SPConsents)

    /**
     * Invoked, on the main thread, when a link in the consent UI cannot be opened because no activity handles it: the
     * navigation is dropped and nothing crashes. Needs Android 8.0 (API 26) or newer, below that it is never called.
     * Optional: the default does nothing. Kotlin and Java implementers may omit it (the module is compiled with
     * `-Xjvm-default=all-compatibility`, so the interface has a real default method).
     */
    fun onNoIntentActivitiesFound(url: String) {}

    /**
     * Invoked, on the main thread, once per displayed consent UI when the user left it untouched for
     * `DidomiConfig.messageInactivityTimeoutMillis`. Opt-in: never called with the default of `0`. Touches, keys, scrolls
     * and actions restart the countdown. The UI is not dismissed by the SDK.
     */
    fun onMessageInactivityTimeout() {}
}

interface UnitySpClient : SpClient {
    fun onConsentReady(consent: String)
    fun onSpFinished(consent: String)
}
