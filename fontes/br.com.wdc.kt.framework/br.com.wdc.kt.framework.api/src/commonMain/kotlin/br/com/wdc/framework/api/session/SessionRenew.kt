package br.com.wdc.framework.api.session

import br.com.wdc.framework.api.Api
import br.com.wdc.framework.api.ActionContract
import br.com.wdc.framework.api.ActionRequest
import br.com.wdc.framework.api.ApiAction
import br.com.wdc.framework.api.ApiReply
import br.com.wdc.framework.api.ApiTiming
import br.com.wdc.framework.api.HttpMethod
import br.com.wdc.framework.api.answer
import br.com.wdc.framework.api.session.SessionStructs.SignedIn
import br.com.wdc.framework.api.session.SessionStructs.SessionToken
import kotlin.reflect.typeOf

/**
 * Renews the session whose refresh token this is: new tokens, the old refresh token spent. Of two renewals with the
 * same token, one wins. `session.INVALID_CREDENTIALS` for a token that is spent, expired or of a session that ended.
 */
data class SessionRenew(val token: String) : ApiAction<SessionRenew.Outcome> {
    override val contract get() = Contract

    data class Outcome(val signedIn: SignedIn, val timing: ApiTiming)

    companion object Contract : ActionContract<SessionRenew, SignedIn, Outcome>(
        HttpMethod.POST, "/auth/refresh", "session", "Renews a session whose access token expired; the refresh token is replaced",
        answer = answer(SignedIn), errors = listOf(SessionStructs.Error.INVALID_CREDENTIALS, Api.Error.TOO_MANY_REQUESTS), public = true,
        // gives credentials: a copy runs again, and its one-time checks refuse it, instead of getting them back
        keepsAnswer = false,
        description = "Answers a new access token and a new refresh token: the one sent stops being accepted. The new " +
            "session carries the user's roles and login as they are now.",
    ) {
        private val token = body(SessionToken, typeOf<SessionToken>(), "The refresh token")

        override fun write(request: ActionRequest, action: SessionRenew) = request.body(token, SessionToken(action.token))

        override fun read(request: ActionRequest) = SessionRenew(request.body(token).token)

        override fun outcome(reply: ApiReply<SignedIn>) = Outcome(reply.body, reply.timing)
    }
}
