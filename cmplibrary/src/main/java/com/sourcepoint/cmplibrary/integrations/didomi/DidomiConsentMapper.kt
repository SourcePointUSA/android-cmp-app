package com.sourcepoint.cmplibrary.integrations.didomi

import com.sourcepoint.cmplibrary.data.network.model.optimized.ConsentStatus
import com.sourcepoint.cmplibrary.data.network.model.optimized.GranularState
import com.sourcepoint.cmplibrary.data.network.model.optimized.USNatConsentData
import com.sourcepoint.cmplibrary.data.network.model.optimized.USNatConsentStatus
import com.sourcepoint.cmplibrary.model.exposed.CCPAConsentInternal
import com.sourcepoint.cmplibrary.model.exposed.CcpaStatus
import com.sourcepoint.cmplibrary.model.exposed.ConsentableImpl
import com.sourcepoint.cmplibrary.model.exposed.GDPRConsentInternal
import com.sourcepoint.cmplibrary.model.exposed.GDPRPurposeGrants
import com.sourcepoint.cmplibrary.model.exposed.GlobalCmpConsentInternal
import com.sourcepoint.cmplibrary.model.exposed.SPCCPAConsent
import com.sourcepoint.cmplibrary.model.exposed.SPConsents
import com.sourcepoint.cmplibrary.model.exposed.SPGDPRConsent
import com.sourcepoint.cmplibrary.model.exposed.SPGlobalCmpConsent
import com.sourcepoint.cmplibrary.model.exposed.SpUsNatConsent
import com.sourcepoint.cmplibrary.model.exposed.UsNatConsentInternal
import com.sourcepoint.cmplibrary.model.exposed.UsNatStatuses
import kotlinx.datetime.Clock
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus

/**
 * Maps Didomi's user status to Sourcepoint's [SPConsents], mirroring the iOS `DidomiUserStatus.toSourcepoint()`.
 *
 * Reading Didomi is delegated to a [DidomiSnapshotProvider]. The mapping itself is pure.
 */
