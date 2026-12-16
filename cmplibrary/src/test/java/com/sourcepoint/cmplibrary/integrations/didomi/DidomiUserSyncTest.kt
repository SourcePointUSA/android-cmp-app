package com.sourcepoint.cmplibrary.integrations.didomi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DidomiUserSyncTest {

    private class FakeGateway : DidomiUserSync.Gateway {
        val users = mutableListOf<String>()
        var listeners = 0
        var onReady: ((String?) -> Unit)? = null
        var onError: (() -> Unit)? = null
        var failOnSetUser = false

        override fun listen(onReady: (String?) -> Unit, onError: () -> Unit): () -> Unit {
            listeners++
            this.onReady = onReady
            this.onError = onError
            return { listeners-- }
        }

        override fun setUser(authId: String) {
            if (failOnSetUser) throw IllegalStateException("boom")
            users += authId
        }
    }

    private val gateway = FakeGateway()
    private val sync = DidomiUserSync(gateway, post = { it() })
    private var done = 0

    private fun request(authId: String?) = sync.sync(authId) { done++ }

    @Test
    fun `null or empty authId needs no sync`() {
        assertFalse(request(null))
        assertFalse(request(""))
        assertTrue(gateway.users.isEmpty())
        assertEquals(0, done)
    }

    @Test
    fun `authId is set as the user and the load waits for the sync`() {
        assertTrue(request("user"))
        assertEquals(listOf("user"), gateway.users)
        assertEquals(0, done)

        gateway.onReady!!("user")

        assertEquals(1, done)
        assertEquals(0, gateway.listeners)
    }

    @Test
    fun `same authId is not synced again once synced`() {
        request("user")
        gateway.onReady!!("user")

        assertFalse(request("user"))
        assertEquals(listOf("user"), gateway.users)
    }

    @Test
    fun `repeated load with the same authId while syncing does not sync again and the latest load is resumed`() {
        var first = 0
        var second = 0
        assertTrue(sync.sync("user") { first++ })
        assertTrue(sync.sync("user") { second++ })

        assertEquals(listOf("user"), gateway.users)
        assertEquals(1, gateway.listeners)
        gateway.onReady!!("user")

        assertEquals(0, first)
        assertEquals(1, second)
    }

    @Test
    fun `sync error resumes the load and the next load tries again`() {
        request("user")
        gateway.onError!!()
        assertEquals(1, done)

        assertTrue(request("user"))
        assertEquals(listOf("user", "user"), gateway.users)
    }

    @Test
    fun `changed authId syncs the new user and ignores the outcome of the previous one`() {
        var first = 0
        sync.sync("a") { first++ }
        val staleReady = gateway.onReady!!
        request("b")

        staleReady("a")
        assertEquals(0, first)
        assertEquals(0, done)
        assertEquals(1, gateway.listeners)

        gateway.onReady!!("b")
        assertEquals(1, done)
        assertEquals(listOf("a", "b"), gateway.users)

        // Back to the first user: it is a change as well
        assertTrue(request("a"))
        assertEquals(listOf("a", "b", "a"), gateway.users)
    }

    @Test
    fun `null authId after a user keeps the user and does not sync`() {
        request("a")
        gateway.onReady!!("a")

        assertFalse(request(null))
        assertFalse(request("a"))
        assertEquals(listOf("a"), gateway.users)
    }

    @Test
    fun `cancel stops waiting`() {
        request("user")
        val ready = gateway.onReady!!
        sync.cancel()
        ready("user")

        assertEquals(0, done)
        assertEquals(0, gateway.listeners)
        // Not recorded as synced
        assertTrue(request("user"))
    }

    @Test
    fun `outcome for another organization user is ignored`() {
        request("user")
        gateway.onReady!!("other")
        assertEquals(0, done)
        gateway.onReady!!(null)
        assertEquals(0, done)
        gateway.onReady!!("user")
        assertEquals(1, done)
    }

    @Test
    fun `setUser failure propagates and leaves nothing in flight`() {
        gateway.failOnSetUser = true
        try {
            request("user")
        } catch (_: IllegalStateException) {
        }
        assertEquals(0, gateway.listeners)
        gateway.failOnSetUser = false
        assertTrue(request("user"))
        assertEquals(listOf("user"), gateway.users)
    }

    @Test
    fun `null authId while syncing keeps waiting for the running sync`() {
        var first = 0
        var second = 0
        sync.sync("a") { first++ }
        assertTrue(sync.sync(null) { second++ })
        assertEquals(1, gateway.listeners)

        gateway.onReady!!("a")

        assertEquals(0, first)
        assertEquals(1, second)
        assertEquals(listOf("a"), gateway.users)
    }

    @Test
    fun `back to a user after another one failed to sync sets the user again`() {
        request("a")
        gateway.onReady!!("a")
        request("b")
        gateway.onError!!()

        assertTrue(request("a"))
        assertEquals(listOf("a", "b", "a"), gateway.users)
    }
}
