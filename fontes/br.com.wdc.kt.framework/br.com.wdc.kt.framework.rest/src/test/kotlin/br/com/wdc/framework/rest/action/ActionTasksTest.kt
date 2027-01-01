package br.com.wdc.framework.rest.action

import br.com.wdc.framework.api.Api
import br.com.wdc.framework.api.ApiException
import br.com.wdc.framework.api.ApiSession
import br.com.wdc.framework.api.HttpActionRunner
import br.com.wdc.framework.api.SessionTransport
import br.com.wdc.framework.api.sample.OrderQuery
import br.com.wdc.framework.api.server.ApiCall
import br.com.wdc.framework.api.server.ApiContext
import br.com.wdc.framework.api.server.ApiRegistry
import br.com.wdc.framework.api.server.Customer
import br.com.wdc.framework.api.server.Customers
import br.com.wdc.framework.api.server.DirectTransactions
import br.com.wdc.framework.api.server.ItemImport
import br.com.wdc.framework.commons.concurrent.ProgressSink
import br.com.wdc.framework.commons.concurrent.ScheduledExecutor
import br.com.wdc.framework.commons.concurrent.ThreadScheduledExecutor
import br.com.wdc.framework.commons.function.Registration
import br.com.wdc.framework.api.server.ApiDispatcher
import br.com.wdc.framework.api.server.ApiTasks
import br.com.wdc.framework.api.server.OpenApiWriter
import br.com.wdc.framework.rest.testing.RestTestServer
import br.com.wdc.framework.rest.testing.TestResponse
import com.google.gson.JsonParser
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.coroutines.cancellation.CancellationException
import kotlin.test.AfterTest
import kotlin.time.Duration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * An action that reports how far it got, over REST: a request that prefers it is answered with a task, which its
 * owner follows under `/api/tasks` until the answer, and which the runner follows by itself; the caller that no
 * longer wants the answer tells the implementation.
 */
class ActionTasksTest {

    /** Whether the implementation waits for [gate] before each row. */
    @Volatile
    private var gated = false
    private val gate = Channel<Unit>(Channel.UNLIMITED)
    private val rowsDone = AtomicInteger()

    @Volatile
    private var stoppedUnwanted = false

    /** Whether an import waits where it cannot be cancelled, asking only whether it is still wanted. */
    @Volatile
    private var blocking = false
    private val blockingStarted = CountDownLatch(1)

    @Volatile
    private var validTokens = setOf(TOKEN, OTHER_TOKEN)

    /** The client the runner goes over: it notes each request it sends. */
    private val http by lazy { JdkTransport(server.baseUrl) }

    /** The calls the runner sent: the method, the path and the preference. */
    private val requests: List<String>
        get() = http.sent.map { sent ->
            sent.method + " " + sent.path + if (sent.headers[Api.PREFER_HEADER] != null) " " + Api.RESPOND_ASYNC else ""
        }

    /** Whose each token is, while it is valid. */
    private val registry = ApiRegistry({ DirectTransactions }) { token ->
        USERS[token]?.takeIf { token in validTokens }?.let { Customer(it, Customers.idOf(it)) }
    }.apply {
        register(ItemImport, ::ItemImportImpl)
        register(ItemPreview, ::ItemPreviewImpl)
        requireExactly(listOf(ItemImport, ItemPreview))
    }

    private inner class ItemImportImpl(private val context: ApiContext) : ApiCall<ItemImport, Long> {
        override suspend fun run(action: ItemImport): Long {
            val progress = context.progress(action)
            val total = action.rows ?: 0
            // the implementation's own cancellation: a failure of the action, not the server going away
            if (total == -2) throw CancellationException("the import gave up")
            if (total < 0) throw ApiException(Api.Error.INVALID_INPUT, "rows is at least 0")
            if (blocking) {
                blockingStarted.countDown()
                // as a JDBC loop would: no suspension, only the question
                while (progress.wanted) Thread.sleep(5)
                stoppedUnwanted = true
                throw ApiException(Api.Error.UNAVAILABLE)
            }
            for (row in 1..total) {
                if (gated) gate.receive()
                if (!progress.wanted) {
                    stoppedUnwanted = true
                    throw ApiException(Api.Error.UNAVAILABLE)
                }
                rowsDone.incrementAndGet()
                progress.report(ItemImport.Done(row, total))
            }
            return total.toLong()
        }
    }

