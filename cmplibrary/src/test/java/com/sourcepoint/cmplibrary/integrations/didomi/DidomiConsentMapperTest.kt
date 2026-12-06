package com.sourcepoint.cmplibrary.integrations.didomi

import com.sourcepoint.cmplibrary.data.network.model.optimized.GranularState
import com.sourcepoint.cmplibrary.model.exposed.CcpaStatus
import kotlinx.datetime.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DidomiConsentMapperTest {

    private val now = Instant.parse("2030-01-01T00:00:00Z")
    private val mapper = DidomiConsentMapper(source = { null }, now = { now })

    private val v1 = DidomiVendor("v1", namespaces = DidomiNamespaces("sp-v1"), purposeIds = listOf("p1"), legIntPurposeIds = listOf("p2"), specialFeatureIds = listOf("sf1"))
    private val v2 = DidomiVendor("v2", namespaces = DidomiNamespaces("sp-v2"), purposeIds = listOf("p1"))
    private val purposes = listOf(DidomiPurpose("p1", namespaces = DidomiNamespaces("sp-p1")), DidomiPurpose("p2", namespaces = DidomiNamespaces("sp-p2")))

    private fun gdpr(
        vendors: Map<String, Boolean> = mapOf("v1" to true, "v2" to true),
        purposeStatus: Map<String, Boolean> = mapOf("p1" to true, "p2" to true),
        collect: Boolean = false,
        consentString: String = "TC",
        gpp: Map<String, String> = emptyMap(),
    ) = DidomiConsentSnapshot(
        regulation = "gdpr",
        shouldCollect = collect,
        userId = "user",
        created = "2024-01-01T00:00:00Z",
        updated = "2024-02-01T00:00:00Z",
        consentString = consentString,
        additionalConsent = "1~2.3",
        gpp = gpp,
        vendors = vendors,
        purposes = purposeStatus,
        requiredVendors = listOf(v1, v2),
        requiredPurposes = purposes,
        iabStorage = mapOf("IABTCF_PolicyVersion" to 4, "IABTCF_PublisherCC" to "FR", "IABTCF_TCString" to "stale", "Other" to 1),
    )

    @Test
    fun `not ready gives empty consents`() {
        val consents = mapper.mapToSourcepoint()
        assertNull(consents.gdpr)
        assertNull(consents.ccpa)
        assertNull(consents.usNat)
        assertNull(consents.globalcmp)
    }

    @Test
    fun `source that throws gives empty consents`() {
        val consents = DidomiConsentMapper(source = { error("not ready") }).mapToSourcepoint()
        assertNull(consents.gdpr)
    }

    @Test
    fun `no user choice yet gives empty applying consent`() {
        val consents = mapper.map(gdpr(collect = true, vendors = mapOf("v1" to false)))
        val gdpr = consents.gdpr!!.consent
        assertTrue(gdpr.applies)
        assertNull(gdpr.uuid)
        assertEquals("", gdpr.euconsent)
        assertTrue(gdpr.grants.isEmpty())
        assertNull(consents.globalcmp)
    }

    @Test
    fun `gdpr basic fields and dates`() {
        val gdpr = mapper.map(gdpr()).gdpr!!.consent
        assertEquals("user", gdpr.uuid)
        assertEquals("TC", gdpr.euconsent)
        assertEquals("2024-01-01T00:00:00Z", gdpr.dateCreated)
        assertTrue(gdpr.applies)
        assertNull(gdpr.googleConsentMode)
    }

    @Test
    fun `fractional seconds are accepted and garbage dates fall back to now`() {
        assertEquals("2024-01-01T00:00:00.500Z", mapper.map(gdpr().copy(created = "2024-01-01T00:00:00.5Z")).gdpr!!.consent.dateCreated)
        assertEquals(now.toString(), mapper.map(gdpr().copy(created = "nope")).gdpr!!.consent.dateCreated)
    }

    @Test
    fun `empty user id gives null uuid`() {
        assertNull(mapper.map(gdpr().copy(userId = "")).gdpr!!.consent.uuid)
    }

    @Test
    fun `tcData prefers Didomi values, forces gdprApplies and whitelists the rest`() {
        val tc = mapper.map(gdpr()).gdpr!!.consent.tcData
        assertEquals("TC", tc["IABTCF_TCString"])
        assertEquals("1~2.3", tc["IABTCF_AddtlConsent"])
        assertEquals(1, tc["IABTCF_gdprApplies"])
        assertEquals(4, tc["IABTCF_PolicyVersion"])
        assertEquals("FR", tc["IABTCF_PublisherCC"])
        assertFalse(tc.containsKey("Other"))
    }

    @Test
    fun `tcData omits empty Didomi strings and reads them from storage`() {
        val tc = mapper.map(gdpr(consentString = "").copy(additionalConsent = "")).gdpr!!.consent.tcData
        assertEquals("stale", tc["IABTCF_TCString"])
        assertFalse(tc.containsKey("IABTCF_AddtlConsent"))
    }

    @Test
    fun `vendor grants include disabled vendors and legInt purposes`() {
        val grants = mapper.map(gdpr(vendors = mapOf("v1" to true, "v2" to false))).gdpr!!.consent.grants
        assertEquals(setOf("sp-v1", "sp-v2"), grants.keys)
        assertTrue(grants.getValue("sp-v1").granted)
        assertEquals(mapOf("sp-p1" to true, "sp-p2" to true), grants.getValue("sp-v1").purposeGrants)
        assertFalse(grants.getValue("sp-v2").granted)
    }

    @Test
    fun `vendor granted follows the vendor status only, purposes only fill purposeGrants`() {
        val disabled = mapper.map(gdpr(purposeStatus = mapOf("p1" to true, "p2" to false))).gdpr!!.consent.grants
        assertTrue(disabled.getValue("sp-v1").granted)
        assertTrue(disabled.getValue("sp-v2").granted)
        assertEquals(mapOf("sp-p1" to true, "sp-p2" to false), disabled.getValue("sp-v1").purposeGrants)
        val missing = mapper.map(gdpr(purposeStatus = mapOf("p2" to true))).gdpr!!.consent.grants
        assertTrue(missing.getValue("sp-v1").granted)
        assertEquals(mapOf("sp-p2" to true), missing.getValue("sp-v1").purposeGrants)
    }

    @Test
    fun `vendors unknown or without a Sourcepoint id are skipped in grants`() {
        val nosp = DidomiVendor("nosp", purposeIds = listOf("p1"))
        val s = gdpr(vendors = mapOf("unknown" to true, "nosp" to true, "v1" to true)).copy(requiredVendors = listOf(v1, nosp))
        assertEquals(setOf("sp-v1"), mapper.map(s).gdpr!!.consent.grants.keys)
    }

    @Test
    fun `purposes without a Sourcepoint id are skipped everywhere in gdpr`() {
        val nosp = listOf(DidomiPurpose("p1"), DidomiPurpose("p2"))
        val c = mapper.map(gdpr().copy(requiredPurposes = nosp)).gdpr!!.consent
        assertEquals(emptyList<String>(), c.acceptedCategories)
        assertTrue(c.grants.getValue("sp-v1").purposeGrants.isEmpty())
        assertTrue(c.grants.getValue("sp-v1").granted)
        val rejected = mapper.map(gdpr(purposeStatus = mapOf("p1" to false, "p2" to true)).copy(requiredPurposes = nosp)).gdpr!!.consent
        assertTrue(rejected.grants.getValue("sp-v1").granted)
    }

    @Test
    fun `purpose with a Sourcepoint id is mapped in accepted categories and grants, others skipped`() {
        val mixed = listOf(DidomiPurpose("p1", namespaces = DidomiNamespaces("sp-p1")), DidomiPurpose("p2"))
        val c = mapper.map(gdpr().copy(requiredPurposes = mixed)).gdpr!!.consent
        assertEquals(listOf("sp-p1"), c.acceptedCategories)
        assertEquals(mapOf("sp-p1" to true), c.grants.getValue("sp-v1").purposeGrants)
    }

    @Test
    fun `accepted categories only count consent purposes and are sorted`() {
        val s = gdpr(purposeStatus = mapOf("p2" to true, "p1" to true))
        assertEquals(listOf("sp-p1"), mapper.map(s).gdpr!!.consent.acceptedCategories)
        val none = gdpr(purposeStatus = mapOf("p1" to false, "p2" to true))
        assertEquals(emptyList<String>(), mapper.map(none).gdpr!!.consent.acceptedCategories)
    }

    @Test
    fun `consent status when everything is accepted`() {
        val status = mapper.map(gdpr()).gdpr!!.consent.consentStatus!!
        assertEquals(true, status.hasConsentData)
        assertEquals(true, status.consentedAll)
        assertEquals(true, status.consentedToAny)
        assertEquals(false, status.rejectedAny)
        assertEquals(false, status.rejectedLI)
        assertEquals(GranularState.ALL, status.granularStatus?.vendorConsent)
        assertEquals(GranularState.ALL, status.granularStatus?.vendorLegInt)
        assertEquals(GranularState.ALL, status.granularStatus?.purposeConsent)
        assertEquals(GranularState.ALL, status.granularStatus?.purposeLegInt)
    }

    @Test
    fun `consent status when everything is rejected`() {
        val status = mapper.map(
            gdpr(vendors = mapOf("v1" to false, "v2" to false), purposeStatus = mapOf("p1" to false, "p2" to false))
        ).gdpr!!.consent.consentStatus!!
        assertEquals(false, status.consentedAll)
        assertEquals(false, status.consentedToAny)
        assertEquals(true, status.rejectedAny)
        assertEquals(true, status.rejectedLI)
        assertEquals(GranularState.NONE, status.granularStatus?.vendorConsent)
    }

    @Test
    fun `consent status when mixed`() {
        val status = mapper.map(gdpr(vendors = mapOf("v1" to true, "v2" to false))).gdpr!!.consent.consentStatus!!
        assertEquals(false, status.consentedAll)
        assertEquals(true, status.consentedToAny)
        assertEquals(true, status.rejectedAny)
        assertEquals(GranularState.SOME, status.granularStatus?.vendorConsent)
        // only v1 has legInt purposes, and it is enabled
        assertEquals(GranularState.ALL, status.granularStatus?.vendorLegInt)
    }

    @Test
    fun `consent status without data`() {
        val status = mapper.map(gdpr(vendors = emptyMap(), purposeStatus = emptyMap())).gdpr!!.consent.consentStatus!!
        assertEquals(false, status.hasConsentData)
        assertEquals(false, status.consentedAll)
        assertNull(status.granularStatus?.vendorConsent)
    }

    @Test
    fun `gdpr only notice also fills globalcmp from the usnat rules`() {
        val consents = mapper.map(gdpr(consentString = "", vendors = mapOf("v1" to true)))
        val global = consents.globalcmp!!.consent
        assertTrue(global.applies)
        assertEquals(listOf("sp-v1" to true, "sp-v2" to false), global.vendors!!.map { it.id to it.consented })
        assertEquals(listOf("sp-p1" to true, "sp-p2" to true), global.categories!!.map { it.id to it.consented })
        assertEquals(true, global.statuses.rejectedAny)
    }

    @Test
    fun `gdpr with a tc string does not fill globalcmp`() {
        assertNull(mapper.map(gdpr()).globalcmp)
    }

    @Test
    fun `gdpr with gpp sections does not fill globalcmp`() {
        assertNull(mapper.map(gdpr(consentString = "", gpp = usnatGpp)).globalcmp)
    }

    private val usnatGpp = mapOf(
        "IABGPP_HDR_Version" to "1",
        "IABGPP_HDR_Sections" to "7",
        "IABGPP_HDR_GppString" to "DBABL~BVQqAAAAAgA.QA",
        "IABGPP_GppSID" to "7",
        "IABGPP_7_String" to "BVQqAAAAAgA.QA",
    )

    private fun us(regulation: String = "cpra", gpp: Map<String, String> = usnatGpp, mixed: Boolean = true) = DidomiConsentSnapshot(
        regulation = regulation,
        mixed = mixed,
        userId = "u",
        created = "2024-01-01T00:00:00Z",
        updated = "2024-01-01T00:00:00Z",
        gpp = gpp,
        vendors = mapOf("v1" to true, "v2" to false),
        purposes = mapOf("p1" to true, "p2" to false),
        requiredVendors = listOf(v1, v2, DidomiVendor("nosp")),
        requiredPurposes = purposes,
    )

    @Test
    fun `cpra maps to usnat, not ccpa`() {
        val consents = mapper.map(us())
        assertNull(consents.ccpa)
        assertNull(consents.gdpr)
        val usnat = consents.usNat!!.consent
        assertTrue(usnat.applies)
        assertEquals("u", usnat.uuid)
        assertEquals(listOf("sp-v1" to true, "sp-v2" to false), usnat.vendors!!.map { it.id to it.consented })
        assertEquals(listOf("sp-p1" to true, "sp-p2" to false), usnat.categories!!.map { it.id to it.consented })
        assertEquals(listOf(7), usnat.consentStrings!!.map { it.sectionId })
        assertEquals("usnat", usnat.consentStrings!!.first().sectionName)
        assertEquals("7", usnat.gppData["IABGPP_GppSID"])
        assertEquals("DBABL~BVQqAAAAAgA.QA", usnat.gppData["IABGPP_HDR_GppString"])
        assertEquals("BVQqAAAAAgA.QA", usnat.consentStrings!!.first().consentString)
        assertEquals(usnatGpp, usnat.gppData)
        assertEquals(true, usnat.statuses.rejectedAny)
        assertEquals(true, usnat.statuses.consentedToAny)
        assertEquals(false, usnat.statuses.consentedToAll)
        assertEquals(true, usnat.statuses.hasConsentData)
    }

    @Test
    fun `usnat consent strings skip a listed section whose string is not stored yet`() {
        val usnat = mapper.map(us(gpp = mapOf("IABGPP_HDR_Sections" to "7_8", "IABGPP_7_String" to "BVQ"))).usNat!!.consent
        assertEquals(listOf(7), usnat.consentStrings!!.map { it.sectionId })
        assertEquals("7_8", usnat.gppData["IABGPP_HDR_Sections"])
    }

    @Test
    fun `us notice without the usnat section fills globalcmp too`() {
        val withoutUsnat = mapper.map(us(gpp = mapOf("IABGPP_HDR_Sections" to "2", "IABGPP_2_String" to "CPXx")))
        assertNotNull(withoutUsnat.globalcmp)
        assertNull(withoutUsnat.usNat!!.consent.consentStrings!!.firstOrNull())
        assertNotNull(mapper.map(us(gpp = emptyMap())).globalcmp)
        assertNull(mapper.map(us()).globalcmp)
        assertNull(mapper.map(us(mixed = false, gpp = emptyMap())).globalcmp)
    }

    @Test
    fun `us regulation without a choice is empty and applies`() {
        val consents = mapper.map(us().copy(shouldCollect = true))
        assertTrue(consents.usNat!!.consent.applies)
        assertTrue(consents.usNat!!.consent.vendors!!.isEmpty())
        assertNull(consents.globalcmp)
    }

    @Test
    fun `custom regulation fills globalcmp only`() {
        val consents = mapper.map(us(regulation = "custom", mixed = false, gpp = emptyMap()))
        assertNull(consents.usNat)
        assertNull(consents.gdpr)
        assertEquals(2, consents.globalcmp!!.consent.vendors!!.size)
        val empty = mapper.map(us(regulation = "custom").copy(shouldCollect = true))
        assertTrue(empty.globalcmp!!.consent.applies)
        assertTrue(empty.globalcmp!!.consent.vendors!!.isEmpty())
    }

    @Test
    fun `unknown regulation fills nothing`() {
        val consents = mapper.map(us(regulation = "none"))
        assertNull(consents.gdpr)
        assertNull(consents.usNat)
        assertNull(consents.globalcmp)
    }

    private fun ccpa(vendors: Map<String, Boolean>, purposeStatus: Map<String, Boolean>, gpp: Map<String, String> = emptyMap(), iab: Map<String, Any?> = emptyMap()) =
        DidomiConsentSnapshot(
            regulation = "ccpa",
            userId = "u",
            created = "2024-01-01T00:00:00Z",
            gpp = gpp,
            vendors = vendors,
            purposes = purposeStatus,
            requiredVendors = listOf(v1, v2),
            requiredPurposes = purposes,
            iabStorage = iab,
        )

    @Test
    fun `ccpa statuses`() {
        val none = mapper.map(ccpa(mapOf("v1" to true), mapOf("p1" to true))).ccpa!!.consent
        assertEquals(CcpaStatus.rejectedNone, none.status)
        val some = mapper.map(ccpa(mapOf("v1" to true, "v2" to false), mapOf("p1" to true))).ccpa!!.consent
        assertEquals(CcpaStatus.rejectedSome, some.status)
        assertEquals(listOf("sp-v2"), some.rejectedVendors)
        val all = mapper.map(ccpa(mapOf("v1" to false, "v2" to false), mapOf("p1" to false))).ccpa!!.consent
        assertEquals(CcpaStatus.rejectedAll, all.status)
        assertEquals(listOf("sp-p1"), all.rejectedCategories)
        assertEquals(CcpaStatus.rejectedNone, mapper.map(ccpa(emptyMap(), emptyMap())).ccpa!!.consent.status)
    }

    @Test
    fun `ccpa skips vendors and purposes without a Sourcepoint id but still counts them for the status`() {
        val nosp = DidomiVendor("nosp")
        val snapshot = ccpa(mapOf("v1" to false, "nosp" to false, "unknown" to false), mapOf("p1" to false, "p2" to false))
            .copy(requiredVendors = listOf(v1, nosp), requiredPurposes = listOf(DidomiPurpose("p1", namespaces = DidomiNamespaces("sp-p1")), DidomiPurpose("p2")))
        val c = mapper.map(snapshot).ccpa!!.consent
        assertEquals(listOf("sp-v1"), c.rejectedVendors)
        assertEquals(listOf("sp-p1"), c.rejectedCategories)
        assertEquals(CcpaStatus.rejectedAll, c.status)
    }

    @Test
    fun `ccpa reports no categories while purposes have no Sourcepoint id`() {
        val c = mapper.map(ccpa(mapOf("v1" to true), mapOf("p1" to false)).copy(requiredPurposes = listOf(DidomiPurpose("p1")))).ccpa!!.consent
        assertEquals(emptyList<String>(), c.rejectedCategories)
    }

    @Test
    fun `us categories without a Sourcepoint id are skipped`() {
        val usnat = mapper.map(us().copy(requiredPurposes = listOf(DidomiPurpose("p1", namespaces = DidomiNamespaces("sp-p1")), DidomiPurpose("p2")))).usNat!!.consent
        assertEquals(listOf("sp-p1" to true), usnat.categories!!.map { it.id to it.consented })
    }

    @Test
    fun `ccpa usp string from gpp section 6 with lspa flag`() {
        val c = mapper.map(ccpa(mapOf("v1" to true), emptyMap(), gpp = mapOf("IABGPP_HDR_Sections" to "6", "IABGPP_6_String" to "1YYY"), iab = mapOf("IABUSPrivacy_String" to "1NNN"))).ccpa
        assertEquals("1YYY", c!!.consent.uspstring)
        assertEquals(true, c.consent.signedLspa)
    }

    @Test
    fun `ccpa usp string falls back to storage then to a neutral default`() {
        val fromStorage = mapper.map(ccpa(emptyMap(), emptyMap(), iab = mapOf("IABUSPrivacy_String" to "1YNN"))).ccpa!!.consent
        assertEquals("1YNN", fromStorage.uspstring)
        assertEquals(false, fromStorage.signedLspa)
        val none = mapper.map(ccpa(emptyMap(), emptyMap())).ccpa!!.consent
        assertEquals("1---", none.uspstring)
        assertEquals(false, none.signedLspa)
    }

    @Test
    fun `ccpa with no user choice has a neutral usp string`() {
        val ccpa = mapper.map(ccpa(mapOf("v1" to false), emptyMap()).copy(shouldCollect = true)).ccpa!!.consent
        assertTrue(ccpa.applies)
        assertEquals("1---", ccpa.uspstring)
        assertNull(ccpa.status)
    }

    @Test
    fun `empty created date maps to null`() {
        val consents = mapper.map(gdpr().copy(created = ""))
        assertNull(consents.gdpr!!.consent.dateCreated)
        assertNull(mapper.map(us().copy(created = "")).usNat!!.consent.dateCreated)
    }

    // region new fields

    @Test
    fun `expiration date is one year after creation for every campaign`() {
        assertEquals("2025-01-01T00:00:00Z", mapper.map(gdpr()).gdpr!!.consent.expirationDate)
        assertEquals("2025-01-01T00:00:00Z", mapper.map(us()).usNat!!.consent.expirationDate)
        assertEquals("2025-01-01T00:00:00Z", mapper.map(us(gpp = emptyMap())).globalcmp!!.consent.expirationDate)
        val ccpa = mapper.map(ccpa(mapOf("v1" to true), mapOf("p1" to true))).ccpa!!.consent
        assertEquals("2024-01-01T00:00:00Z", ccpa.dateCreated)
        assertEquals("2025-01-01T00:00:00Z", ccpa.expirationDate)
    }

    @Test
    fun `expiration date follows the leap year and is null without a creation date`() {
        val leap = mapper.map(gdpr().copy(created = "2024-02-29T10:00:00Z")).gdpr!!.consent
        assertEquals("2025-02-28T10:00:00Z", leap.expirationDate)
        assertNull(mapper.map(gdpr().copy(created = "")).gdpr!!.consent.expirationDate)
    }

    @Test
    fun `unparseable creation date expires one year after now`() {
        assertEquals("2031-01-01T00:00:00Z", mapper.map(gdpr().copy(created = "garbage")).gdpr!!.consent.expirationDate)
    }

    @Test
    fun `accepted vendors are the enabled ones with consent purposes and a Sourcepoint id`() {
        val gdpr = mapper.map(gdpr()).gdpr!!.consent
        assertEquals(listOf("sp-v1", "sp-v2"), gdpr.acceptedVendors)
        val partial = mapper.map(gdpr(vendors = mapOf("v1" to false, "v2" to true))).gdpr!!.consent
        assertEquals(listOf("sp-v2"), partial.acceptedVendors)
    }

    @Test
    fun `accepted vendors skip vendors without Sourcepoint id or without purposes`() {
        val noSp = DidomiVendor("v3", namespaces = null, purposeIds = listOf("p1"))
        val noPurposes = DidomiVendor("v4", namespaces = DidomiNamespaces("sp-v4"), legIntPurposeIds = listOf("p2"))
        val snapshot = gdpr(vendors = mapOf("v1" to true, "v3" to true, "v4" to true))
            .copy(requiredVendors = listOf(v1, noSp, noPurposes))
        val gdpr = mapper.map(snapshot).gdpr!!.consent
        assertEquals(listOf("sp-v1"), gdpr.acceptedVendors)
        assertEquals(listOf("sp-v1", "sp-v4"), gdpr.acceptedLegIntVendors)
    }

    @Test
    fun `accepted legitimate interest vendors need legInt purposes and to be enabled`() {
        assertEquals(listOf("sp-v1"), mapper.map(gdpr()).gdpr!!.consent.acceptedLegIntVendors)
        val disabled = mapper.map(gdpr(vendors = mapOf("v1" to false, "v2" to true))).gdpr!!.consent
        assertTrue(disabled.acceptedLegIntVendors.isEmpty())
    }

    @Test
    fun `accepted legitimate interest categories are dropped without a Sourcepoint id`() {
        val noSp = gdpr().copy(requiredPurposes = listOf(DidomiPurpose("p1"), DidomiPurpose("p2")))
        assertTrue(mapper.map(noSp).gdpr!!.consent.acceptedLegIntCategories.isEmpty())
    }

    @Test
    fun `accepted legitimate interest categories use the Sourcepoint id when present`() {
        val snapshot = gdpr().copy(requiredPurposes = listOf(DidomiPurpose("p1"), DidomiPurpose("p2", namespaces = DidomiNamespaces("sp-p2"))))
        assertEquals(listOf("sp-p2"), mapper.map(snapshot).gdpr!!.consent.acceptedLegIntCategories)
        val disabled = gdpr(purposeStatus = mapOf("p1" to true, "p2" to false))
            .copy(requiredPurposes = listOf(DidomiPurpose("p1"), DidomiPurpose("p2", namespaces = DidomiNamespaces("sp-p2"))))
        assertTrue(mapper.map(disabled).gdpr!!.consent.acceptedLegIntCategories.isEmpty())
    }

    @Test
    fun `accepted vendor lists are sorted regardless of snapshot order`() {
        val base = gdpr()
        val reversed = base.copy(vendors = base.vendors.entries.reversed().associate { it.key to it.value })
        val c = mapper.map(reversed).gdpr!!.consent
        assertEquals(c.acceptedVendors.sorted(), c.acceptedVendors)
        assertEquals(c.acceptedLegIntVendors.sorted(), c.acceptedLegIntVendors)
    }

    @Test
    fun `accepted special features are always empty`() {
        val snapshot = gdpr().copy(iabStorage = mapOf("IABTCF_SpecialFeaturesOptIns" to "11"))
        assertTrue(mapper.map(snapshot).gdpr!!.consent.acceptedSpecialFeatures.isEmpty())
    }

    @Test
    fun `new gdpr fields are empty when there is no user choice`() {
        val gdpr = mapper.map(gdpr(collect = true)).gdpr!!.consent
        assertNull(gdpr.expirationDate)
        assertTrue(gdpr.acceptedVendors.isEmpty())
        assertTrue(gdpr.acceptedLegIntVendors.isEmpty())
        assertTrue(gdpr.acceptedLegIntCategories.isEmpty())
        assertTrue(gdpr.acceptedSpecialFeatures.isEmpty())
    }

    @Test
    fun `globalcmp accepted categories are the consented ones`() {
        val global = mapper.map(us(gpp = emptyMap())).globalcmp!!.consent
        assertEquals(listOf("sp-p1"), global.acceptedCategories)
        assertNull(global.gpcEnabled)
    }

    @Test
    fun `us purpose rejection is visible in the status when the purpose has a Sourcepoint id`() {
        val rejected = us().copy(vendors = mapOf("v1" to true, "v2" to true), purposes = mapOf("p1" to false))
        val status = mapper.map(rejected).usNat!!.consent.consentStatus!!
        assertTrue(status.rejectedAny!!)
        assertFalse(status.consentedToAll!!)
        val hidden = rejected.copy(requiredPurposes = listOf(DidomiPurpose("p1"), DidomiPurpose("p2")))
        val hiddenStatus = mapper.map(hidden).usNat!!.consent.consentStatus!!
        assertFalse(hiddenStatus.rejectedAny!!)
    }

    @Test
    fun `globalcmp categories skip purposes without a Sourcepoint id`() {
        val s = us(gpp = emptyMap()).copy(requiredPurposes = listOf(DidomiPurpose("p1", namespaces = DidomiNamespaces("sp-p1")), DidomiPurpose("p2")))
        val global = mapper.map(s).globalcmp!!.consent
        assertEquals(listOf("sp-p1"), global.acceptedCategories)
        assertEquals(listOf("sp-p1"), global.categories!!.map { it.id })
    }

    @Test
    fun `purposes without a user choice are not reported as rejected`() {
        val essential = DidomiPurpose("ess", namespaces = DidomiNamespaces("sp-ess"))
        val base = us()
        val s = base.copy(requiredPurposes = base.requiredPurposes + essential)
        val status = mapper.map(s).usNat!!.consent
        assertEquals(mapper.map(base).usNat!!.consent.categories!!.map { it.id }, status.categories!!.map { it.id })
        assertFalse(status.categories!!.any { it.id == "sp-ess" })
        assertEquals(mapper.map(base).usNat!!.consent.consentStatus!!.rejectedAny, status.consentStatus!!.rejectedAny)
        val global = mapper.map(s.copy(regulation = "custom")).globalcmp!!.consent
        assertFalse(global.categories!!.any { it.id == "sp-ess" })
    }

    @Test
    fun `a custom purpose with a status but no vendor still reports its Sourcepoint id in ccpa rejected categories`() {
        val s = ccpa(mapOf("v1" to true), mapOf("orphan" to false))
            .copy(requiredPurposes = listOf(DidomiPurpose("orphan", namespaces = DidomiNamespaces("sp-orphan"))))
        assertEquals(listOf("sp-orphan"), mapper.map(s).ccpa!!.consent.rejectedCategories)
    }

    @Test
    fun `custom regulation reports purposes by Sourcepoint id`() {
        val s = DidomiConsentSnapshot(
            regulation = "custom",
            vendors = mapOf("v1" to true),
            purposes = mapOf("p1" to true, "p2" to false),
            requiredVendors = listOf(v1),
            requiredPurposes = purposes + DidomiPurpose("p3"),
        )
        val global = mapper.map(s).globalcmp!!.consent
        assertEquals(listOf("sp-p1"), global.acceptedCategories)
        assertEquals(listOf("sp-p1" to true, "sp-p2" to false), global.categories!!.map { it.id to it.consented })
    }

    @Test
    fun `gdpr legInt categories are filled with the Sourcepoint ids of enabled legInt purposes`() {
        assertEquals(listOf("sp-p2"), mapper.map(gdpr()).gdpr!!.consent.acceptedLegIntCategories)
    }

    // endregion

    @Test
    fun `us choice stored as legitimate interest maps to a consent to all`() {
        val snapshot = us().copy(
            shouldCollect = false,
            userId = "uid",
            created = "2024-01-01T00:00:00Z",
            requiredVendors = listOf(DidomiVendor("v1", DidomiNamespaces("sp-v1"), purposeIds = listOf("p1"))),
            requiredPurposes = listOf(DidomiPurpose("p1", DidomiNamespaces("sp-p1"))),
            vendors = mapOf("v1" to true),
            purposes = mapOf("p1" to true),
        )
        val consent = DidomiConsentMapper({ snapshot }).mapToSourcepoint().usNat!!.consent
        assertEquals("uid", consent.uuid)
        assertEquals(true, consent.consentStatus?.consentedToAll)
        assertEquals(listOf("sp-v1"), consent.vendors!!.map { it.id })
    }
}
