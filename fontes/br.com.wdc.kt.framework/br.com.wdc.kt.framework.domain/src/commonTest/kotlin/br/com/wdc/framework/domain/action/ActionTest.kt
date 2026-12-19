package br.com.wdc.framework.domain.action

import br.com.wdc.framework.commons.serialization.ExtensibleObjectInput
import br.com.wdc.framework.commons.serialization.ExtensibleObjectOutput
import br.com.wdc.framework.domain.exception.AccessDeniedException
import br.com.wdc.framework.domain.exception.BusinessException
import br.com.wdc.framework.domain.exception.InvalidRequestException
import br.com.wdc.framework.domain.exception.NotFoundException
import br.com.wdc.framework.domain.exception.TooManyRequestsException
import br.com.wdc.framework.domain.exception.TransactionConflictException
import br.com.wdc.framework.domain.exception.UnauthenticatedException
import br.com.wdc.framework.domain.transaction.TransactionContext
import br.com.wdc.framework.domain.transaction.TransactionService
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** An order of a neutral domain: what the sample actions take and give back. */
private data class Order(val customer: String, val items: List<String>)

private object OrderCodec : ActionCodec<Order> {
    override fun write(out: ExtensibleObjectOutput, value: Order) {
        out.beginObject()
        out.name("customer").value(value.customer)
        out.name("items")
        ActionCodec.list(ActionCodec.string).write(out, value.items)
        out.endObject()
    }

    override fun read(input: ExtensibleObjectInput): Order {
        var customer = ""
        var items = emptyList<String>()
        input.beginObject()
        while (input.hasNext()) {
            when (input.nextName()) {
                "customer" -> customer = input.nextString()
                "items" -> items = ActionCodec.list(ActionCodec.string).read(input)
                else -> input.skipValue()
            }
        }
        input.endObject()
        return Order(customer, items)
    }
}

private val EMPTY_ORDER = ActionError("emptyOrder")
private val SOLD_OUT = ActionError("soldOut", status = 409)

private val placeOrder = Action.command<Order, Long>(
    path = "/order/place",
    summary = "Places an order",
    request = OrderCodec,
    response = ActionCodec.long,
    errors = listOf(EMPTY_ORDER, SOLD_OUT),
)

private val findOrder = Action.query<Long, Order?>(
    path = "/order/find",
    summary = "Finds one of the caller's orders",
    request = ActionCodec.long,
    response = ActionCodec.nullable(OrderCodec),
)

private val catalog = Action.query<Unit, List<String>>(
    path = "/catalog",
    summary = "The public catalog",
    request = ActionCodec.unit,
    response = ActionCodec.list(ActionCodec.string),
    public = true,
)

/** Counts the transactions it opens; it runs the work directly. */
private class CountingTransactions : TransactionService {
    var opened = 0
    var open = false

    override suspend fun <T> required(work: suspend (TransactionContext) -> T): T {
        opened++
        open = true
        try {
            return work(Context)
        } finally {
            open = false
        }
    }

    override suspend fun <T> requiresNew(work: suspend (TransactionContext) -> T): T = required(work)
    override suspend fun <T> mandatory(work: suspend (TransactionContext) -> T): T = required(work)
    override suspend fun <T> supports(work: suspend (TransactionContext) -> T): T = work(Context)
    override suspend fun <T> notSupported(work: suspend (TransactionContext) -> T): T = work(Context)
    override suspend fun <T> never(work: suspend (TransactionContext) -> T): T = work(Context)
    override suspend fun afterCommit(task: suspend () -> Unit) = task()

    private object Context : TransactionContext {
        override fun setRollbackOnly() = Unit
        override fun isRollbackOnly(): Boolean = false
        override fun isActive(): Boolean = true
    }
}

class ActionTest {

    private val transactions = CountingTransactions()
    private val orders = LinkedHashMap<Long, Pair<String, Order>>()
    private val received = ArrayList<Order>()

