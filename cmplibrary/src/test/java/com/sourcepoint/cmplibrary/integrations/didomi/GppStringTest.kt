package com.sourcepoint.cmplibrary.integrations.didomi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GppStringTest {

    @Test
    fun `single section header`() {
        val gpp = GppString.parse("DBABMA~CPXxRfAPXxRfAAfKABENB-CgAAAAAAAAAAYgAAAAAAAA")
        assertEquals(listOf(2), gpp?.sectionIds)
        assertEquals("CPXxRfAPXxRfAAfKABENB-CgAAAAAAAAAAYgAAAAAAAA", gpp?.sections?.first()?.value)
    }

    @Test
    fun `two sections header`() {
        val gpp = GppString.parse("DBACNYA~CPXxRfAPXxRfAAfKABENB-CgAAAAAAAAAAYgAAAAAAAA~1YNN")
        assertEquals(listOf(2, 6), gpp?.sectionIds)
        assertEquals("1YNN", gpp?.sections?.last()?.value)
    }

    @Test
    fun `usnat header`() {
        assertEquals(listOf(7), GppString.parse("DBABL~BVQqAAAAAgA.QA")?.sectionIds)
    }

    @Test
    fun `invalid strings return null`() {
        assertNull(GppString.parse(""))
        assertNull(GppString.parse("garbage"))
        assertNull(GppString.parse("DBABMA")) // no sections
        assertNull(GppString.parse("DBACNYA~onlyOne")) // ids count does not match
    }

    // Header encoder written from the IAB GPP spec (Fibonacci-coded ids, optional ranges), independent of the parser
    private sealed class Entry {
        data class Id(val id: Int) : Entry()
        data class Range(val start: Int, val end: Int) : Entry()
    }

    private fun fib(n: Int): String {
        val f = mutableListOf(1, 2)
        while (f.last() + f[f.size - 2] <= n) f.add(f.last() + f[f.size - 2])
        while (f.last() > n) f.removeAt(f.size - 1)
        var rest = n
        val bits = CharArray(f.size) { '0' }
        for (i in f.indices.reversed()) if (f[i] <= rest) { bits[i] = '1'; rest -= f[i] }
        return String(bits) + "1"
    }

    private fun header(entries: List<Entry>): String {
        val sb = StringBuilder()
        sb.append(Integer.toBinaryString(3).padStart(6, '0')).append(Integer.toBinaryString(1).padStart(6, '0'))
        sb.append(Integer.toBinaryString(entries.size).padStart(12, '0'))
        var last = 0
        for (e in entries) when (e) {
            is Entry.Id -> { sb.append('0').append(fib(e.id - last)); last = e.id }
            is Entry.Range -> { sb.append('1').append(fib(e.start - last)).append(fib(e.end - e.start)); last = e.end }
        }
        while (sb.length % 6 != 0) sb.append('0')
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
        return sb.chunked(6).joinToString("") { alphabet[it.toString().toInt(2)].toString() }
    }

    @Test
    fun `range encoded header`() {
        val gpp = GppString.parse(header(listOf(Entry.Id(2), Entry.Range(6, 8))) + "~a~b~c~d")
        assertEquals(listOf(2, 6, 7, 8), gpp?.sectionIds)
        assertEquals(listOf("a", "b", "c", "d"), gpp?.sections?.map { it.value })
    }

    @Test
    fun `header mixing sections 2, 6 and 7`() {
        val gpp = GppString.parse(header(listOf(Entry.Id(2), Entry.Id(6), Entry.Id(7))) + "~tcf~usp~usnat")
        assertEquals(listOf(2, 6, 7), gpp?.sectionIds)
        assertEquals("usnat", gpp?.sections?.last()?.value)
    }

    @Test
    fun `truncated header returns null`() {
        val h = header(listOf(Entry.Id(2), Entry.Id(6), Entry.Id(7)))
        assertNull(GppString.parse(h.take(3) + "~a~b~c"))
    }

    @Test
    fun `fibonacci overflow returns null`() {
        // 6 bits type 3, 6 bits version, 12 bits count 1, then entry: id flag 0 and a run of zeros without terminator
        val bits = "000011" + "000001" + "000000000001" + "0" + "0".repeat(30)
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
        val h = bits.chunked(6).joinToString("") { alphabet[it.padEnd(6, '0').toInt(2)].toString() }
        assertNull(GppString.parse("$h~a"))
    }
}
