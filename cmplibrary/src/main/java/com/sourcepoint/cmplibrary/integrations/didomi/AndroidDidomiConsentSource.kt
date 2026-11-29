package com.sourcepoint.cmplibrary.integrations.didomi

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import io.didomi.sdk.Didomi
import io.didomi.sdk.Regulation

/**
 * Reads Didomi's consent state into a [DidomiConsentSnapshot]. The only class of the mapping that touches Didomi.
 */
internal class AndroidDidomiConsentSource(
    private val didomi: Didomi = Didomi.getInstance(),
) : DidomiConsentSource {

    @Volatile
    private var prefs: SharedPreferences? = null

    /** Didomi writes the IAB keys to the app's default SharedPreferences. */
    fun attach(application: Application) {
        prefs = application.getSharedPreferences("${application.packageName}_preferences", Context.MODE_PRIVATE)
    }

    override fun snapshot(): DidomiConsentSnapshot? {
        // Every Didomi getter throws DidomiNotReadyException before it is ready
        if (!didomi.isReady) return null
        return runCatching {
            val status = didomi.currentUserStatus
            // Same precedence as iOS: the currently applicable regulation first, the stored status regulation as fallback
            val configuration = didomi.applicableRegulationConfiguration ?: status.regulationConfiguration
            val regulation = if (status.regulation == Regulation.CUSTOM) "custom" else status.regulation.value.lowercase()
            DidomiConsentSnapshot(
                regulation = regulation,
                regulationName = (configuration?.regulationName ?: regulation).lowercase(),
                mixed = configuration?.mixed ?: status.regulation.mixed,
                shouldCollect = didomi.shouldUserStatusBeCollected(),
                userId = status.userId,
                created = status.created,
                updated = status.updated,
                consentString = status.consentString,
                additionalConsent = status.additionalConsent,
                gppString = status.gppString,
                vendors = status.vendors.mapValues { it.value.enabled },
                purposes = status.purposes.mapValues { it.value.enabled },
                requiredVendors = didomi.requiredVendors.map {
                    DidomiVendor(
                        id = it.id,
                        spId = it.namespaces?.sp,
                        purposeIds = it.purposeIds,
                        legIntPurposeIds = it.legIntPurposeIds,
                        specialFeatureIds = it.specialFeatureIds,
                    )
                },
                requiredPurposes = didomi.requiredPurposes.map { DidomiPurpose(id = it.id) },
                iabStorage = readIabStorage(),
            )
        }.getOrNull()
    }

    private fun readIabStorage(): Map<String, Any?> {
        val all = runCatching { prefs?.all }.getOrNull() ?: return emptyMap()
        return all.filter { (key, value) ->
            (key.startsWith("IABTCF_") || key == "IABUSPrivacy_String") && (value is String || value is Number)
        }
    }
}
