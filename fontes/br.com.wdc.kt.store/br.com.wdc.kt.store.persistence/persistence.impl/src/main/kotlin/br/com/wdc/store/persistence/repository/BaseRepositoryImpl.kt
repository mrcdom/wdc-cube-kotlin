package br.com.wdc.store.persistence.repository

import br.com.wdc.framework.domain.criteria.Criteria
import br.com.wdc.framework.domain.exception.InvalidRequestException
import br.com.wdc.store.persistence.StoreDSLContext
import org.jooq.DSLContext

/**
 * Base of the repositories over jOOQ.
 *
 * The repositories neither demarcate transactions nor take connections: the module's [DSLContext]
 * ([StoreDSLContext.current]) uses the
 * current transaction's connection, or a standalone one in autocommit. Nor do they wrap exceptions — the real
 * one propagates, and the REST layer translates it.
 */
abstract class BaseRepositoryImpl {

    protected fun dsl(): DSLContext = StoreDSLContext.current()

    /**
     * Tells whether a field goes into the `UPDATE`: the projection marks it (non-null value) and, when there is
     * a previous state, the value changed from it. Without [oldBean], every marked field is written — even with
     * `null`, which clears the value. That is why an `update` with neither projection nor `oldBean` passes the
     * empty entity as [oldBean]: only fields with a value go in, as in `insert`.
     */
    protected fun <E, V> changed(newBean: E, oldBean: E?, projection: E, getter: (E) -> V?): Boolean =
        getter(projection) != null && (oldBean == null || !sameValue(getter(newBean), getter(oldBean)))

    /**
     * Refuses a delete whose [criteria] sets none of the entity's own fields: it would be a `DELETE` with no `WHERE`,
     * and empty the table. An alternative group alone ([Criteria.anyOf]) is no field, and a group with no field set
     * matches every row. Which rows a delete may take is the business of the action that asks it, not of the
     * repository.
     */
    protected fun requireFilter(criteria: Criteria, entity: String) {
        if (criteria.criterions().none { it.isSet() }) throw InvalidRequestException("delete of $entity without any criterion")
    }

    /** Equality of two field values; bytes (an image) by content — two arrays are never equal otherwise. */
    private fun sameValue(a: Any?, b: Any?): Boolean = if (a is ByteArray && b is ByteArray) a.contentEquals(b) else a == b

    companion object {
        /** The module's `DSLContext`, for the mappings (`JsonQueryBuilder.setDSLContextSupplier`). */
        fun dsl(): DSLContext = StoreDSLContext.current()
    }
}