    private inner class ItemPreviewImpl(private val context: ApiContext) : ApiCall<ItemPreview, Long> {
        override suspend fun run(action: ItemPreview): Long {
            val progress = context.progress(action)
            val total = action.rows ?: 0
            for (row in 1..total) {
                if (gated) gate.receive()
                progress.report(ItemImport.Done(row, total))
            }
            return total.toLong()
        }
    }

    private val scheduler = ThreadScheduledExecutor.ofVirtualThreads("ActionTasksTest")
    /** Kept long enough that no look of a test comes too late, however slow the machine; one test has its own. */
    private val tasks = ApiTasks(scheduler, kept = 30.seconds)

    private fun api(tasks: ApiTasks?) = ApiDispatcher(registry, tasks)

    // an action that does not report, beside the two that do
    private fun document(tasks: Boolean) =
        OpenApiWriter(listOf(OrderQuery, ItemImport, ItemPreview)).also { it.tasks = tasks }

    private val server = RestTestServer(registry, api(tasks))

    @AfterTest
    fun stop() {
        server.close()
        tasks.close()
        scheduler.close()
    }

    // :: The runner over REST

    @Test
    fun theRunner_followsTheTask_untilTheAnswer() = runBlocking<Unit> {
        gated = true
        val reports = LinkedBlockingQueue<ItemImport.Done>()
        val answer = async(Dispatchers.IO) { runner().run(ItemImport(3)) { reports += it } }
        for (row in 1..2) {
            gate.send(Unit)
            assertEquals(ItemImport.Done(row, 3), reports.poll(5, TimeUnit.SECONDS))
        }
        // the last row's report and the answer come together: the runner gives the answer
        gate.send(Unit)
        val outcome = withTimeout(5.seconds) { answer.await() }
        assertEquals(3L, outcome.imported)
        assertTrue(reports.none { it.rows < 3 }, "no report is handed twice")
        assertTrue(Api.RESPOND_ASYNC in requests[0], "it asked for a task: ${requests[0]}")
        assertTrue(requests[1].startsWith("GET /api${Api.TASKS_ROUTE}/"), "then followed it: ${requests[1]}")
    }

    @Test
    fun aSinkNoLongerWanted_stopsTheTask() = runBlocking<Unit> {
        gated = true
        val stillWanted = AtomicBoolean(true)
        val sink = object : ProgressSink<ItemImport.Done> {
            override fun report(value: ItemImport.Done) = stillWanted.set(false)

            override val wanted: Boolean get() = stillWanted.get()
        }
        val answer = async(Dispatchers.IO) { runCatching { runner().run(ItemImport(3), sink) } }
        gate.send(Unit)
        val failure = withTimeout(5.seconds) { answer.await() }.exceptionOrNull()
        assertIs<CancellationException>(failure)
        assertTrue(requests.any { it.startsWith("DELETE /api${Api.TASKS_ROUTE}/") }, "it told the server: $requests")
        gate.send(Unit)
        waitUntil { stoppedUnwanted }
        assertEquals(1, rowsDone.get(), "the implementation stopped at the next row")
    }

    @Test
    fun aTaskWhoseActionFails_answersTheFailure() = runBlocking<Unit> {
        val failure = runCatching { runner().run(ItemImport(-1)) { } }.exceptionOrNull()
        assertEquals(Api.Error.INVALID_INPUT, assertIs<ApiException>(failure).error)
        assertTrue(Api.RESPOND_ASYNC in requests[0])
    }

    // :: The routes

    @Test
    fun withoutThePreference_itAnswersWhenDone() {
        val answer = post(rows = 2)
        assertEquals(200, answer.status)
        assertEquals("2", answer.body)
    }

