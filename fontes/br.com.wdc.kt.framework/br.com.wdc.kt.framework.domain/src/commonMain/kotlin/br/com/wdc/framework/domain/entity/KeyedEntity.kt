package br.com.wdc.framework.domain.entity

/**
 * An entity known by its [key]: two instances of one class with the same key are equal, whatever else they hold.
 *
 * ```kotlin
 * class Product : KeyedEntity() {
 *     var id: Long? = null
 *     var name: String? = null
 *
 *     override val key get() = id
 * }
 * ```
 *
 * So a relation read twice, with the same entities in the same order, is no change of it. What an entity holds is
 * compared field by field, or by values of its own: equality says nothing of it. So:
 * - a list of entities the owner edits with itself (an order's items) is compared by their values, not as it is;
 * - a presenter keeps no entity in a field of its scope or in its state, where a value equal to the one there is no
 *   change: the same entity, read again with a new name, would be ignored.
 *
 * An entity without a key (a new one, one read by a projection that leaves the key out) is equal only to itself.
 *
 * The hash is one for the whole class, so an entity put in a set before its insert is still found after it, when it has
 * a key. Many entities in a set, or as the keys of a map, are therefore slow to find: the map's key is better their id.
 */
abstract class KeyedEntity {

    /**
     * What identifies the entity: its id, or a value with an `equals` of its own (a data class) for a key of more than
     * one field. `null` while it has none, and while a field of it is missing.
     */
    abstract val key: Any?

    final override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is KeyedEntity || other::class != this::class) return false
        val key = key
        return key != null && key == other.key
    }

    final override fun hashCode(): Int = this::class.hashCode()
}
