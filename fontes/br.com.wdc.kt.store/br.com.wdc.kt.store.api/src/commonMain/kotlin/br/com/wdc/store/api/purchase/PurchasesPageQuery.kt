package br.com.wdc.store.api.purchase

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
import br.com.wdc.framework.api.doc.ApiDoc
import br.com.wdc.framework.commons.serialization.ExtensibleObjectInput
import br.com.wdc.framework.commons.serialization.ExtensibleObjectOutput
import br.com.wdc.framework.api.CodecFields
import br.com.wdc.store.api.StoreApi

/**
 * One page of the caller's purchases, from the most recent to the oldest: [page] counted from 1, as a person counts it;
 * past the last, the last is answered.
 */
data class PurchasesPageQuery(val page: Int, val pageSize: Int) : ApiAction<PurchasesPageQuery.Outcome> {
    override val contract get() = Contract

    data class Outcome(val page: PurchasePage, val timing: ApiTiming)

    /** One page of the caller's purchases. */
    @ApiDoc("One page of the caller's purchases, from the most recent to the oldest")
    data class PurchasePage(
        @ApiDoc("The purchases of the page") val items: List<PurchaseSummary>,
        @ApiDoc("The page, from 1: the one asked, or the last when it was past it") val page: Int,
        @ApiDoc("How many pages there are") val totalPages: Int,
        @ApiDoc("How many purchases there are") val totalItems: Int,
    ) {
        companion object Codec : JsonCodec<PurchasePage> {
            private val summaries = Codecs.listOf(PurchaseSummary)

            override fun write(out: ExtensibleObjectOutput, value: PurchasePage) {
                out.beginObject()
                out.name("items")
                summaries.write(out, value.items)
                out.name("page").value(value.page)
                out.name("totalPages").value(value.totalPages)
                out.name("totalItems").value(value.totalItems)
                out.endObject()
            }

            override fun read(input: ExtensibleObjectInput): PurchasePage {
                val fields = CodecFields(input, "a page of purchases", mapOf("items" to summaries))
                return PurchasePage(fields.nested("items"), fields.int("page"), fields.int("totalPages"), fields.int("totalItems"))
            }
        }
    }

    /** A purchase as the statement shows it. */
    @ApiDoc("A purchase as the statement shows it")
    data class PurchaseSummary(
        @ApiDoc("The purchase's id") val id: Long,
        @ApiDoc("When it was made, in milliseconds since the epoch (UTC)") val purchasedAt: Long,
        @ApiDoc("What it cost, in US dollars") val total: Double,
        @ApiDoc("The names of its products") val productNames: List<String>,
    ) {
        companion object Codec : JsonCodec<PurchaseSummary> {
            private val names = Codecs.listOf(Codecs.STRING)

            override fun write(out: ExtensibleObjectOutput, value: PurchaseSummary) {
                out.beginObject()
                out.name("id").value(value.id)
                out.name("purchasedAt").value(value.purchasedAt)
                out.name("total").value(value.total)
                out.name("productNames")
                names.write(out, value.productNames)
                out.endObject()
            }

            override fun read(input: ExtensibleObjectInput): PurchaseSummary {
                val fields = CodecFields(input, "a purchase", mapOf("productNames" to names))
                return PurchaseSummary(fields.long("id"), fields.long("purchasedAt"), fields.double("total"), fields.nested("productNames"))
            }
        }
    }

    companion object Contract : ActionContract<PurchasesPageQuery, PurchasePage, Outcome>(
        HttpMethod.GET, "/purchases", "purchase", "One page of the caller's purchases, from the most recent to the oldest",
        answer = answer(PurchasePage),
    ) {
        private val page = query("page", ParamType.INT, "The page, from 1; 1 when absent, the last past it").atLeast(1)
        private val pageSize = query("pageSize", ParamType.INT, "How many purchases a page has, 1 to ${StoreApi.MAX_ROWS}; $DEFAULT_PAGE_SIZE when absent")
            .atLeast(1).atMost(StoreApi.MAX_ROWS)

        override fun write(request: ActionRequest, action: PurchasesPageQuery) {
            request[page] = action.page
            request[pageSize] = action.pageSize
        }

        override fun read(request: ActionRequest) = PurchasesPageQuery(request[page] ?: 1, request[pageSize] ?: DEFAULT_PAGE_SIZE)

        override fun outcome(reply: ApiReply<PurchasePage>) = Outcome(reply.body, reply.timing)

        /** The page size of a request that gives none. */
        const val DEFAULT_PAGE_SIZE = 10
    }
}
