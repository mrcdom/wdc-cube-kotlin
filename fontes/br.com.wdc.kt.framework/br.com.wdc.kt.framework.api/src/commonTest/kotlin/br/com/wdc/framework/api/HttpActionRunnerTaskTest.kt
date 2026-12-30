package br.com.wdc.framework.api

import br.com.wdc.framework.commons.concurrent.ProgressSink
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlin.coroutines.cancellation.CancellationException
import kotlin.reflect.typeOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

/**
 * The runner over REST, with an action that reports how far it got: run with a sink, it asks for a task and follows
 * it, handing each new report to the sink, until the answer; without a sink it asks for none.
 */
class HttpActionRunnerTaskTest {

    /** Packs a box, reporting each item packed. */
    data class BoxPack(val items: Int) : ApiAction.Reporting<BoxPack.Outcome, Int> {
        override val contract get() = Contract

        data class Outcome(val packed: Long, val timing: ApiTiming)

        companion object Contract : ActionContract<BoxPack, Long, Outcome>(
            HttpMethod.POST, "/boxes", "box", "Packs a box", answer = answer(Codecs.LONG),
        ) {
            private val items = query("count", ParamType.INT, "How many items")

            init {
                reports(Codecs.INT, typeOf<Int>(), "The items packed")
            }

            override fun write(request: ActionRequest, action: BoxPack) {
                request[items] = action.items
            }

            override fun read(request: ActionRequest) = BoxPack(request[items] ?: 0)

            override fun outcome(reply: ApiReply<Long>) = Outcome(reply.body, reply.timing)
        }
    }

    /** Answers the calls in turn from [answers]; keeps what it was sent. */
    private class Server(private val answers: ArrayDeque<ApiAnswer>, private val now: () -> Long = { 0L }) :
        ActionTransport {
        val calls = ArrayList<ActionCall>()

        /** When each call came, by [now]. */
        val times = ArrayList<Long>()

        override suspend fun send(call: ActionCall): ApiAnswer {
            calls += call
            times += now()
            if (call.method == HttpMethod.DELETE) return ApiAnswer(204, ByteArray(0))
            return answers.removeFirst()
        }
    }

    private fun task(progress: String, headers: Map<String, String> = emptyMap()) =
        ApiAnswer(202, """{"task":"t-1","progress":$progress}""".encodeToByteArray(), headers)

    private fun done(body: String) = ApiAnswer(200, body.encodeToByteArray())

    private fun runner(server: Server, token: String? = "token") =
        HttpActionRunner(server, session = { ApiSession.bearer(token) }, pollInterval = 10.milliseconds)

    @Test
    fun withASink_itAsksForATask_andFollowsIt_untilTheAnswer() = runTest {
        val server = Server(ArrayDeque(listOf(task("null"), task("1"), task("1"), task("2"), done("3"))))
        val reports = ArrayList<Int>()

        val outcome = runner(server).run(BoxPack(3)) { reports += it }

        assertEquals(3L, outcome.packed)
        assertEquals(listOf(1, 2), reports, "each new report once")
        assertTrue(server.calls[0].prefersTask, "it asked for a task")
        assertEquals(HttpMethod.POST, server.calls[0].method)
        val looks = server.calls.drop(1)
        assertEquals(4, looks.size)
        assertTrue(looks.all { it.method == HttpMethod.GET && it.uri == "/api${Api.TASKS_ROUTE}/t-1" }, "$looks")
        assertTrue(looks.all { it.accessToken == "token" && !it.prefersTask })
    }

    @Test
    fun withoutASink_itAsksForNoTask() = runTest {
        val server = Server(ArrayDeque(listOf(done("3"))))
        assertEquals(3L, runner(server).run(BoxPack(3)).packed)
        assertFalse(server.calls.single().prefersTask)
    }

    @Test
    fun aSinkThatListensToNothing_asksForNoTask() = runTest {
        val server = Server(ArrayDeque(listOf(done("3"))))
        assertEquals(3L, runner(server).run(BoxPack(3), ProgressSink.none()).packed)
        assertFalse(server.calls.single().prefersTask)
    }

    @Test
    fun itFollowsTheLocationTheServerGave_fromWhereTheApiBegins() = runTest {
        // a server under a context names it in its Location; the transport's server already holds it
        val started = task("null", mapOf("Location" to "/shop/api${Api.TASKS_ROUTE}/elsewhere"))
        val server = Server(ArrayDeque(listOf(started, task("1"), done("3"))))
        runner(server).run(BoxPack(3)) { }
        assertTrue(server.calls.drop(1).all { it.uri == "/api${Api.TASKS_ROUTE}/elsewhere" }, "${server.calls}")
    }

