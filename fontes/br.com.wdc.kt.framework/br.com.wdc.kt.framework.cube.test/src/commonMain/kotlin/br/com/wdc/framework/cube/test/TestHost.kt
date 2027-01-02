package br.com.wdc.framework.cube.test

import br.com.wdc.framework.commons.locale.ClientLocale
import br.com.wdc.framework.commons.serialization.JsonStreamWriter
import br.com.wdc.framework.commons.storage.ClientStorage
import br.com.wdc.framework.commons.storage.InMemoryClientStorage
import br.com.wdc.framework.cube.ChosenFile
import br.com.wdc.framework.cube.ClientFileException
import br.com.wdc.framework.cube.ClientHost
import br.com.wdc.framework.cube.CubeApplication
import br.com.wdc.framework.cube.Scope
import kotlin.concurrent.Volatile
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.minusAssign
import kotlin.concurrent.atomics.plusAssign
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.async
import kotlinx.coroutines.launch

/**
 * The client of an application under test: no view, no server. The test application installs it in its constructor:
 *
 * ```kotlin
 * class LibraryTestApplication(actions: ActionRunner) : LibraryApplication(actions) {
 *     val host = TestHost(this)
 *
 *     init {
 *         useHost(host)
 *     }
 * }
 * ```
 *
 * - The calls off the turn of the actions — a `Delivery`'s call and each of its reports — run at once, each in a
 *   coroutine of its own, on the caller's thread until it first suspends (none of the caller's context goes with it,
 *   so not its turn): a test sees an answer when the action that asked returns, as the server's actions run
 *   in-process and never really suspend. What an answer's guard does not catch (an [Error]) fails that action, or
 *   the test (`runTest`) when it comes while no action has the turn. After [hold] they wait, in the order they came, for
 *   the test to run them: [runHeld], [runHeldOffTurn], [runAllHeld].
 * - The history records each address the application publishes ([history]).
 * - Each scope on show is written as the remote host writes it ([Scope.write]), whole the first time and then what
 *   changed, when a navigation is accepted and after each action: a scope that could not go to a client fails the test
 *   that shows it, naming the field.
 * - The client's storages are in memory: [sessionStore] and [persistentStore], given to a second application to stand
 *   for a page reloaded on the same browser. The client's address is `null` unless the test sets it.
 * - The clock is fixed at [NOW] and the client is [LOCALE], for the application's `clock`, `timeZone` and
 *   `clientLocale`; a test sets others on the application: its clock (`app.setClock(null)` gives back the system's),
 *   and the zone only as the client tells it (`app.setClientLocale(...)`), as in production. An
 *   application whose actions run in-process passes them on to its runner, as it would its client's, the clock
 *   included (`LocalActionRunner`'s `clock = { clock }`): the presentation and its actions share one "now".
 *
 * Make the host in the application's constructor: the locale is set then, as an action of the application, which
 * runs at once only while no action is in progress (and `clientLocaleChanged` runs before the subclass's own fields
 * are made). A file the user chose is one the test keeps on the application (`app.keepClientFile(...)`). A value the
 * client would cipher goes through [decipher], by default taken as it is sent.
 */
