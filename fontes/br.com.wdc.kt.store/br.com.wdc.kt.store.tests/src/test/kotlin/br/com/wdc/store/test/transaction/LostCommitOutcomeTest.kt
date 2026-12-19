package br.com.wdc.store.test.transaction

import br.com.wdc.framework.api.ApiAnswer
import br.com.wdc.framework.api.ApiCall
import br.com.wdc.framework.commons.serialization.JsonInputFactory
import br.com.wdc.framework.commons.serialization.installCommon
import br.com.wdc.framework.domain.exception.BusinessException
import br.com.wdc.framework.domain.exception.TransactionConflictException
import br.com.wdc.store.persistence.client.HttpTransport
import br.com.wdc.store.persistence.client.RestTransactionService
import br.com.wdc.framework.domain.exception.AccessDeniedException
import kotlin.coroutines.cancellation.CancellationException
import kotlin.test.assertFailsWith
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * What the client makes of a commit it got no answer for, case by case. The server here is a script: each case says
 * what the commit, the question about its outcome and the rollback answer, and the test reads the calls the client
 * made, in order — which a real server cannot be made to answer on demand (being in the middle of finishing a
 * transaction lasts an instant).
 */
class LostCommitOutcomeTest {

    init {
        JsonInputFactory.installCommon()
    }

    /** A server that answers what the test tells it to, and remembers what it was asked. */
    private class ScriptedServer : HttpTransport {
        override var accessTokenSupplier: (() -> String?)? = null
        override var refreshHandler: (suspend (staleToken: String) -> Boolean)? = null
        override var onAuthFailure: (() -> Unit)? = null
        override val clientId: String = "scripted-client"
        override suspend fun send(call: ApiCall): ApiAnswer = error("unexpected call: ${call.uri}")

        /** The calls made, by the last segment of their path (`begin`, `commit`, `status`, `rollback`). */
        val calls = ArrayList<String>()

        /** The body of each begin, in order. */
        val begins = ArrayList<String>()

        var commit: () -> String = { """{"status":"committed"}""" }
        var rollback: () -> String = { """{"status":"rolledback"}""" }

        /** What each question about the outcome answers, in order; the last one repeats. */
        var statuses: List<() -> ByteArray?> = listOf(saying("unknown"))
        private var asked = 0

        override suspend fun postJson(path: String, body: String): String {
            currentCoroutineContext().ensureActive() // as a real transport: a cancelled coroutine sends nothing
            calls += path.substringAfterLast('/')
            return when (path) {
                "/api/tx/begin" -> {
                    begins += body
                    body // the transaction is opened under the id the client chose
                }
                "/api/tx/commit" -> commit()
                "/api/tx/rollback" -> rollback()
                else -> error("unexpected call: $path")
            }
        }

        override suspend fun getBytes(path: String): ByteArray? {
            check(path == "/api/tx/status") { "unexpected call: $path" }
            currentCoroutineContext().ensureActive()
            calls += "status"
            val answer = statuses[minOf(asked, statuses.size - 1)]
            asked++
            return answer()
        }

        override suspend fun postJsonNullable(path: String, body: String): String? = error("unexpected call: $path")
        override suspend fun postJsonPublic(path: String, body: String): String = error("unexpected call: $path")
        override suspend fun postJsonWithAuth(path: String, body: String, token: String): String = error("unexpected call: $path")
        override suspend fun getJsonPublic(path: String): String = error("unexpected call: $path")
        override suspend fun putBytes(path: String, data: ByteArray): Boolean = error("unexpected call: $path")
    }

    private companion object {
        fun saying(status: String): () -> ByteArray? = { """{"txId":"x","status":"$status"}""".encodeToByteArray() }

        /** The network lost the answer: not something the server said. */
        val noAnswer: () -> String = { throw IllegalStateException("read timed out") }

        /** The server is finishing the transaction right now, or already finished it the other way. */
        val conflict: () -> String = { throw TransactionConflictException("HTTP 409: {\"error\":\"in use\"}") }
    }

    @Test
    fun aCommitWithNoAnswer_thatTheServerStillHasOpen_isRolledBack_andFailsAsItFailed() {
        runBlocking {
            val server = ScriptedServer().apply {
                commit = noAnswer
                statuses = listOf(saying("open"))
            }
            val service = RestTransactionService(server)
            var afterCommitRan = false

            val failure = assertFailsWith<IllegalStateException> {
                service.required { service.afterCommit { afterCommitRan = true } }
            }

            assertEquals("read timed out", failure.message)
            assertEquals(listOf("begin", "commit", "status", "rollback"), server.calls)
            assertFalse(afterCommitRan, "nothing was committed")
        }
    }

