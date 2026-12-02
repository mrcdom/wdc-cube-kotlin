package br.com.wdc.framework.rest.transaction

import br.com.wdc.framework.persistence.transaction.RemoteTransactionCoordinatorImpl
import br.com.wdc.framework.persistence.transaction.RemoteTransactionOptions
import br.com.wdc.framework.persistence.transaction.TransactionScope
import br.com.wdc.framework.persistence.transaction.TransactionServiceImpl
import br.com.wdc.framework.rest.RestApi
import br.com.wdc.framework.rest.security.BearerAuthenticator
import br.com.wdc.framework.rest.security.SimplePrincipal
import br.com.wdc.framework.rest.testing.RestTestServer
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import org.h2.jdbcx.JdbcDataSource

class RestTransactionsTest {

    private val dataSource = JdbcDataSource().apply {
        setURL("jdbc:h2:mem:rest-tx-${UUID.randomUUID()};DB_CLOSE_DELAY=-1")
        user = "sa"
        password = "sa"
    }.also { ds -> ds.connection.use { it.createStatement().execute("CREATE TABLE T (ID INT PRIMARY KEY)") } }

    private val coordinator = RemoteTransactionCoordinatorImpl({ dataSource }, RemoteTransactionOptions.defaults())

    private fun insert(id: Int) {
        val connection = TransactionScope.current()?.connection() ?: error("no transaction")
        connection.prepareStatement("INSERT INTO T (ID) VALUES (?)").use {
            it.setInt(1, id)
            it.executeUpdate()
        }
    }

    private fun ids(): List<Int> = dataSource.connection.use { idsOn(it) }

    private fun idsOn(c: java.sql.Connection): List<Int> =
        c.createStatement().executeQuery("SELECT ID FROM T ORDER BY ID").use { rs -> buildList { while (rs.next()) add(rs.getInt(1)) } }

    /** A read as a repository does it: on the current transaction's connection, if there is one. */
    private fun idsInCurrentTxOrCommitted(): List<Int> = TransactionScope.current()?.connection()?.let { idsOn(it) } ?: ids()

    private val api = RestApi {
        transactions {
            service = TransactionServiceImpl { dataSource }
            coordinator = this@RestTransactionsTest.coordinator
        }
        post("/rows/{id}", transactional = true) { call ->
            insert(call.pathInt("id"))
            insert(call.pathInt("id") + 1000)
            if (call.query("fail") != null) throw IllegalStateException("failed after writing")
            mapOf("ok" to true)
        }
        delete("/rows/{id}", transactional = true) { call ->
            val connection = TransactionScope.current()?.connection() ?: error("no transaction")
            val id = call.pathInt("id")
            mapOf("deleted" to connection.createStatement().use { it.executeUpdate("DELETE FROM T WHERE ID IN ($id, ${id + 1000})") })
        }
        get("/rows") { call -> call.inRemoteTransaction { idsInCurrentTxOrCommitted() } }
        post("/slow/{id}", transactional = true) { call ->
            slowStarted.countDown()
            slowMayEnd.await(10, TimeUnit.SECONDS)
            insert(call.pathInt("id"))
            mapOf("written" to slowRuns.incrementAndGet())
        }
        RemoteTransactionRoutes.register(this, transactions)
    }

    private val slowStarted = CountDownLatch(1)
    private val slowMayEnd = CountDownLatch(1)
    private val slowRuns = AtomicInteger()

    private val server = RestTestServer(api)

    @AfterTest
    fun stop() {
        server.close()
    }

