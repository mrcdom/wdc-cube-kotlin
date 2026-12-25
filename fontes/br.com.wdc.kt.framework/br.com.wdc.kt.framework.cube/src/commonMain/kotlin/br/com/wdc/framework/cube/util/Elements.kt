package br.com.wdc.framework.cube.util

/**
 * The elements of a value that holds several: a list, any other [Iterable], or any array, the primitive ones
 * included. `null` for a value that holds one, so that a parameter set as an array reads like one set as a list.
 */
internal fun elementsOf(value: Any?): List<Any?>? = when (value) {
    is List<*> -> value
    is Iterable<*> -> value.toList()
    is Array<*> -> value.asList()
    is IntArray -> value.asList()
    is LongArray -> value.asList()
    is DoubleArray -> value.asList()
    is FloatArray -> value.asList()
    is ShortArray -> value.asList()
    is ByteArray -> value.asList()
    is CharArray -> value.asList()
    is BooleanArray -> value.asList()
    else -> null
}
