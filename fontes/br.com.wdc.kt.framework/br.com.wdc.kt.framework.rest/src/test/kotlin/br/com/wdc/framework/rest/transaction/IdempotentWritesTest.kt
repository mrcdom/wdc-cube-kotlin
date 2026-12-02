package br.com.wdc.framework.rest.transaction

import br.com.wdc.framework.domain.exception.TransactionConflictException
import br.com.wdc.framework.rest.RestResponse
import java.io.ByteArrayInputStream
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

    // :: How long, and how many

    @Test
    fun anAnswerIsKeptForTheRetention_andTheCallIsCarriedOutAgainAfterIt() {
        runBlocking {
            var now = 1_000_000L
            val writes = IdempotentWrites(retentionMs = 10_000L, clock = { now })
            var runs = 0
            suspend fun call(): Int = writes.once(ownerKey = owner, requestId = "call") { ++runs }

            assertEquals(1, call())
            now += 10_000L
            assertEquals(1, call(), "at the end of the retention the answer is still the first one")
            assertEquals(1, writes.size)
            now += 5_000L
            assertEquals(2, call(), "past it, the same id is a new call")
        }
    }

    @Test
    fun pastTheMostAnswersItKeeps_theOldestGoFirst() {
        runBlocking {
            var now = 1_000_000L
            val writes = IdempotentWrites(maxAnswers = 4, clock = { now })
            val carriedOut = ArrayList<String>()
            suspend fun call(id: String): String = writes.once(ownerKey = owner, requestId = id) {
                carriedOut += id
                id
            }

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
            suspend fun send(call: String?): String {
                val answer = writes.once(
                    ownerKey = owner,
                    requestId = "one-id",
                    call = call,
                ) {
                    carriedOut += call.toString()
                    "answer of $call"
                }
                return answer
            }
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

            // a caller that tells nothing but the id: the id alone is the call
            assertEquals("answer of null", send(null))
            assertEquals("answer of null", send(null))
            assertEquals(7, carriedOut.size)
        }
    }

    // :: What is kept

    @Test
    fun anAnswerThatIsARefusal_isNotKept_andASuccessfulOneIs() {
        runBlocking {
            val writes = IdempotentWrites()
            var runs = 0

            repeat(2) {
                // kept in a value: as the last expression of `repeat`, the answer would be read as Unit
                val refusal: RestResponse = writes.once(ownerKey = owner, requestId = "refused") {
                    runs++
                    RestResponse.status(409)
                }
                assertEquals(409, refusal.status)
            }
            assertEquals(2, runs, "a write that answered with a refusal left nothing behind")

            val created = writes.once(ownerKey = owner, requestId = "created") {
                runs++
                RestResponse.created("row")
            }
            val copy = writes.once(ownerKey = owner, requestId = "created") {
                runs++
                RestResponse.created("another row")
            }
            assertSame(created, copy)
            assertEquals(3, runs)
        }
    }

    @Test
    fun aWriteThatAnsweredWithAStream_isNotCarriedOutAgain_andItsCopyIsRefused() {
        runBlocking {
            val writes = IdempotentWrites()
            var runs = 0

            writes.once(ownerKey = owner, requestId = "stream") {
                runs++
                ByteArrayInputStream(byteArrayOf(1))
            }
            assertFailsWith<TransactionConflictException> {
                writes.once(ownerKey = owner, requestId = "stream") {
                    runs++
                    ByteArrayInputStream(byteArrayOf(1))
                }
            }

            writes.once(ownerKey = owner, requestId = "wrapped") {
                runs++
                RestResponse.ok(ByteArrayInputStream(byteArrayOf(1)))
            }
            assertFailsWith<TransactionConflictException> {
                writes.once(ownerKey = owner, requestId = "wrapped") {
                    runs++
                    RestResponse.ok(ByteArrayInputStream(byteArrayOf(1)))
                }
            }
            assertEquals(2, runs, "a stream cannot be given twice, and the write is not made twice either")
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
                writes.once(ownerKey = owner, requestId = "slow") {
                    started.complete(Unit)
                    mayEnd.await()
                    "first"
                }
            }
            started.await()

            assertFailsWith<TransactionConflictException> {
                writes.once(ownerKey = owner, requestId = "slow") {
                    copies++
                    "copy"
                }
            }
            mayEnd.complete(Unit)
            assertEquals("first", first.await())
            val late = writes.once(ownerKey = owner, requestId = "slow") {
                copies++
                "copy"
            }
            assertEquals("first", late, "once the first ended, its answer is the copy's")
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
                    writes.once<String>(ownerKey = owner, requestId = "call") {
                        started.complete(Unit)
                        mayFail.await()
                        throw IllegalStateException("failed after starting")
                    }
                }
            }
            started.await()
            val copy = async { writes.once(ownerKey = owner, requestId = "call") { "carried out" } }
            // lets the copy reach the wait for the first one
            yield()
            mayFail.complete(Unit)

            assertTrue(first.await().exceptionOrNull() is IllegalStateException)
            assertEquals("carried out", copy.await(), "the first left nothing behind: the copy is the write")
            val again = writes.once(ownerKey = owner, requestId = "call") { "a third time" }
            assertEquals("carried out", again)
        }
    }
}
