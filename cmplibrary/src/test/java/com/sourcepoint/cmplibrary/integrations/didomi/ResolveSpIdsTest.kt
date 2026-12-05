package com.sourcepoint.cmplibrary.integrations.didomi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ResolveSpIdsTest {
    private val candidates = listOf(DidomiEntityIds("d1", "s1"), DidomiEntityIds("d2", null), DidomiEntityIds("s3", "x"))

    @Test
    fun `maps through the Sourcepoint id`() {
        val r = resolveSpIds(listOf("s1"), candidates)
        assertEquals(setOf("d1"), r.didomiIds)
        assertTrue(r.unknown.isEmpty())
    }

    @Test
    fun `Didomi ids and entities without Sourcepoint id are unknown`() {
        val r = resolveSpIds(listOf("d1", "d2", "s3", "s3"), candidates)
        assertTrue(r.didomiIds.isEmpty())
        assertEquals(listOf("d1", "d2", "s3"), r.unknown)
    }
}
