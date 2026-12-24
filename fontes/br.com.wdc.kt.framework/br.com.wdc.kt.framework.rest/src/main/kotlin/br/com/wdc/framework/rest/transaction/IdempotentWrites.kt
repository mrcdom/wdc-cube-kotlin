package br.com.wdc.framework.rest.transaction

import br.com.wdc.framework.domain.exception.InvalidRequestException
import br.com.wdc.framework.domain.exception.TransactionConflictException
import br.com.wdc.framework.rest.RestResponse
import java.io.InputStream
import java.security.MessageDigest
import java.util.HexFormat
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Carries a write out once per request, however many times it arrives.
 *
 * A client sends each call with an id of its own (`X-Request-Id`). An HTTP client may send a call again by itself — a
 * browser does, when the connection it reused drops before the response — and the server may have carried the first
 * one out: the write would be made twice. Here the answer of a write that succeeded is kept, for its requester (the
 * owner key: the caller and its client), its id and what it asked for (the method and the address), for [retentionMs]: the
 * same call again gets that answer, and is not carried out. One that comes while the first is still running waits for
 * it.
 *
 * The id alone does not make two requests the same call: a copy an HTTP client sends by itself is the same request,
 * to the letter. The same id on another route, or on another address of the same route, is another call, and is
 * carried out — answering it with what a different write returned would tell the client that something it asked for
 * was done when it was not.
 *
 * A write that failed is not kept: it left nothing behind (its transaction rolled back), so the same call again is carried out. A call with no id, or from a requester with no key (no
 * principal and no client header), runs as it comes.
 *
 * What is kept is the value the handler returned, rendered again for the copy. A stream cannot be rendered twice: the
 * copy of a write that answered with one is refused (409) instead of carried out again.
 *
 * The answers live in this instance's memory: an API client stays on one instance, and a repeated call comes right
 * after the first.
 *
 * @param retentionMs how long an answer is kept: a call sent again comes within seconds
 * @param maxAnswers how many answers at most: past it, the oldest go first
 * @param waitMs how long a repeated call waits for the first one to finish
 * @param clock the time in milliseconds; a test passes its own
 */
class IdempotentWrites(
    private val retentionMs: Long = 120_000L,
    private val maxAnswers: Int = 20_000,
    private val waitMs: Long = 30_000L,
    private val clock: () -> Long = System::currentTimeMillis,
) {

    /** What a write left for its copies. */
    private sealed interface Outcome {
        /** It succeeded, with this answer. */
        class Kept(val answer: Any?) : Outcome

        /** It succeeded, with an answer that cannot be given twice. */
        data object NotRepeatable : Outcome

        /** It failed, and left nothing behind: a copy is carried out. */
        data object Failed : Outcome
    }

    private class Entry(val at: Long) {
        val outcome = CompletableDeferred<Outcome>()
    }

    private val entries = ConcurrentHashMap<String, Entry>()
    private val lastSweep = AtomicLong()

    /** How many answers are kept or being made. */
    val size: Int get() = entries.size

    /**
     * Runs [write] for the request [requestId] of [ownerKey], unless the same request already ran or is running: then
     * its answer is returned.
     *
     * @param call what the request asks for: the method and the address, query string included (`RestTransactions`
     *   writes it with the names sorted). Two requests with the same id are the same call only when this is the same too. `null` = the id
     *   alone tells (a caller that has only one kind of write).
     */
    @Suppress("UNCHECKED_CAST")
    suspend fun <T> once(ownerKey: String?, requestId: String?, call: String? = null, write: suspend () -> T): T {
        val id = requestId?.trim()
        if (id.isNullOrEmpty()) return write()
        // refused whoever sends it: a caller with no owner is not deduplicated, but is told its id is not one
        if (id.length > MAX_ID_LENGTH) throw InvalidRequestException("The request id is longer than $MAX_ID_LENGTH characters")
        if (ownerKey == null) return write()
        sweep()
        val key = "$ownerKey\n$id" + (call?.let { "\n" + bounded(it) } ?: "")
        while (true) {
            val mine = Entry(clock())
            val first = entries.putIfAbsent(key, mine) ?: return carryOut(key, mine, write)
            val outcome = withTimeoutOrNull(waitMs) { first.outcome.await() }
                ?: throw TransactionConflictException("The request $id is still being carried out")
            when (outcome) {
                is Outcome.Kept -> return outcome.answer as T
                Outcome.NotRepeatable -> throw TransactionConflictException("The request $id was already carried out")
                // the first one failed and left nothing behind: this one is carried out
                Outcome.Failed -> entries.remove(key, first)
            }
        }
    }

    private suspend fun <T> carryOut(key: String, mine: Entry, write: suspend () -> T): T {
        val answer = try {
            write()
        } catch (failed: Throwable) {
            entries.remove(key, mine)
            mine.outcome.complete(Outcome.Failed)
            throw failed
        }
        when {
            !succeeded(answer) -> {
                entries.remove(key, mine)
                mine.outcome.complete(Outcome.Failed)
            }
            repeatable(answer) -> mine.outcome.complete(Outcome.Kept(answer))
            else -> mine.outcome.complete(Outcome.NotRepeatable)
        }
        return answer
    }

    /**
     * [call] as it goes into the key. An address may be as long as the server accepts, and the key is kept for every
     * answer: a long one goes by its digest.
     */
    private fun bounded(call: String): String {
        if (call.length <= MAX_CALL_LENGTH) return call
        val digest = MessageDigest.getInstance("SHA-256").digest(call.toByteArray(Charsets.UTF_8))
        return "sha256:" + HexFormat.of().formatHex(digest)
    }

    private fun succeeded(answer: Any?): Boolean = answer !is RestResponse || answer.status / 100 == 2

    private fun repeatable(answer: Any?): Boolean = when (answer) {
        is InputStream -> false
        is RestResponse -> answer.body !is InputStream
        else -> true
    }

    /**
     * Lets go of the answers past their retention, and of the oldest when there are too many; at most once a second,
     * unless there are too many.
     */
    private fun sweep() {
        val now = clock()
        val last = lastSweep.get()
        if (entries.size < maxAnswers && (now - last < 1_000L || !lastSweep.compareAndSet(last, now))) return
        val deadline = now - retentionMs
        entries.entries.removeIf { it.value.outcome.isCompleted && it.value.at < deadline }
        if (entries.size >= maxAnswers) {
            entries.entries
                .filter { it.value.outcome.isCompleted }
                .sortedBy { it.value.at }
                .take(entries.size - maxAnswers / 2)
                .forEach { entries.remove(it.key, it.value) }
        }
    }

    companion object {
        /** The longest request id accepted (a UUID has 36 characters). */
        const val MAX_ID_LENGTH = 64

        /** Past this length, what a call asks for goes into the key by its digest. */
        private const val MAX_CALL_LENGTH = 256
    }
}
