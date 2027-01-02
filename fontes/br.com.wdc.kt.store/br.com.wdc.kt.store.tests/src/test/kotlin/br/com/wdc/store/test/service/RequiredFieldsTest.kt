package br.com.wdc.store.test.service

import br.com.wdc.framework.api.Api
import br.com.wdc.framework.api.ApiException
import br.com.wdc.framework.api.JsonCodec
import br.com.wdc.framework.commons.serialization.JsonStreamReader
import br.com.wdc.framework.commons.serialization.JsonStreamWriter
import br.com.wdc.store.api.purchase.PurchaseCreate
import br.com.wdc.framework.api.session.SessionStructs
import br.com.wdc.framework.api.session.SignIn
import br.com.wdc.framework.api.session.SignInChallenge
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/**
 * A text a request must have — missing, `null` or blank — and a number it must have — missing or `null` — are refused by its codec, reading and writing, as
 * "The field '…' of … is required"; one of another kind says what it must be.
 */
class RequiredFieldsTest {

    private fun <T> refusalOfReading(codec: JsonCodec<T>, json: String): String {
        val refused = assertFailsWith<ApiException> { codec.read(JsonStreamReader(json)) }
        assertEquals(Api.Error.INVALID_INPUT, refused.error, json)
        return refused.message!!
    }

    private fun <T> refusalOfWriting(codec: JsonCodec<T>, value: T): String {
        val refused = assertFailsWith<ApiException> { codec.write(JsonStreamWriter(), value) }
        assertEquals(Api.Error.INVALID_INPUT, refused.error)
        return refused.message!!
    }

    @Test
    fun aCredentialMissingNullOrBlank_isRequired() {
        val required = "The field 'userName' of the credentials is required"
        assertEquals(required, refusalOfReading(SignIn.Credentials, """{"proof":"p","nonce":"n"}"""))
        assertEquals(required, refusalOfReading(SignIn.Credentials, """{"userName":null,"proof":"p","nonce":"n"}"""))
        assertEquals(required, refusalOfReading(SignIn.Credentials, """{"userName":"  ","proof":"p","nonce":"n"}"""))
        assertEquals(required, refusalOfWriting(SignIn.Credentials, SignIn.Credentials(" ", "p", "n")))
        assertEquals(
            "The field 'userName' of the credentials must be a text",
            refusalOfReading(SignIn.Credentials, """{"userName":7,"proof":"p","nonce":"n"}"""),
        )
    }

    @Test
    fun theOtherTextsARequestMustHave_areRequiredToo() {
        assertEquals(
            "The field 'userName' of who signs in is required",
            refusalOfReading(SignInChallenge.UserName, """{"userName":""}"""),
        )
        assertEquals(
            "The field 'token' of the token is required",
            refusalOfWriting(SessionStructs.SessionToken, SessionStructs.SessionToken("")),
        )
        assertEquals(
            "The field 'checkoutId' of the checkout is required",
            refusalOfReading(PurchaseCreate.Checkout, """{"lines":[]}"""),
        )
    }

    @Test
    fun aLineOfTheCheckoutMissingANumber_saysItIsRequired_andOneOfAnotherKind_whatItMustBe() {
        assertEquals(
            "The field 'productId' of a line of the checkout is required",
            refusalOfReading(PurchaseCreate.PurchaseLine, """{"quantity":1}"""),
        )
        assertEquals(
            "The field 'quantity' of a line of the checkout is required",
            refusalOfReading(PurchaseCreate.PurchaseLine, """{"productId":1,"quantity":null}"""),
        )
        assertEquals(
            "The field 'quantity' of a line of the checkout must be a whole number",
            refusalOfReading(PurchaseCreate.PurchaseLine, """{"productId":1,"quantity":"two"}"""),
        )
    }
}
