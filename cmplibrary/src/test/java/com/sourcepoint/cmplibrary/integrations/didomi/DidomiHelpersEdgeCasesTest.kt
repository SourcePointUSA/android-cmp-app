package com.sourcepoint.cmplibrary.integrations.didomi

import com.sourcepoint.cmplibrary.exception.NoInternetConnectionException
import com.sourcepoint.cmplibrary.exception.RenderingAppException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ErrorForEdgeCasesTest {
    @Test
    fun `an empty message is kept as it is`() {
        assertEquals("", errorFor("", offline = false).description)
        assertEquals("", errorFor("", offline = true).cause?.message)
    }

    @Test
    fun `the offline error is not a rendering app error and the online one is not a connectivity error`() {
        assertFalse(errorFor("m", offline = true) is RenderingAppException)
        assertFalse(errorFor("m", offline = false) is NoInternetConnectionException)
    }
}

class ResolveCustomConsentIdsEdgeCasesTest {
    private val candidates = listOf(DidomiEntityIds("d1", "s1"), DidomiEntityIds("d2", null))

    @Test
    fun `no ids resolve to nothing`() {
        val r = resolveCustomConsentIds(emptyList(), candidates)
        assertTrue(r.didomiIds.isEmpty())
        assertTrue(r.unknown.isEmpty())
    }

    @Test
    fun `without candidates every id is unknown`() {
        val r = resolveCustomConsentIds(listOf("a", "b"), emptyList())
        assertTrue(r.didomiIds.isEmpty())
        assertEquals(listOf("a", "b"), r.unknown)
    }

    @Test
    fun `the Sourcepoint id and the Didomi id of one entity resolve to it once`() {
        val r = resolveCustomConsentIds(listOf("s1", "d1", "s1"), candidates)
        assertEquals(setOf("d1"), r.didomiIds)
        assertTrue(r.unknown.isEmpty())
    }

    @Test
    fun `an entity without a Sourcepoint id can't be reached by an empty id`() {
        val r = resolveCustomConsentIds(listOf(""), candidates)
        assertTrue(r.didomiIds.isEmpty())
        assertEquals(listOf(""), r.unknown)
    }

    @Test
    fun `ids are matched exactly`() {
        val r = resolveCustomConsentIds(listOf("S1", " s1", "D1"), candidates)
        assertTrue(r.didomiIds.isEmpty())
        assertEquals(listOf("S1", " s1", "D1"), r.unknown)
    }

    @Test
    fun `known and unknown ids can be mixed and the unknown ones keep their order`() {
        val r = resolveCustomConsentIds(listOf("z", "s1", "y", "d2", "z"), candidates)
        assertEquals(setOf("d1", "d2"), r.didomiIds)
        assertEquals(listOf("z", "y"), r.unknown)
    }

    @Test
    fun `when two entities share a Sourcepoint id the last one wins`() {
        val dup = listOf(DidomiEntityIds("d1", "s"), DidomiEntityIds("d2", "s"))
        assertEquals(setOf("d2"), resolveCustomConsentIds(listOf("s"), dup).didomiIds)
    }
}

class LanguageUpdateGateEdgeCasesTest {
    @Test
    fun `a new gate is not pending`() {
        assertFalse(LanguageUpdateGate().isPending)
    }

    @Test
    fun `the request runs exactly once, also when it throws`() {
        val gate = LanguageUpdateGate()
        var calls = 0
        gate.begin { calls++ }
        gate.begin { calls++; error("x") }
        assertEquals(2, calls)
    }

    @Test
    fun `a request that throws clears a pending change`() {
        val gate = LanguageUpdateGate()
        gate.begin { }
        assertTrue(gate.isPending)
        assertFalse(gate.begin { error("not ready") })
        assertFalse(gate.isPending)
        assertFalse(gate.end())
    }

    @Test
    fun `the gate can be used again after it ended`() {
        val gate = LanguageUpdateGate()
        gate.begin { }
        assertTrue(gate.end())
        assertTrue(gate.begin { })
        assertTrue(gate.end())
    }
}
