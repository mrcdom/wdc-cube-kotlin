package br.com.wdc.framework.rest.action

import br.com.wdc.framework.api.ActionContract
import br.com.wdc.framework.api.ActionRequest
import br.com.wdc.framework.api.ApiAction
import br.com.wdc.framework.api.ApiReply
import br.com.wdc.framework.api.ApiTiming
import br.com.wdc.framework.api.Codecs
import br.com.wdc.framework.api.HttpMethod
import br.com.wdc.framework.api.JsonCodec
import br.com.wdc.framework.api.ParamType
import br.com.wdc.framework.api.answer
import br.com.wdc.framework.commons.serialization.ExtensibleObjectInput
import br.com.wdc.framework.commons.serialization.ExtensibleObjectOutput
import kotlin.reflect.typeOf

/** Imports a number of rows, reporting each one done: an action that reports how far it got. */
data class ItemImport(val rows: Int?) : ApiAction.Reporting<ItemImport.Outcome, ItemImport.Done> {
    override val contract get() = Contract

    /** What it answers: how many rows it imported, and how long it took. */
    data class Outcome(val imported: Long, val timing: ApiTiming)

    /** How far it got: [rows] done of [total]. */
    data class Done(val rows: Int, val total: Int) {
        companion object Codec : JsonCodec<Done> {
            override fun write(out: ExtensibleObjectOutput, value: Done) {
                out.beginObject()
                out.name("rows").value(value.rows.toLong())
                out.name("total").value(value.total.toLong())
                out.endObject()
            }

            override fun read(input: ExtensibleObjectInput): Done {
                var rows = 0
                var total = 0
                input.beginObject()
                while (input.hasNext()) {
                    when (input.nextName()) {
                        "rows" -> rows = input.nextInt()
                        "total" -> total = input.nextInt()
                        else -> input.skipValue()
                    }
                }
                input.endObject()
                return Done(rows, total)
            }
        }
    }

    companion object Contract : ActionContract<ItemImport, Long, Outcome>(
        HttpMethod.POST, "/items/import", "item", "Imports rows", answer = answer(Codecs.LONG),
    ) {
        private val rows = query("rows", ParamType.INT, "How many rows")

        init {
            reports(Done, typeOf<Done>(), "How far it got")
        }

        override fun write(request: ActionRequest, action: ItemImport) {
            request[rows] = action.rows
        }

        override fun read(request: ActionRequest) = ItemImport(request[rows])

        override fun outcome(reply: ApiReply<Long>) = Outcome(reply.body, reply.timing)
    }
}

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
