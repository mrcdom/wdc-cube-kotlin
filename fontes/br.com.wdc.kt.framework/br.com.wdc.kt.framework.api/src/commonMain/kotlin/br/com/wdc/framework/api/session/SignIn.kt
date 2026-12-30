package br.com.wdc.framework.api.session

import br.com.wdc.framework.api.Api
import br.com.wdc.framework.api.ActionContract
import br.com.wdc.framework.api.ActionRequest
import br.com.wdc.framework.api.ApiAction
import br.com.wdc.framework.api.ApiReply
import br.com.wdc.framework.api.ApiTiming
import br.com.wdc.framework.api.Codecs
import br.com.wdc.framework.api.HttpMethod
import br.com.wdc.framework.api.JsonCodec
import br.com.wdc.framework.api.answer
import br.com.wdc.framework.api.doc.ApiDoc
import br.com.wdc.framework.commons.serialization.ExtensibleObjectInput
import br.com.wdc.framework.commons.serialization.ExtensibleObjectOutput
import br.com.wdc.framework.api.CodecFields
import br.com.wdc.framework.api.session.SessionStructs.SignedIn
import kotlin.reflect.typeOf

/**
 * The second step of a sign-in: the client's proof that it knows the password, for the nonce of a [SignInChallenge].
 * It opens a session, with a persistent token, and the server's signature, which the client checks: a server that
 * cannot sign does not hold the user's verifier. `session.INVALID_CREDENTIALS` for a wrong proof, an unknown user or a
 * spent nonce, alike.
 */
data class SignIn(val credentials: Credentials) : ApiAction<SignIn.Outcome> {
    override val contract get() = Contract

    data class Outcome(val signedIn: SignedIn, val timing: ApiTiming)

    /** The proof of a sign-in. */
    @ApiDoc("A user's answer to the challenge: the proof that they know the password, which itself never leaves the client")
    data class Credentials(
        @ApiDoc("Who signs in: the login, as sent to the challenge") val userName: String,
        @ApiDoc("The SCRAM client proof (Base64)") val proof: String,
        @ApiDoc("The nonce of the challenge made for `userName`") val nonce: String,
    ) {
        companion object Codec : JsonCodec<Credentials> {
            override fun write(out: ExtensibleObjectOutput, value: Credentials) {
                out.beginObject()
                out.name("userName").value(Codecs.required(value.userName, "userName", WHAT))
                out.name("proof").value(Codecs.required(value.proof, "proof", WHAT))
                out.name("nonce").value(Codecs.required(value.nonce, "nonce", WHAT))
                out.endObject()
            }

            override fun read(input: ExtensibleObjectInput): Credentials {
                val fields = CodecFields(input, WHAT)
                return Credentials(fields.requiredString("userName"), fields.requiredString("proof"), fields.requiredString("nonce"))
            }

            private const val WHAT = "the credentials"
        }
    }

    companion object Contract : ActionContract<SignIn, SignedIn, Outcome>(
        HttpMethod.POST, "/auth/login", "session", "Signs in with the proof of a challenge, and opens a session",
        answer = answer(SignedIn), errors = listOf(SessionStructs.Error.INVALID_CREDENTIALS, Api.Error.TOO_MANY_REQUESTS), public = true,
        // gives credentials: a copy runs again, and its one-time checks refuse it, instead of getting them back
        keepsAnswer = false,
        description = "The password never travels: the client sends its SCRAM proof over `n=<userName>,r=<nonce>`, and the " +
            "answer carries the server's signature, for the client to check, and a persistent token, to resume after a " +
            "restart. A wrong password, an unknown user, or a nonce that is not this user's, was used or expired: " +
            "`session.INVALID_CREDENTIALS`. After five failures in a row on a user, each attempt waits, from 30 seconds " +
            "up to 15 minutes, whatever the password (429).",
    ) {
        private val credentials = body(Credentials, typeOf<Credentials>(), "The answer to the challenge: the proof that the client knows the password")

        override fun write(request: ActionRequest, action: SignIn) = request.body(credentials, action.credentials)

        override fun read(request: ActionRequest) = SignIn(request.body(credentials))

        override fun outcome(reply: ApiReply<SignedIn>) = Outcome(reply.body, reply.timing)
    }
}