    @Test
    fun itLooksSoonAfterTheStart_thenEveryInterval() = runTest {
        val server = Server(ArrayDeque(listOf(task("null"), task("1"), done("3")))) { testScheduler.currentTime }
        HttpActionRunner(server, session = { ApiSession.bearer("token") }).run(BoxPack(3)) { }
        assertEquals(listOf(0L, HttpActionRunner.FIRST_LOOK.inWholeMilliseconds, 50L + 250L), server.times)
    }

    @Test
    fun aLookRefusedForNow_isTriedAgain_afterItsRetryAfter() = runTest {
        val body = """{"code":"api.TOO_MANY_REQUESTS"}""".encodeToByteArray()
        val busy = ApiAnswer(429, body, mapOf("Retry-After" to "2"))
        val server = Server(ArrayDeque(listOf(task("null"), busy, task("1"), done("3")))) { testScheduler.currentTime }
        val reports = ArrayList<Int>()
        assertEquals(3L, runner(server).run(BoxPack(3)) { reports += it }.packed)
        assertEquals(listOf(1), reports)
        assertTrue(server.times[2] - server.times[1] >= 2000L, "it waited as told: ${server.times}")
        assertTrue(server.calls.none { it.method == HttpMethod.DELETE })
    }

    @Test
    fun aLookRefusedTooOften_fails_andTheServerIsTold() = runTest {
        val busy = ApiAnswer(503, """{"code":"api.UNAVAILABLE"}""".encodeToByteArray())
        val server = Server(ArrayDeque(listOf(task("null")) + List(HttpActionRunner.LOOKS_REFUSED + 1) { busy }))
        val failure = assertFailsWith<ApiException> { runner(server).run(BoxPack(3)) { } }
        assertEquals(Api.Error.UNAVAILABLE, failure.error)
        assertEquals(HttpActionRunner.LOOKS_REFUSED + 1, server.calls.count { it.method == HttpMethod.GET })
        assertEquals(HttpMethod.DELETE, server.calls.last().method)
    }

    @Test
    fun aFailureWhileItFollows_tellsTheServer() = runTest {
        val server = Server(ArrayDeque(listOf(task("null"), ApiAnswer(202, "[]".encodeToByteArray()))))
        assertFailsWith<IllegalStateException> { runner(server).run(BoxPack(3)) { } }
        assertEquals(HttpMethod.DELETE, server.calls.last().method)
        assertEquals("/api${Api.TASKS_ROUTE}/t-1", server.calls.last().uri)
    }

    @Test
    fun aServerThatAnswersAtOnce_givesTheAnswer() = runTest {
        // a server without tasks answers when the action is done, preference or not
        val server = Server(ArrayDeque(listOf(done("3"))))
        val reports = ArrayList<Int>()
        assertEquals(3L, runner(server).run(BoxPack(3)) { reports += it }.packed)
        assertEquals(emptyList(), reports)
    }

    @Test
    fun aSinkNoLongerWanted_tellsTheServer_andStops() = runTest {
        val server = Server(ArrayDeque(listOf(task("null"), task("1"), task("2"))))
        var wanted = true
        val sink = object : ProgressSink<Int> {
            override fun report(value: Int) {
                wanted = false
            }

            override val wanted: Boolean get() = wanted
        }

        assertFailsWith<CancellationException> { runner(server).run(BoxPack(3), sink) }

        val stop = server.calls.last()
        assertEquals(HttpMethod.DELETE, stop.method)
        assertEquals("/api${Api.TASKS_ROUTE}/t-1", stop.uri)
        assertEquals(1, server.calls.count { it.method == HttpMethod.GET }, "no look after it was no longer wanted")
    }

    @Test
    fun aCallerCancelled_whileItFollows_tellsTheServer() = runTest {
        val server = Server(ArrayDeque(List(1000) { task("null") }))
        val running = async { runner(server).run(BoxPack(3)) { } }
        testScheduler.advanceTimeBy(35)
        running.cancel()
        assertFailsWith<CancellationException> { running.await() }
        assertEquals(HttpMethod.DELETE, server.calls.last().method)
    }

    @Test
    fun aTaskThatIsGone_isNotFound() = runTest {
        val gone = ApiAnswer(404, """{"code":"api.NOT_FOUND"}""".encodeToByteArray())
        val server = Server(ArrayDeque(listOf(task("null"), gone)))
        val failure = assertFailsWith<ApiException> { runner(server).run(BoxPack(3)) { } }
        assertEquals(Api.Error.NOT_FOUND, failure.error)
    }

    @Test
    fun a202ThatIsNoTask_isTheServersMistake() = runTest {
        val server = Server(ArrayDeque(listOf(ApiAnswer(202, "[]".encodeToByteArray()))))
        assertFailsWith<IllegalStateException> { runner(server).run(BoxPack(3)) { } }
    }
}
