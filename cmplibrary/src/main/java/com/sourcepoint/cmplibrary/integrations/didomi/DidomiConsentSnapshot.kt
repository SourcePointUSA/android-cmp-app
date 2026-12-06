package com.sourcepoint.cmplibrary.integrations.didomi

/**
 * Plain, immutable copy of everything the mapper needs from Didomi, so that the mapping is pure and JVM testable.
 * Only [DidomiConsentSource] touches the Didomi SDK.
 */
internal data class DidomiConsentSnapshot(
    /** Lowercase Didomi regulation: "gdpr", "ccpa", "cpra", other US state laws, "custom" or "none". */
    val regulation: String,
    /** Lowercase name of the applicable regulation configuration, falls back to [regulation]. */
    val regulationName: String = regulation,
    /** Whether the applicable regulation is a US (mixed) one. */
    val mixed: Boolean = false,
    /**
     * Whether a choice is still to be collected: Didomi's `shouldUserStatusBeCollected()`, except for US regulations
     * where it is false as soon as the user has any stored choice, see [DidomiConsentSource.effectiveShouldCollect].
     */
    val shouldCollect: Boolean = false,
    val userId: String = "",
    val created: String = "",
    val updated: String = "",
    val consentString: String = "",
    val additionalConsent: String = "",
    /**
     * The IAB GPP keys exactly as Didomi stored them in the default SharedPreferences (`IABGPP_HDR_Version`,
     * `IABGPP_HDR_Sections`, `IABGPP_HDR_GppString`, `IABGPP_GppSID` and `IABGPP_<id>_String` for the listed sections).
     * Empty when Didomi has no GPP string for the user.
     */
    val gpp: Map<String, String> = emptyMap(),
    /** Didomi vendor id to enabled. */
    val vendors: Map<String, Boolean> = emptyMap(),
    /** Didomi purpose id to enabled. */
    val purposes: Map<String, Boolean> = emptyMap(),
    val requiredVendors: List<DidomiVendor> = emptyList(),
    val requiredPurposes: List<DidomiPurpose> = emptyList(),
    /** Values (String or Number only) of the IAB keys in the default SharedPreferences. */
    val iabStorage: Map<String, Any?> = emptyMap(),
) {
    /** Changes whenever the user's choice does, used to tell whether a choice was made while a UI was displayed. */
    fun choiceSignature(): String = listOf(updated, gpp["IABGPP_HDR_GppString"].orEmpty(), purposes.toSortedMap().toString()).joinToString("|")
}

/** Mirrors Didomi's `namespaces` (only what the mapper needs): `sp` is the Sourcepoint id of the vendor or purpose. */
internal data class DidomiNamespaces(val sp: String? = null)

internal data class DidomiVendor(
    val id: String,
    val namespaces: DidomiNamespaces? = null,
    val purposeIds: List<String> = emptyList(),
    val legIntPurposeIds: List<String> = emptyList(),
    val specialFeatureIds: List<String> = emptyList(),
)

internal data class DidomiPurpose(
    val id: String,
    /** `sp` is null for purposes without a Sourcepoint id, such purposes are not reported. */
    val namespaces: DidomiNamespaces? = null,
)

internal fun interface DidomiSnapshotProvider {
    /** Null when Didomi is not ready (or can't be read), never throws. */
    fun snapshot(): DidomiConsentSnapshot?
}