    @Test
    fun theHeader_onAServerWithoutRemoteTransactions_isRefused() {
        // the client believes it is in a transaction: a write made outside it could not be undone
        val plain = RestApi {
            transactions { service = TransactionServiceImpl { dataSource } }
            post("/rows/{id}", transactional = true) { call -> insert(call.pathInt("id")); mapOf("ok" to true) }
            get("/rows") { call -> call.inRemoteTransaction { idsInCurrentTxOrCommitted() } }
        }
        RestTestServer(plain).use { server ->
            assertEquals(400, server.client().header("X-Tx-Id", "abc").post("/rows/1").status)
            assertEquals(400, server.client().header("X-Tx-Id", "abc").get("/rows").status)
            assertEquals(emptyList(), ids(), "nothing written")
            // without the header, as before
            assertEquals(200, server.client().post("/rows/2").status)
            assertEquals(200, server.client().get("/rows").status)
        }
    }

    @Test
    fun perRequest_commitsOnSuccess_andRollsBackOnFailure_withoutTheHeader() {
        assertEquals(200, server.client().post("/rows/1").status)
        assertEquals(500, server.client().post("/rows/2?fail=1").status)
        assertEquals(listOf(1, 1001), ids())
    }

    @Test
    fun remoteTransaction_joinsTheWrites_andTheClientDecides() {
        val client = server.client().header("X-Client-Id", "c1")
        val txId = client.post("/api/tx/begin", """{"txId":"tx-of-the-test"}""").json().asJsonObject["txId"].asString
        client.header("X-Tx-Id", txId)
        assertEquals(200, client.post("/rows/5").status)
        assertEquals(200, client.post("/rows/6").status)
        assertEquals(emptyList(), ids(), "nothing committed before the commit")

        // the same owner, without the header, with the transaction open: refused
        assertEquals(409, server.client().header("X-Client-Id", "c1").post("/rows/7").status)
        // another owner is not affected
        assertEquals(200, server.client().header("X-Client-Id", "c2").post("/rows/8").status)

        assertEquals("""{"status":"open"}""", client.get("/api/tx/status").body)
        assertEquals("""{"status":"committed"}""", client.post("/api/tx/commit").body)
        assertEquals(listOf(5, 6, 8, 1005, 1006, 1008), ids())
    }

    @Test
    fun readWithTheHeader_seesTheTransactionsOwnWrites() {
        val client = server.client().header("X-Client-Id", "c1")
        val txId = client.post("/api/tx/begin", """{"txId":"tx-of-the-test"}""").json().asJsonObject["txId"].asString
        client.header("X-Tx-Id", txId)
        client.post("/rows/5")

        assertEquals("[5,1005]", client.get("/rows").body, "inside the transaction")
        assertEquals("[]", server.client().header("X-Client-Id", "c2").get("/rows").body, "outside it, only what is committed")
        // a read does not hold the transaction: the commit right after is not "in use"
        assertEquals("""{"status":"committed"}""", client.post("/api/tx/commit").body)
        assertEquals("[5,1005]", server.client().get("/rows").body)
    }

    @Test
    fun remoteTransaction_rollback_andForeignOwner() {
        val client = server.client().header("X-Client-Id", "c1")
        val txId = client.post("/api/tx/begin", """{"txId":"tx-of-the-test"}""").json().asJsonObject["txId"].asString
        client.header("X-Tx-Id", txId)
        client.post("/rows/9")
        assertEquals(403, server.client().header("X-Client-Id", "intruso").header("X-Tx-Id", txId).post("/api/tx/commit").status)
        // a request without the header is malformed (400), not a refusal of access (403)
        for (op in listOf("commit", "rollback")) {
            assertEquals(400, server.client().post("/api/tx/$op").status, "$op without X-Tx-Id")
        }
        assertEquals(400, server.client().get("/api/tx/status").status, "status without X-Tx-Id")
        assertEquals("""{"status":"rolledback"}""", client.post("/api/tx/rollback").body)
        assertEquals(emptyList(), ids())
    }

    // :: The client names the transaction it begins

