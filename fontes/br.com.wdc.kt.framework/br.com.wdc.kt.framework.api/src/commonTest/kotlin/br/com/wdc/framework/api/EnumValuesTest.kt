package br.com.wdc.framework.api

import br.com.wdc.framework.commons.serialization.JsonStreamReader
import br.com.wdc.framework.commons.serialization.JsonStreamWriter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

/** An enum as a parameter and as a JSON value, with the names it knows and the ones it does not. */
class EnumValuesTest {

    enum class Status { OPEN, CLOSED }

    private class TicketSearch(val status: Status?) : ApiAction<Unit> {
        override val contract get() = Contract

        companion object Contract : ActionContract<TicketSearch, Unit, Unit>(
            HttpMethod.GET, "/tickets", "ticket", "Finds tickets", ActionAnswer.none(),
        ) {
            val status = query("status", ParamType.enumOf(Status.entries), "Only these")
            override fun write(request: ActionRequest, action: TicketSearch) { request[status] = action.status }
            override fun read(request: ActionRequest) = TicketSearch(request[status])
            override fun outcome(reply: ApiReply<Unit>) {}
        }
    }

    private fun statusOf(text: String) = TicketSearch.read(ActionRequest().apply { queryValue("status", text) }).status

    @Test
    fun aParameter_goesByTheItemsName_andAnotherNameIsRefused() {
        val request = ActionRequest().also { TicketSearch.write(it, TicketSearch(Status.CLOSED)) }
        assertEquals("/tickets?status=CLOSED", request.uri("/tickets"))
        assertEquals(Status.CLOSED, statusOf(" CLOSED "))
        val refused = assertFailsWith<ApiException> { statusOf("closed") }
        assertEquals(Api.Error.INVALID_INPUT, refused.error)
        assertEquals("status is not one of OPEN, CLOSED: 'closed'", refused.message)
        assertEquals(listOf("OPEN", "CLOSED"), ParamType.enumOf(Status.entries).enumNames)
    }

    @Test
    fun aNameTheReaderDoesNotKnow_readsAsNull_onlyWhereNullIsAValue() {
        val known = Codecs.knownOrNull(Codecs.enumOf(Status::valueOf))
        assertNull(known.read(JsonStreamReader("\"ARCHIVED\"")))
        assertNull(known.read(JsonStreamReader("null")))
        assertEquals(Status.OPEN, known.read(JsonStreamReader("\"OPEN\"")))
        assertEquals("\"OPEN\"", JsonStreamWriter().also { known.write(it, Status.OPEN) }.result())
        assertFailsWith<IllegalArgumentException> { Codecs.enumOf(Status::valueOf).read(JsonStreamReader("\"ARCHIVED\"")) }
    }
}
