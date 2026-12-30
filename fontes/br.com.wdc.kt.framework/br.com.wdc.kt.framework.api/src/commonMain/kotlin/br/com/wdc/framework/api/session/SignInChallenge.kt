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
import kotlin.reflect.typeOf

/**
 * The first step of a sign-in (SCRAM-SHA-256): what the client needs to prove it knows the password without sending
 * it. An unknown user gets a challenge like a known one's.
 */
data class SignInChallenge(val userName: String) : ApiAction<SignInChallenge.Outcome> {
    override val contract get() = Contract

    data class Outcome(val challenge: Challenge, val timing: ApiTiming)

    /** Who signs in. */
    @ApiDoc("Who a sign-in is for, in a request body")
    data class UserName(@ApiDoc("The user's login") val userName: String) {
        companion object Codec : JsonCodec<UserName> {
            override fun write(out: ExtensibleObjectOutput, value: UserName) {
                out.beginObject()
                out.name("userName").value(Codecs.required(value.userName, "userName", WHAT))
                out.endObject()
            }

            override fun read(input: ExtensibleObjectInput) = UserName(CodecFields(input, WHAT).requiredString("userName"))

            private const val WHAT = "who signs in"
        }
    }

    /** The challenge: a nonce for one attempt, and how the password is salted and stretched. */
    @ApiDoc(
        "The server's challenge for a user's SCRAM-SHA-256 sign-in: a single-use nonce and the parameters of the user's " +
            "verifier, so the client derives the same key. An unknown user gets made-up parameters, the same every time",
    )
    data class Challenge(
        @ApiDoc("The nonce of this attempt, good once and for a minute") val nonce: String,
        @ApiDoc("The salt of the user's verifier (Base64)") val salt: String,
        @ApiDoc("The PBKDF2 iterations of the user's verifier") val iterations: Int,
        @ApiDoc("When the nonce expires (ISO-8601, UTC)") val expiresAt: String,
    ) {
        companion object Codec : JsonCodec<Challenge> {
            override fun write(out: ExtensibleObjectOutput, value: Challenge) {
                out.beginObject()
                out.name("nonce").value(value.nonce)
                out.name("salt").value(value.salt)
                out.name("iterations").value(value.iterations)
                out.name("expiresAt").value(value.expiresAt)
                out.endObject()
            }

            override fun read(input: ExtensibleObjectInput): Challenge {
                val fields = CodecFields(input, "a challenge")
                return Challenge(fields.string("nonce"), fields.string("salt"), fields.int("iterations"), fields.string("expiresAt"))
            }
        }
    }

    companion object Contract : ActionContract<SignInChallenge, Challenge, Outcome>(
        HttpMethod.POST, "/auth/challenge", "session", "The challenge of a sign-in: a nonce, and the salt and iterations of the user's verifier",
        answer = answer(Challenge), errors = listOf(Api.Error.TOO_MANY_REQUESTS), public = true,
        description = "SCRAM-SHA-256 (RFC 5802, RFC 7677). The nonce is single use, for this user only. An unknown user " +
            "gets made-up parameters, the same every time. Limited per client address and minute (429, with `Retry-After`).",
    ) {
        private val user = body(UserName, typeOf<UserName>(), "Who signs in")

        override fun write(request: ActionRequest, action: SignInChallenge) = request.body(user, UserName(action.userName))

        override fun read(request: ActionRequest) = SignInChallenge(request.body(user).userName)

        override fun outcome(reply: ApiReply<Challenge>) = Outcome(reply.body, reply.timing)
    }
}
