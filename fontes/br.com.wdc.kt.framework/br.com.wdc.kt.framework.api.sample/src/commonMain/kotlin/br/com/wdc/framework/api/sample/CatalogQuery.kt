package br.com.wdc.framework.api.sample

import br.com.wdc.framework.api.ActionContract
import br.com.wdc.framework.api.ActionRequest
import br.com.wdc.framework.api.ApiAction
import br.com.wdc.framework.api.ApiReply
import br.com.wdc.framework.api.ApiTiming
import br.com.wdc.framework.api.Codecs
import br.com.wdc.framework.api.HttpMethod
import br.com.wdc.framework.api.answer

/** What the shop sells: a public action. */
class CatalogQuery : ApiAction<CatalogQuery.Outcome> {
    override val contract get() = Contract

    data class Outcome(val items: List<String>, val timing: ApiTiming)

    companion object Contract : ActionContract<CatalogQuery, List<String>, Outcome>(
        HttpMethod.GET, "/catalog", "catalog", "What the shop sells",
        answer = answer(Codecs.listOf(Codecs.STRING)), public = true,
    ) {
        override fun write(request: ActionRequest, action: CatalogQuery) {}
        override fun read(request: ActionRequest) = CatalogQuery()
        override fun outcome(reply: ApiReply<List<String>>) = Outcome(reply.body, reply.timing)
    }
}
