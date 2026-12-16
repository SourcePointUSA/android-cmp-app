package com.sourcepoint.cmplibrary.integrations.didomi

import com.sourcepoint.cmplibrary.model.exposed.CcpaStatus
import kotlinx.datetime.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Edge cases of the mapping that [DidomiConsentMapperTest] does not cover. */
class DidomiConsentMapperEdgeCasesTest {

    private val now = Instant.parse("2030-01-01T00:00:00Z")
    private val mapper = DidomiConsentMapper(source = { null }, now = { now })

    private val v1 = DidomiVendor("v1", DidomiNamespaces("sp-v1"), purposeIds = listOf("p1"), legIntPurposeIds = listOf("p2"))
    private val v2 = DidomiVendor("v2", DidomiNamespaces("sp-v2"), purposeIds = listOf("p1"))
    private val purposes = listOf(DidomiPurpose("p1", DidomiNamespaces("sp-p1")), DidomiPurpose("p2", DidomiNamespaces("sp-p2")))

    private fun snapshot(
        regulation: String,
        gpp: Map<String, String> = emptyMap(),
        mixed: Boolean = false,
        vendors: Map<String, Boolean> = mapOf("v1" to true, "v2" to false),
        purposeStatus: Map<String, Boolean> = mapOf("p1" to true, "p2" to false),
        iab: Map<String, Any?> = emptyMap(),
    ) = DidomiConsentSnapshot(
        regulation = regulation,
        mixed = mixed,
        userId = "u",
        created = "2024-01-01T00:00:00Z",
        updated = "2024-01-01T00:00:00Z",
        gpp = gpp,
        vendors = vendors,
        purposes = purposeStatus,
        requiredVendors = listOf(v1, v2),
        requiredPurposes = purposes,
        iabStorage = iab,
    )

    // region mapToSourcepoint

    @Test
    fun `a snapshot that can't be mapped gives empty consents instead of throwing`() {
        // An unparseable date needs the clock, which fails here
        val failing = DidomiConsentMapper(source = { snapshot("gdpr").copy(created = "garbage") }, now = { error("no clock") })
        val consents = failing.mapToSourcepoint()
        assertNull(consents.gdpr)
        assertNull(consents.globalcmp)
    }

    @Test
    fun `a ready source is mapped`() {
        val consents = DidomiConsentMapper(source = { snapshot("gdpr") }, now = { now }).mapToSourcepoint()
        assertNotNull(consents.gdpr)
    }

    // endregion

    // region regulation routing

    @Test
    fun `every US regulation maps to usnat and never to ccpa or gdpr`() {
        DidomiConsentMapper.US_REGULATIONS.forEach { regulation ->
            val consents = mapper.map(snapshot(regulation))
            assertNotNull(regulation, consents.usNat)
            assertNull(regulation, consents.ccpa)
            assertNull(regulation, consents.gdpr)
        }
    }

    @Test
    fun `the regulation is matched exactly`() {
        listOf("GDPR", "Gdpr", " gdpr", "").forEach {
            val consents = mapper.map(snapshot(it))
            assertNull(it, consents.gdpr)
            assertNull(it, consents.usNat)
        }
    }

    @Test
    fun `gdpr without a user choice is applying and never fills globalcmp`() {
        val consents = mapper.map(snapshot("gdpr").copy(shouldCollect = true, consentString = ""))
        assertTrue(consents.gdpr!!.consent.applies)
        assertNull(consents.globalcmp)
    }

    @Test
    fun `a gdpr only notice does not fill globalcmp when its regulation configuration is not named gdpr`() {
        val consents = mapper.map(snapshot("gdpr").copy(regulationName = "eu-notice"))
        assertNotNull(consents.gdpr)
        assertNull(consents.globalcmp)
    }

    @Test
    fun `a non mixed US notice never fills globalcmp, even without usnat section`() {
        val consents = mapper.map(snapshot("cpra", mixed = false, gpp = mapOf("IABGPP_HDR_Sections" to "8")))
        assertNull(consents.globalcmp)
    }

    @Test
    fun `a mixed US notice that carries the usnat section does not fill globalcmp`() {
        val consents = mapper.map(snapshot("cpra", mixed = true, gpp = mapOf("IABGPP_HDR_Sections" to "8_7", "IABGPP_7_String" to "B")))
        assertNull(consents.globalcmp)
    }

