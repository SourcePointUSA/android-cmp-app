package com.sourcepoint.cmplibrary.integrations.didomi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ResolveCustomConsentIdsTest {
    private val candidates = listOf(DidomiEntityIds("d1", "s1"), DidomiEntityIds("d2", null), DidomiEntityIds("s3", "x"))

    @Test
    fun `maps through the Sourcepoint id`() {
        val r = resolveCustomConsentIds(listOf("s1"), candidates)
        assertEquals(setOf("d1"), r.didomiIds)
        assertTrue(r.unknown.isEmpty())
    }

    @Test
    fun `falls back to the Didomi id, also for entities without Sourcepoint id`() {
        val r = resolveCustomConsentIds(listOf("d1", "d2"), candidates)
        assertEquals(setOf("d1", "d2"), r.didomiIds)
        assertTrue(r.unknown.isEmpty())
    }

    @Test
    fun `Sourcepoint id wins over a Didomi id on a collision`() {
        // "s3" is the Didomi id of the third entity and nobody's Sourcepoint id; "x" is its Sourcepoint id
        val colliding = candidates + DidomiEntityIds("d4", "s3")
        val r = resolveCustomConsentIds(listOf("s3"), colliding)
        assertEquals(setOf("d4"), r.didomiIds)
        assertTrue(r.unknown.isEmpty())
    }

    @Test
    fun `ids matching nothing are unknown, once`() {
        val r = resolveCustomConsentIds(listOf("s1", "nope", "nope", "d9"), candidates)
        assertEquals(setOf("d1"), r.didomiIds)
        assertEquals(listOf("nope", "d9"), r.unknown)
    }
}
