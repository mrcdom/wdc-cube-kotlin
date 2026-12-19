package br.com.wdc.framework.api.server

import br.com.wdc.framework.api.Api
import br.com.wdc.framework.api.ApiException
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
    fun aWrite_runsInATransaction_andAReadDoesNot() = runTest {
        var required = 0
        val context = object : br.com.wdc.framework.domain.transaction.TransactionContext {
            override fun setRollbackOnly() {}
            override fun isRollbackOnly() = false
            override fun isActive() = true
        }
        val service = object : TransactionService {
            override suspend fun <T> required(work: suspend (br.com.wdc.framework.domain.transaction.TransactionContext) -> T): T {
                required++
                return work(context)
            }
            override suspend fun <T> requiresNew(work: suspend (br.com.wdc.framework.domain.transaction.TransactionContext) -> T): T = error("not used")
            override suspend fun <T> mandatory(work: suspend (br.com.wdc.framework.domain.transaction.TransactionContext) -> T): T = error("not used")
            override suspend fun <T> supports(work: suspend (br.com.wdc.framework.domain.transaction.TransactionContext) -> T): T = error("not used")
            override suspend fun <T> notSupported(work: suspend (br.com.wdc.framework.domain.transaction.TransactionContext) -> T): T = error("not used")
            override suspend fun <T> never(work: suspend (br.com.wdc.framework.domain.transaction.TransactionContext) -> T): T = error("not used")
            override suspend fun afterCommit(task: suspend () -> Unit) = task()
        }
        val runner = LocalActionRunner(ApiInvoker(shop.registry) { service }) { "jane" }
        runner.run(PlaceOrder(ball))
        runner.run(OrdersQuery())
        assertEquals(1, required)
    }

    @Test
    fun theRegistry_refusesWhatIsNotDeclared_andWhatIsMissing() {
        val e = assertFailsWith<IllegalStateException> { shop.registry.requireExactly(ORDER_CONTRACTS.drop(1)) }
        assertTrue(e.message!!.contains("Not declared"), e.message)
        val missing = assertFailsWith<IllegalStateException> { ApiRegistry<String>().requireExactly(ORDER_CONTRACTS) }
        assertTrue(missing.message!!.contains("Without an implementation"), missing.message)
    }
}
