package br.com.wdc.framework.api.server

import br.com.wdc.framework.api.Api
import br.com.wdc.framework.api.ApiException
import java.security.MessageDigest
import java.util.HexFormat
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Carries a write out once per call, however many times it arrives ([ApiDispatcher]).
 *
 * A client sends each call with an id of its own ([Api.REQUEST_ID_HEADER]). An HTTP client may send a call again by
 * itself — a browser does, when the connection it reused drops before the response — and the server may have carried
 * the first one out: the write would be made twice. Here the answer of a write that succeeded is kept, for its
 * requester (its owner: the caller and its client), its id and what it asked for (the method and the address), for
 * [retentionMs]: the same call again gets that answer, and is not carried out. One that comes while the first is still
 * running waits for it, up to [waitMs]; past that it is [Api.Error.IN_PROGRESS].
 *
 * The id alone does not make two requests the same call: a copy an HTTP client sends by itself is the same request,
 * to the letter. The same id on another route, or on another address of the same route, is another call, and is
 * carried out — answering it with what a different write returned would tell the client that something it asked for
 * was done when it was not.
 *
 * A write that failed (an answer that is not `2xx`, or a failure thrown) is not kept: it left nothing behind (its
 * transaction rolled back), so the same call again is carried out.
 *
 * The answers live in this instance's memory: an API client stays on one instance, and a repeated call comes right
 * after the first.
 *
 * @param retentionMs how long an answer is kept: a call sent again comes within seconds
 * @param maxAnswers how many answers at most: past it, the oldest go first
 * @param waitMs how long a repeated call waits for the first one to finish
 * @param clock the time in milliseconds; a test passes its own
 */
internal class IdempotentWrites(
    private val retentionMs: Long = 120_000L,
    private val maxAnswers: Int = 20_000,
    private val waitMs: Long = 30_000L,
    private val clock: () -> Long = System::currentTimeMillis,
) {

    /** What a copy found once the first was done: its answer, or `null` when it failed. */
    private class Kept(val answer: ApiResponse?)

    private class Entry(val at: Long) {
        /** The answer kept; `null` when the write failed and left nothing behind, so a copy is carried out. */
        val outcome = CompletableDeferred<ApiResponse?>()
    }

    private val entries = ConcurrentHashMap<String, Entry>()
    private val lastSweep = AtomicLong()

    /** How many answers are kept or being made. */
    val size: Int get() = entries.size

    /**
     * Runs [write] for the call [requestId] of [owner], unless the same call already ran or is running: then its answer
     * is returned. [requestId] is at most [Api.CLIENT_ID_MAX_LENGTH] characters, which the dispatcher checked.
     *
     * @param call what the request asks for: the method and the address, the query with its names sorted. Two requests
     *   with the same id are the same call only when this is the same too.
     */
    suspend fun run(owner: String, requestId: String, call: String, write: suspend () -> ApiResponse): ApiResponse {
        sweep()
        val key = "$owner\n$requestId\n" + bounded(call)
        while (true) {
            val mine = Entry(clock())
            val first = entries.putIfAbsent(key, mine) ?: return carryOut(key, mine, write)
            val outcome = withTimeoutOrNull(waitMs) { Kept(first.outcome.await()) }
                ?: throw ApiException(Api.Error.IN_PROGRESS)
            outcome.answer?.let { return it }
            // the first one failed and left nothing behind: this one is carried out
            entries.remove(key, first)
        }
    }

    private suspend fun carryOut(key: String, mine: Entry, write: suspend () -> ApiResponse): ApiResponse {
        val answer = try {
            write()
        } catch (failed: Throwable) {
            entries.remove(key, mine)
            mine.outcome.complete(null)
            throw failed
        }
        if (answer.status / 100 == 2) {
            mine.outcome.complete(answer)
        } else {
            entries.remove(key, mine)
            mine.outcome.complete(null)
        }
        return answer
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
        /** Past this length, what a call asks for goes into the key by its digest. */
        private const val MAX_CALL_LENGTH = 256

        /**
         * [call] as it goes into the key. An address may be as long as the server accepts, and the key is kept for
         * every answer: a long one goes by its digest.
         */
        private fun bounded(call: String): String =
            if (call.length <= MAX_CALL_LENGTH) call else "sha256:" + sha256(call.toByteArray(Charsets.UTF_8))

        /** The SHA-256 of [bytes], in hexadecimal. */
        fun sha256(bytes: ByteArray): String = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))
    }
}
