package br.com.wdc.framework.commons.lang

import com.ionspin.kotlin.bignum.decimal.BigDecimal
import com.ionspin.kotlin.bignum.integer.BigInteger
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.time.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.TransitionHandler
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime

object CoerceUtils {

    // :: String

    fun asString(v: Any?, defaultValue: String? = null): String? = when (v) {
        null -> defaultValue
        is String -> v
        else -> v.toString()
    }

    fun asTrimmedString(v: Any?, defaultValue: String? = null): String? = when (v) {
        null -> defaultValue?.trim()
        else -> v.toString().trim()
    }

    fun asLowerCaseString(v: Any?, defaultValue: String? = null): String? = when (v) {
        null -> defaultValue
        else -> v.toString().lowercase()
    }

    fun asUpperCaseString(v: Any?, defaultValue: String? = null): String? = when (v) {
        null -> defaultValue?.uppercase()
        else -> v.toString().uppercase()
    }

    // :: Boolean

    fun asBoolean(v: Any?, defaultValue: Boolean? = null): Boolean? = when (v) {
        null -> defaultValue
        is Boolean -> v
        is Number -> v.toInt() != 0
        is Char -> when (v) {
            's', 'S', 't', 'T' -> true
            'n', 'N', 'f', 'F' -> false
            else -> defaultValue
        }
        is String -> when {
            v.isEmpty() -> defaultValue
            v.length == 1 -> when (v[0]) {
                's', 'S', 't', 'T' -> true
                'n', 'N', 'f', 'F' -> false
                else -> defaultValue
            }
            v.equals("true", ignoreCase = true) || v.equals("sim", ignoreCase = true) -> true
            v.equals("false", ignoreCase = true) || v.equals("nao", ignoreCase = true) -> false
            else -> throw IllegalArgumentException(errorMessage(v))
        }
        else -> throw IllegalArgumentException(errorMessage(v))
    }

    /**
     * [v] as a whole number between [min] and [max], or a [NumberFormatException]: a number with a fraction, or out of
     * the range, is refused instead of being cut to fit (`4294967297` is not the `Int` 1, nor `2.9` the 2).
     */
    private fun whole(v: Number, min: Long, max: Long): Long {
        val value = when (v) {
            is Double, is Float -> {
                val d = v.toDouble()
                // 2^63 as a Double: the first value past Long
                if (d.isNaN() || d != kotlin.math.floor(d) || d < -9.223372036854775808E18 || d >= 9.223372036854775808E18) {
                    throw NumberFormatException(errorMessage(v))
                }
                d.toLong()
            }
            is Byte, is Short, is Int, is Long -> v.toLong()
            // another kind of number (a BigInteger, a BigDecimal): by its text
            else -> v.toString().toLongOrNull() ?: throw NumberFormatException(errorMessage(v))
        }
        if (value < min || value > max) throw NumberFormatException(errorMessage(v))
        return value
    }

    // :: Byte

    fun asByte(v: Any?, defaultValue: Byte? = null): Byte? = when (v) {
        null -> defaultValue
        // every number by its range: on JavaScript a number is a Double, and a whole one passes for an Int of any size
        is Number -> whole(v, Byte.MIN_VALUE.toLong(), Byte.MAX_VALUE.toLong()).toByte()
        is String -> if (v.isEmpty()) defaultValue else v.toByte()
        is Boolean -> if (v) 1 else 0
        else -> throw NumberFormatException(errorMessage(v))
    }

    // :: Short

    fun asShort(v: Any?, defaultValue: Short? = null): Short? = when (v) {
        null -> defaultValue
        is Number -> whole(v, Short.MIN_VALUE.toLong(), Short.MAX_VALUE.toLong()).toShort()
        is String -> if (v.isEmpty()) defaultValue else v.toShort()
        is Boolean -> if (v) 1 else 0
        else -> throw NumberFormatException(errorMessage(v))
    }

    // :: Integer

