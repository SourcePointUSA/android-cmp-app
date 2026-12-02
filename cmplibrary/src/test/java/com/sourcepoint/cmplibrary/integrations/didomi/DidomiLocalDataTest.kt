package com.sourcepoint.cmplibrary.integrations.didomi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DidomiLocalDataTest {

    @Test
    fun `all steps run in order when nothing fails`() {
        val calls = mutableListOf<String>()
        val failures = LocalDataCleaner(
            resetDidomi = { calls += "didomi" },
            clearSourcepointState = { calls += "sp" },
            removeIabKeys = { calls += "iab" },
        ).clear()
        assertTrue(failures.isEmpty())
        assertEquals(listOf("didomi", "sp", "iab"), calls)
    }

    @Test
    fun `a failing step does not stop the others and is reported`() {
        val calls = mutableListOf<String>()
        val failures = LocalDataCleaner(
            resetDidomi = { throw IllegalStateException("not ready") },
            clearSourcepointState = { calls += "sp" },
            removeIabKeys = { calls += "iab" },
        ).clear()
        assertEquals(listOf("sp", "iab"), calls)
        assertEquals(1, failures.size)
        assertTrue(failures[0].startsWith("Didomi reset"))
        assertTrue(failures[0].contains("not ready"))
    }

    @Test
    fun `errors that are not exceptions are contained too`() {
        val failures = LocalDataCleaner(
            resetDidomi = {},
            clearSourcepointState = { throw NoClassDefFoundError("Repository") },
            removeIabKeys = { throw RuntimeException("disk") },
        ).clear()
        assertEquals(2, failures.size)
    }

    @Test
    fun `only IAB keys and Didomi's GPP bookkeeping are removed`() {
        val keys = listOf(
            "IABTCF_TCString", "IABTCF_gdprApplies", "IABGPP_HDR_GppString", "IABGPP_7_String", "IABGPP_GppSID",
            "IABUSPrivacy_String", "Didomi_IABGPP_StorageKeys", "my_app_pref", "IABUSPrivacy_Other", "iabtcf_lower",
        )
        assertEquals(
            listOf("IABTCF_TCString", "IABTCF_gdprApplies", "IABGPP_HDR_GppString", "IABGPP_7_String", "IABGPP_GppSID", "IABUSPrivacy_String", "Didomi_IABGPP_StorageKeys"),
            iabKeysToRemove(keys),
        )
    }
}
