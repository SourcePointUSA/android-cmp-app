package com.sourcepoint.cmplibrary.model

import com.sourcepoint.cmplibrary.assertEquals
import com.sourcepoint.cmplibrary.assertNotNull
import com.sourcepoint.cmplibrary.model.exposed.* //ktlint-disable
import kotlinx.datetime.Instant
import org.json.JSONObject
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.sourcepoint.mobile_core.models.consents.CCPAConsent as CCPAConsentCore
import com.sourcepoint.mobile_core.models.consents.GDPRConsent as GDPRConsentCore
import com.sourcepoint.mobile_core.models.consents.GlobalCmpConsent as GlobalCmpConsentCore
import com.sourcepoint.mobile_core.models.consents.USNatConsent as USNatConsentCore
import org.junit.Assert.assertEquals as junitAssertEquals

class SPConsentsTest {

    /**
     * This test case verifies that CCPA uuid is being exposed to the external user via CCPAConsent
     * interface
     */
    @Test
    fun `UUID from CCPAConsent - should be exposed`() {
        // GIVEN
        val mockUUID = "ccpa_uuid"
        val mockCCPAConsentInternal = CCPAConsentInternal(
            uuid = mockUUID,
            rejectedCategories = listOf(),
            rejectedVendors = listOf(),
            status = CcpaStatus.consentedAll,
            childPmId = "child_pm_id",
            applies = true,
            thisContent = JSONObject(),
        )

        // WHEN
        val mockCCPAConsent = mockCCPAConsentInternal as CCPAConsent

        // THEN
        mockCCPAConsent.uuid.assertNotNull()
        mockCCPAConsent.uuid.assertEquals(mockUUID)
    }

    /**
     * This test case verifies that GDPR uuid is being exposed to the external user via GDPRConsent
     * interface
     */
    @Test
    fun `UUID from GDPRConsent - should be exposed`() {
        // GIVEN
        val mockUUID = "gdpr_uuid"
        val mockGDPRConsentInternal = GDPRConsentInternal(
            euconsent = "eu_consent",
            uuid = mockUUID,
            tcData = mapOf(),
            grants = mapOf(),
            acceptedCategories = listOf(),
            applies = true,
            childPmId = "child_pm_id",
            thisContent = JSONObject(),
        )

        // WHEN
        val mockGDPRConsent = mockGDPRConsentInternal as GDPRConsent

        // THEN
        mockGDPRConsent.uuid.assertNotNull()
        mockGDPRConsent.uuid.assertEquals(mockUUID)
    }

    private val created = Instant.parse("2024-01-01T00:00:00Z")
    private val expires = Instant.parse("2026-06-15T12:00:00Z")

    @Test
    fun `GDPR core conversion carries the new fields`() {
        val core = GDPRConsentCore(
            dateCreated = created,
            expirationDate = expires,
            vendors = listOf("v1", "v2"),
            legIntVendors = listOf("v1"),
            legIntCategories = listOf("c1"),
            categories = listOf("c1", "c2"),
            specialFeatures = listOf("1"),
        )
        val gdpr = GDPRConsentInternal(core, "child")
        junitAssertEquals("2026-06-15T12:00:00Z", gdpr.expirationDate)
        junitAssertEquals(listOf("v1", "v2"), gdpr.acceptedVendors)
        junitAssertEquals(listOf("v1"), gdpr.acceptedLegIntVendors)
        junitAssertEquals(listOf("c1"), gdpr.acceptedLegIntCategories)
        junitAssertEquals(listOf("1"), gdpr.acceptedSpecialFeatures)
        junitAssertEquals(listOf("c1", "c2"), gdpr.acceptedCategories)
    }

    @Test
    fun `CCPA, USNat and GlobalCmp core conversions carry the new fields`() {
        val ccpa = CCPAConsentInternal(CCPAConsentCore(dateCreated = created, expirationDate = expires), null)
        junitAssertEquals("2024-01-01T00:00:00Z", ccpa.dateCreated)
        junitAssertEquals("2026-06-15T12:00:00Z", ccpa.expirationDate)

        val usnat = UsNatConsentInternal(USNatConsentCore(dateCreated = created, expirationDate = expires))
        junitAssertEquals("2026-06-15T12:00:00Z", usnat.expirationDate)

        val global = GlobalCmpConsentInternal(
            GlobalCmpConsentCore(dateCreated = created, expirationDate = expires, categories = listOf("c1"), gpcEnabled = true),
            null
        )
        junitAssertEquals("2026-06-15T12:00:00Z", global.expirationDate)
        junitAssertEquals(listOf("c1"), global.acceptedCategories)
        junitAssertEquals(true, global.gpcEnabled)
    }

    @Test
    fun `SPConsents built from core user data exposes the new fields`() {
        val userData = com.sourcepoint.mobile_core.models.consents.SPUserData(
            gdpr = com.sourcepoint.mobile_core.models.consents.SPUserData.SPConsent(
                consents = GDPRConsentCore(expirationDate = expires, vendors = listOf("v1"))
            )
        )
        junitAssertEquals(listOf("v1"), SPConsents(userData).gdpr!!.consent.acceptedVendors)
    }

    /** Implementors written against the first version of the interfaces must keep compiling and get neutral defaults. */
    @Test
    fun `existing implementors get default values for the new members`() {
        val legacy = object : GDPRConsent {
            override val uuid: String? = null
            override val dateCreated: String? = null
            override var euconsent: String = ""
            override var tcData: Map<String, Any?> = emptyMap()
            override var grants: Map<String, GDPRPurposeGrants> = emptyMap()
            override val acceptedCategories: List<String>? = null
            override val applies: Boolean = true
            override val webConsentPayload: kotlinx.serialization.json.JsonObject? = null
            override val consentStatus: com.sourcepoint.cmplibrary.data.network.model.optimized.ConsentStatus? = null
            override var googleConsentMode: com.sourcepoint.cmplibrary.data.network.model.optimized.GoogleConsentMode? = null
        }
        assertNull(legacy.expirationDate)
        assertTrue(legacy.acceptedVendors.isEmpty())
        assertTrue(legacy.acceptedLegIntVendors.isEmpty())
        assertTrue(legacy.acceptedLegIntCategories.isEmpty())
        assertTrue(legacy.acceptedSpecialFeatures.isEmpty())
    }

    /** The web view payload is built from uuid and webConsentPayload only: the new fields must not leak into it. */
    @Test
    fun `web view consents JSON is unchanged by the new fields`() {
        val payload = kotlinx.serialization.json.buildJsonObject { put("k", kotlinx.serialization.json.JsonPrimitive("v")) }
        val gdpr = GDPRConsentInternal(
            uuid = "u",
            webConsentPayload = payload,
            expirationDate = "2026-06-15T12:00:00Z",
            acceptedVendors = listOf("v1")
        )
        val json = SPConsents(gdpr = SPGDPRConsent(gdpr)).toWebViewConsentsJsonObject()
        junitAssertEquals(setOf("gdpr"), json.keys)
        junitAssertEquals(setOf("uuid", "webConsentPayload"), (json["gdpr"] as kotlinx.serialization.json.JsonObject).keys)
    }
}
