package br.com.wdc.store.api

import br.com.wdc.framework.api.Api
import br.com.wdc.framework.api.ApiException
import br.com.wdc.framework.api.Codecs
import br.com.wdc.framework.api.JsonCodec
import br.com.wdc.framework.commons.serialization.ExtensibleObjectInput
import br.com.wdc.framework.commons.serialization.SerializationToken

/**
 * The fields of one JSON object, read whole, for the codecs of the actions' structures: a whole number missing or
 * `null` is required, and a field of another kind than the structure says must be of that kind; either is
 * [Api.Error.INVALID_INPUT], named by [what]. A field the structure does not know is
 * skipped. The fields that hold objects or arrays are read by the codec [nested] gives for their name.
 */
internal class CodecFields(
    input: ExtensibleObjectInput,
    private val what: String,
    nested: Map<String, JsonCodec<*>> = emptyMap(),
) {
    private val values = HashMap<String, Any?>()

    init {
        input.beginObject()
        while (input.hasNext()) {
            val name = input.nextName()
            val codec = nested[name]
            values[name] = when {
                codec != null -> codec.read(input)
                else -> when (input.peek()) {
                    SerializationToken.STRING -> input.nextString()
                    SerializationToken.NUMBER -> input.nextNumber()
                    SerializationToken.BOOLEAN -> input.nextBoolean()
                    SerializationToken.NULL -> input.nextNull<Any>()
                    else -> {
                        input.skipValue()
                        continue
                    }
                }
            }
        }
        input.endObject()
    }

    fun long(name: String): Long {
        val number = present(name) as? Number ?: throw missing(name, "a whole number")
        val value = number.toLong()
        if (value.toDouble() != number.toDouble()) throw missing(name, "a whole number")
        return value
    }

    fun int(name: String): Int {
        val value = long(name)
        if (value !in Int.MIN_VALUE..Int.MAX_VALUE) throw missing(name, "a whole number that fits 32 bits")
        return value.toInt()
    }

    fun double(name: String): Double = (present(name) as? Number)?.toDouble() ?: throw missing(name, "a number")

    fun string(name: String): String = values[name] as? String ?: throw missing(name, "a text")

    /** The text of [name], which must be there and not blank ([Codecs.required]); of another kind, it is refused so. */
    fun requiredString(name: String): String = Codecs.required(stringOrNull(name), name, what)

    fun stringOrNull(name: String): String? {
        val value = values[name] ?: return null
        return value as? String ?: throw missing(name, "a text")
    }

    /** The bytes of [name], written as Base64 text; absent, or of another kind, it is refused so. */
    fun bytes(name: String): ByteArray = try {
        kotlin.io.encoding.Base64.decode(string(name))
    } catch (_: IllegalArgumentException) {
        throw missing(name, "Base64")
    }

    @Suppress("UNCHECKED_CAST")
    fun <T> nested(name: String): T {
        if (name !in values) throw missing(name, "present")
        return values[name] as T
    }

    /** The value of [name]; absent or `null`, the field is required ([Codecs.required]'s words). */
    private fun present(name: String): Any =
        values[name] ?: throw ApiException(Api.Error.INVALID_INPUT, "The field '$name' of $what is required")

    private fun missing(name: String, kind: String) =
        ApiException(Api.Error.INVALID_INPUT, "The field '$name' of $what must be $kind")
}