    fun asInteger(v: Any?, defaultValue: Int? = null): Int? = when (v) {
        null -> defaultValue
        is Number -> whole(v, Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt()
        is String -> if (v.isEmpty()) defaultValue else v.toInt()
        is Boolean -> if (v) 1 else 0
        else -> throw NumberFormatException(errorMessage(v))
    }

    // :: Character

    fun asCharacter(v: Any?, defaultValue: Char? = null): Char? = when (v) {
        null -> defaultValue
        is Char -> v
        is Number -> v.toInt().toChar()
        is String -> if (v.isEmpty()) defaultValue else v[0]
        is Boolean -> if (v) 'T' else 'F'
        else -> throw NumberFormatException(errorMessage(v))
    }

    // :: Long

    fun asLong(v: Any?, defaultValue: Long? = null): Long? = when (v) {
        null -> defaultValue
        is Long -> v
        is Number -> whole(v, Long.MIN_VALUE, Long.MAX_VALUE)
        is String -> if (v.isEmpty()) defaultValue else v.toLong()
        is Boolean -> if (v) 1L else 0L
        else -> throw NumberFormatException(errorMessage(v))
    }

    // :: BigInteger

    fun asBigInteger(v: Any?, defaultValue: BigInteger? = null): BigInteger? = when (v) {
        null -> defaultValue
        is BigInteger -> v
        is BigDecimal -> v.toBigInteger()
        is String -> if (v.isEmpty()) defaultValue else BigInteger.parseString(v)
        is Boolean -> if (v) BigInteger.ONE else BigInteger.ZERO
        else -> platformCoerceToBigInteger(v)
            ?: if (v is Number) BigInteger.fromLong(v.toLong())
            else throw NumberFormatException(errorMessage(v))
    }

    // :: Float

    fun asFloat(v: Any?, defaultValue: Float? = null): Float? = when (v) {
        null -> defaultValue
        is Float -> v
        is Number -> v.toFloat()
        is String -> if (v.isEmpty()) defaultValue else v.toFloat()
        is Boolean -> if (v) 1.0f else 0.0f
        else -> throw NumberFormatException(errorMessage(v))
    }

    // :: Double

    fun asDouble(v: Any?, defaultValue: Double? = null): Double? = when (v) {
        null -> defaultValue
        is Double -> v
        is Number -> v.toDouble()
        is String -> if (v.isEmpty()) defaultValue else v.toDouble()
        is Boolean -> if (v) 1.0 else 0.0
        else -> throw NumberFormatException(errorMessage(v))
    }

    // :: BigDecimal

    fun asBigDecimal(v: Any?, defaultValue: BigDecimal? = null): BigDecimal? = when (v) {
        null -> defaultValue
        is BigDecimal -> v
        is BigInteger -> BigDecimal.fromBigInteger(v)
        is Long -> BigDecimal.fromLong(v)
        is Short -> BigDecimal.fromLong(v.toLong())
        is Byte -> BigDecimal.fromLong(v.toLong())
        is String -> if (v.isEmpty()) defaultValue else BigDecimal.parseString(v)
        is Boolean -> if (v) BigDecimal.ONE else BigDecimal.ZERO
        else -> platformCoerceToBigDecimal(v)
            ?: if (v is Number) BigDecimal.fromDouble(v.toDouble())
            else throw NumberFormatException(errorMessage(v))
    }

    // :: LocalDate (kotlinx-datetime)

    fun asLocalDate(v: Any?, defaultValue: LocalDate? = null): LocalDate? = when (v) {
        null -> defaultValue
        is LocalDate -> v
        is LocalDateTime -> v.date
        is Instant -> v.toLocalDateTime(TimeZoneContext.System.currentTimeZone()).date
        is String -> if (v.isEmpty()) defaultValue else LocalDate.parse(v)
        else -> platformCoerceToLocalDate(v) ?: throw IllegalArgumentException(errorMessage(v))
    }

    // :: LocalDateTime (kotlinx-datetime)

    fun asLocalDateTime(v: Any?, defaultValue: LocalDateTime? = null): LocalDateTime? = when (v) {
        null -> defaultValue
        is LocalDateTime -> v
        is LocalDate -> LocalDateTime(v, LocalTime(0, 0))
        is Instant -> v.toLocalDateTime(TimeZoneContext.System.currentTimeZone())
        is String -> if (v.isEmpty()) defaultValue else LocalDateTime.parse(v)
        else -> platformCoerceToLocalDateTime(v) ?: throw IllegalArgumentException(errorMessage(v))
    }

    // :: Instant (kotlinx-datetime)

    fun asInstant(v: Any?, defaultValue: Instant? = null): Instant? = when (v) {
        null -> defaultValue
        is Instant -> v
        is LocalDateTime -> v.toInstant(TimeZoneContext.System.currentTimeZone(), TransitionHandler.USE_OFFSET_BEFORE)
        is LocalDate -> LocalDateTime(v, LocalTime(0, 0)).toInstant(TimeZoneContext.System.currentTimeZone(), TransitionHandler.USE_OFFSET_BEFORE)
        is String -> if (v.isEmpty()) defaultValue else Instant.parse(v)
        else -> platformCoerceToInstant(v) ?: throw IllegalArgumentException(errorMessage(v))
    }

    // :: ByteArray (Base64 - pure Kotlin)

    @OptIn(ExperimentalEncodingApi::class)
    fun asByteArray(v: Any?, defaultValue: ByteArray? = null): ByteArray? = when (v) {
        null -> defaultValue
        is ByteArray -> v
        is Byte -> byteArrayOf(v)
        is String -> if (v.isEmpty()) defaultValue else kotlin.io.encoding.Base64.decode(v)
        else -> throw IllegalArgumentException(errorMessage(v))
    }

    // :: Internal helpers

    private fun errorMessage(v: Any): String = "The value cannot be parsed to: '${v::class.simpleName}'"
}
