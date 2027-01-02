package br.com.wdc.framework.api.server

import br.com.wdc.framework.api.*
import br.com.wdc.framework.api.sample.CatalogQuery
import br.com.wdc.framework.api.sample.LogoQuery
import br.com.wdc.framework.api.sample.OrderForget
import br.com.wdc.framework.api.sample.OrderQuery
import br.com.wdc.framework.api.sample.OrderStructs
import br.com.wdc.framework.api.sample.OrdersQuery
import br.com.wdc.framework.api.sample.PlaceOrder
import br.com.wdc.framework.domain.exception.OfflineException
import br.com.wdc.framework.domain.exception.AccessDeniedException
import br.com.wdc.framework.domain.exception.InvalidRequestException
import br.com.wdc.framework.domain.exception.NotFoundException
import br.com.wdc.framework.domain.exception.TooManyRequestsException
import java.sql.SQLException
import java.sql.SQLNonTransientConnectionException
import java.sql.SQLTransientConnectionException
import br.com.wdc.framework.domain.transaction.TransactionService
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ApiInvokerTest {

    private val shop = Shop()
    private val jane = runnerFor(shop.invoker, "jane", throughCodecs = true)
    private val john = runnerFor(shop.invoker, "john")
    private val nobody = runnerFor(shop.invoker, null)

    private val ball = OrderStructs.Order("someone else", listOf("ball"))

    @Test
    fun aRegistry_takesNoImplementationAfterItStarted() {
        val registry = ApiRegistry({ DirectTransactions }, Customers)
        registry.register(CatalogQuery.Contract, { Answering(listOf("ball")) })
        registry.requireExactly(listOf(CatalogQuery.Contract))
        assertFailsWith<IllegalStateException> { registry.register(LogoQuery.Contract, { Answering(ByteArray(0)) }) }
        registry.requireExactly(listOf(CatalogQuery.Contract))
    }

    @Test
    fun aRegistry_givesNoInvokerBeforeItStarted() = runTest {
        val registry = ApiRegistry({ countingTransactions {} }, Customers)
        registry.register(CatalogQuery.Contract, { Answering(listOf("ball")) })

        val e = assertFailsWith<IllegalStateException> { registry.invoker() }
        assertTrue("requireExactly" in e.message.orEmpty(), e.message)

        registry.requireExactly(listOf(CatalogQuery.Contract))
        assertEquals(listOf("ball"), runnerFor(registry.invoker(), null).run(CatalogQuery()).items)
    }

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
        assertEquals(listOf(2L), shop.orders.ids)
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
        val mistaken = Shop(placeOrder = { Failing(ApiException(OrderStructs.Error.NOT_FOUND, "No such order 7")) })
        val e = assertFailsWith<ApiException> {
            runnerFor(mistaken.invoker, "jane", throughCodecs = true).run(PlaceOrder(ball))
        }
        assertEquals(Api.Error.INTERNAL, e.error)
        assertEquals(Api.Error.INTERNAL.message, e.message, "the detail stays in the log")
        assertEquals(OrderStructs.Error.NOT_FOUND, (e.cause as ApiException).error, "the original is kept as the cause")
    }

    @Test
    fun theDomainsFailures_areTheApiErrorsTheyMean() = runTest {
        shop.orders.outOfReach = true
        assertEquals(Api.Error.UNAVAILABLE, assertFailsWith<ApiException> { jane.run(PlaceOrder(ball)) }.error)
        val buggy = Shop(placeOrder = { Failing(IllegalStateException("a bug")) })
        val buggyJane = runnerFor(buggy.invoker, "jane", throughCodecs = true)
        val internal = assertFailsWith<ApiException> { buggyJane.run(PlaceOrder(ball)) }
        assertEquals(Api.Error.INTERNAL, internal.error)
        assertEquals(Api.Error.INTERNAL.message, internal.message, "the detail stays in the log")
    }

    /** The domain's own text may tell what the caller may not know: it goes with the item's, but for a refused request. */
    @Test
    fun theDomainsFailures_goWithTheItemsOwnText_butARefusedRequestKeepsItsDetail() {
        val secret = "user 7 (jane@example.com) has no order 42"
        fun failure(e: Throwable) = shop.invoker.failureOf(GuardedOrder, e)
        for ((domain, error) in listOf(
            NotFoundException(secret) to Api.Error.NOT_FOUND,
            AccessDeniedException(secret) to Api.Error.FORBIDDEN,
            TooManyRequestsException(secret, retryAfterSeconds = 30) to Api.Error.TOO_MANY_REQUESTS,
        )) {
            val e = failure(domain)
            assertEquals(error, e.error, domain.toString())
            assertEquals(error.message, e.message, "the domain's text stays in the server: $domain")
        }
        assertEquals(mapOf("seconds" to "30"), failure(TooManyRequestsException(secret, retryAfterSeconds = 30)).params)
        assertEquals("quantity must be at least 1", failure(InvalidRequestException("quantity must be at least 1")).message)
        for (blank in listOf("", "   "))
            assertEquals(Api.Error.INVALID_INPUT.message, failure(InvalidRequestException(blank)).message, "a blank detail: '$blank'")
    }

    /** What comes from an implementation is answered only when its action declares it: else it is the server's mistake. */
    @Test
    fun aForbiddenANotFoundOrATooMany_theActionDoesNotDeclare_isTheServersMistake() {
        fun failure(e: Throwable) = shop.invoker.failureOf(PlaceOrder, e)
        for (undeclared in listOf(
            NotFoundException("no order 42"),
            AccessDeniedException("not yours"),
            TooManyRequestsException("slow down", retryAfterSeconds = 30),
            ApiException(Api.Error.FORBIDDEN),
        )) assertEquals(Api.Error.INTERNAL, failure(undeclared).error, undeclared.toString())
        // what the framework answers by itself needs no declaring
        assertEquals(Api.Error.SESSION_EXPIRED, failure(ApiException(Api.Error.SESSION_EXPIRED)).error)
        assertEquals(Api.Error.INVALID_INPUT, failure(InvalidRequestException("bad")).error)
    }

    @Test
    fun theDataOutOfReach_isUnavailable_whereverItIsAmongTheCauses() {
        fun failure(e: Throwable) = shop.invoker.failureOf(PlaceOrder, e)
        val outages = listOf(
            OfflineException(null),
            // the pool that waited for a connection, under what the persistence wraps it in
            IllegalStateException("Failed to open/join transaction", SQLTransientConnectionException("Connection is not available")),
            RuntimeException("query failed", SQLException("Connection refused", "08001")),
            RuntimeException(SQLNonTransientConnectionException("Database is closed")),
            // the server shut down under the query
            RuntimeException(SQLException("terminating connection due to administrator command", "57P01")),
            // the outage in the chain of the driver's exception
            SQLException("batch failed", "42000").apply { nextException = SQLException("I/O error", "08006") },
        )
        for (outage in outages) assertEquals(Api.Error.UNAVAILABLE, failure(outage).error, outage.toString())
        // a statement the database refuses is a mistake, not an outage; so is a protocol violation a client may cause,
        // and a socket refused by another service
        for (mistake in listOf(
            RuntimeException(SQLException("syntax error", "42000")),
            RuntimeException(SQLException("Tried to send an out-of-range integer as a 2-byte value", "08P01")),
            RuntimeException(java.net.ConnectException("Connection refused")),
        )) assertEquals(Api.Error.INTERNAL, failure(mistake).error, mistake.toString())
    }

    @Test
    fun aCallerThatCannotBeFoundOut_failsAsTheActionWould_andIsNotAskedForAPublicOne() = runTest {
        var asked = 0
        val sessionsOutOfReach = Shop(authenticator = {
            asked++
            throw OfflineException(IllegalStateException("the sessions cannot be read"))
        })
        val unreachable = runnerFor(sessionsOutOfReach.invoker, "jane")
        assertContentEquals(byteArrayOf(1, 2, 3), unreachable.run(LogoQuery()).image)
        assertEquals(0, asked, "a public action needs no caller")
        assertEquals(Api.Error.UNAVAILABLE, assertFailsWith<ApiException> { unreachable.run(OrderQuery(1)) }.error)
        assertEquals(1, asked)
    }

    @Test
    fun anAuthenticatorsFailure_isItsOwnRefusal_orUnavailable_orInternal_neverADomainRefusal() {
        fun failureOf(thrown: Throwable) =
            assertFailsWith<ApiException> { Shop(authenticator = { throw thrown }).invoker.callerOf("jane") }

        // its own refusal goes as it is
        val expired = ApiException(Api.Error.SESSION_EXPIRED)
        assertTrue(expired === failureOf(expired))
        // the sessions out of reach: a dependency's failure
        assertEquals(Api.Error.UNAVAILABLE, failureOf(OfflineException(IllegalStateException("down"))).error)
        // a domain's refusal is no refusal an action declares for its token: the server's mistake
        for (domain in listOf(
            AccessDeniedException("no"),
            NotFoundException("no such session"),
            InvalidRequestException("bad token"),
            TooManyRequestsException("slow down", 30),
            IllegalStateException("a bug"),
        )) assertEquals(Api.Error.INTERNAL, failureOf(domain).error, domain.toString())
    }

    @Test
    fun theCaller_isWhomTheRegistrysAuthenticatorTells_anyUserItTellsIncluded() = runTest {
        // a user without an id is still a caller: what it may do is the implementation's to decide
        val anonymousUser = Shop(authenticator = { token -> Customer("guest", userId = null).takeIf { token == "guest" } })
        assertEquals(null, anonymousUser.invoker.callerOf(null))
        assertEquals(null, anonymousUser.invoker.callerOf("  "), "a blank token is no token")
        assertEquals(null, anonymousUser.invoker.callerOf("other"))
        val guest = LocalActionRunner(anonymousUser.invoker, session = { ApiSession.bearer("guest") })
        assertEquals(1L, guest.run(PlaceOrder(ball)).orderId)
        assertEquals("guest", guest.run(OrderQuery(1)).order.customer)
    }

    /** A session whose token renews once, to [renewed]. */
    private class OnceRenewed(var token: String?, private val renewed: String = Customers.tokenOf("jane")) : ApiSession {
        var renewals = 0
        override val accessToken: String? get() = token
        override suspend fun renew(refused: String): Boolean {
            renewals++
            if (token == renewed) return true
            token = renewed
            return renewals == 1
        }
    }

    @Test
    fun aTokenRefusedAsExpired_isRenewedOnce_andTheActionRunsAgain_asOverRest() = runTest {
        jane.run(PlaceOrder(ball))
        // "old" names no one, and the token it is renewed to names jane
        val session = OnceRenewed("old")
        val runner = LocalActionRunner(shop.invoker, session = { session })

        assertEquals("jane", runner.run(OrderQuery(1)).order.customer)
        assertEquals(1, session.renewals)

        // a session renewed but still refused is not renewed again in the same call
        val stuck = OnceRenewed("old", renewed = "still-old")
        val refusing = LocalActionRunner(shop.invoker, session = { stuck })
        assertEquals(Api.Error.SESSION_EXPIRED, assertFailsWith<ApiException> { refusing.run(OrderQuery(1)) }.error)
        assertEquals(1, stuck.renewals)

        // without a token there is nothing to renew
        val none = OnceRenewed(null)
        assertFailsWith<ApiException> { LocalActionRunner(shop.invoker, session = { none }).run(OrderQuery(1)) }
        assertEquals(0, none.renewals)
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
        val runner = runnerFor(Shop(transactions = service).invoker, "jane")
        runner.run(PlaceOrder(ball))
        runner.run(OrdersQuery())
        assertEquals(1, required)
    }

    @Test
    fun aWriteThatOwnsItsTransactions_runsInNoneOfTheInvokers() = runTest {
        var required = 0
        val service = countingTransactions { required++ }
        // a write whose failure must leave something behind: it opens its own transactions, if any
        val registry = ApiRegistry({ service }, Customers)
            .registerOwnTransactions(PlaceOrder, { Answering(7L) })
            .requireExactly(listOf(PlaceOrder))
        val placed = runnerFor(registry.invoker(), "jane").run(PlaceOrder(ball))
        assertEquals(7L, placed.orderId)
        assertEquals(0, required)
    }

    /** Erased, so a test can make an implementation answer nothing where the contract promises an answer. */
    @Suppress("UNCHECKED_CAST")
    private fun <T> nothing(): T = null as T

    @Test
    fun anAnswerMissing_whereTheActionPromisesOne_isRefused_asOverRest() = runTest {
        val registry = ApiRegistry({ countingTransactions {} }, Customers)
            .register(PlaceOrder, { Answering(nothing<Long>()) })
            .requireExactly(listOf(PlaceOrder))
        val e = assertFailsWith<IllegalStateException> { runnerFor(registry.invoker(), "jane").run(PlaceOrder(ball)) }
        assertTrue(e.message!!.contains("POST /orders (PlaceOrder) answered no body"), e.message)
    }

    @Test
    fun theRegistryServesExactlyTheDeclaredActions() {
        val missing = assertFailsWith<IllegalStateException> {
            ApiRegistry({ DirectTransactions }, Customers)
                .register(CatalogQuery.Contract, { Answering(listOf("ball")) })
                .requireExactly(listOf(CatalogQuery.Contract, OrderForget.Contract))
        }
        assertTrue(
            missing.message!!.contains("Without an implementation: [DELETE /orders/{orderId} (OrderForget)]"),
            missing.message,
        )

        val extra = assertFailsWith<IllegalStateException> {
            ApiRegistry({ DirectTransactions }, Customers)
                .register(CatalogQuery.Contract, { Answering(listOf("ball")) })
                .register(OrderForget.Contract, { Answering(Unit) })
                .requireExactly(listOf(CatalogQuery.Contract))
        }
        assertTrue(extra.message!!.contains("Not declared: [DELETE /orders/{orderId} (OrderForget)]"), extra.message)

        val twice = assertFailsWith<IllegalStateException> {
            ApiRegistry({ DirectTransactions }, Customers)
                .register(GuardedOrder, { Answering(1L) })
                .register(OtherGuardedOrder, { Answering(1L) })
                .requireExactly(listOf(GuardedOrder, OtherGuardedOrder))
        }
        assertTrue(
            twice.message!!.contains("The same method and route twice: [POST /guarded-orders (GuardedOrder, OtherGuardedOrder)]"),
            twice.message,
        )

        // the same contract declared twice is one action, at its own route
        ApiRegistry({ DirectTransactions }, Customers)
            .register(CatalogQuery.Contract, { Answering(listOf("ball")) })
            .requireExactly(listOf(CatalogQuery.Contract, CatalogQuery.Contract))
    }
}