    @Test
    fun begin_takesTheClientsId_andTheSameBeginAgainIsTheSameTransaction() {
        val client = server.client().header("X-Client-Id", "c1")
        assertEquals(400, client.post("/api/tx/begin").status, "the client names the transaction")
        assertEquals(400, client.post("/api/tx/begin", """{"txId":"not a token"}""").status)

        assertEquals("""{"txId":"tx-1"}""", client.post("/api/tx/begin", """{"txId":"tx-1"}""").body)
        // the answer was lost, and the client asks again
        assertEquals("""{"txId":"tx-1"}""", client.post("/api/tx/begin", """{"txId":"tx-1"}""").body)
        // someone else's id, and an id already finished
        assertEquals(409, server.client().header("X-Client-Id", "c2").post("/api/tx/begin", """{"txId":"tx-1"}""").status)
        client.header("X-Tx-Id", "tx-1").post("/api/tx/rollback")
        assertEquals(409, client.header("X-Tx-Id", null).post("/api/tx/begin", """{"txId":"tx-1"}""").status)
    }

    @Test
    fun aBeginWhoseAnswerWasLost_isRolledBackByItsId_evenBeforeItArrives() {
        val client = server.client().header("X-Client-Id", "c1")
        assertEquals("""{"status":"rolledback"}""", client.header("X-Tx-Id", "lost").post("/api/tx/rollback").body)
        assertEquals(409, client.header("X-Tx-Id", null).post("/api/tx/begin", """{"txId":"lost"}""").status, "the begin arriving late")
        // a write of that client is not held back by a transaction nobody will finish
        assertEquals(200, client.post("/rows/1").status)
    }

    @Test
    fun aSecondBeginOfTheSameCaller_waitsItsTurn_andOneBesideTheFirstDoesNot() {
        val quick = RemoteTransactionCoordinatorImpl({ dataSource }, RemoteTransactionOptions(queueWaitMs = 300))
        val api = RestApi {
            transactions {
                service = TransactionServiceImpl { dataSource }
                coordinator = quick
            }
            RemoteTransactionRoutes.register(this, transactions)
        }
        RestTestServer(api).use { server ->
            val client = server.client().header("X-Client-Id", "c1")
            assertEquals(200, client.post("/api/tx/begin", """{"txId":"outer"}""").status)
            // a requiresNew names the transaction it is opened beside
            assertEquals(200, client.post("/api/tx/begin", """{"txId":"inner","parentTxId":"outer"}""").status)
            // one of its own waits for the turn, and gives up with the seconds to wait
            val refused = client.post("/api/tx/begin", """{"txId":"another"}""")
            assertEquals(429, refused.status)
            assertEquals("1", refused.header("Retry-After"))
            for (txId in listOf("inner", "outer")) client.header("X-Tx-Id", txId).post("/api/tx/rollback")
        }
    }

    @Test
    fun theTurnIsTheUsers_whateverTheClient_andEachAnonymousClientHasItsOwn() {
        val quick = RemoteTransactionCoordinatorImpl({ dataSource }, RemoteTransactionOptions(queueWaitMs = 300))
        val api = RestApi {
            security {
                authenticator = BearerAuthenticator { token -> SimplePrincipal(token) }
                permitAll("/api/tx/**")
            }
            transactions {
                service = TransactionServiceImpl { dataSource }
                coordinator = quick
            }
            RemoteTransactionRoutes.register(this, transactions)
        }
        RestTestServer(api).use { server ->
            val desktop = server.client().bearer("u1").header("X-Client-Id", "desktop")
            val web = server.client().bearer("u1").header("X-Client-Id", "web")
            assertEquals(200, desktop.post("/api/tx/begin", """{"txId":"from-desktop"}""").status)
            // another client header does not get the same user a second transaction of their own
            assertEquals(429, web.post("/api/tx/begin", """{"txId":"from-web"}""").status)

            // callers with no user are told apart by the client, and one does not take the turn of another
            val anonymousA = server.client().header("X-Client-Id", "a")
            val anonymousB = server.client().header("X-Client-Id", "b")
            assertEquals(200, anonymousA.post("/api/tx/begin", """{"txId":"from-a"}""").status)
            assertEquals(200, anonymousB.post("/api/tx/begin", """{"txId":"from-b"}""").status)

            desktop.header("X-Tx-Id", "from-desktop").post("/api/tx/rollback")
            anonymousA.header("X-Tx-Id", "from-a").post("/api/tx/rollback")
            anonymousB.header("X-Tx-Id", "from-b").post("/api/tx/rollback")
        }
    }

