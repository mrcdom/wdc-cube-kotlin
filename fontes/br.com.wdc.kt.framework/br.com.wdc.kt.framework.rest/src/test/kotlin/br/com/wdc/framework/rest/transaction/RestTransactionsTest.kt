package br.com.wdc.framework.rest.transaction

import br.com.wdc.framework.persistence.transaction.TransactionScope
import br.com.wdc.framework.persistence.transaction.TransactionServiceImpl
import br.com.wdc.framework.rest.RestApi
import br.com.wdc.framework.rest.testing.RestTestServer
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.h2.jdbcx.JdbcDataSource

class RestTransactionsTest {

    private val dataSource = JdbcDataSource().apply {
        setURL("jdbc:h2:mem:rest-tx-${UUID.randomUUID()};DB_CLOSE_DELAY=-1")
        user = "sa"
        password = "sa"
    }.also { ds -> ds.connection.use { it.createStatement().execute("CREATE TABLE T (ID INT PRIMARY KEY)") } }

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

    private val api = RestApi {
        transactions {
            service = TransactionServiceImpl { dataSource }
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
        post("/slow/{id}", transactional = true) { call ->
            slowStarted.countDown()
            slowMayEnd.await(10, TimeUnit.SECONDS)
            insert(call.pathInt("id"))
            mapOf("written" to slowRuns.incrementAndGet())
        }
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
    fun perRequest_commitsOnSuccess_andRollsBackOnFailure_withoutTheHeader() {
        assertEquals(200, server.client().post("/rows/1").status)
        assertEquals(500, server.client().post("/rows/2?fail=1").status)
        assertEquals(listOf(1, 1001), ids())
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
        // and so does a caller with no owner, who is not deduplicated but is told the id is not one
        val ownerless = server.client().header("X-Request-Id", "x".repeat(65)).post("/rows/3")
        assertEquals(400, ownerless.status)
        assertTrue("X-Request-Id is longer than 64" in ownerless.body, ownerless.body)
        assertEquals(listOf(1, 2, 1001, 1002), ids(), "neither was carried out")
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
    fun theSameQueryInAnotherOrder_isTheSameCall() {
        val client = server.client().header("X-Client-Id", "c1").header("X-Request-Id", "call-order")
        assertEquals("""{"ok":true}""", client.post("/rows/5?a=1&b=2&a=3").body)

        // the names in another order, each name's values in the same order: the first answer, row 5 not written again
        assertEquals("""{"ok":true}""", client.post("/rows/5?b=2&a=1&a=3").body)
        // a name's values in another order are another call: carried out, it fails on the key of the row already there
        assertEquals(500, client.post("/rows/5?a=3&b=2&a=1").status)
        assertEquals(listOf(5, 1005), ids())
    }

    @Test
    fun anEncodedSeparator_isNotTheSeparator() {
        val client = server.client().header("X-Client-Id", "c1").header("X-Request-Id", "call-encoded")
        assertEquals("""{"ok":true}""", client.post("/rows/6?a=1%26b=2").body)

        // one name whose value holds `&` is not two names: carried out, it fails on the key of the row already there
        assertEquals(500, client.post("/rows/6?a=1&b=2").status)
        assertEquals(listOf(6, 1006), ids())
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
