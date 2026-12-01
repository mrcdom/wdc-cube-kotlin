package br.com.wdc.store.test.hostile

import io.kotest.property.Arb
import io.kotest.property.arbitrary.arbitrary
import io.kotest.property.arbitrary.choice
import io.kotest.property.arbitrary.choose
import io.kotest.property.arbitrary.constant
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.map
import io.kotest.property.arbitrary.orNull

/**
 * Generators of request bodies no client of this project sends: JSON whose shape is close to a real request (the field
 * names are the API's) with values of any type, criteria with operators and values out of place, deep nesting, and
 * text that is not JSON at all.
 */
internal object HostileJson {

    /** How many cases each property runs: `-PpropertyTries=…` to dig deeper. */
    val TRIES: Int = System.getProperty("store.test.property.tries")?.toIntOrNull() ?: 100

    /** Field names the API reads somewhere, so the body reaches the code past the first unknown key. */
    val NAMES = listOf(
        "id", "name", "price", "description", "image", "userName", "password", "roles", "buyDate", "user", "items",
        "amount", "product", "purchase", "productId", "purchaseId", "purchaseItemId", "userId", "projection", "entity",
        "criteria", "offset", "limit", "page", "pageSize", "orderBy", "or", "p", "o", "v", "nonce", "proof",
        "refreshToken", "txId", "parentTxId", "anyOf", "__proto__", "",
    )

    val OPERATORS = listOf(
        "EQ", "NE", "IN", "IS_NULL", "IS_NOT_NULL", "GT", "GE", "LT", "LE", "BETWEEN", "LIKE", "ILIKE", "CONTAINING",
        "STARTING_WITH", "eq", "XX", "",
    )

    /** Any UTF-16 code units, lone surrogates and controls included. */
    private fun anyChars(length: IntRange): Arb<String> =
        Arb.list(Arb.int(0..0xFFFF), length).map { units -> String(CharArray(units.size) { units[it].toChar() }) }

    val strings: Arb<String> = Arb.choice(
        anyChars(0..12),
        Arb.element(
            "", " ", "%", "_", "\\", "'", "\"", "\u0000", "\ud800", "\udc00x", "\ud83d\ude00", "NaN", "Infinity", "-0",
            "1e400", "9223372036854775808", "2026-13-45T25:61:61Z", "2026-03-10T12:00:00Z", "2026-03-10T12:00:00+99:00",
            "+10000-01-01T00:00:00Z", "ADMIN", "CUSTOMER", "OLDEST_FIRST", "AAAA", "not base64!", "' OR 1=1 --",
            "<script>", "../../etc/passwd",
        ),
        anyChars(10_000..10_000),
    )

    /** A JSON number as text: the edges of every numeric type the API reads. */
    val numbers: Arb<String> = Arb.choice(
        Arb.int(-5..5).map(Int::toString),
        Arb.element(
            "0", "-0", "1.5", "-1", "2147483647", "2147483648", "-2147483649", "9223372036854775807",
            "9223372036854775808", "-9223372036854775809", "1e308", "1e309", "-1e309", "4.9e-324", "1e-400",
            "123456789012345678901234567890", "0.000001", "1E2", "1e+2", "1e20",
        ),
    )

    private val scalars: Arb<String> =
        Arb.choice(Arb.constant("null"), Arb.element("true", "false"), numbers, strings.map(::quote))

    fun values(depth: Int): Arb<String> {
        if (depth <= 0) return scalars
        return Arb.choose(
            5 to scalars,
            2 to objects(depth - 1),
            1 to Arb.list(values(depth - 1), 0..4).map { it.joinToString(",", "[", "]") },
            2 to criterion(depth - 1),
        )
    }

    fun objects(depth: Int): Arb<String> {
        val entry = arbitrary { quote(Arb.element(NAMES).bind()) + ":" + values(depth).bind() }
        return Arb.list(entry, 0..6).map { it.joinToString(",", "{", "}") }
    }

    /** A criterion as the codecs read it, with its operator and values out of place. */
    fun criterion(depth: Int): Arb<String> {
        val predicate = arbitrary {
            val o = Arb.element(OPERATORS).map(::quote).orNull(0.1).bind()
            val v = Arb.list(values(maxOf(0, depth - 1)), 0..3).orNull(0.3).bind()
            "{" + (if (o == null) "" else "\"o\":$o") +
                (if (v == null) "" else (if (o == null) "" else ",") + "\"v\":[" + v.joinToString(",") + "]") + "}"
        }
        return arbitrary {
            val p = Arb.list(predicate, 0..3).bind()
            val or = Arb.element("", ",\"or\":true", ",\"or\":\"yes\"").bind()
            "{\"p\":[" + p.joinToString(",") + "]" + or + "}"
        }
    }

    /** Text that is not one JSON value. */
    val notJson: Arb<String> = Arb.choice(
        Arb.element(
            "", " ", "{", "}", "[", "{\"id\":", "{\"id\":1,}", "{'id':1}", "{\"id\":01}", "{\"id\":1}{\"id\":2}", "nul",
            "tru", "\"\\u12\"", "\"\\ud800\"", "\"\\x41\"", "{\"a\":\"\n\"}", "\u0000", "\ufeff{}", "[1,2", "{\"id\" 1}",
        ),
        Arb.int(1..20).map { "{\"p\":".repeat(it) },
        Arb.int(100..50_000).map { "[".repeat(it) + "]".repeat(it) },
        Arb.int(100..50_000).map { "{\"projection\":".repeat(it) + "{}" + "}".repeat(it) },
    )

    val bodies: Arb<String> = Arb.choose(6 to objects(3), 2 to notJson, 1 to values(2))

    fun quote(s: String): String {
        val b = StringBuilder("\"")
        for (c in s) {
            when {
                c == '"' -> b.append("\\\"")
                c == '\\' -> b.append("\\\\")
                c.code < 0x20 || c.isSurrogate() -> b.append("\\u%04x".format(c.code))
                else -> b.append(c)
            }
        }
        return b.append('"').toString()
    }
}
