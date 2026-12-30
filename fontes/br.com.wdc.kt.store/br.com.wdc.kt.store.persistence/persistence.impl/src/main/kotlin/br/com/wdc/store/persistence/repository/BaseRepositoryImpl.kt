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
     * Refuses a delete whose [criteria] sets none of the entity's own fields: it would be a `DELETE` with no `WHERE`,
     * and empty the table. An alternative group alone ([Criteria.anyOf]) is no field, and a group with no field set
     * matches every row. Which rows a delete may take is the business of the action that asks it, not of the
     * repository.
     */
    protected fun requireFilter(criteria: Criteria, entity: String) {
        if (criteria.criterions().none { it.isSet() }) throw InvalidRequestException("delete of $entity without any criterion")
    }

    companion object {
        /** The module's `DSLContext`, for the mappings (`JsonQueryBuilder.setDSLContextSupplier`). */
        fun dsl(): DSLContext = StoreDSLContext.current()
    }
}
