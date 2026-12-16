package com.sourcepoint.cmplibrary.integrations.didomi

import io.didomi.sdk.Purpose
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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

    @Test
    fun `purposes carry the Sourcepoint id of their namespaces`() {
        val mapped = DidomiConsentSource.toSnapshotPurposes(
            listOf(Purpose(id = "custom", namespaces = Purpose.Namespaces(num = 3, sp = "sp-1")))
        )
        assertEquals(listOf(DidomiPurpose("custom", DidomiNamespaces("sp-1"))), mapped)
    }

    @Test
    fun `purposes without namespaces or without sp have a null Sourcepoint id`() {
        val mapped = DidomiConsentSource.toSnapshotPurposes(
            listOf(Purpose(id = "none"), Purpose(id = "numOnly", namespaces = Purpose.Namespaces(num = 3)))
        )
        assertEquals(listOf("none", "numOnly"), mapped.map { it.id })
        assertTrue(mapped.all { it.namespaces?.sp == null })
        assertNull(mapped.first().namespaces?.sp)
    }

    @Test
    fun `status purposes no vendor references are added by id`() {
        val used = Purpose(id = "used", namespaces = Purpose.Namespaces(sp = "sp-used"))
        val orphan = Purpose(id = "orphan", namespaces = Purpose.Namespaces(sp = "sp-orphan"))
        val result = DidomiConsentSource.withStatusPurposes(listOf(used), listOf("used", "orphan")) { if (it == "orphan") orphan else used }
        assertEquals(listOf("used", "orphan"), result.map { it.id })
    }

    @Test
    fun `status purposes that cannot be resolved are skipped`() {
        val used = Purpose(id = "used")
        val result = DidomiConsentSource.withStatusPurposes(listOf(used), listOf("used", "gone", "boom")) {
            if (it == "boom") error("not ready") else null
        }
        assertEquals(listOf("used"), result.map { it.id })
    }

    @Test
    fun `a US user with a stored choice has nothing left to collect`() {
        assertEquals(false, DidomiConsentSource.effectiveShouldCollect(didomiShouldCollect = true, mixed = true, hasAnyStatus = true))
        assertEquals(true, DidomiConsentSource.effectiveShouldCollect(didomiShouldCollect = true, mixed = true, hasAnyStatus = false))
        assertEquals(true, DidomiConsentSource.effectiveShouldCollect(didomiShouldCollect = true, mixed = false, hasAnyStatus = true))
        assertEquals(false, DidomiConsentSource.effectiveShouldCollect(didomiShouldCollect = false, mixed = true, hasAnyStatus = false))
    }

    @Test
    fun `legitimate interest choices turn purposes on or off`() {
        val purposes = mapOf("a" to false, "b" to false, "c" to true, "d" to true)
        val result = DidomiConsentSource.withLegitimateInterestChoices(purposes, legIntEnabled = listOf("a"), legIntDisabled = listOf("d"))
        assertEquals(mapOf("a" to true, "b" to false, "c" to true, "d" to false), result)
    }

    @Test
    fun `vendors follow their purposes`() {
        val required = listOf(
            DidomiVendor("v1", purposeIds = listOf("a", "b")),
            DidomiVendor("v2", purposeIds = listOf("a", "c")),
            DidomiVendor("v3", purposeIds = listOf("unknown")),
            DidomiVendor("v4"),
        )
        val result = DidomiConsentSource.vendorsFollowingPurposes(
            vendors = mapOf("v1" to false, "v2" to false, "v3" to false, "v4" to true, "other" to false),
            requiredVendors = required,
            purposes = mapOf("a" to true, "b" to true, "c" to false),
        )
        assertEquals(mapOf("v1" to true, "v2" to false, "v3" to false, "v4" to true, "other" to false), result)
    }
}
