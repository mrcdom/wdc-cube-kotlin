package br.com.wdc.framework.domain.repository

/**
 * The ambient values of a query: what a static mapping needs to build its expressions and that changes from one
 * request to the next — the language of a translated column, the reference day of a derived field, the unit a stock is
 * summed over.
 *
 * Empty here: an application implements it once, with a class of its own, and gives it with each query. The mapping's
 * callbacks read it from the query's context, typed by the application's class; a query asked without one fails
 * where a callback reads it, instead of guessing.
 * ```
 * data class CatalogAmbient(val language: String, val day: LocalDate) : QueryAmbient
 * ```
 */
interface QueryAmbient
