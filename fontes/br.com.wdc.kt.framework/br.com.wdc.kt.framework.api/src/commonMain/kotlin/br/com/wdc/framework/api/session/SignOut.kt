package br.com.wdc.framework.api.session

import br.com.wdc.framework.api.ActionContract
import br.com.wdc.framework.api.ActionRequest
import br.com.wdc.framework.api.ApiAction
import br.com.wdc.framework.api.ApiReply
import br.com.wdc.framework.api.ApiTiming
import br.com.wdc.framework.api.HttpMethod
import br.com.wdc.framework.api.ActionAnswer
import br.com.wdc.framework.api.doc.ApiDoc
import br.com.wdc.framework.commons.serialization.ExtensibleObjectInput
import br.com.wdc.framework.commons.serialization.ExtensibleObjectOutput
import br.com.wdc.framework.api.JsonCodec
import br.com.wdc.framework.api.CodecFields
import kotlin.reflect.typeOf

/**
 * Ends the session whose refresh token is [refreshToken] and the persistent sign-in of [persistentToken]: what a client kept
 * opens nothing after. Either may be left out, and an unknown or spent one ends nothing and is answered the same: a
 * sign-out cannot fail.
 */
data class SignOut(val refreshToken: String?, val persistentToken: String? = null) : ApiAction<SignOut.Outcome> {
    override val contract get() = Contract

    data class Outcome(val timing: ApiTiming)

    /** What a sign-out ends. */
    @ApiDoc("What a sign-out ends: the session of the refresh token, and the persistent sign-in of the persistent token")
    data class Tokens(
        @ApiDoc("The refresh token of the session") val refreshToken: String?,
        @ApiDoc("The persistent token of the sign-in, when the client kept one") val persistentToken: String?,
    ) {
        companion object Codec : JsonCodec<Tokens> {
            override fun write(out: ExtensibleObjectOutput, value: Tokens) {
                out.beginObject()
                if (value.refreshToken != null) out.name("refreshToken").value(value.refreshToken)
                if (value.persistentToken != null) out.name("persistentToken").value(value.persistentToken)
                out.endObject()
            }

            override fun read(input: ExtensibleObjectInput): Tokens {
                val fields = CodecFields(input, "the tokens of a sign-out")
                return Tokens(fields.stringOrNull("refreshToken"), fields.stringOrNull("persistentToken"))
            }
        }
    }

    companion object Contract : ActionContract<SignOut, Unit, Outcome>(
        HttpMethod.POST, "/auth/logout", "session", "Ends a session and the persistent sign-in it came from",
        answer = ActionAnswer.none(), public = true,
        description = "Answers the same whether or not the tokens named anything. A persistent token signed out no " +
            "longer resumes a session, even if a copy of it was kept.",
    ) {
        private val tokens = body(Tokens, typeOf<Tokens>(), "The tokens to end")

        override fun write(request: ActionRequest, action: SignOut) =
            request.body(tokens, Tokens(action.refreshToken, action.persistentToken))

        override fun read(request: ActionRequest) = request.body(tokens).let { SignOut(it.refreshToken, it.persistentToken) }

        override fun outcome(reply: ApiReply<Unit>) = Outcome(reply.timing)
    }
}