    @Test
    fun theTaskIsItsOwners_andItsAnswerIsKept() {
        gated = true
        val started = post(rows = 1, prefer = Api.RESPOND_ASYNC)
        assertEquals(202, started.status, started.body)
        assertEquals(Api.RESPOND_ASYNC, started.header("Preference-Applied"))
        val location = assertNotNull(started.header("Location"))
        assertTrue(location.startsWith("/api${Api.TASKS_ROUTE}/"), location)
        assertTrue("\"progress\":null" in started.body, started.body)

        val otherClient = follow(location, client = "client-2").status
        assertEquals(404, otherClient, "another client of the same user does not see it")
        assertEquals(404, follow(location, token = null).status, "nor does the client without its user")
        assertEquals(202, follow(location).status)

        runBlocking { gate.send(Unit) }
        waitUntil { follow(location).status == 200 }
        assertEquals("1", follow(location).body)
        assertEquals(200, follow(location).status, "the answer is kept: asked again, it comes again")
    }

    @Test
    fun anAnswer_isDroppedOnceItsTimeIsUp() {
        val short = ApiTasks(scheduler, kept = 200.milliseconds)
        RestTestServer(registry, api(short)).use { own ->
            fun look(location: String) =
                own.client().bearer(TOKEN).header(Api.CLIENT_ID_HEADER, "client-1").get(location).status
            val started = own.client().bearer(TOKEN).header(Api.CLIENT_ID_HEADER, "client-1")
                .header(Api.PREFER_HEADER, Api.RESPOND_ASYNC).post("/api/items/import?rows=1")
            val location = assertNotNull(started.header("Location"))
            waitUntil { look(location) == 404 }
            waitUntil { short.size == 0 } // and the sweep lets go of it
        }
        short.close()
    }

    @Test
    fun anAnswerPastItsTime_isNotFound_beforeTheSweepDropsIt() {
        // a scheduler that never sweeps: the task past its time is still in the map
        val noSweep = object : ScheduledExecutor by scheduler {
            override fun scheduleWithFixedDelay(command: () -> Unit, initialDelay: Duration, delay: Duration) =
                Registration.noop()
        }
        val short = ApiTasks(noSweep, kept = 200.milliseconds)
        RestTestServer(registry, api(short)).use { own ->
            fun look(location: String) =
                own.client().bearer(TOKEN).header(Api.CLIENT_ID_HEADER, "client-1").get(location).status
            val started = own.client().bearer(TOKEN).header(Api.CLIENT_ID_HEADER, "client-1")
                .header(Api.PREFER_HEADER, Api.RESPOND_ASYNC).post("/api/items/import?rows=1")
            val location = assertNotNull(started.header("Location"))
            waitUntil { short.size == 1 && look(location) == 404 }
            assertEquals(1, short.size, "not swept: it is past its time that answers 404")
        }
        short.close()
    }

    @Test
    fun aTokenNoLongerValid_isRefusedAsExpired() {
        gated = true
        val location = assertNotNull(post(rows = 1, prefer = Api.RESPOND_ASYNC).header("Location"))
        validTokens = emptySet()
        val refused = follow(location)
        assertEquals(401, refused.status)
        assertTrue(Api.Error.SESSION_EXPIRED.code in refused.body, refused.body)
        validTokens = setOf(TOKEN, OTHER_TOKEN)
        runBlocking { gate.send(Unit) }
    }

    @Test
    fun anotherUser_withTheSameClientId_doesNotSeeTheTask() {
        gated = true
        val location = assertNotNull(post(rows = 1, prefer = Api.RESPOND_ASYNC).header("Location"))
        assertEquals(404, follow(location, token = OTHER_TOKEN).status)
        val stopped = server.client().bearer(OTHER_TOKEN).header(Api.CLIENT_ID_HEADER, "client-1").delete(location)
        assertEquals(404, stopped.status)
        assertEquals(202, follow(location).status, "the task is still its owner's")
        runBlocking { gate.send(Unit) }
    }