@OptIn(ExperimentalAtomicApi::class)
class TestHost(
    private val app: CubeApplication,
    private val sessionStore: ClientStorage = InMemoryClientStorage(),
    private val persistentStore: ClientStorage = InMemoryClientStorage(),
    private val decipher: (String) -> String = { it },
) : ClientHost {

    companion object {
        /** The moment the clock of an application under test stands at. */
        val NOW: Instant = Instant.parse("2026-01-15T12:00:00Z")

        /** The language and time zone of the client of an application under test. */
        val LOCALE: ClientLocale = ClientLocale("en-US", "UTC")

        /**
         * Resumes a call at once, on the thread that resumes it. [Dispatchers.Unconfined] would not when that thread is
         * already resuming another of its coroutines: an answer would then run only after the action that gave it the
         * turn had returned. A call that yields in a long loop nests as deep as it loops.
         */
        private object AtOnce : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) = block.run()
        }

        /** What a call started off the turn is while it runs, before [startOffTurn] returns. */
        private val RUNNING = Any()

        /** What it is once [startOffTurn] returned: a failure from then on is no longer its caller's. */
        private val RETURNED = Any()
    }

    private val history = TestHistory()

    @Volatile
    private var clientAddress: String? = null

    /** The calls held since [hold], run or not; `null` before it. */
    private val held = AtomicReference<List<suspend () -> Unit>?>(null)

    /** The indices of the held calls that started running. */
    private val ran = AtomicReference<Set<Int>>(emptySet())

    init {
        app.setClock(object : Clock {
            override fun now(): Instant = NOW
        })
        // no action is in progress while the application is made: the locale is set before the constructor returns
        var failure: Throwable? = null
        val set = CoroutineScope(Dispatchers.Unconfined).launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                app.setClientLocale(LOCALE)
            } catch (caught: Throwable) {
                failure = caught
            }
        }
        failure?.let { throw it }
        if (!set.isCompleted) {
            set.cancel()
            throw IllegalStateException("A test host is made in its application's constructor: an action is in progress")
        }
    }

    /** The addresses the application published. */
    fun history(): TestHistory = history

    /**
     * Starts the application at [address], as a page opened there: it is the history's first entry, and the
     * application goes there.
     */
    suspend fun startAt(address: String): Boolean {
        history.start(address)
        return app.flip(address)
    }

    /**
     * Goes back one entry of the history, as the browser's Back: the application goes to that address.
     *
     * @throws AssertionError when the history is at its first entry
     */
    suspend fun back(): Boolean = app.flip(history.stepBack())

    /** The client's address the application's actions count, from now on. */
    fun withClientAddress(address: String?): TestHost {
        clientAddress = address
        return this
    }

    // :: The calls off the turn

    /** From now on, the calls off the turn wait for the test, which runs them in the order it chooses. */
    fun hold() {
        // a second hold keeps what the first held
        while (held.load() == null) {
            if (held.compareAndSet(null, emptyList())) return
        }
    }

    /** How many calls were held since [hold], run or not. */
    val heldCount: Int get() = held.load()?.size ?: 0

    /**
     * Runs the held call at [index] on the caller's thread, in a coroutine of its own until it first suspends, and
     * waits for it: from inside another held call, or from the test's. An answer or a report then waits for its turn
     * of the actions, as it would. Its failure is the caller's.
     */
    suspend fun runHeld(index: Int) {
        val call = heldCall(index)
        CoroutineScope(AtOnce).async(start = CoroutineStart.UNDISPATCHED) { call() }.await()
    }

    /**
     * Runs the held call at [index] in a coroutine of its own, off the turn of the actions (none of the caller's
     * context goes with it), and waits for it; its failure is the caller's.
     */
    suspend fun runHeldOffTurn(index: Int) {
        val call = heldCall(index)
        CoroutineScope(Dispatchers.Default).async { call() }.await()
    }

    /**
     * Runs the calls held and not run yet, in the order they came, each off the turn, and those they hold in turn,
     * until none is left; the calls go on being held afterwards.
     */
    suspend fun runAllHeld() {
        while (true) {
            val started = ran.load()
            val index = (0 until heldCount).firstOrNull { it !in started } ?: return
            runHeldOffTurn(index)
        }
    }

    private fun heldCall(index: Int): suspend () -> Unit {
        val calls = held.load() ?: throw AssertionError("No call is held: hold() first")
        if (index < 0 || index >= calls.size) throw AssertionError("No held call $index: ${calls.size} held")
        val call = calls[index]
        return {
            while (true) {
                val before = ran.load()
                if (index in before || ran.compareAndSet(before, before + index)) break
            }
            call()
        }
    }

    // :: ClientHost

    /**
     * Runs [call] on the caller's thread until it first suspends, unless calls are held ([hold]). Its failure is the
     * caller's when it fails before it suspends. One that comes later, while an action has the turn or is giving it
     * back, fails that action ([turnGivenBack]): for an answer that waited for the turn, the action that gave it the
     * turn, which is the one that started the load unless another was waiting before the answer. With no such action,
     * or when that action has another failure to throw already, it is left uncaught: `runTest` fails the test with it,
     * if the test is still running; outside `runTest` it goes to the platform's handler, and the test passes.
     */
    override fun startOffTurn(call: suspend () -> Unit) {
        while (true) {
            val calls = held.load() ?: break
            if (held.compareAndSet(calls, calls + call)) return
        }
        val outcome = AtomicReference<Any?>(RUNNING)
        CoroutineScope(AtOnce).launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                call()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // before startOffTurn returned, the failure is its caller's
                if (outcome.compareAndSet(RUNNING, e)) return@launch
                // kept first, then looked at: an action ending meanwhile either is counted or takes it
                if (!failedCall.compareAndSet(null, e)) throw e
                if (turns.load() == 0 && failedCall.compareAndSet(e, null)) throw e
            }
        }
        val failure = outcome.exchange(RETURNED)
        if (failure is Throwable) throw failure
    }

    /** The failure of a call not held, which an action in progress throws as it gives the turn back. */
    private val failedCall = AtomicReference<Throwable?>(null)

    /** How many actions have the turn, or are giving it back: more than one while an answer runs as an action ends. */
    private val turns = AtomicInt(0)

    override fun turnTaken() {
        turns += 1
    }

    /**
     * Throws the failure of a call off the turn that came while the action had the turn, or as it gave it back: the
     * action fails. Always an [Error], which the guard of an action that waits ([CubeApplication.await]) does not
     * catch.
     */
    override fun turnGivenBack() {
        // no longer counted before it looks: a failure that comes from here on finds no action to throw it
        turns -= 1
        val failure = failedCall.exchange(null) ?: return
        throw failure as? Error ?: AssertionError("A call off the turn failed: ${failure.message}", failure)
    }

    /** The test keeps the files the user chose on the application; a file not kept there is gone. */
    override fun requestClientFile(file: ChosenFile, limit: Long, head: Boolean): suspend () -> ByteArray = {
        throw ClientFileException(ClientFileException.Reason.GONE, "${file.name}: not held")
    }

    override fun deliveriesSettled() {
        // nothing waits for the deliveries
    }

    /** What the test sent as the client's cipher, through [decipher]: by default as it is. */
    override fun decipherClientValue(text: String): String = decipher(text)

    override fun sessionStore(): ClientStorage = sessionStore

    override fun persistentStore(): ClientStorage = persistentStore

    override fun updateHistory() {
        val replace = app.takeHistoryReplacement()
        history.publish(app.newIntent().toString(), replace)
        writeScopes()
    }

    // :: What a remote client would be sent

    /** What is known of a scope written: when it was last written, and the scopes each of its fields held then. */
    private class Shown(val writtenAt: Long, val inside: Map<String, List<Scope>>)

    /** The scopes on show when they were last written. */
    private val shown = AtomicReference<Map<Scope, Shown>>(emptyMap())

    /**
     * Writes what changed in the scopes on show since they were last written, and lets go of the text.
     *
     * @throws AssertionError when one cannot be written, naming the field
     */
    private fun writeScopes() {
        val root = app.rootScope() ?: return
        val before = shown.load()
        val now = HashMap<Scope, Shown>()
        writeScope(root, before, now)
        shown.store(now)
    }

    private fun writeScope(scope: Scope, before: Map<Scope, Shown>, now: MutableMap<Scope, Shown>) {
        if (scope in now) return
        val last = before[scope]
        val stamp = Scope.stamp()
        val met = LinkedHashMap<String, MutableList<Scope>>()
        val written = try {
            scope.write("test", JsonStreamWriter(), last?.writtenAt) { field, inner ->
                met.getOrPut(field) { ArrayList() } += inner
                field
            }
        } catch (failed: RuntimeException) {
            throw AssertionError("A remote client could not be shown this screen: ${failed.message}", failed)
        }
        // a field the patch left out holds what it held
        val kept = last?.inside.orEmpty().filterKeys { written == null || !written.whole && it !in written.fields }
        val inside = kept + met
        now[scope] = Shown(stamp, inside)
        for (held in inside.values) for (inner in held) writeScope(inner, before, now)
    }

    override fun clientAddress(): String? = clientAddress
}
