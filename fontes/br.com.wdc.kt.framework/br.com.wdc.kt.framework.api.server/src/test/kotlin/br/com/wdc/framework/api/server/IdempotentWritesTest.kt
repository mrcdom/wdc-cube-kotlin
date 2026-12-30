package br.com.wdc.framework.api.server

import br.com.wdc.framework.api.Api
import br.com.wdc.framework.api.ApiException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield

/** What [IdempotentWrites] keeps, for how long, and what it does with a copy it cannot answer. */
class IdempotentWritesTest {

    private val owner = "user:1"

    private fun answer(text: String, status: Int = 200) = ApiResponse(status, "text/plain", text.toByteArray(), emptyMap())

    private val ApiResponse.text get() = String(body)

    // :: How long, and how many

    @Test
    fun anAnswerIsKeptForTheRetention_andTheCallIsCarriedOutAgainAfterIt() {
        runBlocking {
            var now = 1_000_000L
            val writes = IdempotentWrites(retentionMs = 10_000L, clock = { now })
            var runs = 0
            suspend fun call(): String = writes.run(owner, "call", "POST /counts") { answer("${++runs}") }.text

            assertEquals("1", call())
            now += 10_000L
            assertEquals("1", call(), "at the end of the retention the answer is still the first one")
            assertEquals(1, writes.size)
            now += 5_000L
            assertEquals("2", call(), "past it, the same id is a new call")
        }
    }

    @Test
    fun pastTheMostAnswersItKeeps_theOldestGoFirst() {
        runBlocking {
            var now = 1_000_000L
            val writes = IdempotentWrites(maxAnswers = 4, clock = { now })
            val carriedOut = ArrayList<String>()
            suspend fun call(id: String): String = writes.run(owner, id, "POST /counts") {
                carriedOut += id
                answer(id)
            }.text

            for (id in listOf("a", "b", "c", "d")) {
                call(id)
                now += 1L
            }
            call("e")
            assertEquals(3, writes.size, "the older half went, to make room")

            call("d")
            call("c")
            assertEquals(listOf("a", "b", "c", "d", "e"), carriedOut, "the newest are still answered from memory")
            call("a")
            assertEquals(listOf("a", "b", "c", "d", "e", "a"), carriedOut, "the oldest is a new call again")
        }
    }

    // :: What makes two requests the same call

    @Test
    fun theSameId_isTheSameCall_onlyWhenItAsksForTheSameThing() {
        runBlocking {
            val writes = IdempotentWrites()
            val carriedOut = mutableListOf<String>()
            suspend fun send(call: String): String = writes.run(owner, "one-id", call) {
                carriedOut += call
                answer("answer of $call")
            }.text
            // an address longer than what the key holds as it is: these two differ only at the very end
            val long = "POST /orders/" + "9".repeat(400)

            assertEquals("answer of POST /orders/1", send("POST /orders/1"))
            assertEquals("answer of POST /orders/2", send("POST /orders/2"))
            assertEquals("answer of DELETE /orders/1", send("DELETE /orders/1"))
            assertEquals("answer of POST /orders/1?force=true", send("POST /orders/1?force=true"))
            assertEquals("answer of ${long}1", send(long + "1"))
            assertEquals("answer of ${long}2", send(long + "2"))
            assertEquals(6, carriedOut.size)

            // each of them again is a copy: answered, not carried out
            assertEquals("answer of POST /orders/1", send("POST /orders/1"))
            assertEquals("answer of DELETE /orders/1", send("DELETE /orders/1"))
            assertEquals("answer of ${long}2", send(long + "2"))
            assertEquals(6, carriedOut.size)
        }
    }

    // :: What is kept

    @Test
    fun anAnswerThatIsARefusal_isNotKept_andASuccessfulOneIs() {
        runBlocking {
            val writes = IdempotentWrites()
            var runs = 0

            repeat(2) {
                val refusal = writes.run(owner, "refused", "POST /orders") {
                    runs++
                    answer("sold out", status = 409)
                }
                assertEquals(409, refusal.status)
            }
            assertEquals(2, runs, "a write that answered with a refusal left nothing behind")

            val created = writes.run(owner, "created", "POST /orders") {
                runs++
                answer("row", status = 201)
            }
            val copy = writes.run(owner, "created", "POST /orders") {
                runs++
                answer("another row", status = 201)
            }
            assertSame(created, copy)
            assertEquals(3, runs)
        }
    }

    // :: A copy that arrives while the first runs

    @Test
    fun aCopy_givesUpWaitingForAFirstThatDoesNotEnd_withoutBeingCarriedOut() {
        runBlocking {
            val writes = IdempotentWrites(waitMs = 50L)
            val started = CompletableDeferred<Unit>()
            val mayEnd = CompletableDeferred<Unit>()
            var copies = 0
            val first = async {
                writes.run(owner, "slow", "POST /orders") {
                    started.complete(Unit)
                    mayEnd.await()
                    answer("first")
                }
            }
            started.await()

            val waited = assertFailsWith<ApiException> {
                writes.run(owner, "slow", "POST /orders") {
                    copies++
                    answer("copy")
                }
            }
            assertEquals(Api.Error.IN_PROGRESS, waited.error)
            mayEnd.complete(Unit)
            assertEquals("first", first.await().text)
            val late = writes.run(owner, "slow", "POST /orders") {
                copies++
                answer("copy")
            }
            assertEquals("first", late.text, "once the first ended, its answer is the copy's")
            assertEquals(0, copies)
        }
    }

    @Test
    fun aCopyWaitingForAFirstThatFails_isCarriedOut() {
        runBlocking {
            val writes = IdempotentWrites()
            val started = CompletableDeferred<Unit>()
            val mayFail = CompletableDeferred<Unit>()
            val first = async {
                runCatching {
                    writes.run(owner, "call", "POST /orders") {
                        started.complete(Unit)
                        mayFail.await()
                        throw IllegalStateException("failed after starting")
                    }
                }
            }
            started.await()
            val copy = async { writes.run(owner, "call", "POST /orders") { answer("carried out") } }
            // lets the copy reach the wait for the first one
            yield()
            mayFail.complete(Unit)

            assertTrue(first.await().exceptionOrNull() is IllegalStateException)
            assertEquals("carried out", copy.await().text, "the first left nothing behind: the copy is the write")
            val again = writes.run(owner, "call", "POST /orders") { answer("a third time") }
            assertEquals("carried out", again.text)
        }
    }
}
