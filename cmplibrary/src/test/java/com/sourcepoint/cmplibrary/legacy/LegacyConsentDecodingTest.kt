package com.sourcepoint.cmplibrary.legacy

import com.sourcepoint.cmplibrary.assertEquals
import com.sourcepoint.cmplibrary.assertFalse
import com.sourcepoint.cmplibrary.assertNotNull
import com.sourcepoint.cmplibrary.assertNull
import com.sourcepoint.cmplibrary.assertTrue
import com.sourcepoint.mobile_core.models.consents.CCPAConsent
import com.sourcepoint.mobile_core.models.consents.State
import kotlinx.datetime.Instant
import org.junit.Test

/**
 * Versions before 7.12 stored consent with `explicitNulls = false`, so null fields are absent from
 * the stored JSON. These fixtures leave out the fields such versions left out, e.g. GDPR consent saved
 * from the /messages response (`GDPR.toGdprCS` set categories, vendors, consentAllRef, consentedToAll,
 * rejectedAny and the legitimate interest lists to null).
 */
class LegacyConsentDecodingTest {
    private val accountId = 123
    private val propertyId = 321

    private val gdprSavedFromMessages = """
        {
          "applies": true,
          "consentStatus": {
            "consentedAll": false,
            "consentedToAny": true,
            "granularStatus": {
              "purposeConsent": "SOME",
              "purposeLegInt": "ALL",
              "vendorConsent": "SOME",
              "vendorLegInt": "ALL"
            },
            "hasConsentData": true,
            "rejectedAny": true,
            "rejectedLI": false
          },
          "dateCreated": "2025-06-01T10:00:00.000Z",
          "euconsent": "EUCONSENT",
          "grants": { "vendorA": { "vendorGrant": false, "purposeGrants": { "p1": true } } },
          "TCData": { "IABTCF_CmpSdkID": 6, "IABTCF_TCString": "EUCONSENT" },
          "uuid": "gdprUUID",
          "expirationDate": "2099-06-01T10:00:00.000Z"
        }
    """.trimIndent()

    private val ccpaWithoutUspStringOrLspa = """
        {
          "applies": true,
          "dateCreated": "2025-06-01T10:00:00.000Z",
          "rejectedCategories": ["cat1"],
          "rejectedVendors": [],
          "status": "rejectedSome",
          "uuid": "ccpaUUID",
          "expirationDate": "2099-06-01T10:00:00.000Z"
        }
    """.trimIndent()

    private val usNatWithoutUserConsentsOrGpc = """
        {
          "applies": true,
          "consentStatus": {
            "rejectedAny": true,
            "consentedToAll": false,
            "consentedToAny": false,
            "granularStatus": { "sellStatus": false, "shareStatus": false },
            "hasConsentData": true
          },
          "consentStrings": [{ "sectionId": 7, "sectionName": "usnat", "consentString": "USNAT" }],
          "dateCreated": "2025-06-01T10:00:00.000Z",
          "uuid": "usNatUUID",
          "GPPData": { "IABGPP_HDR_GppString": "GPP" },
          "expirationDate": "2099-06-01T10:00:00.000Z"
        }
    """.trimIndent()

    @Test
    fun `gdpr consent with the fields 7_11 left out is migrated`() {
        val gdpr = LegacyState.decodeGdpr(gdprSavedFromMessages).assertNotNull()!!
        gdpr.isComplete.assertTrue()

        val state = LegacyState(gdpr = gdpr).toState(accountId, propertyId)
        state.gdpr.consents.apply {
            uuid assertEquals "gdprUUID"
            euconsent assertEquals "EUCONSENT"
            applies.assertTrue()
            dateCreated assertEquals Instant.parse("2025-06-01T10:00:00.000Z")
            expirationDate assertEquals Instant.parse("2099-06-01T10:00:00.000Z")
            vendors.isEmpty().assertTrue()
            consentStatus.rejectedAny assertEquals true
            consentStatus.granularStatus?.purposeConsent assertEquals "SOME"
            consentStatus.granularStatus?.defaultConsent.assertNull()
            grants["vendorA"]?.purposeGrants assertEquals mapOf("p1" to true)
            tcData.isNotEmpty().assertTrue()
        }
        state.localVersion assertEquals State.VERSION
    }

    @Test
    fun `ccpa consent without uspstring or signedLspa is migrated`() {
        val ccpa = LegacyState.decodeCcpa(ccpaWithoutUspStringOrLspa).assertNotNull()!!
        ccpa.isComplete.assertTrue()

        LegacyState(ccpa = ccpa).toState(accountId, propertyId).ccpa.consents.apply {
            uuid assertEquals "ccpaUUID"
            status assertEquals CCPAConsent.CCPAConsentStatus.RejectedSome
            rejectedCategories assertEquals listOf("cat1")
            signedLspa.assertNull()
        }
    }

    @Test
    fun `usnat consent without userConsents or gpcStatus is migrated`() {
        val usNat = LegacyState.decodeUsNat(usNatWithoutUserConsentsOrGpc).assertNotNull()!!
        usNat.isComplete.assertTrue()

        LegacyState(usnat = usNat).toState(accountId, propertyId).usNat.consents.apply {
            uuid assertEquals "usNatUUID"
            consentStrings.size assertEquals 1
            userConsents.categories.isEmpty().assertTrue()
            consentStatus.granularStatus?.gpcStatus.assertNull()
            gppData.isNotEmpty().assertTrue()
        }
    }

    @Test
    fun `consent that cannot be decoded keeps its uuid and asks for a server refresh`() {
        val gdpr = LegacyState.decodeGdpr("""{ "uuid": "gdprUUID", "applies": "not-a-boolean" }""").assertNotNull()!!
        gdpr.isComplete.assertFalse()

        val legacyState = LegacyState(gdpr = gdpr)
        legacyState.needsConsentRefresh.assertTrue()

        val state = legacyState.toState(accountId, propertyId)
        state.gdpr.consents.uuid assertEquals "gdprUUID"
        state.localVersion assertEquals LegacyState.NEEDS_CONSENT_REFRESH_VERSION
    }

    @Test
    fun `consent without dates gets the default dates and asks for a server refresh`() {
        val ccpa = LegacyState.decodeCcpa("""{ "uuid": "ccpaUUID", "status": "consentedAll" }""").assertNotNull()!!
        ccpa.isComplete.assertFalse()

        val state = LegacyState(ccpa = ccpa).toState(accountId, propertyId)
        state.ccpa.consents.apply {
            uuid assertEquals "ccpaUUID"
            (expirationDate > dateCreated).assertTrue()
        }
        state.localVersion assertEquals LegacyState.NEEDS_CONSENT_REFRESH_VERSION
    }

    @Test
    fun `consent without a uuid does not ask for a server refresh`() {
        LegacyState.decodeGdpr("""{ "applies": "not-a-boolean" }""").assertNull()
        LegacyState(gdpr = GDPRLegacyConsent(applies = true)).needsConsentRefresh.assertFalse()
    }

    @Test
    fun `no stored consent decodes to null`() {
        LegacyState.decodeGdpr(null).assertNull()
        LegacyState.decodeCcpa(null).assertNull()
        LegacyState.decodeUsNat(null).assertNull()
    }
}
