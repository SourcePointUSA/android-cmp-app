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
import kotlinx.datetime.Instant

/**
 * Maps Didomi's user status to Sourcepoint's [SPConsents], mirroring the iOS `DidomiUserStatus.toSourcepoint()`.
 *
 * Reading Didomi is delegated to a [DidomiConsentSource]. The mapping itself is pure.
 */
internal class DidomiConsentMapper(
    private val source: DidomiConsentSource = AndroidDidomiConsentSource(),
    private val now: () -> Instant = { Clock.System.now() },
) {

    /** Never throws: when Didomi is not ready (or can't be read), every campaign is null. */
    fun mapToSourcepoint(): SPConsents {
        val snapshot = runCatching { source.snapshot() }.getOrNull() ?: return SPConsents()
        return runCatching { map(snapshot) }.getOrElse { SPConsents() }
    }

    fun map(s: DidomiConsentSnapshot): SPConsents {
        val hasConsent = !s.shouldCollect
        val gpp = GppString.parse(s.gppString)
        val sectionIds = gpp?.sectionIds.orEmpty()
        return when {
            s.regulation == "gdpr" -> {
                val gdpr = if (hasConsent) mapGdpr(s) else GDPRConsentInternal(applies = true)
                val isGdprOnly = s.regulationName == "gdpr" && s.consentString.isEmpty() && sectionIds.isEmpty()
                SPConsents(
                    gdpr = SPGDPRConsent(gdpr),
                    globalcmp = if (hasConsent && isGdprOnly) globalCmp(s, gpp) else null
                )
            }
            s.regulation == "ccpa" -> SPConsents(
                ccpa = SPCCPAConsent(if (hasConsent) mapCcpa(s, gpp) else CCPAConsentInternal(applies = true, uspstring = DEFAULT_USP, status = null))
            )
            s.regulation in US_REGULATIONS -> {
                val usnat = if (hasConsent) mapUsNat(s, gpp) else UsNatConsentInternal(applies = true)
                val isUsOnly = s.mixed && 7 !in sectionIds
                SPConsents(
                    usNat = SpUsNatConsent(usnat),
                    globalcmp = if (hasConsent && isUsOnly) globalCmp(s, gpp) else null
                )
            }
            s.regulation == "custom" -> SPConsents(
                globalcmp = SPGlobalCmpConsent(if (hasConsent) globalCmpConsent(s, gpp) else emptyGlobalCmp())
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

        val grants = s.vendors.entries.associate { (didomiId, enabled) ->
            val vendor = vendorLookup[didomiId]
            val spId = vendor?.spId ?: didomiId
            var allPurposesGranted = true
            val purposeGrants = mutableMapOf<String, Boolean>()
            if (vendor != null) {
                for (purposeId in vendor.purposeIds + vendor.legIntPurposeIds) {
                    val status = s.purposes[purposeId]
                    if (status == null) {
                        allPurposesGranted = false
                        continue
                    }
                    purposeGrants[purposeSpId(purposeLookup, purposeId)] = status
                    if (!status) allPurposesGranted = false
                }
            }
            spId to GDPRPurposeGrants(granted = enabled && allPurposesGranted, purposeGrants = purposeGrants)
        }

        val acceptedCategories = s.purposes
            .filter { (id, enabled) -> enabled && id in consentPurposeIds }
            .map { (id, _) -> purposeSpId(purposeLookup, id) }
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

    private fun mapCcpa(s: DidomiConsentSnapshot, gpp: GppString?): CCPAConsentInternal {
        val vendorLookup = s.requiredVendors.associateBy { it.id }
        val purposeLookup = s.requiredPurposes.associateBy { it.id }
        val rejectedVendors = s.vendors.filterValues { !it }.keys.map { vendorLookup[it]?.spId ?: it }.sorted()
        val rejectedCategories = s.purposes.filterValues { !it }.keys.map { purposeSpId(purposeLookup, it) }.sorted()
        val status = when {
            rejectedVendors.isEmpty() && rejectedCategories.isEmpty() -> CcpaStatus.rejectedNone
            rejectedVendors.size == s.vendors.size && rejectedCategories.size == s.purposes.size -> CcpaStatus.rejectedAll
            else -> CcpaStatus.rejectedSome
        }
        val usp = gpp?.sections?.firstOrNull { it.id == USP_SECTION_ID }?.value?.takeIf { it.isNotEmpty() }
            ?: (s.iabStorage["IABUSPrivacy_String"] as? String)?.takeIf { it.isNotEmpty() }
        return CCPAConsentInternal(
            uuid = s.userId.ifEmpty { null },
            gppData = gppData(s.gppString, gpp),
            rejectedCategories = rejectedCategories,
            rejectedVendors = rejectedVendors,
            status = status,
            uspstring = usp ?: DEFAULT_USP,
            applies = true,
            signedLspa = usp != null && usp.length == 4 && usp.last() == 'Y',
        )
    }

    // endregion

    // region US Nat / Global CMP

    private fun mapUsNat(s: DidomiConsentSnapshot, gpp: GppString?): UsNatConsentInternal {
        val (vendors, categories) = consentables(s)
        val states = (vendors + categories).map { it.consented }
        val hasData = states.isNotEmpty()
        return UsNatConsentInternal(
            gppData = gppData(s.gppString, gpp),
            applies = true,
            consentStrings = gpp?.sections.orEmpty().mapNotNull { section ->
                US_SECTION_NAMES[section.id]?.let { USNatConsentData.ConsentString(section.id, it, section.value) }
            },
            dateCreated = date(s.created),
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

    private fun globalCmp(s: DidomiConsentSnapshot, gpp: GppString?) = SPGlobalCmpConsent(globalCmpConsent(s, gpp))

    private fun globalCmpConsent(s: DidomiConsentSnapshot, gpp: GppString?): GlobalCmpConsentInternal {
        val usnat = mapUsNat(s, gpp)
        val status = usnat.consentStatus
        return GlobalCmpConsentInternal(
            applies = true,
            dateCreated = usnat.dateCreated,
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
            v.spId?.let { ConsentableImpl(it, s.vendors[v.id] ?: false) }
        }
        val categories = s.requiredPurposes.map { p ->
            ConsentableImpl(p.spId ?: p.id, s.purposes[p.id] ?: false)
        }
        return vendors to categories
    }

    // endregion

    // region helpers

    // Didomi Android's public Purpose has no `namespaces.sp` yet, so purposes fall back to the Didomi id everywhere
    // (iOS only does it for CCPA). Revisit once Didomi exposes it.
    private fun purposeSpId(lookup: Map<String, DidomiPurpose>, didomiId: String): String =
        lookup[didomiId]?.spId ?: didomiId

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

    private fun gppData(raw: String, gpp: GppString?): Map<String, Any?> {
        if (gpp == null) return emptyMap()
        val data = LinkedHashMap<String, Any?>()
        data["IABGPP_HDR_GppString"] = raw
        data["IABGPP_GppSID"] = gpp.sectionIds.joinToString("_")
        gpp.sections.forEach { data["IABGPP_${it.id}_String"] = it.value }
        return data
    }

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
