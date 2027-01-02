package br.com.wdc.framework.api

import br.com.wdc.framework.commons.serialization.ExtensibleObjectInput
import br.com.wdc.framework.commons.serialization.ExtensibleObjectOutput
import br.com.wdc.framework.commons.serialization.SerializationToken

/**
 * Writes and reads one value of an action, the same on every platform: the streaming API of `framework-commons`,
 * without reflection. A structure of an action is its own codec, through its companion object: generated from its
 * constructor when the class is a [JsonRecord], or written by hand when its wire cannot be said so ([ApiErrorBody]).
 */
interface JsonCodec<T> {

    /** Writes [value] as one JSON value (an object, usually). */
    fun write(out: ExtensibleObjectOutput, value: T)

    /** Reads one value from the current position. A name it does not know is skipped. */
    fun read(input: ExtensibleObjectInput): T
}

/** The codecs of the plain values, and the ones that make a codec of another. */
object Codecs {

    /**
     * No body: an action that answers nothing answers `204 No Content`, and its outcome holds only its timing. Never
     * written or read as JSON.
     */
    val VOID: JsonCodec<Unit> = object : JsonCodec<Unit> {
        override fun write(out: ExtensibleObjectOutput, value: Unit) = error("An answer without a body is not written")

        override fun read(input: ExtensibleObjectInput) = error("An answer without a body is not read")
    }

    /**
     * The body as bytes, not JSON (an image): answered as `application/octet-stream`, and asked for with that
     * `Accept`. Never written or read as JSON.
     */
    val BYTES: JsonCodec<ByteArray> = object : JsonCodec<ByteArray> {
        override fun write(out: ExtensibleObjectOutput, value: ByteArray) = error("Bytes are not written as JSON")

        override fun read(input: ExtensibleObjectInput) = error("Bytes are not read as JSON")
    }

    val STRING: JsonCodec<String> = object : JsonCodec<String> {
        override fun write(out: ExtensibleObjectOutput, value: String) {
            out.value(value)
        }

        override fun read(input: ExtensibleObjectInput): String = input.nextString()
    }

    val BOOLEAN: JsonCodec<Boolean> = object : JsonCodec<Boolean> {
        override fun write(out: ExtensibleObjectOutput, value: Boolean) {
            out.value(value)
        }

        override fun read(input: ExtensibleObjectInput): Boolean = input.nextBoolean()
    }

    val INT: JsonCodec<Int> = object : JsonCodec<Int> {
        override fun write(out: ExtensibleObjectOutput, value: Int) {
            out.value(value)
        }

        override fun read(input: ExtensibleObjectInput): Int = input.nextInt()
    }

    val LONG: JsonCodec<Long> = object : JsonCodec<Long> {
        override fun write(out: ExtensibleObjectOutput, value: Long) {
            out.value(value)
        }

        override fun read(input: ExtensibleObjectInput): Long = input.nextLong()
    }

    val DOUBLE: JsonCodec<Double> = object : JsonCodec<Double> {
        override fun write(out: ExtensibleObjectOutput, value: Double) {
            out.value(value)
        }

        override fun read(input: ExtensibleObjectInput): Double = input.nextDouble()
    }

    /** `null`, or the value. */
    fun <T : Any> nullable(codec: JsonCodec<T>): JsonCodec<T?> = Nullable(codec)

    /** A JSON array of values. */
    fun <T> listOf(codec: JsonCodec<T>): JsonCodec<List<T>> = object : JsonCodec<List<T>> {
        override fun write(out: ExtensibleObjectOutput, value: List<T>) {
            out.beginArray()
            value.forEach { codec.write(out, it) }
            out.endArray()
        }

        override fun read(input: ExtensibleObjectInput): List<T> {
            val list = ArrayList<T>()
            input.beginArray()
            while (input.hasNext()) list.add(codec.read(input))
            input.endArray()
            return list
        }
    }

    /**
     * A JSON array of values, as a field [name] of [what] holds it: `null` reads and writes as `null`, and a `null`
     * item is the field missing ([Api.Error.INVALID_INPUT], "The field '[name]' of [what] is required"). The lists of
     * a [JsonRecord] are read and written by it.
     */
    fun <T : Any> listOf(codec: JsonCodec<T>, name: String, what: String): JsonCodec<List<T>?> = object : JsonCodec<List<T>?> {
        override fun write(out: ExtensibleObjectOutput, value: List<T>?) {
            if (value == null) {
                out.nullValue()
                return
            }
            out.beginArray()
            value.forEach { codec.write(out, it) }
            out.endArray()
        }

        override fun read(input: ExtensibleObjectInput): List<T>? {
            if (isNull(input)) return null
            val list = ArrayList<T>()
            input.beginArray()
            while (input.hasNext()) {
                if (isNull(input)) required(null, name, what)
                list.add(codec.read(input))
            }
            input.endArray()
            return list
        }
    }

    /**
     * An enum, by its name. [valueOf] fails on a name it does not know, and so does the codec: a value that is not
     * nullable has none to read it as. A field that is reads it as `null` ([knownOrNull]).
     */
    fun <E : Enum<E>> enumOf(valueOf: (String) -> E): JsonCodec<E> = EnumCodec(valueOf)

    private class EnumCodec<E : Enum<E>>(private val valueOf: (String) -> E) : JsonCodec<E> {
        override fun write(out: ExtensibleObjectOutput, value: E) {
            out.value(value.name)
        }

        override fun read(input: ExtensibleObjectInput): E = valueOf(input.nextString())

        fun readKnown(input: ExtensibleObjectInput): E? {
            val name = input.nextString()
            return try {
                valueOf(name)
            } catch (_: IllegalArgumentException) {
                null
            }
        }
    }

    /**
     * [nullable], except that an enum's name this side does not know ([enumOf]) reads as `null` too: a newer server may
     * answer with an item an older client does not have. The nullable fields of a [JsonRecord] are read by it. A codec that only
     * delegates to [enumOf] (an enum's own companion) is not seen as one.
     */
    fun <T : Any> knownOrNull(codec: JsonCodec<T>): JsonCodec<T?> {
        if (codec !is EnumCodec<*>) return nullable(codec)
        return object : JsonCodec<T?> by nullable(codec) {
            @Suppress("UNCHECKED_CAST") // the codec of T reads its own values
            override fun read(input: ExtensibleObjectInput): T? = if (isNull(input)) null else codec.readKnown(input) as T?
        }
    }

    /**
     * [value], which a request must have: a field missing, `null` or a blank text is [Api.Error.INVALID_INPUT],
     * "The field '[name]' of [what] is required". A codec checks it both when it writes and when it reads.
     */
    fun required(value: String?, name: String, what: String): String =
        value?.takeIf { it.isNotBlank() }
            ?: throw ApiException(Api.Error.INVALID_INPUT, "The field '$name' of $what is required")

    /** Whether the next value is `null`, consuming it if it is. */
    fun isNull(input: ExtensibleObjectInput): Boolean {
        if (input.peek() != SerializationToken.NULL) return false
        input.nextNull<Any>()
        return true
    }

    internal class Nullable<T : Any>(val codec: JsonCodec<T>) : JsonCodec<T?> {
        override fun write(out: ExtensibleObjectOutput, value: T?) {
            if (value == null) out.nullValue() else codec.write(out, value)
        }

        override fun read(input: ExtensibleObjectInput): T? = if (isNull(input)) null else codec.read(input)
    }
}
