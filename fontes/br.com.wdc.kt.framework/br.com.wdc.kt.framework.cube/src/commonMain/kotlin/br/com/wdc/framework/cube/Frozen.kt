package br.com.wdc.framework.cube

/**
 * [value] as a scope field keeps it: a list, a set or a map is copied into a read-only one of the framework's own. On the
 * JVM, a Kotlin cast to a mutable type fails (`ClassCastException`), and a change through the Java interface throws
 * `UnsupportedOperationException`. Anything else as it is.
 */
@Suppress("UNCHECKED_CAST")
internal fun <T> frozen(value: T): T = when (value) {
    is FrozenList<*>, is FrozenSet<*>, is FrozenMap<*, *> -> value
    is List<*> -> FrozenList<Any?>(value.toTypedArray()) as T
    is Set<*> -> FrozenSet<Any?>(LinkedHashSet(value)) as T
    is Map<*, *> -> FrozenMap<Any?, Any?>(LinkedHashMap(value)) as T
    else -> value
}

private class FrozenList<E>(private val items: Array<Any?>) : AbstractList<E>(), RandomAccess {
    override val size: Int get() = items.size

    @Suppress("UNCHECKED_CAST")
    override fun get(index: Int): E = items[index] as E
}

private class FrozenSet<E>(private val items: Set<E>) : AbstractSet<E>() {
    override val size: Int get() = items.size
    override fun contains(element: E): Boolean = items.contains(element)
    override fun iterator(): Iterator<E> = items.iterator().let { inner -> object : Iterator<E> by inner {} }
}

private class FrozenMap<K, V>(private val items: Map<K, V>) : AbstractMap<K, V>() {
    override val entries: Set<Map.Entry<K, V>> = FrozenSet(items.entries.mapTo(LinkedHashSet()) { Entry(it.key, it.value) })
    override fun get(key: K): V? = items[key]
    override fun containsKey(key: K): Boolean = items.containsKey(key)

    private class Entry<K, V>(override val key: K, override val value: V) : Map.Entry<K, V> {
        override fun equals(other: Any?): Boolean = other is Map.Entry<*, *> && other.key == key && other.value == value
        override fun hashCode(): Int = key.hashCode() xor value.hashCode()
        override fun toString(): String = "$key=$value"
    }
}
