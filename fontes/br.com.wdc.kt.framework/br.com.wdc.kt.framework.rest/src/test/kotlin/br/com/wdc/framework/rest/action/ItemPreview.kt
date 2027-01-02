package br.com.wdc.framework.rest.action

import br.com.wdc.framework.api.ActionContract
import br.com.wdc.framework.api.ActionRequest
import br.com.wdc.framework.api.ApiAction
import br.com.wdc.framework.api.ApiReply
import br.com.wdc.framework.api.Codecs
import br.com.wdc.framework.api.HttpMethod
import br.com.wdc.framework.api.ParamType
import br.com.wdc.framework.api.answer
import br.com.wdc.framework.api.server.ItemImport
import kotlin.reflect.typeOf

/** Previews a number of rows, with no session, reporting each one read: a public action that reports. */
data class ItemPreview(val rows: Int?) : ApiAction.Reporting<ItemPreview.Outcome, ItemImport.Done> {
    override val contract get() = Contract

    data class Outcome(val previewed: Long)

    companion object Contract : ActionContract<ItemPreview, Long, Outcome>(
        HttpMethod.GET, "/items/preview", "item", "Previews rows", answer = answer(Codecs.LONG), public = true,
    ) {
        private val rows = query("rows", ParamType.INT, "How many rows")

        init {
            reports(ItemImport.Done, typeOf<ItemImport.Done>(), "How far it got")
        }

        override fun write(request: ActionRequest, action: ItemPreview) {
            request[rows] = action.rows
        }

        override fun read(request: ActionRequest) = ItemPreview(request[rows])

        override fun outcome(reply: ApiReply<Long>) = Outcome(reply.body)
    }
}
