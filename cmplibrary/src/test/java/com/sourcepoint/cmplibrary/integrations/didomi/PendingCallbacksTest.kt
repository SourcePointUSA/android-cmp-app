package com.sourcepoint.cmplibrary.integrations.didomi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PendingCallbacksTest {
    private val pending = PendingCallbacks<String>()
    private val received = mutableListOf<String>()

    @Test
    fun `completes in the order they were added`() {
        pending.add { received += "a:$it" }
        pending.add { received += "b:$it" }
        assertTrue(pending.completeNext("x"))
        assertTrue(pending.completeNext("y"))
        assertEquals(listOf("a:x", "b:y"), received)
    }

    @Test
    fun `completeNext with nothing pending does nothing`() {
        assertFalse(pending.completeNext("x"))
    }

    @Test
    fun `an entry completes only once and cleans up`() {
        var cleaned = 0
        val entry = pending.add { received += it }.also { it.onDone = { cleaned++ } }
        assertTrue(pending.complete(entry, "x"))
        assertFalse(pending.complete(entry, "y"))
        assertFalse(pending.completeNext("z"))
        assertEquals(listOf("x"), received)
        assertEquals(1, cleaned)
    }

    @Test
    fun `drain drops callbacks without calling them`() {
        var cleaned = 0
        pending.add { received += it }.onDone = { cleaned++ }
        assertEquals(1, pending.drain().size)
        assertFalse(pending.completeNext("x"))
        assertTrue(received.isEmpty())
        assertEquals(1, cleaned)
    }
}

class RouteConsentChangeTest {
    private val pending = PendingCallbacks<String>()
    private val success = mutableListOf<String>()
    private val reported = mutableListOf<String>()

    private fun route(deciding: Boolean = false, uiDisplayed: Boolean = false, consent: String = "c") =
        routeConsentChange(deciding, uiDisplayed, pending, consent) { reported += it }

    @Test
    fun `without a pending call the change is reported`() {
        route()
        assertEquals(listOf("c"), reported)
    }

    @Test
    fun `the change of a custom call completes it and is not reported`() {
        pending.add { success += it }
        route()
        assertEquals(listOf("c"), success)
        assertTrue(reported.isEmpty())
    }

    @Test
    fun `a change while the UI is displayed is reported and the pending call stays`() {
        pending.add { success += it }
        route(uiDisplayed = true, consent = "user")
        assertEquals(listOf("user"), reported)
        assertTrue(success.isEmpty())
        // its own event, once the UI is gone, completes it
        route(consent = "custom")
        assertEquals(listOf("custom"), success)
        assertEquals(listOf("user"), reported)
    }

    @Test
    fun `a change while deciding a message is silent and does not consume the pending call`() {
        pending.add { success += it }
        route(deciding = true)
        assertTrue(reported.isEmpty())
        assertTrue(success.isEmpty())
        route()
        assertEquals(listOf("c"), success)
    }

    @Test
    fun `a second change after the pending call completed is reported`() {
        pending.add { success += it }
        route()
        route(consent = "later")
        assertEquals(listOf("later"), reported)
    }
}
