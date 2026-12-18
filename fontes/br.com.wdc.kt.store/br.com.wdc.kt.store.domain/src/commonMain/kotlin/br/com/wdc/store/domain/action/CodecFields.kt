package br.com.wdc.store.domain.action

import br.com.wdc.framework.commons.serialization.ExtensibleObjectInput
import br.com.wdc.framework.commons.serialization.SerializationToken
import br.com.wdc.framework.domain.action.ActionCodec
import br.com.wdc.framework.domain.exception.InvalidRequestException

/**
 * The fields of one JSON object, read whole, for the codecs of the actions' types: a field missing, or of another kind
 * than the type says, is the request's fault ([InvalidRequestException]), named by [what]. A field the type does not
 * know is skipped. The fields that hold objects or arrays are read by the codec [nested] gives for their name.
 */
internal class CodecFields(
    input: ExtensibleObjectInput,
    private val what: String,
    nested: Map<String, ActionCodec<*>> = emptyMap(),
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
        val number = values[name] as? Number ?: throw missing(name, "a whole number")
        val value = number.toLong()
        if (value.toDouble() != number.toDouble()) throw missing(name, "a whole number")
        return value
    }

    fun int(name: String): Int {
        val value = long(name)
        if (value !in Int.MIN_VALUE..Int.MAX_VALUE) throw missing(name, "a whole number that fits 32 bits")
        return value.toInt()
    }

    fun double(name: String): Double = (values[name] as? Number)?.toDouble() ?: throw missing(name, "a number")

    fun string(name: String): String = values[name] as? String ?: throw missing(name, "a text")

    fun stringOrNull(name: String): String? {
        val value = values[name] ?: return null
        return value as? String ?: throw missing(name, "a text")
    }

    @Suppress("UNCHECKED_CAST")
    fun <T> nested(name: String): T {
        if (name !in values) throw missing(name, "present")
        return values[name] as T
    }

    private fun missing(name: String, kind: String) =
        InvalidRequestException("The field '$name' of $what must be $kind")
}
