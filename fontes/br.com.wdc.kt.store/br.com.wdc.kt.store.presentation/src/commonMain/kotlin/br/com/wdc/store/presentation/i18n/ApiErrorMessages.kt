package br.com.wdc.store.presentation.i18n

import br.com.wdc.framework.api.ApiError
import br.com.wdc.framework.api.ApiException

/**
 * The text of an action's failure, by its code: the catalog has one per item of every error enum, under
 * `apiError.<subject>.<name in lower camel case>` (`purchase.INVALID_ITEM` is `apiError.purchase.invalidItem`), with
 * the failure's params as its arguments. `ApiErrorTextsTest` (`:store-tests`) fails for an error without its text, in
 * any language.
 */
object ApiErrorMessages {

    const val PREFIX = "apiError."

    /** The message of [failure], its params as the arguments. */
    fun of(failure: ApiException): Message = Message(keyOf(failure.error), failure.params)

    /** The catalog key of [error]. */
    fun keyOf(error: ApiError): String = keyOf(error.code)

    /** The catalog key of an error code (`subject.NAME`). */
    fun keyOf(code: String): String {
        val dot = code.lastIndexOf('.')
        return PREFIX + code.substring(0, dot + 1) + lowerCamel(code.substring(dot + 1))
    }

    private fun lowerCamel(name: String): String = buildString(name.length) {
        var upper = false
        for (c in name) {
            if (c == '_') {
                upper = true
            } else {
                append(if (upper) c.uppercaseChar() else c.lowercaseChar())
                upper = false
            }
        }
    }
}
