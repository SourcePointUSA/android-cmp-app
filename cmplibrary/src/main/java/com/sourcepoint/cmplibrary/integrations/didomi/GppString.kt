package com.sourcepoint.cmplibrary.integrations.didomi

/**
 * Minimal parser of the IAB GPP string: just the header (section ids) and the raw section values.
 * Didomi Android has no public parser, so this is a port of the iOS one.
 */
internal class GppString private constructor(
    val sections: List<Section>,
) {
    data class Section(val id: Int, val value: String)

    val sectionIds: List<Int> get() = sections.map { it.id }

    companion object {
        private const val HEADER_TYPE = 3
        private val FIBONACCI = longArrayOf(1, 2, 3, 5, 8, 13, 21, 34, 55, 89, 144, 233, 377, 610, 987, 1597, 2584, 4181)

        fun parse(gpp: String): GppString? {
            val parts = gpp.split("~")
            if (parts.size < 2) return null
            val bits = decodeBase64Url(parts[0]) ?: return null
            val reader = BitReader(bits)
            return runCatching {
                if (reader.int(6) != HEADER_TYPE) return null
                reader.int(6) // version
                val count = reader.int(12)
                val ids = mutableListOf<Int>()
                var last = 0
                repeat(count) {
                    if (reader.bit()) {
                        val start = last + reader.fibonacci()
                        val end = start + reader.fibonacci()
                        for (id in start..end) ids.add(id)
                        last = end
                    } else {
                        last += reader.fibonacci()
                        ids.add(last)
                    }
                }
                if (ids.size != parts.size - 1) return null
                GppString(ids.mapIndexed { i, id -> Section(id, parts[i + 1]) })
            }.getOrNull()
        }

        private fun decodeBase64Url(input: String): List<Boolean>? {
            val bits = ArrayList<Boolean>(input.length * 6)
            for (c in input) {
                val v = when (c) {
                    in 'A'..'Z' -> c - 'A'
                    in 'a'..'z' -> c - 'a' + 26
                    in '0'..'9' -> c - '0' + 52
                    '-', '+' -> 62
                    '_', '/' -> 63
                    '=' -> continue
                    else -> return null
                }
                for (shift in 5 downTo 0) bits.add((v shr shift) and 1 == 1)
            }
            return bits
        }
    }

    private class BitReader(private val bits: List<Boolean>) {
        private var pos = 0

        fun bit(): Boolean {
            if (pos >= bits.size) throw IllegalStateException("Out of bits")
            return bits[pos++]
        }

        fun int(n: Int): Int {
            var v = 0
            repeat(n) { v = (v shl 1) or (if (bit()) 1 else 0) }
            return v
        }

        /** Fibonacci coded: coefficients 1, 2, 3, 5, ... terminated by two consecutive 1 bits. */
        fun fibonacci(): Int {
            var sum = 0L
            var previous = false
            var i = 0
            while (true) {
                val b = bit()
                if (b && previous) return sum.toInt()
                if (b) sum += FIBONACCI[i]
                previous = b
                i++
                if (i >= FIBONACCI.size) throw IllegalStateException("Fibonacci value too large")
            }
        }
    }
}
