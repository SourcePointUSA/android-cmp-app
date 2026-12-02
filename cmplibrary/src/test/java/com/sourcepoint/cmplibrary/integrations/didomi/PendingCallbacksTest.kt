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
