package br.com.wdc.framework.api

import br.com.wdc.framework.commons.serialization.ExtensibleObjectInput
import br.com.wdc.framework.commons.serialization.SerializationToken

/**
 * The fields of one JSON object, read whole, for the codecs of the actions' structures (the ones a [JsonRecord] has
 * generated, and the ones written by hand): a number, a flag or an object missing or `null` is required, and a field
 * of another kind than the structure says must be of that kind; either is [Api.Error.INVALID_INPUT], named by [what].
 * A field the structure does not know is skipped. The fields that hold objects or arrays are read by the codec
 * [nested] gives for their name.
 */
class CodecFields(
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

    fun longOrNull(name: String): Long? = if (values[name] == null) null else long(name)

    fun int(name: String): Int {
        val value = long(name)
        if (value !in Int.MIN_VALUE..Int.MAX_VALUE) throw missing(name, "a whole number that fits 32 bits")
        return value.toInt()
    }

    fun intOrNull(name: String): Int? = if (values[name] == null) null else int(name)

    fun double(name: String): Double = (present(name) as? Number)?.toDouble() ?: throw missing(name, "a number")

    fun doubleOrNull(name: String): Double? = if (values[name] == null) null else double(name)

    fun boolean(name: String): Boolean = present(name) as? Boolean ?: throw missing(name, "true or false")

    fun booleanOrNull(name: String): Boolean? = if (values[name] == null) null else boolean(name)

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

    fun bytesOrNull(name: String): ByteArray? = if (values[name] == null) null else bytes(name)

    /** What the codec of [name] read; missing or `null`, the field is required ([Codecs.required]'s words). */
    @Suppress("UNCHECKED_CAST")
    fun <T : Any> nested(name: String): T = present(name) as T

    /** What the codec of [name] read, or `null` when it is missing or `null`. */
    @Suppress("UNCHECKED_CAST")
    fun <T : Any> nestedOrNull(name: String): T? = values[name] as T?

    /** The list the codec of [name] read; missing or `null`, an empty list. */
    @Suppress("UNCHECKED_CAST")
    fun <T> list(name: String): List<T> = values[name] as List<T>? ?: emptyList()

    /** The value of [name]; absent or `null`, the field is required ([Codecs.required]'s words). */
    private fun present(name: String): Any =
        values[name] ?: throw ApiException(Api.Error.INVALID_INPUT, "The field '$name' of $what is required")

    private fun missing(name: String, kind: String) =
        ApiException(Api.Error.INVALID_INPUT, "The field '$name' of $what must be $kind")
}