    // endregion

    // region GPP sections

    @Test
    fun `garbage in the sections header is ignored`() {
        val gpp = mapOf("IABGPP_HDR_Sections" to "x__7_y", "IABGPP_7_String" to "B7")
        val usnat = mapper.map(snapshot("cpra", gpp = gpp)).usNat!!.consent
        assertEquals(listOf(7), usnat.consentStrings!!.map { it.sectionId })
    }

    @Test
    fun `sections are kept in the stored order and a section without a known name is skipped`() {
        val gpp = mapOf(
            "IABGPP_HDR_Sections" to "23_99_8",
            "IABGPP_23_String" to "S23",
            "IABGPP_99_String" to "S99",
            "IABGPP_8_String" to "S8",
        )
        val usnat = mapper.map(snapshot("cpra", gpp = gpp)).usNat!!.consent
        assertEquals(listOf(23 to "usmn", 8 to "usca"), usnat.consentStrings!!.map { it.sectionId to it.sectionName })
        assertEquals(listOf("S23", "S8"), usnat.consentStrings!!.map { it.consentString })
    }

    @Test
    fun `without a sections header there are no consent strings`() {
        val usnat = mapper.map(snapshot("cpra", gpp = mapOf("IABGPP_7_String" to "B"))).usNat!!.consent
        assertTrue(usnat.consentStrings!!.isEmpty())
    }

    @Test
    fun `every US section id has the name of its state`() {
        val expected = mapOf(
            7 to "usnat", 8 to "usca", 9 to "usva", 10 to "usco", 11 to "usut", 12 to "usct", 13 to "usfl", 14 to "usmt",
            15 to "usor", 16 to "ustx", 17 to "usde", 18 to "usia", 19 to "usne", 20 to "usnh", 21 to "usnj", 22 to "ustn",
            23 to "usmn",
        )
        assertEquals(expected, DidomiConsentMapper.US_SECTION_NAMES)
    }

    // endregion

    // region US statuses

    @Test
    fun `a required vendor without a user choice counts as rejected in usnat`() {
        val usnat = mapper.map(snapshot("cpra", vendors = mapOf("v1" to true))).usNat!!.consent
        assertEquals(listOf("sp-v1" to true, "sp-v2" to false), usnat.vendors!!.map { it.id to it.consented })
    }

    @Test
    fun `usnat is consented to all only when every vendor and purpose is accepted`() {
        val all = mapper.map(snapshot("cpra", vendors = mapOf("v1" to true, "v2" to true), purposeStatus = mapOf("p1" to true, "p2" to true))).usNat!!.consent
        assertEquals(true, all.statuses.consentedToAll)
        assertEquals(false, all.statuses.rejectedAny)

        val none = mapper.map(snapshot("cpra", vendors = mapOf("v1" to false, "v2" to false), purposeStatus = mapOf("p1" to false, "p2" to false))).usNat!!.consent
        assertEquals(false, none.statuses.consentedToAny)
        assertEquals(true, none.statuses.rejectedAny)
    }

    @Test
    fun `usnat without required entities has no consent data`() {
        val usnat = mapper.map(snapshot("cpra").copy(requiredVendors = emptyList(), requiredPurposes = emptyList())).usNat!!.consent
        assertEquals(false, usnat.statuses.hasConsentData)
        assertEquals(false, usnat.statuses.consentedToAll)
        assertEquals(false, usnat.statuses.consentedToAny)
    }

    @Test
    fun `usnat is not given a granular status`() {
        assertNull(mapper.map(snapshot("cpra")).usNat!!.consent.consentStatus?.granularStatus)
    }

    // endregion

    // region CCPA

    @Test
    fun `ccpa with every vendor and purpose rejected is rejectedAll with all the ids`() {
        val ccpa = mapper.map(snapshot("ccpa", vendors = mapOf("v1" to false, "v2" to false), purposeStatus = mapOf("p1" to false, "p2" to false))).ccpa!!.consent
        assertEquals(CcpaStatus.rejectedAll, ccpa.status)
        assertEquals(listOf("sp-v1", "sp-v2"), ccpa.rejectedVendors)
        assertEquals(listOf("sp-p1", "sp-p2"), ccpa.rejectedCategories)
    }

