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
 * Opens a new session with the persistent token an earlier sign-in gave, after the application was reloaded or
 * restarted. The token stops opening sessions once the user's login, roles or password change, and 30 days after the
 * sign-in. `session.INVALID_CREDENTIALS` for a token that opens none.
 */
data class SessionResume(val token: String) : ApiAction<SessionResume.Outcome> {
    override val contract get() = Contract

    data class Outcome(val signedIn: SignedIn, val timing: ApiTiming)

    companion object Contract : ActionContract<SessionResume, SignedIn, Outcome>(
        HttpMethod.POST, "/auth/resume", "session", "Opens a new session with the persistent token of an earlier sign-in",
        answer = answer(SignedIn), errors = listOf(SessionStructs.Error.INVALID_CREDENTIALS, Api.Error.TOO_MANY_REQUESTS), public = true,
        // gives credentials: a copy runs again, and its one-time checks refuse it, instead of getting them back
        keepsAnswer = false,
        description = "The persistent token lasts 30 days, and stops being accepted when the user's password, login or " +
            "roles change.",
    ) {
        private val token = body(SessionToken, typeOf<SessionToken>(), "The persistent token")

        override fun write(request: ActionRequest, action: SessionResume) = request.body(token, SessionToken(action.token))

        override fun read(request: ActionRequest) = SessionResume(request.body(token).token)

        override fun outcome(reply: ApiReply<SignedIn>) = Outcome(reply.body, reply.timing)
    }
}