    private val registry = ActionRegistry<String>().apply {
        on(placeOrder) { order ->
            received += order
            if (order.items.isEmpty()) throw ActionException(EMPTY_ORDER, "An order needs an item")
            assertTrue(transactions.open, "a command runs in a transaction")
            val id = orders.size + 1L
            // the order is the caller's, whatever the request says
            orders[id] = requireCaller() to order.copy(customer = requireCaller())
            id
        }
        on(findOrder) { id ->
            assertFalse(transactions.open, "a query has no transaction of its own")
            orders[id]?.takeIf { it.first == caller }?.second
        }
        on(catalog) {
            assertNull(caller, "a public action runs for nobody")
            listOf("coffee maker", "ball")
        }
    }

    private val invoker = ActionInvoker(registry) { transactions }

    // :: Declaration

    @Test
    fun aDeclaration_refusesAPathThatIsNoPlainAddress() {
        for (path in listOf("", "/", "order", "/order/", "//order", "/order/{id}", "/order?x=1", "/order place", "/order.place")) {
            assertFailsWith<IllegalArgumentException>(path) {
                Action.query<Unit, Unit>(path = path, summary = "x", request = ActionCodec.unit, response = ActionCodec.unit)
            }
        }
    }

    @Test
    fun aDeclaration_refusesTheSameErrorCodeTwice() {
        assertFailsWith<IllegalArgumentException> {
            Action.command<Unit, Unit>(
                path = "/x",
                summary = "x",
                request = ActionCodec.unit,
                response = ActionCodec.unit,
                errors = listOf(ActionError("same"), ActionError("same", status = 409)),
            )
        }
    }

    @Test
    fun aDeclaredError_isTheCallers() {
        assertFailsWith<IllegalArgumentException> { ActionError("broken", status = 500) }
        assertFailsWith<IllegalArgumentException> { ActionError("two words") }
        // a client renews its session on a 401 and waits on a 429
        assertFailsWith<IllegalArgumentException> { ActionError("signedOut", status = 401) }
        assertFailsWith<IllegalArgumentException> { ActionError("busy", status = 429) }
    }

    // :: Registry

    @Test
    fun theRegistry_takesOneHandlerPerAction() {
        assertFailsWith<IllegalArgumentException> { registry.on(catalog) { emptyList() } }
    }

    @Test
    fun theRegistry_tellsWhatIsMissingAndWhatIsNotDeclared() {
        registry.requireExactly(listOf(placeOrder, findOrder, catalog))
        val other = Action.query<Unit, Unit>(path = "/other", summary = "x", request = ActionCodec.unit, response = ActionCodec.unit)
        val e = assertFailsWith<IllegalStateException> { registry.requireExactly(listOf(placeOrder, findOrder, other)) }
        assertTrue(e.message!!.contains("[/other]"), e.message)
        assertTrue(e.message!!.contains("[/catalog]"), e.message)

        val twice = assertFailsWith<IllegalStateException> { registry.requireExactly(listOf(placeOrder, findOrder, catalog, catalog)) }
        assertTrue(twice.message!!.contains("Declared twice: [/catalog]"), twice.message)

        val twin = Action.query<Unit, Unit>(path = "/catalog", summary = "x", request = ActionCodec.unit, response = ActionCodec.unit, public = true)
        val another = assertFailsWith<IllegalStateException> { registry.requireExactly(listOf(placeOrder, findOrder, twin)) }
        assertTrue(another.message!!.contains("Handler for another declaration: [/catalog]"), another.message)
    }

    @Test
    fun anActionDeclaredTwice_isNotTakenForTheOneWithAHandler() = runTest {
        val twin = Action.query<Unit, List<String>>(path = "/catalog", summary = "x", request = ActionCodec.unit, response = ActionCodec.list(ActionCodec.string), public = true)
        assertFailsWith<IllegalStateException> { invoker.invoke(twin, Unit, caller = null) }
    }

    // :: Invoker

