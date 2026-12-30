package br.com.wdc.framework.rest.action

import br.com.wdc.framework.api.ActionContract
import br.com.wdc.framework.api.ActionRequest
import br.com.wdc.framework.api.ApiAction
import br.com.wdc.framework.api.ApiReply
import br.com.wdc.framework.api.Codecs
import br.com.wdc.framework.api.HttpMethod
import br.com.wdc.framework.api.answer
import br.com.wdc.framework.api.server.ApiCall
import br.com.wdc.framework.api.server.ApiInvoker
import br.com.wdc.framework.api.server.ApiRegistry
import br.com.wdc.framework.domain.transaction.TransactionContext
import br.com.wdc.framework.domain.transaction.TransactionService
import br.com.wdc.framework.rest.RestApi
import br.com.wdc.framework.rest.security.BearerAuthenticator
import br.com.wdc.framework.rest.security.SimplePrincipal
import br.com.wdc.framework.rest.testing.RestTestServer
import com.google.gson.JsonParser
import java.sql.SQLTransientConnectionException
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** A count, public, kept as its write runs: a copy of the call that runs again counts twice. */
private class Count : ApiAction<Long> {
    override val contract get() = Contract

    companion object Contract : ActionContract<Count, Long, Long>(
        HttpMethod.POST, "/counts", "count", "Counts one, for anybody", answer = answer(Codecs.LONG), public = true,
    ) {
        override fun write(request: ActionRequest, action: Count) {}
        override fun read(request: ActionRequest) = Count()
        override fun outcome(reply: ApiReply<Long>) = reply.body
    }
}

/** A public write whose answer must never be given twice (as a sign-in's tokens): a copy runs again. */
private class Mint : ApiAction<Long> {
    override val contract get() = Contract

    companion object Contract : ActionContract<Mint, Long, Long>(
        HttpMethod.POST, "/mints", "count", "Mints a credential", answer = answer(Codecs.LONG), public = true,
        keepsAnswer = false,
    ) {
        override fun write(request: ActionRequest, action: Mint) {}
        override fun read(request: ActionRequest) = Mint()
        override fun outcome(reply: ApiReply<Long>) = reply.body
    }
}

/** A write for a signed-in caller, done in the invoker's transaction. */
private class Touch : ApiAction<Long> {
    override val contract get() = Contract

    companion object Contract : ActionContract<Touch, Long, Long>(
        HttpMethod.POST, "/touches", "count", "Touches, in the invoker's transaction", answer = answer(Codecs.LONG),
    ) {
        override fun write(request: ActionRequest, action: Touch) {}
        override fun read(request: ActionRequest) = Touch()
        override fun outcome(reply: ApiReply<Long>) = reply.body
    }
}

/** A write for a signed-in caller whose implementation opens its own transactions. */
private class OwnTouch : ApiAction<Long> {
    override val contract get() = Contract

    companion object Contract : ActionContract<OwnTouch, Long, Long>(
        HttpMethod.POST, "/own-touches", "count", "Touches, in transactions of its own", answer = answer(Codecs.LONG),
    ) {
        override fun write(request: ActionRequest, action: OwnTouch) {}
        override fun read(request: ActionRequest) = OwnTouch()
        override fun outcome(reply: ApiReply<Long>) = reply.body
    }
}

/** Who opens an action's transaction over REST, and which writes are carried out once per call. */
class ActionRoutesTransactionsTest {

    private val contracts = listOf(Count.Contract, Mint.Contract, Touch.Contract, OwnTouch.Contract)

    private var counted = 0L
    private var opened = 0
    private var depth = 0

    /** The depth of transactions each implementation ran in. */
    private val depths = mutableListOf<Int>()

    private val service = object : TransactionService {
        private val context = object : TransactionContext {
            override fun setRollbackOnly() {}
            override fun isRollbackOnly() = false
            override fun isActive() = true
        }

        override suspend fun <T> required(work: suspend (TransactionContext) -> T): T {
            opened++
            depth++
            try {
                return work(context)
            } finally {
                depth--
            }
        }

        override suspend fun <T> requiresNew(work: suspend (TransactionContext) -> T): T = required(work)
        override suspend fun <T> mandatory(work: suspend (TransactionContext) -> T): T = error("not used")
        override suspend fun <T> supports(work: suspend (TransactionContext) -> T): T = error("not used")
        override suspend fun <T> notSupported(work: suspend (TransactionContext) -> T): T = error("not used")
        override suspend fun <T> never(work: suspend (TransactionContext) -> T): T = error("not used")
        override suspend fun afterCommit(task: suspend () -> Unit) = task()
    }

