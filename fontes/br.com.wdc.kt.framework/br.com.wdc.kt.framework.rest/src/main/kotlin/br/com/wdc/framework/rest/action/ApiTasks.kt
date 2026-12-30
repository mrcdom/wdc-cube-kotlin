package br.com.wdc.framework.rest.action

import br.com.wdc.framework.api.ActionProgress
import br.com.wdc.framework.api.Api
import br.com.wdc.framework.api.ApiException
import br.com.wdc.framework.commons.concurrent.ProgressSink
import br.com.wdc.framework.commons.concurrent.ScheduledExecutor
import br.com.wdc.framework.commons.function.Registration
import br.com.wdc.framework.commons.serialization.JsonStreamWriter
import br.com.wdc.framework.rest.RawJson
import br.com.wdc.framework.rest.RestResponse
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * The tasks of the actions that report how far they got ([br.com.wdc.framework.api.ApiAction.Reporting]), asked
 * over REST with [Api.PREFER_HEADER]: [Api.RESPOND_ASYNC]: the action runs off the request, on a virtual thread, and
 * its client follows it under [Api.TASKS_ROUTE] ([actions] serves the routes when it is given the tasks).
 *
 * - The request is answered at once, `202`, with `Location: <api>/tasks/<id>`, `Preference-Applied` and
 *   `{"task": "<id>", "progress": null}`.
 * - `GET /tasks/<id>` answers `202` with the last report while it runs, then the action's own answer, as the request
 *   would have been answered without the preference, for [kept] after it is done.
 * - `DELETE /tasks/<id>` says it is no longer wanted: the implementation's `wanted` turns `false`, and a task already
 *   done is dropped.
 *
 * **A task is its owner's** ([TaskOwner]): the user the token names and the client's `X-Client-Id`, the user alone
 * without the header, or the `X-Client-Id` alone for a public action, whose call reads no token. Another owner, or a
 * task no longer kept, is `404`; its id is random, and is no use to anyone else.
 *
 * **Limits.** A signed-in caller holds at most [HELD_PER_OWNER] tasks, counted by user whatever the client's id; an
 * anonymous one as many, counted by its `X-Client-Id`. A task is held from its start until its answer was read to the
 * end, or its time is up: one more is refused, `429`. A task read to the end is kept for its time all the same, so that
 * a copy of the request, or a look whose answer was lost, still finds it; it no longer counts. At most [maxTasks] are
 * held in all: past it, the tasks read to the end go first, and a new one is refused, `429`, rather than dropping an
 * answer no one has read. The tasks are in this instance's memory: an API client stays on one instance, as for its
 * kept answers, and a task does not survive its instance.
 *
 * Each task runs on a virtual thread of its own, so an implementation that blocks (JDBC) holds no pooled thread. The
 * tasks done are dropped on [scheduler], the server's background scheduler, once their time is up. [close] refuses new
 * tasks (`api.UNAVAILABLE`), tells the ones still running they are no longer wanted, cancels them and waits for them,
 * up to [closingWait].
 *
 * @param kept how long the answer of a task is kept once it is done; a test passes a short one
 * @param maxTasks how many tasks it holds at most, running or kept
 * @param closingWait how long [close] waits for the tasks it cancelled
 */
