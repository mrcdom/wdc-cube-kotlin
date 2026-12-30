package br.com.wdc.framework.api.sample

import br.com.wdc.framework.api.ActionContract
import br.com.wdc.framework.api.ActionRequest
import br.com.wdc.framework.api.ApiAction
import br.com.wdc.framework.api.ApiReply
import br.com.wdc.framework.api.ApiTiming
import br.com.wdc.framework.api.Codecs
import br.com.wdc.framework.api.HttpMethod
import br.com.wdc.framework.api.answer

/** The shop's logo: a public action that answers bytes. */
class LogoQuery : ApiAction<LogoQuery.Outcome> {
    override val contract get() = Contract

    class Outcome(val image: ByteArray, val timing: ApiTiming)

    companion object Contract : ActionContract<LogoQuery, ByteArray, Outcome>(
        HttpMethod.GET, "/logo", "catalog", "The shop's logo", answer = answer(Codecs.BYTES), public = true,
    ) {
        override fun write(request: ActionRequest, action: LogoQuery) {}
        override fun read(request: ActionRequest) = LogoQuery()
        override fun outcome(reply: ApiReply<ByteArray>) = Outcome(reply.body, reply.timing)
    }
}