    // :: A write is carried out once per call

    @Test
    fun theSameCallAgain_getsTheFirstAnswer_andIsNotCarriedOutTwice() {
        val client = server.client().header("X-Client-Id", "c1").header("X-Request-Id", "call-1")
        val first = client.post("/rows/1")
        // the HTTP client sent it again: its connection dropped before the response
        val copy = client.post("/rows/1")
        assertEquals(200, first.status)
        assertEquals(200, copy.status, "carried out twice, it would fail on the key")
        assertEquals(first.body, copy.body)
        assertEquals(listOf(1, 1001), ids())

        // the id is the caller's: the same one from another caller is another call
        assertEquals(200, server.client().header("X-Client-Id", "c2").header("X-Request-Id", "call-1").post("/rows/2").status)
        assertEquals(listOf(1, 2, 1001, 1002), ids())
        // without an id, or without a caller to tell apart, a call runs as it comes
        assertEquals(500, server.client().header("X-Client-Id", "c1").post("/rows/1").status)
        assertEquals(500, server.client().header("X-Request-Id", "call-1").post("/rows/1").status)
        assertEquals(400, client.header("X-Request-Id", "x".repeat(65)).post("/rows/3").status)
    }

    @Test
    fun theSameIdOnAnotherMethodOrAddress_isAnotherCall_andIsCarriedOut() {
        val client = server.client().header("X-Client-Id", "c1").header("X-Request-Id", "call-4")
        assertEquals("""{"ok":true}""", client.post("/rows/1").body)

        // another path of the same route: answered with the first one's answer, row 2 would never be written
        assertEquals(200, client.post("/rows/2").status)
        assertEquals(listOf(1, 2, 1001, 1002), ids())
        // another method on the same path
        assertEquals("""{"deleted":2}""", client.delete("/rows/1").body)
        assertEquals(listOf(2, 1002), ids())
        // another query string: carried out, it fails on the key of the row already there
        assertEquals(500, client.post("/rows/2?audit=1").status)

        // and the call sent again, to the letter, still gets its first answer
        assertEquals("""{"ok":true}""", client.post("/rows/2").body)
        assertEquals("""{"deleted":2}""", client.delete("/rows/1").body)
        assertEquals(listOf(2, 1002), ids())
    }

    @Test
    fun aWriteThatFailed_leftNothingBehind_andTheSameCallAgainIsCarriedOut() {
        val client = server.client().header("X-Client-Id", "c1").header("X-Request-Id", "call-2")
        assertEquals(500, client.post("/rows/3?fail=1").status)
        assertEquals(emptyList(), ids())
        assertEquals(200, client.post("/rows/3").status)
        assertEquals(listOf(3, 1003), ids())
    }

    @Test
    fun aCopyThatArrivesWhileTheFirstRuns_waitsForItsAnswer() {
        val executor = Executors.newFixedThreadPool(2)
        try {
            fun call() = server.client().header("X-Client-Id", "c1").header("X-Request-Id", "call-3").post("/slow/7")
            val first = executor.submit<String> { call().body }
            assertEquals(true, slowStarted.await(5, TimeUnit.SECONDS))
            val copy = executor.submit<String> { call().body }
            Thread.sleep(150)
            slowMayEnd.countDown()
            assertEquals("""{"written":1}""", first.get(5, TimeUnit.SECONDS))
            assertEquals("""{"written":1}""", copy.get(5, TimeUnit.SECONDS))
            assertEquals(1, slowRuns.get())
        } finally {
            slowMayEnd.countDown()
            executor.shutdownNow()
        }
    }
}
