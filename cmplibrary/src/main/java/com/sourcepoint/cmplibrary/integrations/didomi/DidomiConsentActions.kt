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

    /** Ids are the ones Didomi's calls take. @throws Exception when Didomi is not ready. */
    fun requiredVendors(): List<DidomiEntityIds>
    fun requiredPurposes(): List<DidomiEntityIds>

    /**
     * Changes the given vendors and purposes on top of the current consent, the rest stays as it is.
     * @throws Exception when Didomi is not ready. Returns false when nothing changed.
     */
    fun commit(changes: CustomConsentChanges): Boolean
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

    // A vendor's public id is the one the transaction takes (without the prefix Didomi uses internally for custom vendors)
    override fun requiredVendors() = didomi.requiredVendors.map { DidomiEntityIds(it.id, it.namespaces?.sp) }
    override fun requiredPurposes() = didomi.requiredPurposes.map { DidomiEntityIds(it.id, it.namespaces?.sp) }

    override fun commit(changes: CustomConsentChanges): Boolean = didomi.openCurrentUserStatusTransaction()
        .enableVendors(*changes.enableVendors.toTypedArray())
        .disableVendors(*changes.disableVendors.toTypedArray())
        .enablePurposes(*changes.enablePurposes.toTypedArray())
        .disablePurposes(*changes.disablePurposes.toTypedArray())
        .commit()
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

    /**
     * Grants or revokes consent to vendors and purposes (legitimate interest ones included) on top of the
     * current consent, given by Sourcepoint id or Didomi id. Didomi decides the legal basis, so a purpose given as either is changed on all the bases it has.
     * Ids unknown to Didomi are skipped and reported together in one error, the known ones are still applied. When
     * none of the given ids is known, nothing is applied and that is a failure.
     * @return null when nothing was applied (reported as an error), true when Didomi changed the consent (its consent
     * changed event follows), false when nothing changed (no event follows). Unknown ids alone don't make it null.
     */
    fun updateCustomConsent(
        grant: Boolean,
        vendors: List<String>,
        categories: List<String>,
        legIntCategories: List<String>,
    ): Boolean? {
        val action = if (grant) "customConsentGDPR" else "deleteCustomConsentTo"
        if (!didomi.isReady) return onErrorNull("Didomi SDK is not ready: $action was ignored")
        return try {
            val vendorIds = resolveCustomConsentIds(vendors, didomi.requiredVendors())
            val purposeIds = resolveCustomConsentIds(categories + legIntCategories, didomi.requiredPurposes())
            val unknown = vendorIds.unknown.map { "vendor $it" } + purposeIds.unknown.map { "purpose $it" }
            if (unknown.isNotEmpty()) {
                val known = vendorIds.didomiIds.size + purposeIds.didomiIds.size
                if (known == 0) return onErrorNull("$action: unknown to Didomi, nothing was changed: ${unknown.joinToString()}")
                onError("$action: unknown to Didomi and skipped, the other ids were applied: ${unknown.joinToString()}")
            }
            didomi.commit(
                if (grant) {
                    CustomConsentChanges(vendorIds.didomiIds, emptySet(), purposeIds.didomiIds, emptySet())
                } else {
                    CustomConsentChanges(emptySet(), vendorIds.didomiIds, emptySet(), purposeIds.didomiIds)
                }
            )
        } catch (e: Exception) {
            onErrorNull("Unable to apply $action with Didomi: ${e.message}")
        }
    }

    private fun onErrorNull(message: String): Boolean? {
        onError(message)
        return null
    }

    /** Never throws. @return false when the reset failed. */
    fun reset(): Boolean = try {
        didomi.reset()
        true
    } catch (e: Exception) {
        false
    }
}

/** A reject all that changed nothing is reported like a consent change: not while a load is deciding (it reports itself). */
internal fun reportUnchangedConsent(disposed: Boolean, isDecidingMessage: Boolean, report: () -> Unit) {
    if (!disposed && !isDecidingMessage) report()
}

/** A reject all starts a new consent flow, so [clearReset] runs before it; nothing happens once disposed. */
internal fun startRejectAll(disposed: Boolean, clearReset: () -> Unit, rejectAll: () -> Unit) {
    if (disposed) return
    clearReset()
    rejectAll()
}