    @Test
    fun aUserHoldsAtMostSomeTasks_whateverTheClientId_untilTheirAnswersAreRead() {
        // an answer read is kept long enough here for the second look, however slow the machine
        val held = ApiTasks(scheduler, kept = 30.seconds)
        RestTestServer(registry, api(held)).use { own ->
            fun start(client: String, token: String = TOKEN, prefer: String = Api.RESPOND_ASYNC) =
                own.client().bearer(token).header(Api.CLIENT_ID_HEADER, client).header(Api.PREFER_HEADER, prefer)
                    .post("/api/items/import?rows=1")
            fun look(location: String) =
                own.client().bearer(TOKEN).header(Api.CLIENT_ID_HEADER, "client-1").get(location).status

            // done and unread, they still count: a new client id per task changes nothing
            val locations = (1..ApiTasks.HELD_PER_OWNER).map { n ->
                assertNotNull(start("client-$n", prefer = "wait=5, ${Api.RESPOND_ASYNC}").header("Location"))
            }
            waitUntil { rowsDone.get() == ApiTasks.HELD_PER_OWNER }
            val refused = start("client-new")
            assertEquals(429, refused.status)
            assertTrue(Api.Error.TOO_MANY_REQUESTS.code in refused.body, refused.body)
            assertEquals(202, start("client-1", token = OTHER_TOKEN).status, "another user may")

            // one answer read to the end, and it no longer counts: it is still kept, for a look whose answer was lost
            assertEquals(200, look(locations[0]))
            assertEquals(202, start("client-new").status)
            assertEquals(200, look(locations[0]))
        }
        held.close()
    }

    @Test
    fun atTheServersLimit_aNewTaskIsRefused_andNoUnreadAnswerIsDropped() {
        val few = ApiTasks(scheduler, kept = 1.seconds, maxTasks = ApiTasks.HELD_PER_OWNER)
        RestTestServer(registry, api(few)).use { small ->
            fun start(token: String) = small.client().bearer(token).header(Api.CLIENT_ID_HEADER, "client-1")
                .header(Api.PREFER_HEADER, Api.RESPOND_ASYNC).post("/api/items/import?rows=1")
            fun look(location: String) =
                small.client().bearer(TOKEN).header(Api.CLIENT_ID_HEADER, "client-1").get(location)
            val locations = (1..ApiTasks.HELD_PER_OWNER).map { assertNotNull(start(TOKEN).header("Location")) }
            waitUntil { rowsDone.get() == ApiTasks.HELD_PER_OWNER }
            assertEquals(429, start(OTHER_TOKEN).status, "full: refused, rather than dropping another's answer")
            assertTrue(locations.all { look(it).status == 200 }, "every answer is still there")
            assertEquals(202, start(OTHER_TOKEN).status, "the answers read to the end make room")
        }
        few.close()
    }

    @Test
    fun aPublicActionsTask_isItsClients_whetherTheLookCarriesATokenOrNot() {
        gated = true
        val started = server.client().bearer(TOKEN).header(Api.CLIENT_ID_HEADER, "client-1")
            .header(Api.PREFER_HEADER, Api.RESPOND_ASYNC).get("/api/items/preview?rows=1")
        assertEquals(202, started.status, started.body)
        val location = assertNotNull(started.header("Location"))
        assertEquals(202, follow(location).status, "with the token the start did not read")
        assertEquals(202, follow(location, token = null).status, "and without it")
        validTokens = emptySet()
        assertEquals(202, follow(location).status, "a token no longer valid is not read either")
        validTokens = setOf(TOKEN, OTHER_TOKEN)
        assertEquals(404, follow(location, client = "client-2").status, "another client does not see it")
        runBlocking { gate.send(Unit) }
        waitUntil { follow(location).status == 200 }
        assertEquals("1", follow(location, token = null).body)
    }

    @Test
    fun aReportAndTheAnswer_goThroughTheirCodecs() {
        gated = true
        val location = assertNotNull(post(rows = 2, prefer = Api.RESPOND_ASYNC).header("Location"))
        runBlocking { gate.send(Unit) }
        waitUntil { "\"progress\":{\"rows\":1,\"total\":2}" in follow(location).body }
        runBlocking { gate.send(Unit) }
        waitUntil { follow(location).status == 200 }
        assertEquals("2", follow(location).body)
    }

