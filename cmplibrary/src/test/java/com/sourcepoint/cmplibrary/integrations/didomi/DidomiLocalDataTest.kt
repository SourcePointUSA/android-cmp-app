package com.sourcepoint.cmplibrary.integrations.didomi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeoutException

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

    private class FakeIntegration(override val isDisposed: Boolean, private val result: Boolean = true) : ResettableConsent {
        var resets = 0
        override fun resetLocalData(): Boolean {
            resets++
            return result
        }
    }

    @Test
    fun `a live integration resets Didomi`() {
        val integration = FakeIntegration(isDisposed = false)
        var alone = 0
        resetDidomi(integration) { alone++ }
        assertEquals(1, integration.resets)
        assertEquals(0, alone)
    }

    @Test
    fun `a disposed integration falls back to resetting Didomi alone`() {
        val integration = FakeIntegration(isDisposed = true)
        var alone = 0
        resetDidomi(integration) { alone++ }
        assertEquals(0, integration.resets)
        assertEquals(1, alone)
    }

    @Test
    fun `without an integration Didomi alone is reset`() {
        var alone = 0
        resetDidomi(null) { alone++ }
        assertEquals(1, alone)
    }

    @Test
    fun `a refused reset is reported as a failed step`() {
        val failures = LocalDataCleaner(
            resetDidomi = { resetDidomi(FakeIntegration(isDisposed = false, result = false)) { } },
            clearSourcepointState = {},
            removeIabKeys = {},
        ).clear()
        assertEquals(1, failures.size)
        assertTrue(failures[0].startsWith("Didomi reset"))
    }

    @Test
    fun `on the main thread the block runs inline`() {
        var posted = false
        val r = awaitOnMain(isMain = { true }, post = { posted = true }, timeoutMillis = 10) { 7 }
        assertEquals(7, r)
        assertFalse(posted)
    }

    @Test
    fun `off the main thread the caller gets the result of the block run on main`() {
        val mainThread = Thread.currentThread()
        var ranOn: Thread? = null
        val main = java.util.concurrent.Executors.newSingleThreadExecutor()
        try {
            val r = awaitOnMain(isMain = { false }, post = { main.execute(it) }, timeoutMillis = 2000) {
                ranOn = Thread.currentThread()
                "done"
            }
            assertEquals("done", r)
            assertTrue(ranOn !== mainThread)
        } finally {
            main.shutdown()
        }
    }

    @Test
    fun `off the main thread a failing block is rethrown to the caller`() {
        val main = java.util.concurrent.Executors.newSingleThreadExecutor()
        try {
            val e = assertThrows(IllegalStateException::class.java) {
                awaitOnMain(isMain = { false }, post = { main.execute(it) }, timeoutMillis = 2000) { error("boom") }
            }
            assertEquals("boom", e.message)
        } finally {
            main.shutdown()
        }
    }

    @Test
    fun `off the main thread a main thread that never runs the block times out`() {
        assertThrows(TimeoutException::class.java) {
            awaitOnMain(isMain = { false }, post = { }, timeoutMillis = 20) { 1 }
        }
    }
}