/** An action that declares the failures that come from an implementation. */
private data class GuardedOrder(val orderId: Long) : ApiAction<Long> {
    override val contract get() = Contract

    companion object Contract : ActionContract<GuardedOrder, Long, Long>(
        HttpMethod.POST, "/guarded-orders", "order", "Guards an order",
        answer = answer(Codecs.LONG), errors = listOf(Api.Error.FORBIDDEN, Api.Error.NOT_FOUND, Api.Error.TOO_MANY_REQUESTS),
    ) {
        override fun write(request: ActionRequest, action: GuardedOrder) {}
        override fun read(request: ActionRequest) = GuardedOrder(0)
        override fun outcome(reply: ApiReply<Long>) = reply.body
    }
}

/** Another action at [GuardedOrder]'s method and route. */
private data class OtherGuardedOrder(val orderId: Long) : ApiAction<Long> {
    override val contract get() = Contract

    companion object Contract : ActionContract<OtherGuardedOrder, Long, Long>(
        HttpMethod.POST, "/guarded-orders", "order", "Guards an order again", answer = answer(Codecs.LONG),
    ) {
        override fun write(request: ActionRequest, action: OtherGuardedOrder) {}
        override fun read(request: ActionRequest) = OtherGuardedOrder(0)
        override fun outcome(reply: ApiReply<Long>) = reply.body
    }
}
