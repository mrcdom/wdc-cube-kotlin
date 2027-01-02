package br.com.wdc.framework.api.doc

/**
 * The documentation of a type or a field that crosses the API: the request and the response of an operation.
 *
 * It lives in the actions' contract, not in the REST layer, so that whoever declares the request and the response (the
 * application layer) documents them without depending on HTTP. The OpenAPI writer of `framework-api-server` reads it:
 * on the type, it becomes the schema `description`; on the field, the property `description`, `example`, `pattern`,
 * `minimum` and `maximum`.
 *
 * On a `data class` field, the annotation without an explicit target lands on the Java field, which is what the
 * writer reads.
 *
 * @param value the text, as the documentation reader sees it
 * @param example an example value, as text (empty = no example)
 * @param pattern the regular expression a text field matches, for the property's `pattern` (empty = none): the
 *   implementation still checks it, this only says it to whoever reads the document
 * @param minimum the least a number field takes, as text, for the property's `minimum` (empty = none)
 * @param maximum the most a number field takes, as text, for the property's `maximum` (empty = none)
 */
@Target(AnnotationTarget.CLASS, AnnotationTarget.FIELD)
@Retention(AnnotationRetention.RUNTIME)
@MustBeDocumented
annotation class ApiDoc(
    val value: String,
    val example: String = "",
    val pattern: String = "",
    val minimum: String = "",
    val maximum: String = "",
)
