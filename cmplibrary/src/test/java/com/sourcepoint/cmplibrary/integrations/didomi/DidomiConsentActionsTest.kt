package com.sourcepoint.cmplibrary.integrations.didomi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DidomiConsentActionsTest {
    private class FakeGateway(
        override var isReady: Boolean = true,
        var disagreeResult: Boolean = true,
        var failure: Exception? = null,
    ) : DidomiGateway {
        var disagreeCalls = 0
        var resetCalls = 0
        override fun setUserDisagreeToAll(): Boolean {
            disagreeCalls++
            failure?.let { throw it }
            return disagreeResult
        }
        override fun reset() {
            resetCalls++
            failure?.let { throw it }
        }
    }

    private val errors = mutableListOf<String>()
    private var unchanged = 0

    private fun actions(gateway: DidomiGateway) =
        DidomiConsentActions(gateway, onConsentUnchanged = { unchanged++ }, onError = { errors += it })

    @Test
    fun `rejectAll rejects through Didomi and leaves notification to the consent changed event`() {
        val gateway = FakeGateway()
        actions(gateway).rejectAll()
        assertEquals(1, gateway.disagreeCalls)
        assertEquals(0, unchanged)
        assertTrue(errors.isEmpty())
    }

    @Test
    fun `rejectAll notifies when nothing changed because Didomi emits no event then`() {
        val gateway = FakeGateway(disagreeResult = false)
        actions(gateway).rejectAll()
        assertEquals(1, unchanged)
        assertTrue(errors.isEmpty())
    }

    @Test
    fun `rejectAll reports an error and does not call Didomi when it is not ready`() {
        val gateway = FakeGateway(isReady = false)
        actions(gateway).rejectAll()
        assertEquals(0, gateway.disagreeCalls)
        assertEquals(1, errors.size)
        assertEquals(0, unchanged)
    }

    @Test
    fun `rejectAll reports an error when Didomi throws`() {
        actions(FakeGateway(failure = IllegalStateException("boom"))).rejectAll()
        assertEquals(1, errors.size)
        assertTrue(errors[0].contains("boom"))
        assertEquals(0, unchanged)
    }

    @Test
    fun `reset resets Didomi even when it is not ready`() {
        val gateway = FakeGateway(isReady = false)
        assertTrue(actions(gateway).reset())
        assertEquals(1, gateway.resetCalls)
    }

    @Test
    fun `reset never throws`() {
        assertFalse(actions(FakeGateway(failure = RuntimeException())).reset())
    }
}
