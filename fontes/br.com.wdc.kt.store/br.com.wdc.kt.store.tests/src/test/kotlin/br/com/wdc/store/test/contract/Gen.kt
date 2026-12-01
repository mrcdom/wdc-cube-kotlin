package br.com.wdc.store.test.contract

import io.kotest.property.Arb
import io.kotest.property.arbitrary.Codepoint
import io.kotest.property.arbitrary.choose
import io.kotest.property.arbitrary.constant
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.long
import io.kotest.property.arbitrary.map
import io.kotest.property.arbitrary.of
import io.kotest.property.arbitrary.string

/** Generators and labels every entity's contract properties share. */
internal object Gen {

    /** How many sequences each property runs: `-Dstore.test.property.tries=…` to dig deeper. */
    val TRIES: Int = System.getProperty("store.test.property.tries")?.toIntOrNull() ?: 100

    /** A reference to a row: a known one by position, or one that does not exist. */
    data class Ref(val index: Int) {
        fun resolve(ids: List<Long>): Long? {
            if (index < 0) {
                return when (-index) {
                    1 -> Long.MAX_VALUE
                    2 -> 0L
                    3 -> -1L
                    else -> null
                }
            }
            return if (ids.isEmpty()) Long.MAX_VALUE else ids[index % ids.size]
        }

        override fun toString(): String = if (index < 0) "missing${-index}" else "#$index"
    }

    val refs: Arb<Ref> = Arb.choose(
        8 to Arb.int(0..20).map(::Ref),
        2 to Arb.int(-4..-1).map(::Ref),
    )

    /**
     * An id by the order it appeared in (a sequence may skip numbers, as a failed insert spends one on one side and
     * not on the other); one that never appeared shows as it is.
     */
    fun label(id: Long?, ids: List<Long>): String {
        val i = if (id == null) -1 else ids.indexOf(id)
        return if (i >= 0) "#$i" else id.toString()
    }

    private fun chars(vararg ranges: CharRange, extra: String = ""): Arb<Codepoint> {
        val all = ranges.flatMap { it.toList() } + extra.toList()
        return Arb.of(all.map { Codepoint(it.code) })
    }

    val texts: Arb<String?> = Arb.choose(
        6 to Arb.string(0..12, chars('a'..'z', 'A'..'Z', extra = " %_\\'\"")),
        2 to Arb.string(0..8, chars('À'..'ÿ', extra = "中文çã")),
        1 to Arb.element("😀", "café ☕", "a🍕b"),
        1 to Arb.element("\n", "\t", "line1\r\nline2", "\u0000", "a\u0000b"),
        1 to Arb.element("\ud800", "x\udc00"),
        // longer than a VARCHAR(255) holds
        1 to Arb.element("x".repeat(256), "é".repeat(300)),
        1 to Arb.constant(null),
    )

    val prices: Arb<Double?> = Arb.choose(
        6 to Arb.long(0L..10_000_000L).map { it / 100.0 },
        3 to Arb.element(
            0.0, -0.0, -1.0, 0.005, 0.015, 1.005, 2.675, 1e-9, 123456789012345.67, 99999999999999999.99, 1e20,
            Double.MAX_VALUE, Double.MIN_VALUE, Double.NaN, Double.POSITIVE_INFINITY,
        ),
        1 to Arb.constant(null),
    )

    val offsets: Arb<Int> = Arb.choose(8 to Arb.int(0..5), 1 to Arb.element(-1, Int.MAX_VALUE))

    val limits: Arb<Int> = Arb.choose(8 to Arb.int(0..5), 1 to Arb.element(-1, 1000, 1001, Int.MAX_VALUE))

    inline fun <reified E : Enum<E>> orderOrNone(): Arb<E?> =
        Arb.choose(4 to Arb.element(enumValues<E>().toList()), 1 to Arb.constant(null))
}