    @Test
    fun anActionThatIsNotPublic_needsACaller() = runTest {
        assertFailsWith<UnauthenticatedException> { invoker.invoke(findOrder, 1L, caller = null) }
        assertEquals(listOf("coffee maker", "ball"), invoker.invoke(catalog, Unit, caller = null))
    }

    @Test
    fun aCommand_runsInOneTransaction_andAQueryInNone() = runTest {
        val id = invoker.invoke(placeOrder, Order("someone else", listOf("ball")), caller = "jane")
        assertEquals(1, transactions.opened)
        assertEquals(Order("jane", listOf("ball")), invoker.invoke(findOrder, id, caller = "jane"))
        assertEquals(1, transactions.opened)
    }

    @Test
    fun theHandler_answersForTheCaller_notForWhatTheRequestNames() = runTest {
        val id = invoker.invoke(placeOrder, Order("john", listOf("ball")), caller = "jane")
        assertNull(invoker.invoke(findOrder, id, caller = "john"))
    }

    @Test
    fun aCommand_withoutATransactionService_runsDirectly() = runTest {
        val direct = ActionInvoker(ActionRegistry<String>().apply { on(placeOrder) { 7L } })
        assertEquals(7L, direct.invoke(placeOrder, Order("x", listOf("ball")), caller = "jane"))
    }

    @Test
    fun aDeclaredFailure_reachesTheCallerAsItIs() = runTest {
        val e = assertFailsWith<ActionException> { invoker.invoke(placeOrder, Order("jane", emptyList()), caller = "jane") }
        assertSame(EMPTY_ORDER, e.error)
        assertEquals("An order needs an item", e.message)
    }

    // :: Local runner

    @Test
    fun theLocalRunner_runsForTheApplicationsCaller() = runTest {
        var user: String? = null
        val actions = LocalActionRunner(invoker) { user }
        assertFailsWith<UnauthenticatedException> { actions.run(placeOrder, Order("x", listOf("ball"))) }
        user = "jane"
        val id = actions.run(placeOrder, Order("x", listOf("ball")))
        assertEquals("jane", actions.run(findOrder, id)?.customer)
        assertEquals(listOf("coffee maker", "ball"), actions.run(catalog))
    }

    @Test
    fun theLocalRunner_passesTheRequestAsItIs_orThroughTheCodecs() = runTest {
        val order = Order("jane", listOf("ball"))

        LocalActionRunner(invoker) { "jane" }.run(placeOrder, order)
        assertSame(order, received.last())

        LocalActionRunner(invoker, throughCodecs = true) { "jane" }.run(placeOrder, order)
        assertNotSame(order, received.last())
        assertEquals(order, received.last())
    }

    // :: HTTP runner

    private class RecordingTransport(private val answer: (path: String, body: String) -> ActionAnswer) : ActionTransport {
        val calls = ArrayList<Triple<String, String, Boolean>>()

        override suspend fun post(path: String, body: String, public: Boolean): ActionAnswer {
            calls += Triple(path, body, public)
            return answer(path, body)
        }
    }

    @Test
    fun theHttpRunner_postsTheRequestUnderTheBase_andReadsTheAnswer() = runTest {
        val transport = RecordingTransport { _, _ -> ActionAnswer(200, "42") }
        val id = HttpActionRunner(transport).run(placeOrder, Order("jane", listOf("ball")))

        assertEquals(42L, id)
        assertEquals(Triple("/api/action/order/place", """{"customer":"jane","items":["ball"]}""", false), transport.calls.single())
    }

    @Test
    fun theHttpRunner_sendsAPublicActionWithoutTheSession() = runTest {
        val transport = RecordingTransport { _, _ -> ActionAnswer(200, """["ball"]""") }
        assertEquals(listOf("ball"), HttpActionRunner(transport, basePath = "/x").run(catalog))
        assertEquals(Triple("/x/catalog", "{}", true), transport.calls.single())
    }

