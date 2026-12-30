package br.com.wdc.framework.domain.criteria

/**
 * Contract shared by every `XxxCriteria`: exposes the filterable fields as a list.
 *
 * It exists so that translating the criteria into a condition is written **once**: the core walks the
 * provided fields, and what is left to each entity is saying which column matches each name.
 *
 * **Each field is set by its `withXxx`**, so a declaration reads as a list of fields, one condition a line:
 * `withXxx(value)` asks for equality, and `withXxx(condition)` hands the field's criterion to a lambda for any other
 * condition. Two conditions on one field are two calls, and they hold together (`AND`), as two requests on a
 * criterion do; `or()` inside one of them marks the whole field as disjunctive:
 * ```
 * class PurchaseCriteria : Criteria {
 *     val buyDate = ComparableCriterion<PurchaseCriteria, Instant>(this, "buyDate")
 *     fun withBuyDate(value: Instant?): PurchaseCriteria = if (value == null) this else buyDate.eq(value)
 *     fun withBuyDate(condition: (ComparableCriterion<PurchaseCriteria, Instant>) -> Unit): PurchaseCriteria =
 *         apply { condition(buyDate) }
 *     // ...
 * }
 *
 * PurchaseCriteria()
 *     .withUserId(userId)
 *     .withBuyDate { it.ge(start) }
 *     .withBuyDate { it.lt(end) }
 *     .withProductId { it.isIn(productIds) }
 * ```
 * The lambda takes the criterion as its parameter, not as its receiver: as a receiver, the criterion's own members
 * ([Criterion.name] among them) would shadow the properties of the class that builds the criteria, and
 * `withName { eq(name) }` in a class with a `name` would compare the field with its own name. `withXxx(null)` is the
 * value's overload, since a function type that is not nullable takes no `null`.
 */
interface Criteria {

    /**
     * The criteria fields, in declaration order — which is the order in which the conditions enter the `AND`.
     * Includes all of them, provided or not; tell them apart with [Criterion.isSet].
     */
    fun criterions(): List<Criterion<*, *>>

    /**
     * The alternative groups: the criteria matches when its own fields match **and** at least one group matches.
     *
     * The fields of a criteria always join with `AND`, and `or()` only joins the requests of a single field. A
     * disjunction across fields — "my purchases, or the ones of my store" — needs groups: each one is a criteria of
     * the same entity, with its fields in `AND`, and the groups join with `OR`. A group may have groups of its own. An
     * empty list means no alternative; a group with no field set matches every row.
     *
     * Only the filter fields of a group count: its projection and its ordering are ignored, since the query has one
     * of each, and they belong to the outer criteria.
     *
     * **The groups are for code on the server**, which builds them for a purpose of its own; no request of a client
     * carries them. A disjunction chosen by the client would be any tree of `OR`s over any columns; what a client
     * needs, a term searched in several columns, is a criteria field of its own, translated by the repository.
     *
     * The default is no groups: a criteria that supports them overrides it with its own type and offers a
     * `withAnyOf(...)`.
     */
    val anyOf: List<Criteria> get() = emptyList()

    companion object {
        /**
         * A copy of [criteria] without the fields named: in it those fields filter nothing, the rest as it is. The
         * criteria itself does not change.
         *
         * It is the slice of a filter panel's field: the values a filter offers are those of the rows the **other**
         * filters leave, or the field would only offer the values already chosen. Hand it to `distinctValues`:
         * ```
         * val others = Criteria.without(criteria, "state") { CustomerCriteria().withAnyOf(it.anyOf) }
         * repository.distinctValues("state", others, DistinctValues.Options.limit(100))
         * ```
         *
         * A name is that of the criterion ([Criterion.name]); every request on the field goes, `ne` included, and the
         * requests of the other fields are copied with their disjunction.
         *
         * [copy] makes the new criteria: one of the same type with **no request**, carrying the values that are not
         * criterion fields — **the alternative groups ([anyOf]) whole**, the projection, the order. The groups are the
         * server's restrictions, such as the rows a role reaches; dropping a field from them would offer values outside
         * them, so a copy that leaves them out widens what the picker sees.
         *
         * @throws IllegalArgumentException if a name is not one of the criteria's fields, or [copy] answers the
         *   criteria itself or one with a request already
         */
        fun <C : Criteria> without(criteria: C, vararg names: String, copy: (source: C) -> C): C {
            if (names.isEmpty()) return criteria
            val left = names.toSet()
            val own = criteria.criterions().associateBy { it.name }
            for (name in left) {
                require(name in own) { "${criteria::class.simpleName} has no field named $name" }
            }
            val target = copy(criteria)
            require(target !== criteria) { "the copy of a criteria must be a new one, not the criteria itself" }
            for (criterion in target.criterions()) {
                require(!criterion.isSet()) { "the copy of a criteria must have no request: ${criterion.name} has" }
                val source = own[criterion.name] ?: continue
                if (criterion.name in left) continue
                @Suppress("UNCHECKED_CAST")
                val into = criterion as Criterion<Any?, Any>
                for (predicate in source.predicates) {
                    into.restore(predicate.operator, predicate.values)
                }
                into.restoreDisjunctive(source.disjunctive)
            }
            return target
        }
    }
}
