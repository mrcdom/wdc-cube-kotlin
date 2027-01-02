package br.com.wdc.framework.jooq

import kotlin.reflect.KClass
import org.jooq.tools.Convert

/** One result of an aggregate: the group keys and the measures, by name, in their declared order. */
class AggregateRow internal constructor(values: Map<String, Any?>) {

    /** The values by name. */
    val values: Map<String, Any?> = java.util.Collections.unmodifiableMap(LinkedHashMap(values))

    /**
     * The value of a group key or a measure; `null` for a null key, or a measure over no value.
     *
     * @throws IllegalArgumentException if the aggregate has no key or measure of that name
     */
    operator fun get(name: String): Any? {
        require(name in values) { "the aggregate has no key or measure named $name" }
        return values[name]
    }

    /** The value converted to the type (`Long::class`, `BigDecimal::class`, `String::class`, `LocalDate::class`…). */
    fun <V : Any> get(name: String, type: KClass<V>): V? = Convert.convert(get(name), type.javaObjectType)

    override fun equals(other: Any?): Boolean = other is AggregateRow && values == other.values

    override fun hashCode(): Int = values.hashCode()

    override fun toString(): String = values.toString()
}
