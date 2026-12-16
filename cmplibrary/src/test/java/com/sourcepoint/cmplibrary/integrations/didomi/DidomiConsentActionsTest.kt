package com.sourcepoint.cmplibrary.integrations.didomi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DidomiConsentActionsTest {
    private class FakeGateway(
        override var isReady: Boolean = true,
        var disagreeResult: Boolean = true,
        var failure: Exception? = null,
        var vendors: List<DidomiEntityIds> = emptyList(),
        var purposes: List<DidomiEntityIds> = emptyList(),
        var commitResult: Boolean = true,
    ) : DidomiGateway {
        val commits = mutableListOf<CustomConsentChanges>()
        override fun requiredVendors() = vendors.also { failure?.let { throw it } }
        override fun requiredPurposes() = purposes.also { failure?.let { throw it } }
        override fun commit(changes: CustomConsentChanges): Boolean {
            commits += changes
            return commitResult
        }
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

    private val vendorList = listOf(
        DidomiEntityIds("google", "sp-v1"),
        DidomiEntityIds("c:custom", "sp-v2"),
        DidomiEntityIds("no-sp-vendor", null),
    )
    private val purposeList = listOf(
        DidomiEntityIds("cookies", "sp-p1"),
        DidomiEntityIds("ads", "sp-p2"),
        DidomiEntityIds("no-sp-purpose", null),
    )

    private fun customGateway() = FakeGateway(vendors = vendorList, purposes = purposeList)

    @Test
    fun `grant translates Sourcepoint ids to Didomi ids and enables them`() {
        val gateway = customGateway()
        val result = actions(gateway).updateCustomConsent(true, listOf("sp-v1", "sp-v2"), listOf("sp-p1"), listOf("sp-p2"))
        assertEquals(true, result)
        val change = gateway.commits.single()
        assertEquals(setOf("google", "c:custom"), change.enableVendors)
        assertEquals(setOf("cookies", "ads"), change.enablePurposes)
        assertTrue(change.disableVendors.isEmpty() && change.disablePurposes.isEmpty())
        assertTrue(errors.isEmpty())
    }

    @Test
    fun `revoke disables instead`() {
        val gateway = customGateway()
        actions(gateway).updateCustomConsent(false, listOf("sp-v1"), listOf("sp-p1"), emptyList())
        val change = gateway.commits.single()
        assertEquals(setOf("google"), change.disableVendors)
        assertEquals(setOf("cookies"), change.disablePurposes)
        assertTrue(change.enableVendors.isEmpty() && change.enablePurposes.isEmpty())
    }

    @Test
    fun `unknown ids are skipped and reported once while the known ones are applied`() {
        val gateway = customGateway()
        val result = actions(gateway).updateCustomConsent(true, listOf("sp-v1", "nope"), listOf("sp-p1", "other"), emptyList())
        assertEquals(true, result)
        val change = gateway.commits.single()
        assertEquals(setOf("google"), change.enableVendors)
        assertEquals(setOf("cookies"), change.enablePurposes)
        assertEquals(1, errors.size)
        assertTrue(errors[0].contains("vendor nope") && errors[0].contains("purpose other"))
        assertFalse(errors[0].contains("sp-v1"))
    }

    @Test
    fun `unknown ids are skipped when revoking too`() {
        val gateway = customGateway()
        assertEquals(true, actions(gateway).updateCustomConsent(false, listOf("sp-v2", "nope"), emptyList(), emptyList()))
        assertEquals(setOf("c:custom"), gateway.commits.single().disableVendors)
        assertEquals(1, errors.size)
    }

    @Test
    fun `known ids are still reported as unchanged when Didomi changed nothing`() {
        val gateway = customGateway().apply { commitResult = false }
        assertEquals(false, actions(gateway).updateCustomConsent(true, listOf("sp-v1", "nope"), emptyList(), emptyList()))
        assertEquals(1, errors.size)
    }

    @Test
    fun `when no id is known nothing is applied and it fails`() {
        val gateway = customGateway()
        assertNull(actions(gateway).updateCustomConsent(true, listOf("nope"), listOf("other"), emptyList()))
        assertTrue(gateway.commits.isEmpty())
        assertEquals(1, errors.size)
    }

    @Test
    fun `Didomi ids are accepted too, also for entities without a Sourcepoint id`() {
        val gateway = customGateway()
        val result = actions(gateway).updateCustomConsent(true, listOf("google", "no-sp-vendor"), listOf("cookies"), listOf("no-sp-purpose"))
        assertEquals(true, result)
        val change = gateway.commits.single()
        assertEquals(setOf("google", "no-sp-vendor"), change.enableVendors)
        assertEquals(setOf("cookies", "no-sp-purpose"), change.enablePurposes)
        assertTrue(errors.isEmpty())
    }

    @Test
    fun `Sourcepoint ids and Didomi ids can be mixed`() {
        val gateway = customGateway()
        actions(gateway).updateCustomConsent(false, listOf("sp-v1", "c:custom"), emptyList(), emptyList())
        assertEquals(setOf("google", "c:custom"), gateway.commits.single().disableVendors)
    }

    @Test
    fun `a Sourcepoint id wins over a Didomi id of another entity`() {
        // "google" is the Didomi id of the first vendor but the Sourcepoint id of the second
        val gateway = FakeGateway(vendors = listOf(DidomiEntityIds("google", "sp-v1"), DidomiEntityIds("other", "google")))
        actions(gateway).updateCustomConsent(true, listOf("google"), emptyList(), emptyList())
        assertEquals(setOf("other"), gateway.commits.single().enableVendors)
    }

    @Test
    fun `reports false when Didomi changed nothing`() {
        val gateway = customGateway().apply { commitResult = false }
        assertEquals(false, actions(gateway).updateCustomConsent(true, listOf("sp-v1"), emptyList(), emptyList()))
        assertTrue(errors.isEmpty())
    }

    @Test
    fun `custom consent reports an error when Didomi is not ready`() {
        val gateway = customGateway().apply { isReady = false }
        assertNull(actions(gateway).updateCustomConsent(true, listOf("sp-v1"), emptyList(), emptyList()))
        assertTrue(gateway.commits.isEmpty())
        assertEquals(1, errors.size)
    }

    @Test
    fun `custom consent reports an error when Didomi throws`() {
        val gateway = customGateway().apply { failure = IllegalStateException("boom") }
        assertNull(actions(gateway).updateCustomConsent(false, listOf("sp-v1"), emptyList(), emptyList()))
        assertTrue(errors.single().contains("boom"))
    }
}

class RejectAllFlowTest {
    @Test
    fun `an unchanged reject all is reported when idle`() {
        var reported = 0
        reportUnchangedConsent(disposed = false, isDecidingMessage = false) { reported++ }
        assertEquals(1, reported)
    }

    @Test
    fun `an unchanged reject all is not reported while a load is deciding`() {
        var reported = 0
        reportUnchangedConsent(disposed = false, isDecidingMessage = true) { reported++ }
        assertEquals(0, reported)
    }

    @Test
    fun `an unchanged reject all is not reported once disposed`() {
        var reported = 0
        reportUnchangedConsent(disposed = true, isDecidingMessage = false) { reported++ }
        assertEquals(0, reported)
    }

    @Test
    fun `rejectAll clears the reset flag before rejecting`() {
        val order = mutableListOf<String>()
        startRejectAll(disposed = false, clearReset = { order += "clear" }, rejectAll = { order += "reject" })
        assertEquals(listOf("clear", "reject"), order)
    }

    @Test
    fun `rejectAll does nothing once disposed`() {
        val order = mutableListOf<String>()
        startRejectAll(disposed = true, clearReset = { order += "clear" }, rejectAll = { order += "reject" })
        assertTrue(order.isEmpty())
    }
}