    @Test
    fun whileTheServerIsFinishingTheTransaction_theClientAsksAgain_andLearnsItCommitted() {
        runBlocking {
            val server = ScriptedServer().apply {
                commit = noAnswer
                // it says open and refuses the rollback while the commit that did arrive is being carried out
                statuses = listOf(saying("open"), saying("open"), saying("committed"))
                rollback = conflict
            }
            val service = RestTransactionService(server)
            var afterCommitRan = false

            val result = service.required {
                service.afterCommit { afterCommitRan = true }
                "done"
            }

            assertEquals("done", result)
            assertEquals(listOf("begin", "commit", "status", "rollback", "status", "rollback", "status"), server.calls)
            assertTrue(afterCommitRan, "it committed: the tasks waiting for the commit run")
        }
    }

    @Test
    fun aRollbackRefusedForAnyOtherReason_endsTheAsking_andTheCommitFails() {
        runBlocking {
            val server = ScriptedServer().apply {
                commit = noAnswer
                statuses = listOf(saying("open"), saying("committed"))
                rollback = { throw BusinessException("HTTP 500: {\"error\":\"Internal server error\"}") }
            }
            val service = RestTransactionService(server)

            assertFailsWith<IllegalStateException> { service.required { } }

            assertEquals(listOf("begin", "commit", "status", "rollback"), server.calls, "only a conflict is worth asking again")
        }
    }

    @Test
    fun aCommitTheServerDidNotCarryOut_orWhoseOutcomeCannotBeLearned_fails_withNothingLeftToRollBack() {
        runBlocking {
            val outcomes = mapOf<String, () -> ByteArray?>(
                "rolled back" to saying("rolledback"),
                "never seen" to saying("unknown"),
                "no content" to { null },
                "no answer to the question either" to { throw IllegalStateException("connection refused") },
                "an answer that is not the outcome" to { "<html>".encodeToByteArray() },
            )
            for ((case, outcome) in outcomes) {
                val server = ScriptedServer().apply {
                    commit = noAnswer
                    statuses = listOf(outcome)
                }
                val service = RestTransactionService(server)
                var afterCommitRan = false

                val failure = assertFailsWith<IllegalStateException>(case) {
                    service.required { service.afterCommit { afterCommitRan = true } }
                }

                assertEquals("read timed out", failure.message, case)
                assertEquals(listOf("begin", "commit", "status"), server.calls, case)
                assertFalse(afterCommitRan, case)
            }
        }
    }

    @Test
    fun aServerThatNeverSettles_isAskedAFewTimes_andThenTheCommitFails() {
        runBlocking {
            val server = ScriptedServer().apply {
                commit = noAnswer
                statuses = listOf(saying("open"))
                rollback = conflict
            }
            val service = RestTransactionService(server)

            assertFailsWith<IllegalStateException> { service.required { } }

            assertEquals(10, server.calls.count { it == "status" })
            assertEquals(10, server.calls.count { it == "rollback" })
        }
    }

    @Test
    fun aRefusalByTheServerItself_isFinal_itsOutcomeIsNotAskedAbout() {
        runBlocking {
            val server = ScriptedServer().apply {
                commit = { throw AccessDeniedException("HTTP 403: {\"error\":\"Access denied\"}") }
                statuses = listOf(saying("committed"))
            }
            val service = RestTransactionService(server)
            var afterCommitRan = false

            assertFailsWith<AccessDeniedException> {
                service.required { service.afterCommit { afterCommitRan = true } }
            }

            assertEquals(listOf("begin", "commit", "rollback"), server.calls, "the server answered: what it said is what happened")
            assertFalse(afterCommitRan)
        }
    }

    @Test
    fun aCommitRefusedAsAConflict_mayBeBeingCarriedOutByItsOtherSending_andIsAskedAbout() {
        runBlocking {
            val server = ScriptedServer().apply {
                // "being finished; try again": the commit arrived twice, and the first sending is committing
                commit = conflict
                statuses = listOf(saying("committed"))
            }
            val service = RestTransactionService(server)
            var afterCommitRan = false

            val result = service.required {
                service.afterCommit { afterCommitRan = true }
                "done"
            }

            assertEquals("done", result)
            assertEquals(listOf("begin", "commit", "status"), server.calls)
            assertTrue(afterCommitRan, "it committed: the tasks waiting for the commit run")
        }
    }

    @Test
    fun aCommitRefusedAsAConflict_thatDidNotCommit_failsAsItWasRefused() {
        runBlocking {
            val cases = mapOf(
                // doomed by a call that failed inside it: the server rolled it back
                "rolledback" to listOf("begin", "commit", "status"),
                // in use by a request still running: rolled back by the client
                "open" to listOf("begin", "commit", "status", "rollback"),
            )
            for ((status, calls) in cases) {
                val server = ScriptedServer().apply {
                    commit = conflict
                    statuses = listOf(saying(status))
                }
                val service = RestTransactionService(server)
                var afterCommitRan = false

                assertFailsWith<TransactionConflictException>(status) {
                    service.required { service.afterCommit { afterCommitRan = true } }
                }

                assertEquals(calls, server.calls, status)
                assertFalse(afterCommitRan, status)
            }
        }
    }

    // :: Cancellation