class ApiTasks(
    scheduler: ScheduledExecutor,
    private val kept: Duration = KEPT,
    private val maxTasks: Int = MAX_TASKS,
    private val closingWait: Duration = CLOSING_WAIT,
) : AutoCloseable {

    init {
        require(kept.isPositive()) { "A task is kept for a time above zero: $kept" }
        require(maxTasks >= HELD_PER_OWNER) { "At least $HELD_PER_OWNER tasks: $maxTasks" }
    }

    /** A virtual thread for each run of a task, and for each of its resumptions. */
    private val dispatcher = Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("api-task-", 0).factory())
        .asCoroutineDispatcher()

    private val job = SupervisorJob()

    /** Where the tasks run: off the request, each in a coroutine of its own; one that fails fails alone. */
    private val scope = CoroutineScope(job + dispatcher + CoroutineName("api-task"))

    private val tasks = ConcurrentHashMap<String, Task>()

    @Volatile
    private var closed = false

    private val sweep: Registration = (kept / 2).let { period ->
        scheduler.scheduleWithFixedDelay(::sweep, period, period)
    }

    /** How many tasks it holds, running or kept. */
    val size: Int get() = tasks.size

    /**
     * Refuses new tasks, stops dropping the tasks done, tells the ones still running they are no longer wanted
     * ([ProgressSink.wanted]), cancels them and waits for them, up to [closingWait]: a task blocked where it cannot be
     * cancelled stops at its next look at `wanted`, or is left to end by itself.
     */
    override fun close() {
        synchronized(this) {
            if (closed) return
            closed = true
        }
        sweep.remove()
        // what checks whether its answer is still wanted stops there too, also where it cannot be cancelled
        tasks.values.forEach { it.wanted = false }
        scope.cancel()
        runBlocking { withTimeoutOrNull(closingWait) { job.join() } }
        dispatcher.close()
    }

    /**
     * Starts a task of [owner]'s: [run] carries the action out with the task's sink, and answers as the request
     * would. [public] says whether its action is public, which decides how the owner of a look at it is read.
     * [location] is where the task is followed (`<api>/tasks`).
     *
     * @return `202` with the task; [Api.Error.TOO_MANY_REQUESTS] when the owner, or the server, holds too many;
     *   [Api.Error.UNAVAILABLE] once the tasks are closed
     */
    internal fun start(
        owner: TaskOwner,
        public: Boolean,
        reports: ActionProgress<*>,
        location: String,
        run: suspend (ProgressSink<Any?>) -> RestResponse,
    ): RestResponse {
        val task = synchronized(this) {
            if (closed) throw ApiException(Api.Error.UNAVAILABLE)
            val now = System.nanoTime()
            if (tasks.values.count { it.owner.limitKey == owner.limitKey && it.isHeld(now) } >= HELD_PER_OWNER) {
                throw tooMany()
            }
            if (tasks.size >= maxTasks) dropReadOrExpired(now)
            if (tasks.size >= maxTasks) throw tooMany()
            @Suppress("UNCHECKED_CAST")
            val task = Task(UUID.randomUUID().toString(), owner, public, reports as ActionProgress<Any?>)
            tasks[task.id] = task
            // atomic: once in the map, the task runs, or ends as cancelled, even when the tasks close at once
            scope.launch(start = CoroutineStart.ATOMIC) {
                val outcome = try {
                    Result.success(run(task))
                } catch (e: CancellationException) {
                    // the tasks being closed are the server going away; the implementation's own is its failure,
                    // answered as it would have been without the preference
                    if (isActive) Result.failure(e) else Result.failure(ApiException(Api.Error.UNAVAILABLE, cause = e))
                } catch (e: Throwable) {
                    Result.failure(e)
                }
                task.finish(outcome)
            }.invokeOnCompletion { cause ->
                if (!task.done) task.finish(Result.failure(ApiException(Api.Error.UNAVAILABLE, cause = cause)))
            }
            task
        }
        return stillRunning(task).withHeader("Location", "$location/${task.id}")
            .withHeader("Preference-Applied", Api.RESPOND_ASYNC)
    }

    /**
     * `GET /tasks/<id>`: the last report while it runs, then the action's answer. [ownerOf] reads the owner of the
     * look as the start read it, by whether the task's action is public.
     *
     * @return `null` when the caller has no such task
     */
    internal fun follow(id: String, ownerOf: (public: Boolean) -> TaskOwner?): RestResponse? {
        val task = taskOf(id, ownerOf) ?: return null
        val outcome = task.outcome ?: return stillRunning(task)
        task.read = true
        return outcome.getOrThrow()
    }

    /**
     * `DELETE /tasks/<id>`: no longer wanted.
     *
     * @return `null` when the caller has no such task
     */
    internal fun stop(id: String, ownerOf: (public: Boolean) -> TaskOwner?): RestResponse? {
        val task = taskOf(id, ownerOf) ?: return null
        task.wanted = false
        if (task.done) tasks.remove(id, task)
        return RestResponse(204, null, NO_STORE)
    }

    private fun taskOf(id: String, ownerOf: (public: Boolean) -> TaskOwner?): Task? {
        val task = tasks[id] ?: return null
        // past its time it is no longer kept, swept or not: `404`, like one gone
        if (task.isExpired(System.nanoTime())) return null
        return task.takeIf { ownerOf(task.public) == task.owner }
    }

    /** `202`: the task, and its last report. */
    private fun stillRunning(task: Task): RestResponse {
        val json = "{\"task\":\"${task.id}\",\"progress\":${task.progressJson ?: "null"}}"
        return RestResponse(202, RawJson(json), NO_STORE)
    }

    private fun tooMany() = ApiException(Api.Error.TOO_MANY_REQUESTS, params = mapOf("seconds" to "1"))

    /** Lets go of the tasks whose answer was kept for its time. */
    private fun sweep() {
        val now = System.nanoTime()
        tasks.values.removeIf { it.isExpired(now) }
    }

    /** Makes room: the tasks whose time is up, and those read to the end, the oldest first; never an unread answer. */
    private fun dropReadOrExpired(now: Long) {
        tasks.values.filter { it.isExpired(now) || it.read }.sortedBy { it.finishedAt }
            .forEach { tasks.remove(it.id, it) }
    }

    private fun Task.isExpired(now: Long) = done && now - finishedAt > kept.inWholeNanoseconds

    /** Whether the task counts in its owner's limit: running, or done and neither read to the end nor expired. */
    private fun Task.isHeld(now: Long) = !read && !isExpired(now)

    /** A task: its owner, its last report, whether it is still wanted, and its outcome once it is done. */
    private class Task(
        val id: String,
        val owner: TaskOwner,
        val public: Boolean,
        private val reports: ActionProgress<Any?>,
    ) : ProgressSink<Any?> {

        @Volatile
        var progressJson: String? = null

        @Volatile
        override var wanted: Boolean = true

        @Volatile
        var outcome: Result<RestResponse>? = null
            private set

        @Volatile
        var finishedAt: Long = 0L
            private set

        /** Its answer was read to the end by its owner. */
        @Volatile
        var read: Boolean = false

        val done: Boolean get() = outcome != null

        override fun report(value: Any?) {
            val out = JsonStreamWriter()
            reports.codec.write(out, value)
            progressJson = out.result()
        }

        @Synchronized
        fun finish(outcome: Result<RestResponse>) {
            if (this.outcome != null) return
            finishedAt = System.nanoTime()
            this.outcome = outcome
        }
    }

    companion object {
        /** How long the answer of a task is kept once it is done. */
        val KEPT: Duration = 2.minutes

        /** How many tasks an owner holds at a time: running, or done and not yet read to the end. */
        const val HELD_PER_OWNER = 4

        /** How many tasks are held at most, running or kept, unless said otherwise. */
        const val MAX_TASKS = 10_000

        /** How long [close] waits for the tasks it cancelled, unless said otherwise. */
        val CLOSING_WAIT: Duration = 5.seconds

        private val NO_STORE = mapOf("Cache-Control" to "no-store")
    }
}

/**
 * Whose a task is: the user the token names ([user], `null` for a public action, whose call reads no token) and the
 * client's `X-Client-Id` ([client], `null` when it did not come). A signed-in owner is limited by its user, whatever
 * the client; an anonymous one by its client.
 */
internal data class TaskOwner(val user: String?, val client: String?) {
    init {
        require(user != null || client != null) { "A task's owner is a user, a client, or both" }
    }

    /** What its limit counts by. */
    val limitKey: String get() = if (user != null) "user:$user" else "client:$client"
}