    @Test
    fun `ccpa rejected lists are sorted`() {
        val reversed = snapshot("ccpa", vendors = mapOf("v2" to false, "v1" to false), purposeStatus = mapOf("p2" to false, "p1" to false))
        val ccpa = mapper.map(reversed).ccpa!!.consent
        assertEquals(listOf("sp-v1", "sp-v2"), ccpa.rejectedVendors)
        assertEquals(listOf("sp-p1", "sp-p2"), ccpa.rejectedCategories)
    }

    @Test
    fun `ccpa keeps the gpp data as stored`() {
        val gpp = mapOf("IABGPP_HDR_Sections" to "6", "IABGPP_6_String" to "1YNN")
        assertEquals(gpp, mapper.map(snapshot("ccpa", gpp = gpp)).ccpa!!.consent.gppData)
    }

    @Test
    fun `the lspa flag needs a four character usp string whose last character is Y`() {
        fun signed(usp: String) = mapper.map(snapshot("ccpa", gpp = mapOf("IABGPP_6_String" to usp))).ccpa!!.consent.signedLspa
        assertTrue(signed("1YNY") == true)
        assertFalse(signed("1YNN") == true)
        assertFalse(signed("1YNy") == true)
        assertFalse(signed("1YNYY") == true)
        assertFalse(signed("Y") == true)
    }

    @Test
    fun `an empty usp string in gpp falls back to storage`() {
        val ccpa = mapper.map(snapshot("ccpa", gpp = mapOf("IABGPP_6_String" to ""), iab = mapOf("IABUSPrivacy_String" to "1YNN"))).ccpa!!.consent
        assertEquals("1YNN", ccpa.uspstring)
    }

    @Test
    fun `a usp string in storage that is not a string is ignored`() {
        val ccpa = mapper.map(snapshot("ccpa", iab = mapOf("IABUSPrivacy_String" to 5))).ccpa!!.consent
        assertEquals("1---", ccpa.uspstring)
    }

    // endregion

    // region TCF data

    @Test
    fun `tcData keeps numbers and strings of whitelisted keys and ignores everything else`() {
        val iab = mapOf(
            "IABTCF_PolicyVersion" to 4,
            "IABTCF_PublisherCC" to "FR",
            "IABTCF_PurposeOneTreatment" to 0L,
            "IABTCF_CmpSdkID" to true,
            "IABTCF_VendorConsents" to null,
            "IABTCF_NotWhitelisted" to "x",
            "IABGPP_HDR_GppString" to "y",
        )
        val tcData = mapper.map(snapshot("gdpr", iab = iab).copy(consentString = "TC")).gdpr!!.consent.tcData
        assertEquals(4, tcData["IABTCF_PolicyVersion"])
        assertEquals("FR", tcData["IABTCF_PublisherCC"])
        assertEquals(0L, tcData["IABTCF_PurposeOneTreatment"])
        assertFalse(tcData.containsKey("IABTCF_CmpSdkID"))
        assertFalse(tcData.containsKey("IABTCF_VendorConsents"))
        assertFalse(tcData.containsKey("IABTCF_NotWhitelisted"))
        assertFalse(tcData.containsKey("IABGPP_HDR_GppString"))
    }

    @Test
    fun `tcData always says gdpr applies, even when storage says otherwise`() {
        val tcData = mapper.map(snapshot("gdpr", iab = mapOf("IABTCF_gdprApplies" to 0)).copy(consentString = "TC")).gdpr!!.consent.tcData
        assertEquals(1, tcData["IABTCF_gdprApplies"])
    }

    @Test
    fun `tcData has no tc string or additional consent when Didomi has none, and storage does not fill them in`() {
        val tcData = mapper.map(snapshot("gdpr", iab = mapOf("IABTCF_AddtlConsent" to "old")).copy(consentString = "", additionalConsent = "")).gdpr!!.consent.tcData
        // A stored value of a key Didomi did not give is taken as it is, only the empty Didomi values are not forced
        assertFalse(tcData.containsKey("IABTCF_TCString"))
        assertEquals("old", tcData["IABTCF_AddtlConsent"])
    }

    // endregion

    // region GDPR

    @Test
    fun `a vendor whose purpose has no status gets no grant for that purpose`() {
        val gdpr = mapper.map(snapshot("gdpr", purposeStatus = mapOf("p1" to true))).gdpr!!.consent
        assertEquals(mapOf("sp-p1" to true), gdpr.grants["sp-v1"]!!.purposeGrants)
    }