internal class DidomiConsentMapper(
    private val source: DidomiSnapshotProvider = DidomiConsentSource(),
    private val now: () -> Instant = { Clock.System.now() },
) {

    /** Never throws: when Didomi is not ready (or can't be read), every campaign is null. */
    fun mapToSourcepoint(): SPConsents {
        val snapshot = runCatching { source.snapshot() }.getOrNull() ?: return SPConsents()
        return runCatching { map(snapshot) }.getOrElse { SPConsents() }
    }

    fun map(s: DidomiConsentSnapshot): SPConsents {
        val hasConsent = !s.shouldCollect
        val sectionIds = sectionIds(s)
        return when {
            s.regulation == "gdpr" -> {
                val gdpr = if (hasConsent) mapGdpr(s) else GDPRConsentInternal(applies = true)
                val isGdprOnly = s.regulationName == "gdpr" && s.consentString.isEmpty() && sectionIds.isEmpty()
                SPConsents(
                    gdpr = SPGDPRConsent(gdpr),
                    globalcmp = if (hasConsent && isGdprOnly) globalCmp(s) else null
                )
            }
            s.regulation == "ccpa" -> SPConsents(
                ccpa = SPCCPAConsent(if (hasConsent) mapCcpa(s) else CCPAConsentInternal(applies = true, uspstring = DEFAULT_USP, status = null))
            )
            s.regulation in US_REGULATIONS -> {
                val usnat = if (hasConsent) mapUsNat(s) else UsNatConsentInternal(applies = true)
                val isUsOnly = s.mixed && 7 !in sectionIds
                SPConsents(
                    usNat = SpUsNatConsent(usnat),
                    globalcmp = if (hasConsent && isUsOnly) globalCmp(s) else null
                )
            }
            s.regulation == "custom" -> SPConsents(
                globalcmp = SPGlobalCmpConsent(if (hasConsent) globalCmpConsent(s) else emptyGlobalCmp())
            )
            else -> SPConsents()
        }
    }

    // region GDPR

    private fun mapGdpr(s: DidomiConsentSnapshot): GDPRConsentInternal {
        val vendorLookup = s.requiredVendors.associateBy { it.id }
        val purposeLookup = s.requiredPurposes.associateBy { it.id }
        val consentPurposeIds = s.requiredVendors.flatMap { it.purposeIds }.toSet()
        val legIntPurposeIds = s.requiredVendors.flatMap { it.legIntPurposeIds }.toSet()

        // Vendors and purposes without a Sourcepoint id (`namespaces.sp`) are not reported, never keyed by the Didomi id
        val grants = LinkedHashMap<String, GDPRPurposeGrants>()
        for ((didomiId, enabled) in s.vendors) {
            val vendor = vendorLookup[didomiId] ?: continue
            val spVendorId = vendor.namespaces?.sp ?: continue
            val purposeGrants = mutableMapOf<String, Boolean>()
            for (purposeId in vendor.purposeIds + vendor.legIntPurposeIds) {
                val status = s.purposes[purposeId] ?: continue
                purposeSpId(purposeLookup, purposeId)?.let { purposeGrants[it] = status }
            }
            grants[spVendorId] = GDPRPurposeGrants(granted = enabled, purposeGrants = purposeGrants)
        }

        val acceptedCategories = s.purposes
            .filter { (id, enabled) -> enabled && id in consentPurposeIds }
            .mapNotNull { (id, _) -> purposeSpId(purposeLookup, id) }
            .distinct().sorted()

        // Same rules as iOS (`AcceptedVendorsBuilder` / `AcceptedCategoriesBuilder`): only enabled entries, and entries
        // without a Sourcepoint id are dropped (never a Didomi id), so these lists stay in the Sourcepoint id space.
        // Lists are distinct and sorted so the order does not depend on the Didomi map order.
        val acceptedVendors = s.vendors
            .filter { (id, enabled) -> enabled && vendorLookup[id]?.purposeIds?.isNotEmpty() == true }
            .mapNotNull { (id, _) -> vendorLookup[id]?.namespaces?.sp }
            .distinct().sorted()
        val acceptedLegIntVendors = s.vendors
            .filter { (id, enabled) -> enabled && vendorLookup[id]?.legIntPurposeIds?.isNotEmpty() == true }
            .mapNotNull { (id, _) -> vendorLookup[id]?.namespaces?.sp }
            .distinct().sorted()
        // Empty until Didomi Android exposes `namespaces.sp` for purposes (`DidomiPurpose.namespaces` is never populated).
        val acceptedLegIntCategories = s.purposes
            .filter { (id, enabled) -> enabled && id in legIntPurposeIds }
            .mapNotNull { (id, _) -> purposeLookup[id]?.namespaces?.sp }
            .distinct().sorted()

        val vendorStates = s.vendors.values.toList()
        val legIntVendorStates = s.vendors.filter { (id, _) -> vendorLookup[id]?.legIntPurposeIds?.isNotEmpty() == true }.values.toList()
        val purposeStates = s.purposes.filter { (id, _) -> id in consentPurposeIds }.values.toList()
        val legIntPurposeStates = s.purposes.filter { (id, _) -> id in legIntPurposeIds }.values.toList()
        val consentStates = vendorStates + purposeStates
        val allStates = consentStates + legIntVendorStates + legIntPurposeStates
        val hasConsentData = allStates.isNotEmpty()
        val consentedAll = hasConsentData && !allStates.contains(false)

        val status = ConsentStatus(
            consentedAll = consentedAll,
            consentedToAny = allStates.contains(true),
            granularStatus = ConsentStatus.GranularStatus(
                defaultConsent = false,
                previousOptInAll = false,
                purposeConsent = scope(purposeStates),
                purposeLegInt = scope(legIntPurposeStates),
                vendorConsent = scope(vendorStates),
                vendorLegInt = scope(legIntVendorStates),
            ),
            hasConsentData = hasConsentData,
            rejectedAny = consentStates.contains(false),
            rejectedLI = (legIntVendorStates + legIntPurposeStates).contains(false),
        )

        return GDPRConsentInternal(
            euconsent = s.consentString,
            uuid = s.userId.ifEmpty { null },
            dateCreated = date(s.created),
            tcData = tcData(s),
            grants = grants,
            acceptedCategories = acceptedCategories,
            applies = true,
            consentStatus = status,
            googleConsentMode = null, // Didomi pushes Google Consent Mode to Firebase itself
            expirationDate = expiration(s.created),
            acceptedVendors = acceptedVendors,
            acceptedLegIntVendors = acceptedLegIntVendors,
            acceptedLegIntCategories = acceptedLegIntCategories,
            acceptedSpecialFeatures = emptyList(), // like iOS: Didomi has no per-special-feature status in the user status
        )
    }

    private fun tcData(s: DidomiConsentSnapshot): Map<String, Any?> {
        val data = LinkedHashMap<String, Any?>()
        if (s.consentString.isNotEmpty()) data["IABTCF_TCString"] = s.consentString
        if (s.additionalConsent.isNotEmpty()) data["IABTCF_AddtlConsent"] = s.additionalConsent
        data["IABTCF_gdprApplies"] = 1
        for (key in TCF_KEYS) {
            if (key in data) continue
            when (val value = s.iabStorage[key]) {
                is String, is Number -> data[key] = value
            }
        }
        return data
    }

    // endregion

    // region CCPA

    private fun mapCcpa(s: DidomiConsentSnapshot): CCPAConsentInternal {
        val vendorLookup = s.requiredVendors.associateBy { it.id }
        val purposeLookup = s.requiredPurposes.associateBy { it.id }
        val rejectedVendorIds = s.vendors.filterValues { !it }.keys
        val rejectedPurposeIds = s.purposes.filterValues { !it }.keys
        // Items without a Sourcepoint id are not reported, but they still count for the status
        val rejectedVendors = rejectedVendorIds.mapNotNull { vendorLookup[it]?.namespaces?.sp }.sorted()
        val rejectedCategories = rejectedPurposeIds.mapNotNull { purposeSpId(purposeLookup, it) }.sorted()
        val status = when {
            rejectedVendorIds.isEmpty() && rejectedPurposeIds.isEmpty() -> CcpaStatus.rejectedNone
            rejectedVendorIds.size == s.vendors.size && rejectedPurposeIds.size == s.purposes.size -> CcpaStatus.rejectedAll
            else -> CcpaStatus.rejectedSome
        }
        val usp = s.gpp["IABGPP_${USP_SECTION_ID}_String"]?.takeIf { it.isNotEmpty() }
            ?: (s.iabStorage["IABUSPrivacy_String"] as? String)?.takeIf { it.isNotEmpty() }
        return CCPAConsentInternal(
            uuid = s.userId.ifEmpty { null },
            gppData = s.gpp,
            rejectedCategories = rejectedCategories,
            rejectedVendors = rejectedVendors,
            status = status,
            uspstring = usp ?: DEFAULT_USP,
            applies = true,
            dateCreated = date(s.created),
            expirationDate = expiration(s.created),
            signedLspa = usp != null && usp.length == 4 && usp.last() == 'Y',
        )
    }

    // endregion

    // region US Nat / Global CMP

    private fun mapUsNat(s: DidomiConsentSnapshot): UsNatConsentInternal {
        val (vendors, categories) = consentables(s)
        val states = (vendors + categories).map { it.consented }
        val hasData = states.isNotEmpty()
        return UsNatConsentInternal(
            gppData = s.gpp,
            applies = true,
            consentStrings = sectionIds(s).mapNotNull { id ->
                val name = US_SECTION_NAMES[id] ?: return@mapNotNull null
                s.gpp["IABGPP_${id}_String"]?.let { USNatConsentData.ConsentString(id, name, it) }
            },
            dateCreated = date(s.created),
            expirationDate = expiration(s.created),
            vendors = vendors,
            categories = categories,
            uuid = s.userId.ifEmpty { null },
            consentStatus = USNatConsentStatus(
                rejectedAny = states.contains(false),
                consentedToAll = hasData && !states.contains(false),
                consentedToAny = states.contains(true),
                granularStatus = null,
                hasConsentData = hasData,
            ),
        )
    }

    private fun globalCmp(s: DidomiConsentSnapshot) = SPGlobalCmpConsent(globalCmpConsent(s))

    private fun globalCmpConsent(s: DidomiConsentSnapshot): GlobalCmpConsentInternal {
        val usnat = mapUsNat(s)
        val status = usnat.consentStatus
        return GlobalCmpConsentInternal(
            applies = true,
            dateCreated = usnat.dateCreated,
            expirationDate = usnat.expirationDate,
            acceptedCategories = usnat.categories.filter { it.consented }.map { it.id },
            vendors = usnat.vendors,
            categories = usnat.categories,
            uuid = usnat.uuid,
            statuses = UsNatStatuses(
                hasConsentData = status?.hasConsentData,
                rejectedAny = status?.rejectedAny,
                consentedToAll = status?.consentedToAll,
                consentedToAny = status?.consentedToAny,
                sellStatus = null,
                shareStatus = null,
                sensitiveDataStatus = null,
                gpcStatus = null,
            ),
            childPmId = null,
        )
    }

    private fun emptyGlobalCmp() = GlobalCmpConsentInternal(
        applies = true,
        statuses = UsNatStatuses(null, null, null, null, null, null, null, null),
        childPmId = null,
    )

    /** In the order of Didomi's required lists. Entries without a Sourcepoint id are skipped. */
    private fun consentables(s: DidomiConsentSnapshot): Pair<List<ConsentableImpl>, List<ConsentableImpl>> {
        val vendors = s.requiredVendors.mapNotNull { v ->
            v.namespaces?.sp?.let { ConsentableImpl(it, s.vendors[v.id] ?: false) }
        }
        val categories = s.requiredPurposes.mapNotNull { p ->
            p.namespaces?.sp?.let { ConsentableImpl(it, s.purposes[p.id] ?: false) }
        }
        return vendors to categories
    }

    // endregion

    // region helpers

    /** The Sourcepoint id of a purpose, null (so the purpose is skipped) when it has none. Never the Didomi id. */
    private fun purposeSpId(lookup: Map<String, DidomiPurpose>, didomiId: String): String? =
        lookup[didomiId]?.namespaces?.sp

    private fun scope(states: List<Boolean>): GranularState? = when {
        states.isEmpty() -> null
        !states.contains(false) -> GranularState.ALL
        !states.contains(true) -> GranularState.NONE
        else -> GranularState.SOME
    }

    /**
     * Accepts both `2024-01-01T00:00:00Z` (what Didomi Android emits) and fractional seconds. Null when there is no
     * date (a user without stored consent), now when the value can't be parsed.
     */
    private fun date(value: String): String? {
        if (value.isEmpty()) return null
        return (runCatching { Instant.parse(value) }.getOrNull() ?: now()).toString()
    }

    /** Section ids in `IABGPP_HDR_Sections` (underscore separated), in stored order. */
    private fun sectionIds(s: DidomiConsentSnapshot): List<Int> =
        s.gpp["IABGPP_HDR_Sections"].orEmpty().split("_").mapNotNull { it.toIntOrNull() }

    /** Same rule as iOS (`SPDate.anYearFrom(dateCreated)`) and core (`inOneYear()`): one year after creation. */
    private fun expiration(created: String): String? =
        date(created)?.let { Instant.parse(it).plus(1, DateTimeUnit.YEAR, TimeZone.UTC).toString() }

    // endregion

    companion object {
        private const val USP_SECTION_ID = 6
        private const val DEFAULT_USP = "1---"

        internal val US_REGULATIONS = setOf(
            "vcdpa", "cpra", "cpa", "ctdpa", "ucpa", "dpdpa", "fdbr", "icdpa", "incdpa", "kcdpa", "mcdpa", "mncdpa",
            "modpa", "ndpa", "nhpa", "njdpa", "ocpa", "ridtppa", "tdpsa", "tipa"
        )

        internal val US_SECTION_NAMES = mapOf(
            7 to "usnat", 8 to "usca", 9 to "usva", 10 to "usco", 11 to "usut", 12 to "usct", 13 to "usfl",
            14 to "usmt", 15 to "usor", 16 to "ustx", 17 to "usde", 18 to "usia", 19 to "usne", 20 to "usnh",
            21 to "usnj", 22 to "ustn", 23 to "usmn"
        )

        internal val TCF_KEYS = listOf(
            "IABTCF_CmpSdkID", "IABTCF_CmpSdkVersion", "IABTCF_PolicyVersion", "IABTCF_gdprApplies",
            "IABTCF_PublisherCC", "IABTCF_PurposeOneTreatment", "IABTCF_UseNonStandardTexts", "IABTCF_TCString",
            "IABTCF_VendorConsents", "IABTCF_VendorLegitimateInterests", "IABTCF_PurposeConsents",
            "IABTCF_PurposeLegitimateInterests", "IABTCF_SpecialFeaturesOptIns", "IABTCF_PublisherConsent",
            "IABTCF_PublisherLegitimateInterests", "IABTCF_PublisherCustomPurposesConsents",
            "IABTCF_PublisherCustomPurposesLegitimateInterests", "IABTCF_AddtlConsent",
            "IABTCF_EnableAdvertiserConsentMode"
        )
    }
}