    @Test
    fun theImplementationsOwnCancellation_isAnsweredAsWithoutThePreference() {
        val direct = post(rows = -2)
        val location = assertNotNull(post(rows = -2, prefer = Api.RESPOND_ASYNC).header("Location"))
        waitUntil { follow(location).status != 202 }
        val followed = follow(location)
        assertEquals(direct.status, followed.status, followed.body)
        assertEquals(direct.body, followed.body)
        assertTrue(Api.Error.UNAVAILABLE.code !in followed.body, "it is not the server going away: ${followed.body}")
    }

    @Test
    fun closed_theTasksRunningAreCancelledAndWaitedFor_andANewOneIsRefused() {
        gated = true
        val location = assertNotNull(post(rows = 1, prefer = Api.RESPOND_ASYNC).header("Location"))
        val started = System.nanoTime()
        tasks.close()
        assertTrue(System.nanoTime() - started < 5_000_000_000L, "it waited, but not for ever")
        val ended = follow(location)
        assertEquals(503, ended.status, ended.body)
        assertTrue(Api.Error.UNAVAILABLE.code in ended.body, ended.body)
        val refused = post(rows = 1, prefer = Api.RESPOND_ASYNC)
        assertEquals(503, refused.status, refused.body)
        assertEquals(0, rowsDone.get(), "the cancelled task did not go on")
    }

    @Test
    fun closed_aTaskThatCannotBeCancelled_isToldItIsNoLongerWanted() {
        blocking = true
        assertNotNull(post(rows = 1, prefer = Api.RESPOND_ASYNC).header("Location"))
        assertTrue(blockingStarted.await(5, TimeUnit.SECONDS))

        tasks.close()

        assertTrue(stoppedUnwanted, "the task saw it was no longer wanted, and the close waited for it")
    }

    @Test
    fun aWriteSentAgain_getsTheSameTask() {
        gated = true
        val first = post(rows = 1, prefer = Api.RESPOND_ASYNC, requestId = "request-1")
        val again = post(rows = 1, prefer = Api.RESPOND_ASYNC, requestId = "request-1")
        assertEquals(first.header("Location"), again.header("Location"))
        assertEquals(1, tasks.size)
        runBlocking { gate.send(Unit) }
    }

    @Test
    fun aTaskOnlyGetsAndDeletes() {
        val refused = server.client().bearer(TOKEN).put("/api${Api.TASKS_ROUTE}/x")
        assertEquals(405, refused.status)
        assertEquals("DELETE, GET", refused.header("Allow"))
        assertEquals(404, follow("/api${Api.TASKS_ROUTE}/unknown").status)
    }

    @Test
    fun aDeleteOfATaskDone_dropsIt() {
        val location = assertNotNull(post(rows = 1, prefer = Api.RESPOND_ASYNC).header("Location"))
        waitUntil { follow(location).status == 200 }
        assertEquals(204, client().delete(location).status)
        assertEquals(404, follow(location).status)
    }

    @Test
    fun withoutTasks_itAnswersWhenDone_andThereAreNoTasks() {
        RestTestServer(registry, api(tasks = null)).use { plain ->
            val answer = plain.client().bearer(TOKEN).header(Api.CLIENT_ID_HEADER, "client-1")
                .header(Api.PREFER_HEADER, Api.RESPOND_ASYNC).post("/api/items/import?rows=2")
            assertEquals(200, answer.status)
            assertEquals(404, plain.client().bearer(TOKEN).get("/api${Api.TASKS_ROUTE}/x").status)
        }
    }

    // :: The document