    @Test
    fun theHttpRunner_givesADeclaredFailureBackAsTheSameError() = runTest {
        val transport = RecordingTransport { _, _ -> ActionAnswer(409, """{"error":"Out of stock","code":"soldOut"}""") }
        val e = assertFailsWith<ActionException> { HttpActionRunner(transport).run(placeOrder, Order("jane", listOf("ball"))) }
        assertEquals(SOLD_OUT, e.error)
        assertEquals("Out of stock", e.message)
    }

    @Test
    fun theHttpRunner_takesACodeTheActionDoesNotDeclare_byItsStatus() = runTest {
        // a code the action does not declare, or with another status, is not that error
        for (body in listOf("""{"error":"x","code":"other"}""", """{"error":"x","code":"emptyOrder"}""")) {
            val transport = RecordingTransport { _, _ -> ActionAnswer(409, body) }
            assertFailsWith<TransactionConflictException>(body) { HttpActionRunner(transport).run(placeOrder, Order("jane", listOf("ball"))) }
        }
    }

    @Test
    fun theHttpRunner_givesAnUndeclaredFailureBackByItsStatus() = runTest {
        val expected = mapOf(
            400 to InvalidRequestException::class,
            401 to UnauthenticatedException::class,
            403 to AccessDeniedException::class,
            404 to NotFoundException::class,
            429 to TooManyRequestsException::class,
            500 to BusinessException::class,
        )
        for ((status, type) in expected) {
            val transport = RecordingTransport { _, _ -> ActionAnswer(status, """{"error":"refused"}""") }
            val e = assertFailsWith<RuntimeException> { HttpActionRunner(transport).run(findOrder, 1L) }
            assertTrue(type.isInstance(e), "$status gave ${e::class}")
            assertEquals("HTTP $status: refused", e.message)
        }
    }

    @Test
    fun theHttpRunner_keepsABodyThatIsNotJson_asTheMessage() = runTest {
        val transport = RecordingTransport { _, _ -> ActionAnswer(502, "Bad Gateway") }
        val e = assertFailsWith<BusinessException> { HttpActionRunner(transport).run(findOrder, 1L) }
        assertEquals("HTTP 502: Bad Gateway", e.message)
    }

    @Test
    fun theHttpRunner_blamesTheServer_forAnAnswerItsCodecRefuses() = runTest {
        // a codec refuses what it cannot read as the request's fault; read from an answer, it is the server's
        val picky = Action.query<Unit, Long>(
            path = "/picky",
            summary = "Answers a number its codec refuses",
            request = ActionCodec.unit,
            response = object : ActionCodec<Long> {
                override fun write(out: ExtensibleObjectOutput, value: Long) { out.value(value) }
                override fun read(input: ExtensibleObjectInput): Long = throw InvalidRequestException("not a number of mine")
            },
        )
        val transport = RecordingTransport { _, _ -> ActionAnswer(200, "7") }
        val e = assertFailsWith<BusinessException> { HttpActionRunner(transport).run(picky, Unit) }
        assertFalse(e is InvalidRequestException, "not the caller's fault")
        assertTrue(e.message!!.startsWith("The answer of /picky"), e.message)
    }

    @Test
    fun theHttpRunner_refusesAnAnswerThatIsNotWhatTheActionDeclares() = runTest {
        val transport = RecordingTransport { _, _ -> ActionAnswer(200, """{"id":42}""") }
        val e = assertFailsWith<BusinessException> { HttpActionRunner(transport).run(placeOrder, Order("jane", listOf("ball"))) }
        assertIs<BusinessException>(e)
        assertTrue(e.message!!.startsWith("The answer of /order/place"), e.message)
    }

    @Test
    fun aNullableAnswer_isReadAsNothing() = runTest {
        val transport = RecordingTransport { _, _ -> ActionAnswer(200, "null") }
        assertNull(HttpActionRunner(transport).run(findOrder, 1L))
    }
}