    private val registry = ApiRegistry<String>().apply {
        register(Count, { Counting(keepsDepth = true) })
        register(Mint, { Counting(keepsDepth = false) })
        register(Touch, { Counting(keepsDepth = true) })
        register(OwnTouch, { Counting(keepsDepth = true) }, ownTransactions = true)
        requireExactly(contracts)
    }

    /** The implementation of each action here: counts one, and keeps the depth of transactions it ran in. */
    private inner class Counting(private val keepsDepth: Boolean) : ApiCall<Any?, Long> {
        override suspend fun run(action: Any?): Long {
            if (keepsDepth) depths += depth
            return ++counted
        }
    }

    /** Set: reading the token's session fails as a database out of reach does. */
    private var sessionsDown = false

    private val server = RestTestServer(RestApi {
        security {
            authenticator = BearerAuthenticator { token ->
                if (sessionsDown) throw IllegalStateException("Failed to open/join transaction", SQLTransientConnectionException("Connection is not available"))
                SimplePrincipal(token.removePrefix("user-")).takeIf { token.startsWith("user-") }
            }
        }
        transactions { service = this@ActionRoutesTransactionsTest.service }
        actions(ApiInvoker(registry) { this@ActionRoutesTransactionsTest.service }, contracts) { call -> call.principal?.id }
    })

    @AfterTest
    fun stop() {
        server.close()
    }

    @Test
    fun aWrite_runsInTheInvokersTransactionOnly_andOneThatOwnsItsTransactions_inNone() {
        val jane = server.client().bearer("user-jane")
        assertEquals(200, jane.post("/api/touches", "").status)
        assertEquals(listOf(1), depths, "one transaction, the invoker's: the route opens none")
        assertEquals(1, opened)

        assertEquals(200, jane.post("/api/own-touches", "").status)
        assertEquals(listOf(1, 0), depths, "the implementation opens its own, over REST as in process")
        assertEquals(1, opened)
    }

    @Test
    fun aPublicWrite_isCarriedOutOncePerCall_forTheClientThatSentIt() {
        val client = server.client().header("X-Client-Id", "tab-1").header("X-Request-Id", "call-1")
        assertEquals("1", client.post("/api/counts", "").body)
        assertEquals("1", client.post("/api/counts", "").body, "a copy gets the first one's answer")
        assertEquals(1L, counted)

        // the same call's id from another client is another call: never the address
        val other = server.client().header("X-Client-Id", "tab-2").header("X-Request-Id", "call-1")
        assertEquals("2", other.post("/api/counts", "").body)
        // and a client that does not say who it is runs each call as it comes
        val anonymous = server.client().header("X-Request-Id", "call-1")
        assertEquals("3", anonymous.post("/api/counts", "").body)
        assertEquals("4", anonymous.post("/api/counts", "").body)
    }

    /**
     * Without a token the owner is only what the client says it is: a client that chose the same ids as another, with
     * another request, does not get the answer kept for it (a sign-in's, with its tokens).
     */
    @Test
    fun aPublicWriteKept_goesBackOnlyToACopyOfTheSameRequest() {
        val first = server.client().header("X-Client-Id", "app").header("X-Request-Id", "1")
        assertEquals("1", first.post("/api/counts", "{\"login\":\"jane\"}").body)
        assertEquals("1", first.post("/api/counts", "{\"login\":\"jane\"}").body, "a copy of the same request")
        val sameIds = server.client().header("X-Client-Id", "app").header("X-Request-Id", "1")
        assertEquals("2", sameIds.post("/api/counts", "{\"login\":\"john\"}").body, "the same ids, another request")
        assertEquals(2L, counted)
    }

    /** A write that gives credentials keeps no answer: a copy, even one captured on the way, runs again. */
    @Test
    fun aWriteThatKeepsNoAnswer_runsAgain_forACopyToTheLetter() {
        val client = server.client().header("X-Client-Id", "tab-1").header("X-Request-Id", "call-1")
        assertEquals("1", client.post("/api/mints", "{}").body)
        assertEquals("2", client.post("/api/mints", "{}").body, "its own one-time checks are what refuse a copy")
    }

    @Test
    fun theDataOutOfReach_whileTheTokensSessionIsRead_isUnavailable_notTheServersMistake() {
        sessionsDown = true
        val response = server.client().bearer("user-jane").post("/api/touches", "")
        // the pipeline's failure has a code too
        assertEquals(503, response.status)
        assertEquals("api.UNAVAILABLE", JsonParser.parseString(response.body).asJsonObject["code"].asString, response.body)
        assertEquals(0L, counted)
    }
}
