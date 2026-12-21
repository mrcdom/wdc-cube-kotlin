package br.com.wdc.store.test.presentation

import br.com.wdc.framework.api.Api
import br.com.wdc.framework.api.ApiError
import br.com.wdc.framework.api.ApiException
import br.com.wdc.store.api.StoreApi
import br.com.wdc.store.api.purchase.PurchaseStructs
import br.com.wdc.store.i18n.Language
import br.com.wdc.store.i18n.Messages
import br.com.wdc.store.presentation.i18n.ApiErrorMessages
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Every failure an action may answer has a text in the catalog, in every language: what the user reads when a
 * presenter shows it by its code ([ApiErrorMessages]). The list comes from the actions themselves — the errors each
 * one declares, and those of every action — so a new error without its text fails here.
 */
class ApiErrorTextsTest {

    private fun everyError(): List<ApiError> = (Api.Error.entries + StoreApi.ALL.flatMap { it.errors }).distinct()

    @Test
    fun everyErrorHasItsText_inEveryLanguage() {
        val missing = everyError().flatMap { error ->
            val key = ApiErrorMessages.keyOf(error)
            Language.entries.filter { language -> Messages(language).text(key) == key }
                .map { "${it.tag} $key (${error.code})" }
        }
        assertTrue(missing.isEmpty(), "errors without a text: $missing")
    }

    @Test
    fun theKeyIsTheCodeInLowerCamelCase() {
        assertEquals("apiError.purchase.invalidItem", ApiErrorMessages.keyOf(PurchaseStructs.Error.INVALID_ITEM))
        assertEquals("apiError.api.sessionExpired", ApiErrorMessages.keyOf(Api.Error.SESSION_EXPIRED))
    }

    @Test
    fun theParamsAreTheArguments() {
        val failure = ApiException(Api.Error.TOO_MANY_REQUESTS, params = mapOf("seconds" to "37"))
        val message = ApiErrorMessages.of(failure)
        assertEquals("apiError.api.tooManyRequests", message.key)
        assertEquals(mapOf("seconds" to "37"), message.args)
    }
}
