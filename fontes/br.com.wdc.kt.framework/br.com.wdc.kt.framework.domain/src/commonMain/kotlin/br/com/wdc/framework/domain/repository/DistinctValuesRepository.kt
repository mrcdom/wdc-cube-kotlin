package br.com.wdc.framework.domain.repository

/**
 * The domain of a field under a criteria: the values its rows hold, with their counts. It is what a filter panel offers
 * for each field, and what an autocomplete suggests. The values of a panel's field leave the field's own filter out:
 * `Criteria.without(criteria, "state") { … }`.
 *
 * @param C search criteria type
 */
interface DistinctValuesRepository<C> {

    /**
     * @param field the bean field, as the mapping names it
     * @throws br.com.wdc.framework.domain.exception.InvalidRequestException if the options do not hold together, or the
     *   field cannot be read this way
     */
    suspend fun distinctValues(field: String, criteria: C, options: DistinctValues.Options): DistinctValues
}
