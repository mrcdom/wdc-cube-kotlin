package br.com.wdc.framework.api.session

import br.com.wdc.framework.api.ActionContract
import br.com.wdc.framework.api.ActionRequest
import br.com.wdc.framework.api.ApiAction
import br.com.wdc.framework.api.ApiReply
import br.com.wdc.framework.api.ApiTiming
import br.com.wdc.framework.api.HttpMethod
import br.com.wdc.framework.api.answer
import br.com.wdc.framework.api.session.SessionStructs.SessionUser

/**
 * Who the caller's session is for, as the server knows the user now. A session that ended answers
 * `api.SESSION_EXPIRED`, like any action: this is how a presentation finds out its session still stands.
 */
class SessionQuery : ApiAction<SessionQuery.Outcome> {
    override val contract get() = Contract

    data class Outcome(val user: SessionUser, val timing: ApiTiming)

    override fun equals(other: Any?) = other is SessionQuery

    override fun hashCode() = 0

    companion object Contract : ActionContract<SessionQuery, SessionUser, Outcome>(
        HttpMethod.GET, "/session", "session", "Who the caller's session is for",
        answer = answer(SessionUser),
    ) {
        override fun write(request: ActionRequest, action: SessionQuery) {}

        override fun read(request: ActionRequest) = SessionQuery()

        override fun outcome(reply: ApiReply<SessionUser>) = Outcome(reply.body, reply.timing)
    }
}
