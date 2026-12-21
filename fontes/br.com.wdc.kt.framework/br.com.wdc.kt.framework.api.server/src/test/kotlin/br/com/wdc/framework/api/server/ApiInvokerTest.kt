package br.com.wdc.framework.api.server

import br.com.wdc.framework.api.Api
import br.com.wdc.framework.api.ApiException
import br.com.wdc.framework.domain.exception.OfflineException
import br.com.wdc.framework.domain.transaction.TransactionService
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ApiInvokerTest {

    private val shop = ShopImpls()
    private val jane = LocalActionRunner(shop.invoker, throughCodecs = true) { "jane" }
    private val john = LocalActionRunner(shop.invoker) { "john" }
    private val nobody = LocalActionRunner(shop.invoker) { null }

    private val ball = OrderStructs.Order("someone else", listOf("ball"))

    @Test
    fun anAction_runsForTheCaller_notForWhomTheRequestNames() = runTest {
        val placed = jane.run(PlaceOrder(ball))
        assertEquals(1L, placed.orderId)
        assertEquals("jane", jane.run(OrderQuery(1)).order.customer)
        assertEquals(Api.Error.SESSION_EXPIRED, assertFailsWith<ApiException> { nobody.run(OrderQuery(1)) }.error)
        assertEquals(OrderStructs.Error.NOT_FOUND, assertFailsWith<ApiException> { john.run(OrderQuery(1)) }.error, "someone else's is none")
    }

    @Test
    fun theQueryAndThePath_reachTheImplementation_throughTheCodecs() = runTest {
        jane.run(PlaceOrder(ball))
        jane.run(PlaceOrder(ball.copy(items = listOf("cup"))))
        assertEquals(listOf("cup"), jane.run(OrdersQuery(item = "cup")).orders.single().items)
        assertEquals(listOf("ball"), jane.run(OrdersQuery(ids = listOf(1))).orders.single().items)
        jane.run(OrderForget(1))
        assertEquals(listOf(2L), shop.orders.keys.toList())
        assertContentEquals(byteArrayOf(1, 2, 3), nobody.run(LogoQuery()).image)
    }

    @Test
    fun aDeclaredFailure_leavesAsItIs() = runTest {
        val e = assertFailsWith<ApiException> { jane.run(PlaceOrder(ball.copy(items = listOf("sold out")))) }
        assertEquals(OrderStructs.Error.SOLD_OUT, e.error)
        assertEquals(mapOf("item" to "ball"), e.params)
    }

    @Test
    fun aFailureTheActionDoesNotDeclare_isTheServersMistake() = runTest {
        // PlaceOrder declares EMPTY_ORDER and SOLD_OUT, not NOT_FOUND
        shop.undeclared = true
        val e = assertFailsWith<ApiException> { jane.run(PlaceOrder(ball)) }
        assertEquals(Api.Error.INTERNAL, e.error)
        assertEquals(Api.Error.INTERNAL.message, e.message, "the detail stays in the log")
        assertEquals(OrderStructs.Error.NOT_FOUND, (e.cause as ApiException).error, "the original is kept as the cause")
    }

    @Test
    fun theDomainsFailures_areTheApiErrorsTheyMean() = runTest {
        shop.offline = true
        assertEquals(Api.Error.UNAVAILABLE, assertFailsWith<ApiException> { jane.run(PlaceOrder(ball)) }.error)
        shop.offline = false
        shop.failing = true
        val internal = assertFailsWith<ApiException> { jane.run(PlaceOrder(ball)) }
        assertEquals(Api.Error.INTERNAL, internal.error)
        assertEquals(Api.Error.INTERNAL.message, internal.message, "the detail stays in the log")
    }

    @Test
    fun aCallerThatCannotBeFoundOut_failsAsTheActionWould_andIsNotAskedForAPublicOne() = runTest {
        var asked = 0
        val unreachable = LocalActionRunner(shop.invoker) {
            asked++
            throw OfflineException(IllegalStateException("the sessions cannot be read"))
        }
        assertContentEquals(byteArrayOf(1, 2, 3), unreachable.run(LogoQuery()).image)
        assertEquals(0, asked, "a public action needs no caller")
        assertEquals(Api.Error.UNAVAILABLE, assertFailsWith<ApiException> { unreachable.run(OrderQuery(1)) }.error)
        assertEquals(1, asked)
    }

    /** A transaction service that only counts the transactions asked of it. */
    private fun countingTransactions(onRequired: () -> Unit): TransactionService {
        val context = object : br.com.wdc.framework.domain.transaction.TransactionContext {
            override fun setRollbackOnly() {}
            override fun isRollbackOnly() = false
            override fun isActive() = true
        }
        return object : TransactionService {
            override suspend fun <T> required(work: suspend (br.com.wdc.framework.domain.transaction.TransactionContext) -> T): T {
                onRequired()
                return work(context)
            }
            override suspend fun <T> requiresNew(work: suspend (br.com.wdc.framework.domain.transaction.TransactionContext) -> T): T = error("not used")
            override suspend fun <T> mandatory(work: suspend (br.com.wdc.framework.domain.transaction.TransactionContext) -> T): T = error("not used")
            override suspend fun <T> supports(work: suspend (br.com.wdc.framework.domain.transaction.TransactionContext) -> T): T = error("not used")
            override suspend fun <T> notSupported(work: suspend (br.com.wdc.framework.domain.transaction.TransactionContext) -> T): T = error("not used")
            override suspend fun <T> never(work: suspend (br.com.wdc.framework.domain.transaction.TransactionContext) -> T): T = error("not used")
            override suspend fun afterCommit(task: suspend () -> Unit) = task()
        }
    }

    @Test
    fun aWrite_runsInATransaction_andAReadDoesNot() = runTest {
        var required = 0
        val service = countingTransactions { required++ }
        val runner = LocalActionRunner(ApiInvoker(shop.registry) { service }) { "jane" }
        runner.run(PlaceOrder(ball))
        runner.run(OrdersQuery())
        assertEquals(1, required)
    }

    @Test
    fun aWriteThatOwnsItsTransactions_runsInNoneOfTheInvokers() = runTest {
        var required = 0
        val service = countingTransactions { required++ }
        // a write whose failure must leave something behind: it opens its own transactions, if any
        val registry = ApiRegistry<String>().apply { on(PlaceOrder, ownTransactions = true) { 7L } }
        val placed = LocalActionRunner(ApiInvoker(registry) { service }) { "jane" }.run(PlaceOrder(ball))
        assertEquals(7L, placed.orderId)
        assertEquals(0, required)
    }

    @Test
    fun theRegistry_refusesWhatIsNotDeclared_andWhatIsMissing() {
        val e = assertFailsWith<IllegalStateException> { shop.registry.requireExactly(ORDER_CONTRACTS.drop(1)) }
        assertTrue(e.message!!.contains("Not declared"), e.message)
        val missing = assertFailsWith<IllegalStateException> { ApiRegistry<String>().requireExactly(ORDER_CONTRACTS) }
        assertTrue(missing.message!!.contains("Without an implementation"), missing.message)
    }
}
