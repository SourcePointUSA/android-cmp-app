package com.sourcepoint.cmplibrary.integrations.didomi

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import io.didomi.sdk.Didomi
import io.didomi.sdk.Purpose
import io.didomi.sdk.Regulation

/**
 * Reads Didomi's consent state into a [DidomiConsentSnapshot]. The only class of the mapping that touches Didomi.
 */
internal class DidomiConsentSource(
    private val didomi: Didomi = Didomi.getInstance(),
) : DidomiSnapshotProvider {

    @Volatile
    private var prefs: SharedPreferences? = null

    /** Didomi writes the IAB keys to the app's default SharedPreferences. */
    fun attach(application: Application) {
        prefs = application.getSharedPreferences("${application.packageName}_preferences", Context.MODE_PRIVATE)
    }

    fun attach(preferences: SharedPreferences) {
        prefs = preferences
    }

    override fun snapshot(): DidomiConsentSnapshot? {
        // Every Didomi getter throws DidomiNotReadyException before it is ready
        if (!didomi.isReady) return null
        return runCatching {
            val status = didomi.currentUserStatus
            // The currently applicable regulation first, the stored status regulation as fallback
            val configuration = didomi.applicableRegulationConfiguration ?: status.regulationConfiguration
            val regulation = if (status.regulation == Regulation.CUSTOM) "custom" else status.regulation.value.lowercase()
            val mixed = configuration?.mixed ?: status.regulation.mixed
            val requiredVendors = didomi.requiredVendors.map {
                DidomiVendor(
                    id = it.id,
                    namespaces = DidomiNamespaces(sp = it.namespaces?.sp),
                    purposeIds = it.purposeIds,
                    legIntPurposeIds = it.legIntPurposeIds,
                    specialFeatureIds = it.specialFeatureIds,
                )
            }
            var purposes = status.purposes.mapValues { it.value.enabled }
            var vendors = status.vendors.mapValues { it.value.enabled }
            if (mixed) {
                // US notices record the choices as legitimate interest, which `currentUserStatus` does not look at
                @Suppress("DEPRECATION")
                val legInt = runCatching { didomi.userStatus.purposes.legitimateInterest }.getOrNull()
                if (legInt != null) purposes = withLegitimateInterestChoices(purposes, legInt.enabled, legInt.disabled)
                vendors = vendorsFollowingPurposes(vendors, requiredVendors, purposes)
            }
            DidomiConsentSnapshot(
                regulation = regulation,
                regulationName = (configuration?.regulationName ?: regulation).lowercase(),
                mixed = mixed,
                shouldCollect = shouldCollect(mixed),
                userId = status.userId,
                created = status.created,
                updated = status.updated,
                consentString = status.consentString,
                additionalConsent = status.additionalConsent,
                gpp = readGpp(status.gppString),
                vendors = vendors,
                purposes = purposes,
                requiredVendors = requiredVendors,
                requiredPurposes = toSnapshotPurposes(withStatusPurposes(didomi.requiredPurposes, status.purposes.keys, didomi::getPurpose)),
                iabStorage = readIabStorage(),
            )
        }.getOrNull()
    }

    /** Whether a choice is still to be collected, see [effectiveShouldCollect]. Throws while Didomi is not ready. */
    fun shouldCollect(): Boolean {
        val mixed = didomi.applicableRegulationConfiguration?.mixed ?: didomi.currentUserStatus.regulation.mixed
        return shouldCollect(mixed)
    }

    private fun shouldCollect(mixed: Boolean): Boolean =
        effectiveShouldCollect(didomi.shouldUserStatusBeCollected(), mixed, runCatching { didomi.hasAnyStatus }.getOrDefault(false))

    private fun readGpp(didomiGppString: String): Map<String, String> {
        val all = runCatching { prefs?.all }.getOrNull() ?: return emptyMap()
        return selectGppKeys(all, didomiGppString)
    }

    private fun readIabStorage(): Map<String, Any?> {
        val all = runCatching { prefs?.all }.getOrNull() ?: return emptyMap()
        return all.filter { (key, value) ->
            (key.startsWith("IABTCF_") || key == "IABUSPrivacy_String") && (value is String || value is Number)
        }
    }

    internal companion object {
        /**
         * Didomi keeps asking for a choice while the consent half of the user status is incomplete (and the notice
         * redisplay delay is 0). The US notices store their choices as legitimate interest, so that half stays
         * incomplete after any choice. A US user with a stored choice has made it.
         */
        fun effectiveShouldCollect(didomiShouldCollect: Boolean, mixed: Boolean, hasAnyStatus: Boolean): Boolean =
            didomiShouldCollect && !(mixed && hasAnyStatus)

        /** A purpose is on when it was accepted (consent or legitimate interest) and not refused as legitimate interest. */
        fun withLegitimateInterestChoices(
            purposes: Map<String, Boolean>,
            legIntEnabled: Collection<String>,
            legIntDisabled: Collection<String>,
        ): Map<String, Boolean> = purposes.mapValues { (id, enabled) -> (enabled || id in legIntEnabled) && id !in legIntDisabled }

        /**
         * US notices have no choice per vendor: a vendor is on when all its purposes that have a status are on.
         * Vendors without such purposes keep their own status.
         */
        fun vendorsFollowingPurposes(
            vendors: Map<String, Boolean>,
            requiredVendors: List<DidomiVendor>,
            purposes: Map<String, Boolean>,
        ): Map<String, Boolean> {
            val lookup = requiredVendors.associateBy { it.id }
            return vendors.mapValues { (id, enabled) ->
                val states = lookup[id]?.let { (it.purposeIds + it.legIntPurposeIds).mapNotNull { purposeId -> purposes[purposeId] } }.orEmpty()
                if (states.isEmpty()) enabled else enabled || !states.contains(false)
            }
        }

        /** Only custom purposes of the notice config carry `namespaces.sp`, standard IAB purposes and special features have none. */
        fun toSnapshotPurposes(purposes: Collection<Purpose>): List<DidomiPurpose> = purposes.map {
            DidomiPurpose(id = it.id, namespaces = DidomiNamespaces(sp = it.namespaces?.sp))
        }

        /**
         * `requiredPurposes` only holds purposes a required vendor references, so a custom purpose with a Sourcepoint id
         * that no vendor uses would be lost. Every purpose Didomi keeps a status for is added, resolved by id.
         */
        fun withStatusPurposes(
            required: Collection<Purpose>,
            statusIds: Collection<String>,
            lookup: (String) -> Purpose?,
        ): List<Purpose> {
            val known = required.mapTo(HashSet()) { it.id }
            val extra = statusIds.filter { it !in known }.mapNotNull { runCatching { lookup(it) }.getOrNull() }
            return required + extra
        }

        private const val GPP_VERSION = "IABGPP_HDR_Version"
        private const val GPP_SECTIONS = "IABGPP_HDR_Sections"
        private const val GPP_STRING = "IABGPP_HDR_GppString"
        private const val GPP_SID = "IABGPP_GppSID"

        /**
         * Selects the IAB GPP in-app keys as stored, nothing is parsed or re-encoded. Only the exact spec keys are
         * selected, so Didomi's regulation-suffixed copies and its `Didomi_IABGPP_StorageKeys` bookkeeping never leak.
         * Section strings are read only for the ids listed in `IABGPP_HDR_Sections` (Didomi never removes stale ones).
         * Returns empty when Didomi has no GPP string, when `IABGPP_HDR_Sections` is missing, or when the stored
         * `IABGPP_HDR_GppString` is not the one Didomi reports (the generic keys are shared storage, so another
         * writer may have overwritten them).
         */
        fun selectGppKeys(all: Map<String, Any?>, didomiGppString: String): Map<String, String> {
            if (didomiGppString.isEmpty()) return emptyMap()
            fun str(key: String) = (all[key] as? String)?.takeIf { it.isNotEmpty() }
            if (str(GPP_STRING) != didomiGppString) return emptyMap()
            val sections = str(GPP_SECTIONS) ?: return emptyMap()
            val data = LinkedHashMap<String, String>()
            for (key in listOf(GPP_VERSION, GPP_SECTIONS, GPP_STRING, GPP_SID)) str(key)?.let { data[key] = it }
            for (id in sections.split("_")) {
                if (id.isEmpty() || !id.all { it.isDigit() }) continue
                val key = "IABGPP_${id}_String"
                str(key)?.let { data[key] = it }
            }
            return data
        }
    }
}
