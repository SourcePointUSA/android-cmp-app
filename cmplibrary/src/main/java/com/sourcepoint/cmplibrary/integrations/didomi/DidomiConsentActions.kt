package com.sourcepoint.cmplibrary.integrations.didomi

import io.didomi.sdk.Didomi

/**
 * The few Didomi calls needed to change consent programmatically, behind a seam so that the logic around them can be
 * unit tested on the JVM.
 */
internal interface DidomiGateway {
    val isReady: Boolean

    /** @throws Exception when Didomi is not ready. Returns false when the consent was already rejected (nothing changed). */
    fun setUserDisagreeToAll(): Boolean

    /** Safe at any time: when Didomi is not ready yet, it is deferred until initialization. */
    fun reset()
}

/**
 * [isReady] is the integration's readiness, not Didomi's: Didomi can be ready slightly before the integration is
 * (its ready callback is posted to the main thread), and events emitted in that window are dropped by the integration.
 */
internal class RealDidomiGateway(
    private val didomi: Didomi,
    private val integrationReady: () -> Boolean,
) : DidomiGateway {
    override val isReady: Boolean get() = integrationReady()
    override fun setUserDisagreeToAll() = didomi.setUserDisagreeToAll()
    override fun reset() = didomi.reset()
}

/**
 * Programmatic consent changes. Must be used from the main thread.
 *
 * [onConsentUnchanged] is invoked when a reject all didn't change anything, because Didomi emits no consent event in
 * that case and the host would otherwise never hear back. When something did change, the host is notified by the
 * regular consent changed event.
 */
internal class DidomiConsentActions(
    private val didomi: DidomiGateway,
    private val onConsentUnchanged: () -> Unit,
    private val onError: (String) -> Unit,
) {
    fun rejectAll() {
        if (!didomi.isReady) return onError("Didomi SDK is not ready: rejectAll was ignored")
        val changed = try {
            didomi.setUserDisagreeToAll()
        } catch (e: Exception) {
            return onError("Unable to reject all with Didomi: ${e.message}")
        }
        if (!changed) onConsentUnchanged()
    }

    /** Never throws. @return false when the reset failed. */
    fun reset(): Boolean = try {
        didomi.reset()
        true
    } catch (e: Exception) {
        false
    }
}