    @Test
    fun anActionThatReports_offersATask_andTheTasksHaveTheirPath() {
        val json = JsonParser.parseString(document(tasks = true).toJson()).asJsonObject
        val importing = json.getAsJsonObject("paths").getAsJsonObject("/items/import").getAsJsonObject("post")
        assertTrue(
            importing.getAsJsonArray("parameters").any {
                it.asJsonObject["name"].asString == Api.PREFER_HEADER && it.asJsonObject["in"].asString == "header"
            },
        )
        val accepted = importing.getAsJsonObject("responses").getAsJsonObject("202")
        assertEquals(
            "#/components/schemas/ItemImportTask",
            accepted.getAsJsonObject("content").getAsJsonObject("application/json")
                .getAsJsonObject("schema")["\$ref"].asString,
        )
        assertNotNull(importing.getAsJsonObject("responses")["429"], "too many tasks")
        val task = json.getAsJsonObject("components").getAsJsonObject("schemas").getAsJsonObject("ItemImportTask")
        val progress = task.getAsJsonObject("properties").getAsJsonObject("progress")
        val report = progress.getAsJsonArray("allOf")[0].asJsonObject
        assertTrue(report["\$ref"].asString.startsWith("#/components/schemas/"), "the report's own schema: $report")
        // the headers the server sends with it
        assertEquals(
            listOf("Location", "Preference-Applied", "Server-Timing"),
            accepted.getAsJsonObject("headers").keySet().toList(),
        )
        val tasksPath = json.getAsJsonObject("paths").getAsJsonObject("${Api.TASKS_ROUTE}/{task}")
        assertEquals("TaskFollow", tasksPath.getAsJsonObject("get")["operationId"].asString)
        assertEquals("TaskStop", tasksPath.getAsJsonObject("delete")["operationId"].asString)
        assertNotNull(
            tasksPath.getAsJsonObject("get").getAsJsonObject("responses").getAsJsonObject("202")
                .getAsJsonObject("headers")["Server-Timing"],
        )
        assertNotNull(
            tasksPath.getAsJsonObject("delete").getAsJsonObject("responses").getAsJsonObject("204")
                .getAsJsonObject("headers")["Server-Timing"],
        )
        assertNull(
            json.getAsJsonObject("paths").getAsJsonObject("/orders/{orderId}").getAsJsonObject("get")
                .getAsJsonObject("responses")["202"],
            "an action that does not report offers no task",
        )
    }

    @Test
    fun withoutTasks_theDocumentOffersNone() {
        val document = document(tasks = false).document().tree
        @Suppress("UNCHECKED_CAST")
        val paths = document["paths"] as Map<String, Map<String, Map<String, Any?>>>
        assertNull(paths["${Api.TASKS_ROUTE}/{task}"])
        @Suppress("UNCHECKED_CAST")
        val responses = paths.getValue("/items/import").getValue("post")["responses"] as Map<String, Any?>
        assertNull(responses["202"])
    }

    // :: Support

    private fun client() = server.client().bearer(TOKEN).header(Api.CLIENT_ID_HEADER, "client-1")

    private fun post(
        rows: Int,
        prefer: String? = null,
        client: String = "client-1",
        requestId: String? = null,
        token: String = TOKEN,
    ) = server.client().bearer(token).header(Api.CLIENT_ID_HEADER, client).header(Api.PREFER_HEADER, prefer)
        .header(Api.REQUEST_ID_HEADER, requestId).post("/api/items/import?rows=$rows")

    private fun follow(location: String, client: String = "client-1", token: String? = TOKEN): TestResponse =
        server.client().bearer(token).header(Api.CLIENT_ID_HEADER, client).get(location)

    /** The runner of one client (`client-1`), for the session of [TOKEN]. */
    private fun runner() = HttpActionRunner(
        SessionTransport(http, session = { ApiSession.bearer(TOKEN) }, clientId = "client-1"),
        pollInterval = 5.milliseconds,
    )

    private fun waitUntil(condition: () -> Boolean) {
        val until = System.nanoTime() + 5_000_000_000L
        while (!condition()) {
            check(System.nanoTime() < until) { "it did not happen" }
            Thread.sleep(5)
        }
    }

    private companion object {
        const val TOKEN = "token-1"
        const val OTHER_TOKEN = "token-2"

        /** Whose each token is. */
        val USERS = mapOf(TOKEN to "jane", OTHER_TOKEN to "john")
    }
}