    @Test
    fun `a vendor status is reported even when it has no purposes`() {
        val noPurposes = DidomiVendor("v3", DidomiNamespaces("sp-v3"))
        val s = snapshot("gdpr", vendors = mapOf("v3" to true)).copy(requiredVendors = listOf(noPurposes))
        val gdpr = mapper.map(s).gdpr!!.consent
        assertEquals(true, gdpr.grants["sp-v3"]!!.granted)
        assertTrue(gdpr.grants["sp-v3"]!!.purposeGrants.isEmpty())
        assertTrue(gdpr.acceptedVendors!!.isEmpty())
    }

    @Test
    fun `two Didomi vendors with the same Sourcepoint id are reported once`() {
        val twin = DidomiVendor("v9", DidomiNamespaces("sp-v1"), purposeIds = listOf("p1"))
        val s = snapshot("gdpr", vendors = mapOf("v1" to true, "v9" to true)).copy(requiredVendors = listOf(v1, twin))
        assertEquals(listOf("sp-v1"), mapper.map(s).gdpr!!.consent.acceptedVendors)
    }

    @Test
    fun `gdpr without any vendor or purpose status has no consent data`() {
        val gdpr = mapper.map(snapshot("gdpr", vendors = emptyMap(), purposeStatus = emptyMap())).gdpr!!.consent
        assertEquals(false, gdpr.consentStatus!!.hasConsentData)
        assertEquals(false, gdpr.consentStatus!!.consentedAll)
        assertEquals(false, gdpr.consentStatus!!.consentedToAny)
    }

    @Test
    fun `a rejected legitimate interest purpose is rejectedLI`() {
        val gdpr = mapper.map(snapshot("gdpr", vendors = mapOf("v1" to true, "v2" to true), purposeStatus = mapOf("p1" to true, "p2" to false))).gdpr!!.consent
        assertEquals(true, gdpr.consentStatus!!.rejectedLI)
        assertEquals(false, gdpr.consentStatus!!.rejectedAny)
    }

    @Test
    fun `an empty Didomi user id gives no uuid and a stored one is kept`() {
        assertNull(mapper.map(snapshot("gdpr").copy(userId = "")).gdpr!!.consent.uuid)
        assertNull(mapper.map(snapshot("cpra").copy(userId = "")).usNat!!.consent.uuid)
        assertNull(mapper.map(snapshot("ccpa").copy(userId = "")).ccpa!!.consent.uuid)
        assertEquals("u", mapper.map(snapshot("ccpa")).ccpa!!.consent.uuid)
    }

    // endregion

    // region dates

    @Test
    fun `an unparseable date is replaced by now, and so is its expiration by one year later`() {
        val gdpr = mapper.map(snapshot("gdpr").copy(created = "yesterday")).gdpr!!.consent
        assertEquals("2030-01-01T00:00:00Z", gdpr.dateCreated)
        assertEquals("2031-01-01T00:00:00Z", gdpr.expirationDate)
    }

    @Test
    fun `a date with an offset is normalized to UTC`() {
        val gdpr = mapper.map(snapshot("gdpr").copy(created = "2024-01-01T01:00:00+01:00")).gdpr!!.consent
        assertEquals("2024-01-01T00:00:00Z", gdpr.dateCreated)
    }

    // endregion

    // region custom

    @Test
    fun `custom regulation accepted categories are the consented ones and statuses follow the choices`() {
        val global = mapper.map(snapshot("custom")).globalcmp!!.consent
        assertEquals(listOf("sp-p1"), global.acceptedCategories)
        assertEquals(true, global.statuses.rejectedAny)
        assertEquals(true, global.statuses.consentedToAny)
        assertEquals(false, global.statuses.consentedToAll)
        assertNull(global.statuses.sellStatus)
        assertNull(global.statuses.gpcStatus)
    }

    @Test
    fun `custom regulation without a choice has empty statuses`() {
        val global = mapper.map(snapshot("custom").copy(shouldCollect = true)).globalcmp!!.consent
        assertNull(global.statuses.hasConsentData)
        assertNull(global.statuses.rejectedAny)
        assertTrue(global.acceptedCategories.isNullOrEmpty())
    }

    // endregion
}
