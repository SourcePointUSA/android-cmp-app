package com.sourcepoint.cmplibrary.integrations.didomi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DidomiConsentSourceTest {

    private fun select(all: Map<String, Any?>, gpp: String = "DBABL~BVQ") = DidomiConsentSource.selectGppKeys(all, gpp)

    private val stored = mapOf<String, Any?>(
        "IABGPP_HDR_Version" to "1",
        "IABGPP_HDR_Sections" to "7_8",
        "IABGPP_HDR_GppString" to "DBABL~BVQ",
        "IABGPP_GppSID" to "7_8",
        "IABGPP_7_String" to "BVQ",
        "IABGPP_8_String" to "BAA",
    )

    @Test
    fun `selects the spec keys as stored`() {
        assertEquals(stored.mapValues { it.value as String }, select(stored))
    }

    @Test
    fun `ignores regulation suffixed twins and bookkeeping keys`() {
        val all = stored + mapOf(
            "IABGPP_HDR_GppString_GDPR" to "DBABL~BVQ",
            "IABGPP_HDR_Sections_GDPR" to "7_8",
            "Didomi_IABGPP_StorageKeys" to "x",
            "IABTCF_TCString" to "tc",
        )
        assertEquals(stored.keys, select(all).keys)
    }

    @Test
    fun `ignores stale section strings not listed in the header`() {
        val all = stored + mapOf("IABGPP_2_String" to "stale", "IABGPP_6_String" to "stale")
        assertEquals(stored.keys, select(all).keys)
    }

    @Test
    fun `empty when didomi has no gpp string`() {
        assertTrue(select(stored, gpp = "").isEmpty())
    }

    @Test
    fun `empty when sections are missing`() {
        assertTrue(select(stored - "IABGPP_HDR_Sections").isEmpty())
    }

    @Test
    fun `empty when stored gpp string differs from didomi's`() {
        assertTrue(select(stored + ("IABGPP_HDR_GppString" to "FOREIGN")).isEmpty())
        assertTrue(select(stored - "IABGPP_HDR_GppString").isEmpty())
    }

    @Test
    fun `a listed section without a stored string is omitted`() {
        assertEquals(false, select(stored - "IABGPP_8_String").containsKey("IABGPP_8_String"))
    }
}