    @Test
    fun aBlockCancelledHalfway_stillSendsItsRollback() {
        val server = ScriptedServer()
        val service = RestTransactionService(server)
        runBlocking {
            lateinit var call: Job
            call = launch {
                service.required {
                    call.cancel()
                    yield() // the block learns it was cancelled
                }
            }
            call.join()
        }
        // without it the server holds the transaction, and the user's turn, until it gives it up as abandoned
        assertEquals(listOf("begin", "rollback"), server.calls)
    }

    @Test
    fun aCommitCancelledBeforeItsAnswer_isSettledAllTheSame() {
        for ((status, calls) in mapOf(
            "open" to listOf("begin", "commit", "status", "rollback"),
            "committed" to listOf("begin", "commit", "status"),
        )) {
            val server = ScriptedServer()
            val service = RestTransactionService(server)
            var afterCommitRan = false
            runBlocking {
                lateinit var call: Job
                server.commit = {
                    call.cancel()
                    throw CancellationException("cancelled while waiting for the answer")
                }
                server.statuses = listOf(saying(status))
                call = launch { service.required { service.afterCommit { afterCommitRan = true } } }
                call.join()
            }
            assertEquals(calls, server.calls, status)
            assertEquals(status == "committed", afterCommitRan, "the tasks of what was committed run: $status")
        }
    }

    @Test
    fun everyAnswerOfAProxyInTheServersPlace_isNoAnswer_andTheOutcomeIsAskedAbout() {
        runBlocking {
            for (status in listOf(502, 503, 504)) {
                val server = ScriptedServer().apply {
                    commit = { throw BusinessException("HTTP $status: upstream unavailable") }
                    statuses = listOf(saying("committed"))
                }
                val service = RestTransactionService(server)

                val result = service.required { "done" }

                assertEquals("done", result, "HTTP $status")
                assertEquals(listOf("begin", "commit", "status"), server.calls, "HTTP $status")
            }
        }
    }

    @Test
    fun aTransactionMarkedForRollback_isRolledBack_notCommitted_andTheBlockStillAnswers() {
        runBlocking {
            val server = ScriptedServer()
            val service = RestTransactionService(server)
            var afterCommitRan = false

            val result = service.required { tx ->
                service.afterCommit { afterCommitRan = true }
                tx.setRollbackOnly()
                "answer"
            }

            assertEquals("answer", result)
            assertEquals(listOf("begin", "rollback"), server.calls)
            assertFalse(afterCommitRan)
        }
    }

    @Test
    fun aTransactionOpenedBesideAnother_namesItToTheServer_andOnlyThen() {
        runBlocking {
            val server = ScriptedServer()
            val service = RestTransactionService(server)

            service.required { service.requiresNew { } }

            assertEquals(listOf("begin", "begin", "commit", "commit"), server.calls)
            val outerId = Regex("\"txId\":\"([^\"]+)\"").find(server.begins[0])!!.groupValues[1]
            assertFalse("parentTxId" in server.begins[0], "the outer one is beside no other: ${server.begins[0]}")
            assertTrue("\"parentTxId\":\"$outerId\"" in server.begins[1], server.begins[1])
            assertFalse("\"txId\":\"$outerId\"" in server.begins[1], "an id of its own: ${server.begins[1]}")
        }
    }

    @Test
    fun aTransactionOpenedWhileAnotherIsSetAside_isBesideItToo() {
        runBlocking {
            val server = ScriptedServer()
            val service = RestTransactionService(server)

            service.required {
                // set aside, the outer one still holds the user's turn on the server: unnamed, these would wait for it
                service.notSupported {
                    service.requiresNew { }
                    service.required { }
                }
            }

            assertEquals(listOf("begin", "begin", "commit", "begin", "commit", "commit"), server.calls)
            val outerId = Regex("\"txId\":\"([^\"]+)\"").find(server.begins[0])!!.groupValues[1]
            assertTrue("\"parentTxId\":\"$outerId\"" in server.begins[1], server.begins[1])
            assertTrue("\"parentTxId\":\"$outerId\"" in server.begins[2], server.begins[2])
        }
    }

    @Test
    fun aBeginAnsweredForAnotherTransaction_fails_andTheBlockDoesNotRun() {
        runBlocking {
            val server = object : HttpTransport by ScriptedServer() {
                override suspend fun postJson(path: String, body: String): String = """{"txId":"someone-elses"}"""
            }
            var ran = false

            assertFailsWith<br.com.wdc.framework.domain.transaction.TransactionSystemException> {
                RestTransactionService(server).required { ran = true }
            }

            assertFalse(ran)
        }
    }

    @Test
    fun withoutATransaction_theContextSaysSo_andATaskForAfterTheCommitRunsAtOnce() {
        runBlocking {
            val server = ScriptedServer()
            val service = RestTransactionService(server)
            var ran = false

            assertFalse(service.supports { it.isRollbackOnly() })
            assertFalse(service.notSupported { it.isRollbackOnly() })
            assertFalse(service.never { it.isActive() })
            service.afterCommit { ran = true }

            assertTrue(ran, "there is no commit to wait for")
            assertEquals(emptyList<String>(), server.calls, "nothing of this talks to the server")
        }
    }
}
