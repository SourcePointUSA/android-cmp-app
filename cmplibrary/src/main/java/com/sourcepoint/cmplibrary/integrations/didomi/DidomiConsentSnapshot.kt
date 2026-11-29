package com.sourcepoint.cmplibrary.integrations.didomi

/**
 * Plain, immutable copy of everything the mapper needs from Didomi, so that the mapping is pure and JVM testable.
 * Only [AndroidDidomiConsentSource] touches the Didomi SDK.
 */
internal data class DidomiConsentSnapshot(
    /** Lowercase Didomi regulation: "gdpr", "ccpa", "cpra", other US state laws, "custom" or "none". */
    val regulation: String,
    /** Lowercase name of the applicable regulation configuration, falls back to [regulation]. */
    val regulationName: String = regulation,
    /** Whether the applicable regulation is a US (mixed) one. */
    val mixed: Boolean = false,
    /** Didomi's `shouldUserStatusBeCollected()`: true until the user made a choice. */
    val shouldCollect: Boolean = false,
    val userId: String = "",
    val created: String = "",
    val updated: String = "",
    val consentString: String = "",
    val additionalConsent: String = "",
    val gppString: String = "",
    /** Didomi vendor id to enabled. */
    val vendors: Map<String, Boolean> = emptyMap(),
    /** Didomi purpose id to enabled. */
    val purposes: Map<String, Boolean> = emptyMap(),
    val requiredVendors: List<DidomiVendor> = emptyList(),
    val requiredPurposes: List<DidomiPurpose> = emptyList(),
    /** Values (String or Number only) of the IAB keys in the default SharedPreferences. */
    val iabStorage: Map<String, Any?> = emptyMap(),
)

internal data class DidomiVendor(
    val id: String,
    /** `namespaces.sp`, the Sourcepoint id. */
    val spId: String? = null,
    val purposeIds: List<String> = emptyList(),
    val legIntPurposeIds: List<String> = emptyList(),
    val specialFeatureIds: List<String> = emptyList(),
)

internal data class DidomiPurpose(
    val id: String,
    /** Always null on Android for now: Didomi's public `Purpose` has no `namespaces`. */
    val spId: String? = null,
)

internal fun interface DidomiConsentSource {
    /** Null when Didomi is not ready (or can't be read), never throws. */
    fun snapshot(): DidomiConsentSnapshot?
}
