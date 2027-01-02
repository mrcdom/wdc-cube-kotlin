package br.com.wdc.framework.cube

import br.com.wdc.framework.commons.concurrent.concurrentMutableMapOf
import br.com.wdc.framework.commons.locale.ClientLocale
import br.com.wdc.framework.commons.log.Log
import br.com.wdc.framework.commons.storage.ClientStorage
import br.com.wdc.framework.commons.storage.InMemoryClientStorage
import kotlin.concurrent.Volatile
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.decrementAndFetch
import kotlin.concurrent.atomics.incrementAndFetch
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.todayIn
import kotlin.time.Clock

/**
 * The application: the presenters alive and the navigation in progress, over a place tree.
 *
 * @param places every place of the tree, its root ([CubePlace.root]) among them: an address names one of them
 *   ([flip] by address resolves names among them; an unknown name goes to the root). Listed by hand: a place declared
 *   in a keys class is only created when that class is first used, and listing it creates it before the first
 *   navigation.
 */
@OptIn(ExperimentalAtomicApi::class)
abstract class CubeApplication(places: List<CubePlace> = emptyList()) {

    /** The places an address can name. */
    val places: List<CubePlace> = places.toList()

    private val placesByName: Map<String, CubePlace> = this.places.associateBy { it.name }

    private val root: CubePlace?

    init {
        require(placesByName.size == this.places.size) { "Two places with the same name: ${this.places}" }
        val roots = this.places.filter { it.isRoot }
        require(this.places.isEmpty() || roots.size == 1) {
            "The places have one root, and only one: ${roots.ifEmpty { "none" }}"
        }
        root = roots.singleOrNull()
        val strangers = this.places.filter { it.root !== root }
        require(strangers.isEmpty()) { "Places of another tree: $strangers" }
    }

    /**
     * The root of the place tree: the first step of every navigation, and where an unknown address goes. An
     * application without places (one that never navigates) has none.
     */
    val rootPlace: CubePlace get() = root ?: throw IllegalStateException("The application has no places: give CubeApplication its place tree, with its root (CubePlace.root)")

    /** The presenters alive. A commit puts a new map in its place at once, so it is read afresh each time. */
    @Volatile
    internal var presenterMap: MutableMap<Int, CubePresenter> = concurrentMutableMapOf()

    internal var lastPlace: CubePlace? = null

    var fragment: String? = null
        protected set

    /** The navigation running, whose journal a changed scope field reaches; read from any thread. */
    @Volatile
    internal var navigation: CubeNavigation<*>? = null

    /**
     * A navigation is under way: from the moment it takes the slot until the effects of its commit ran, or its
     * rollback ended. What it changes meanwhile is a screen half built, or one a failure will undo; a host that writes
     * off the turn of the actions (an action's progress) waits for it to end.
     */
    val isNavigating: Boolean get() = navigation != null

    /**
     * How many navigations have started, redirects included: a host that writes off the turn reads it before and after
     * it builds a message, and does not send a screen a navigation started on meanwhile, even one that already ended.
     */
    @Volatile
    var navigationsStarted: Long = 0L
        private set

    /** Completes when the running navigation (with its redirects) finishes: `true` if it committed. */
    private var navigationDone: CompletableDeferred<Boolean>? = null

    /** The outside request waiting for the running navigation. Only the last one waits; the earlier ones give up. */
    private var waitingNavigation: CubeNavigation<*>? = null

    /**
     * Guards the slot ([navigation], [navigationDone], [waitingNavigation]), the listener lists, and the start of a
     * counted call against the [release]: navigations may be asked for from any thread, and two must not both see the
     * slot free; a call is counted before the release, or not at all. Each section is a few assignments and never
     * suspends, so a spin is enough. A section never calls out of this class: the lock is not reentrant.
     */
    private val slotLock = AtomicBoolean(false)

    private inline fun <T> withSlot(block: () -> T): T {
        while (!slotLock.compareAndSet(false, true)) {
            // another thread is in a section of a few assignments
        }
        try {
            return block()
        } finally {
            slotLock.store(false)
        }
    }

    internal fun getPresenter(placeId: Int): CubePresenter? = presenterMap[placeId]

    /**
     * The presenter alive at [place], or `null` when the application is not there: for an application, its test's
     * included, that needs one of its presenters.
     */
    protected fun presenterAt(place: CubePlace): CubePresenter? = presenterMap[place.id]

    /** One action at a time ([runAction]). */
    private val actionMutex = Mutex()

    /**
     * Runs [block] as the application's only action in progress: an action that starts while another waits on I/O
     * waits for it to finish, so two clicks on "Buy" make one purchase after the other, never interleaved, and an
     * action never sees another one's state halfway. No thread is blocked meanwhile. The actions that wait run in the
     * order they arrived (the lock is fair): a click and then Back run in that order. An action that starts another
     * (directly, or in a coroutine of its own) runs it at once: the lock goes along with the coroutine context.
     * The guarded actions of [AbstractPresenter] run through here. The [host][useHost] is told when the action gets
     * the turn ([ClientHost.turnTaken]) and when it gives it back ([ClientHost.turnGivenBack]), and what the latter
     * throws is thrown here.
     */
    suspend fun <T> runAction(block: suspend () -> T): T {
        val mark = currentCoroutineContext()[ActionInProgress]
        if (mark?.app === this && mark.holdsTurn) return block()
        var hadTurn = false
        val result = try {
            actionMutex.withLock {
                hadTurn = true
                host?.turnTaken()
                val own = ActionInProgress(this)
                withContext(own) {
                    own.owner = currentCoroutineContext()[Job]
                    block()
                }
            }
        } catch (failed: Throwable) {
            // cancelled while it waited for the turn: it has none to give back
            if (!hadTurn) throw failed
            try {
                host?.turnGivenBack()
            } catch (told: Throwable) {
                if (told !== failed) told.addSuppressed(failed)
                throw told
            }
            throw failed
        }
        host?.turnGivenBack()
        return result
    }

    /**
     * Runs [block] as the application's action when no other is in progress, and tells whether it ran: for a caller
     * that must not wait for the turn and tries again later (the remote host, which computes the presenters' derived
     * fields before a write only between two actions, and otherwise writes without them). [block] runs on the calling
     * thread and cannot suspend: it neither waits for anything inside the turn nor starts another action.
     */
    fun tryRunAction(block: () -> Unit): Boolean {
        if (!actionMutex.tryLock()) return false
        try {
            block()
        } finally {
            actionMutex.unlock()
        }
        return true
    }

    /**
     * Waits, inside an action, for an answer another action gives — the click on an "Are you sure?" dialog — and
     * returns it. Meanwhile the action lets the others run: the click that answers, Back, a push. Once the answer is
     * given, the action waits for its turn again, behind the ones that arrived before, and goes on. What it read
     * before waiting may have changed by then: the page it asked from may be gone (its presenter released, which
     * should give the answer that cancels). The [host][useHost] is told that the turn is lent, and what it throws is
     * thrown here ([ClientHost.turnGivenBack]).
     *
     * Only from the action's own coroutine, the one [runAction] runs it in (a nested `runAction` included), directly
     * in its body: a coroutine the action started — `launch`, `async`, and also `coroutineScope` or `withContext` —
     * is not the one that holds the turn, and can neither give it up nor take it back. While the
     * action waits, a coroutine it started takes turns like any other action.
     *
     * Not inside a navigation: a navigation is one step, and the actions that ran while it waited would change what
     * it is composing.
     *
     * @throws IllegalStateException outside the coroutine of an action of this application, while it already waits,
     *   or inside a navigation
     */
    suspend fun <T> await(answer: Deferred<T>): T {
        val context = currentCoroutineContext()
        val mark = context[ActionInProgress]
        check(mark?.app === this && mark.owner === context[Job]) {
            "await is for the coroutine of an action of this application (runAction)"
        }
        check(mark.holdsTurn) { "The action already waits for an answer" }
        check(navigation == null) { "An action cannot wait for an answer inside a navigation" }
        mark.holdsTurn = false
        actionMutex.unlock()
        try {
            host?.turnGivenBack()
            return answer.await()
        } finally {
            // the turn comes back even when the wait was cancelled: the action that holds the lock gives it back
            withContext(NonCancellable) { actionMutex.lock() }
            mark.holdsTurn = true
            host?.turnTaken()
        }
    }

    /**
     * Runs [effect] once the navigation in progress is accepted, after its composition took the place of the old
     * one and the history was written, before the slot is given back; at once when no navigation runs. A navigation
     * that fails never runs it, so what the journal brings back finds everything outside the scopes' fields and the
     * presenters' own state as it was. For what a navigation starts or stops outside them: a timer, a subscription, a load whose answer comes
     * later.
     *
     * The effects run in the order they were asked for, with the navigation accepted: nothing they change is undone,
     * and an effect an effect asks for runs at once. A redirect inherits them, as it inherits the journal; a release
     * on the way back of a failed navigation runs its effects at once. A failure of one does not stop the others; the
     * first reaches the caller of the navigation, as a failure of the history does, with the composition kept. Asked
     * for from a coroutine that is not the navigation's while one runs, an effect goes with that navigation.
     */
    fun afterCommit(effect: () -> Unit) {
        val running = navigation
        if (running == null || !running.addEffect(effect)) effect()
    }

    // :: Calls off the turn (Delivery)

    /** At most [MAX_DELIVERIES_RUNNING] calls of a [Delivery] run at once. */
    private val deliverySlots = Semaphore(MAX_DELIVERIES_RUNNING)

    /**
     * Where [startOffTurn] runs a call by default; cancelled by [release], which also cancels a call an override
     * launched elsewhere, and after which a call starts nothing. An answer already being applied is not cancelled. A failure that gets past the answer's guard (an
     * [Error]) is logged.
     */
    private val offTurnScope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default +
            CoroutineExceptionHandler { _, failure -> LOG.error("A call off the turn failed", failure) }
    )

    /**
     * Runs [call] off the turn ([startOffTurn]), at most [MAX_DELIVERIES_RUNNING] at a time, then hands its outcome to
     * [answer]: the value, or the failure. A cancellation stops the call and gives no answer. A [counted] call is among
     * the [pending][deliveriesPending] until then.
     */
    internal fun <T> deliver(call: suspend () -> T, answer: suspend (T?, Exception?) -> Unit, counted: Boolean = true) {
        if (deliveriesStopped) return // released: nothing starts
        val settled = AtomicBoolean(!counted)
        val token = Any()
        val settle = {
            if (settled.compareAndSet(false, true)) {
                settlesDue.remove(token)
                deliverySettled()
            }
        }
        if (counted) {
            // checked and counted at once: after the release, a call neither counts nor settles
            val started = withSlot {
                if (deliveriesStopped) return@withSlot false
                deliveriesPendingCount.incrementAndFetch()
                // a call cancelled before it starts never runs its own finally: the release settles it
                settlesDue[token] = settle
                true
            }
            if (!started) return
        }
        try {
            startOffTurn {
                // wherever the application launched it, release stops it
                val job = currentCoroutineContext()[Job]
                if (job != null) callsRunning[job] = Unit
                try {
                    if (deliveriesStopped) return@startOffTurn
                    var value: T? = null
                    var failure: Exception? = null
                    try {
                        value = deliverySlots.withPermit { call() }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        failure = e
                    } finally {
                        // release stops the call, not an answer already being applied
                        if (job != null) callsRunning.remove(job)
                    }
                    if (deliveriesStopped) return@startOffTurn // released meanwhile: the answer is dropped
                    // a release from here on does not cancel the answer: its guard drops it for a released owner
                    withContext(NonCancellable) { answer(value, failure) }
                } finally {
                    if (job != null) callsRunning.remove(job)
                    settle()
                }
            }
        } catch (e: Throwable) {
            settle()
            throw e
        }
    }

    /**
     * Applies a report of a call off the turn ([Delivery.Progress.report]) in a turn of the actions: [apply] waits for
     * the turn from off it ([startOffTurn]), as an answer does. A report counts in nothing a navigation waits for, and
     * none is applied once the application is released.
     */
    internal fun deliverReport(apply: suspend () -> Unit) {
        if (deliveriesStopped) return
        startOffTurn {
            if (deliveriesStopped) return@startOffTurn
            runAction { apply() }
        }
    }

    /** Set by [release]: no call starts, and the ones started are cancelled. */
    @Volatile
    private var deliveriesStopped = false

    /** Set as [release] begins, before the presenters go: no launched action starts from then on. */
    @Volatile
    private var releasing = false

    /** The calls off the turn running now, in whatever scope [startOffTurn] launched them: [release] cancels them. */
    private val callsRunning = concurrentMutableMapOf<Job, Unit>()

    /** How each counted call not settled yet settles: [release] runs the ones left, for calls that never started. */
    private val settlesDue = concurrentMutableMapOf<Any, () -> Unit>()

    /** How many counted calls started off the turn ([Delivery]) have not had their answer applied (nor dropped) yet. */
    private val deliveriesPendingCount = AtomicInt(0)

    /**
     * How many calls started off the turn ([Delivery]) have not had their answer applied yet, the
     * [complementary][Delivery.complementary] ones left out: a remote host tells its client that more is coming while
     * there are any, and the client holds a navigation until they come.
     */
    val deliveriesPending: Int get() = deliveriesPendingCount.load()

    private fun deliverySettled() {
        if (deliveriesPendingCount.decrementAndFetch() == 0) deliveriesSettled()
    }

    /**
     * Every counted call started off the turn has had its answer applied (or dropped): a remote host tells its client that
     * nothing more is coming. Nothing by default, or the [host][useHost]'s.
     */
    protected open fun deliveriesSettled() {
        host?.deliveriesSettled()
    }

    /**
     * Starts a [Delivery]'s call off the turn of the actions: the call suspends on its I/O, and the answer then waits
     * for its turn ([runAction]). By default, a coroutine of the application's own, on [Dispatchers.Default]; an
     * application whose presenters run on a scope of their own launches it there, or its [host][useHost] does, and a
     * test may run it at once
     * (`launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED)`), so that the answer is applied as soon
     * as the action that started it gives up the turn.
     *
     * An override must run [call] in a coroutine of its own (a `launch`), whose call [release] cancels (not an answer
     * already being applied), and to its end
     * unless the application is being released: until then the call counts in [deliveriesPending], and a remote host
     * tells its client that more is coming.
     */
    protected open fun startOffTurn(call: suspend () -> Unit) {
        val installed = host
        if (installed != null) {
            installed.startOffTurn(call)
            return
        }
        offTurnScope.launch { call() }
    }

    /**
     * Where [launchAction] runs what it is given: the [host][useHost]'s, or else a scope of the application's own, on
     * [Dispatchers.Default], which [release] cancels. An application whose presenters run on a scope of their own
     * answers it here.
     */
    protected open val launchScope: CoroutineScope get() = host?.launchScope ?: offTurnScope

    /**
     * Asks for [work] to run as an action of the application, from outside one, and outside a coroutine too — a timer,
     * a listener, a notice from another server —: it waits for its turn ([runAction]), so it never runs in the middle
     * of another action, nor of a navigation that runs as one. Whatever it fails with, an [Error] too, goes to
     * [alertUnexpectedError]; a cancellation only ends it. The job ends with it. Once the application is released,
     * nothing starts, not even what was waiting for its turn.
     */
    fun launchAction(work: suspend () -> Unit): Job = launchScope.launch {
        if (releasing) return@launch
        try {
            runAction { if (!releasing) work() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            alertUnexpectedError(LOG, "Launched action failed", e)
        }
    }

    /**
     * Starts a navigation nobody clicked for — the first one, an address the browser changed, the way to the login
     * when the session is lost — as an action of the application: [launchAction], by the name of what it is for.
     */
    fun launchNavigation(navigate: suspend () -> Unit): Job = launchAction(navigate)

    @Volatile
    private var releaseListeners: List<(PresenterBase) -> Unit> = emptyList()

    /**
     * [listener] is told of each presenter released, by a navigation, by [release] or, for a child ([ChildPresenter]),
     * by its owner or a failed navigation's undo, after its own `release()`.
     */
    internal fun whenPresenterReleased(listener: (PresenterBase) -> Unit) {
        withSlot { releaseListeners = releaseListeners + listener }
    }

    internal fun presenterReleased(presenter: PresenterBase) {
        for (listener in releaseListeners) {
            try {
                listener(presenter)
            } catch (caught: Exception) {
                LOG.error("After releasing ${presenter::class.simpleName}: ${caught.message}")
            }
        }
    }

    @Volatile
    private var acceptedListeners: List<() -> Unit> = emptyList()

    /**
     * [listener] is told of each navigation accepted, once its composition took the place of the old one and before
     * its effects ([afterCommit]) run.
     */
    internal fun whenNavigationAccepted(listener: () -> Unit) {
        withSlot { acceptedListeners = acceptedListeners + listener }
    }

    /**
     * A navigation was accepted: tells the listeners, in the order they came, each one whatever failed before it.
     * Returns the first failure, the others suppressed in it; `null` when none failed.
     */
    internal fun navigationAccepted(): Throwable? {
        var failure: Throwable? = null
        for (listener in acceptedListeners) {
            try {
                listener()
            } catch (listenerFailed: Throwable) {
                failure = joined(failure, listenerFailed)
            }
        }
        return failure
    }

    /** Checks, in tests, that each navigation could be undone (`UndoProbe`); `null` otherwise. */
    @Volatile
    internal var probe: NavigationProbe? = null

    /** The mark of an action in progress in a coroutine's context. */
    private class ActionInProgress(val app: CubeApplication) : AbstractCoroutineContextElement(ActionInProgress) {
        /** The coroutine [runAction] runs the action in: the only one that may give up the turn ([await]). */
        var owner: Job? = null

        /** `false` while the action waits for an answer: a coroutine it started then takes turns like any other. */
        @Volatile
        var holdsTurn = true

        companion object Key : CoroutineContext.Key<ActionInProgress>
    }

    /**
     * Runs every live presenter's `commitComputedState()`: the view layer calls it once per paint cycle, right before
     * it reads the scopes to paint.
     */
    open fun commitComputedState() {
        for (presenter in presenterMap.values) {
            if (presenter is AbstractPresenter<*, *>) {
                // its children's first (ChildPresenter), then its own
                presenter.commitComputedStateWithChildren()
                continue
            }
            try {
                presenter.commitComputedState()
            } catch (caught: Exception) {
                LOG.error("commitComputedState of ${presenter::class.simpleName}: ${caught.message}")
            }
        }
    }

    open fun release() {
        releasing = true
        // the application is left with none at once, as a commit does; then the ones it had are released, leaves first
        val released = presenterMap
        presenterMap = concurrentMutableMapOf()
        val presenterIds = released.keys.toTypedArray().sortedDescending()

        for (presenterId in presenterIds) {
            val presenter = released.remove(presenterId)
            if (presenter is AbstractPresenter<*, *>) {
                // its children first, then itself
                presenter.leave()
            } else if (presenter != null) {
                try {
                    presenter.release()
                } catch (caught: Exception) {
                    LOG.error("releasing ${presenter::class.simpleName}: ${caught.message}")
                }
                presenterReleased(presenter)
            }
        }

        // the calls off the turn stop, wherever they were launched, and none starts after. The maps are copied by
        // walking them: a call that settles or ends meanwhile removes its entry without the slot, and `toList()`
        // reads the size first, then fails when the entry it counted is gone
        val unsettled = withSlot {
            deliveriesStopped = true
            settlesDue.values.toCollection(ArrayList())
        }
        for (job in callsRunning.keys.toCollection(ArrayList())) job.cancel()
        offTurnScope.cancel()
        for (settle in unsettled) settle()
    }

    /**
     * Asks each presenter alive to write what it shows in [intent], from the root down to the deepest (the last
     * place's path), each in the order it writes: the address's parameters come in an order that depends on the path
     * alone, whatever order the map of the presenters keeps.
     */
    fun publishParameters(intent: CubeIntent) {
        for (presenter in presentersFromTheRoot()) {
            presenter.publishParameters(intent)
        }
    }

    /**
     * The presenters alive, from the root down to the deepest: those of the last place's path in its order, then any
     * other (none, once a navigation is accepted) by its place's id.
     */
    private fun presentersFromTheRoot(): List<CubePresenter> {
        val alive = presenterMap
        val ordered = ArrayList<CubePresenter>(alive.size)
        val onThePath = HashSet<Int>()
        val path = lastPlace?.path.orEmpty()
        for (place in path) {
            val presenter = alive[place.id] ?: continue
            ordered += presenter
            onThePath += place.id
        }
        if (ordered.size < alive.size) {
            alive.entries.filter { it.key !in onThePath }.sortedBy { it.key }.mapTo(ordered) { it.value }
        }
        return ordered
    }

    fun newIntent(): CubeIntent {
        val intent = CubeIntent()
        intent.place = lastPlace
        publishParameters(intent)
        return intent
    }

    /**
     * A new navigation; the steps come through [CubeNavigation.step] and it runs in [CubeNavigation.execute].
     *
     * What happens to a running navigation is decided in `execute`: requested from inside it (the presenter, in
     * its own `applyParameters`) it is a redirect and interrupts it; requested from outside (view action, history)
     * it waits for it to finish. Internal: a navigation always walks a place's whole [path][CubePlace.path]
     * ([flip]), so that no guard on the way can be left out.
     */
    internal fun <T : CubeApplication> navigate(): CubeNavigation<T> = CubeNavigation(this)

    /**
     * Navigates to [place], stepping through its [path][CubePlace.path] from the root, with [intent] (by default
     * a new one, from the current state). Applications usually call it through their keys ([CubeKeys.flip]).
     *
     * @return `true` if the whole path was accepted
     */
    suspend fun flip(place: CubePlace, intent: CubeIntent = newIntent()): Boolean {
        require(place.root === rootPlace) { "The place '$place' is not of this application's tree" }
        val navigation = navigate<CubeApplication>()
        for (step in place.path) navigation.step(step)
        return navigation.execute(intent)
    }

    /**
     * The scope of the presenter at the root of the places, from which every scope on show is reached: what a host
     * draws. `null` before the first navigation is accepted, and once the application is released.
     */
    fun rootScope(): Scope? = root?.let { presenterMap[it.id] }?.scope

    /** The place named [name] among [places], or [rootPlace] when none has it. */
    fun placeOf(name: String?): CubePlace = placesByName[name] ?: rootPlace

    /** Navigates to an address (`product?pr-id=7`): the place it names, with its parameters. See [placeOf]. */
    suspend fun flip(address: String): Boolean = flip(CubeIntent.parse(address))

    /** Navigates to the place [intent] names, resolved by name ([placeOf]), with its parameters. */
    suspend fun flip(intent: CubeIntent): Boolean = flip(placeOf(intent.place?.name), intent)

    /** Takes the slot for [nav] if no navigation holds it: `true` when [nav] holds it now. */
    internal fun takeSlotIfFree(nav: CubeNavigation<*>): Boolean = withSlot {
        if (navigation != null) return@withSlot false
        startLocked(nav)
        true
    }

    private fun startLocked(nav: CubeNavigation<*>) {
        navigationsStarted++
        navigation = nav
        // after a probe's trial, whoever waits still holds the one the trial took: the navigation that follows ends it
        if (navigationDone == null) navigationDone = CompletableDeferred()
    }

    /** A redirect takes the place of the current navigation, in the same period. */
    internal fun replaceNavigation(nav: CubeNavigation<*>) = withSlot {
        navigationsStarted++
        navigation = nav
    }

    /**
     * [nav], asked for from outside while another navigation runs, waits for the slot: only the last one asked waits,
     * the earlier ones give up. Returns `true` once [nav] holds the slot; `false` when a newer request took its place
     * or the navigation it waited for failed.
     */
    internal suspend fun waitForSlot(nav: CubeNavigation<*>): Boolean {
        withSlot { waitingNavigation = nav }
        while (true) {
            var done: CompletableDeferred<Boolean>? = null
            val taken = withSlot {
                when {
                    waitingNavigation !== nav -> false
                    navigation == null -> {
                        waitingNavigation = null
                        startLocked(nav)
                        true
                    }
                    else -> {
                        done = navigationDone
                        null
                    }
                }
            }
            if (taken != null) return taken
            if (done?.await() == false) {
                withSlot { if (waitingNavigation === nav) waitingNavigation = null }
                return false
            }
        }
    }

    /**
     * The current navigation finished: committed ([success]) or rolled back as a failure; it gives the slot back and
     * wakes whoever was waiting. A probe's [trial] gives the slot back without waking anyone: it is no end, and whoever
     * waits goes on, or gives up, with the navigation that follows it.
     */
    internal fun endNavigation(success: Boolean, trial: Boolean = false) {
        val done = withSlot {
            navigation = null
            if (trial) null else navigationDone.also { navigationDone = null }
        }
        done?.complete(success)
    }

    /**
     * A probe's trial ended and the navigation it was made for will not run (its coroutine was cancelled): whoever
     * waits for the slot gives up, as for a navigation that failed, unless another navigation holds the slot by now.
     */
    internal fun abandonTrial() {
        val done = withSlot { if (navigation == null) navigationDone.also { navigationDone = null } else null }
        done?.complete(false)
    }

    /**
     * An action ended: publishes the address, which it may have changed. An action that ran inside a navigation, before
     * its composition was accepted (a presenter's own, in `applyParameters`), publishes nothing: what it would publish
     * is half made, and the navigation publishes when it ends, accepted or undone.
     */
    internal suspend fun actionEnded() {
        if (!CubeNavigation.isComposing(this)) updateHistory()
    }

    /** Publishes the address of what the application shows, where its [host][useHost] keeps one; nothing by default. */
    open fun updateHistory() {
        host?.updateHistory()
    }

    /** Where the client is, when one object stands for it ([useHost]); `null`: each hook's default. */
    @Volatile
    private var host: ClientHost? = null

    /**
     * The host installed ([useHost]), `null` without one. A subclass that overrides a hook for its own platforms
     * defers to it here: an override beats the host, so it must hand the hook on when there is one.
     */
    protected val clientHost: ClientHost? get() = host

    /**
     * The client's network address, for what an action counts per address: a remote view's socket's; `null` for an
     * application with no client elsewhere, or one whose actions go over the network, where the server reads it.
     */
    open val clientAddress: String? get() = host?.clientAddress()

    /**
     * Installs the object that stands for the client ([ClientHost]): from then on the hooks it holds go to it. Once,
     * in the constructor of the host's application.
     */
    protected fun useHost(host: ClientHost) {
        check(this.host == null) { "The application's host is installed already" }
        this.host = host
    }

    /** What the next address published does to the history, `null` for a new entry: see [replaceHistoryEntry]. */
    @Volatile
    internal var historyReplace: HistoryReplace? = null

    /**
     * The next address the application publishes takes the place of the current entry of the history, instead of
     * adding one: a form that saves and goes elsewhere, a dialog closed, a tab switched. A presenter calls it in an
     * action before the address changes ([CubeKeys.flipReplacing] for a navigation); the address is published at the
     * end of the action or of the navigation, a redirect inside it included. Where the host keeps no history, nothing.
     */
    fun replaceHistoryEntry() {
        historyReplace = HistoryReplace.CURRENT
    }

    /**
     * [replaceHistoryEntry], and the next address takes the place of the entries just before the current one whose
     * place is under [upTo] too (`place in upTo`): an action that ends a place with entries of its own (a record
     * deleted from a dialog over it, after its tabs or its pages) leaves none of them for Back to return to. The
     * address lands where the place began; when it is the entry before that one (the list the record was opened
     * from), the history steps back onto it. With no entry before under [upTo], it is [replaceHistoryEntry].
     * [CubeKeys.flipReplacing] with a place for a navigation.
     *
     * @throws IllegalArgumentException for a place the application does not list
     */
    fun replaceHistoryEntries(upTo: CubePlace) {
        require(placesByName[upTo.name] === upTo) { "A place the application does not list: $upTo" }
        historyReplace = HistoryReplace(upTo, places.filter { it in upTo }.mapTo(mutableSetOf()) { it.name })
    }

    /**
     * What the address being published does to the history ([replaceHistoryEntry], [replaceHistoryEntries]), `null`
     * for a new entry, and forgets it: the host's [updateHistory] asks once per publication, whether the address
     * changed or not.
     */
    fun takeHistoryReplacement(): HistoryReplace? {
        val replace = historyReplace
        historyReplace = null
        return replace
    }

    /**
     * Whether the address being published takes the place of the history's current entry, as
     * [takeHistoryReplacement], for a host that replaces the current entry alone; and forgets it.
     */
    fun takeHistoryReplace(): Boolean = takeHistoryReplacement() != null

    /**
     * The language and the time zone the client told: a remote view's browser, the device of a local view.
     * [ClientLocale.UNKNOWN] until it tells them. They are the client's input, for what it is shown.
     */
    @Volatile
    var clientLocale: ClientLocale = ClientLocale.UNKNOWN
        private set

    /**
     * What the client tells of its language and time zone (each value it leaves out is kept): when it changes,
     * [clientLocaleChanged] runs. The value is compared, changed and told in one action of the application, so an
     * action in progress never sees it change under it.
     */
    suspend fun setClientLocale(told: ClientLocale) {
        runAction {
            val previous = clientLocale
            val next = told.or(previous)
            if (next != previous) {
                clientLocale = next
                clientLocaleChanged(previous)
            }
        }
    }

    /** The client's language or time zone changed from [previous]: by default nothing happens. */
    protected open suspend fun clientLocaleChanged(previous: ClientLocale) {}

    @Volatile
    private var fixedClock: Clock? = null

    /** The clock of "now" for the presentation: the one [setClock] fixed, else the system's. */
    val clock: Clock get() = fixedClock ?: Clock.System

    /** The time zone of "today" for the presentation: the client's, or the system's when it told none or no zone. */
    val timeZone: TimeZone get() = clientLocale.zoneOr(TimeZoneContext.System.currentTimeZone())

    /** The day it is for the client: [clock]'s now, in [timeZone]. */
    fun today(): LocalDate = clock.todayIn(timeZone)

    /**
     * Fixes the clock's instant (a test's fixed "now"); the zone is still the client's, as in production, so a test
     * that needs another zone has the client tell it ([setClientLocale]). `null` gives back the system's clock.
     */
    fun setClock(clock: Clock?) {
        fixedClock = clock
    }

    private val inMemorySession by lazy { InMemoryClientStorage() }
    private val inMemoryPersistent by lazy { InMemoryClientStorage() }

    /**
     * What the application keeps on the client for the session: gone when the client closes (the browser's tab, the
     * app's process). In memory unless the application gives another; a remote view's is kept in the user's browser.
     */
    open fun clientSessionStore(): ClientStorage = host?.sessionStore() ?: inMemorySession

    /**
     * What the application keeps on the client across runs — through its [ClientStorage.secure] view, what must be
     * ciphered at rest. In memory unless the application gives another: then it lasts as long as the application.
     */
    open fun clientPersistentStore(): ClientStorage = host?.persistentStore() ?: inMemoryPersistent

    /**
     * A failure nobody handled (the guard of an action hands it here): the application shows it as it can. By
     * default it is only logged.
     */
    open fun alertUnexpectedError(logger: Log, message: String, e: Throwable) {
        logger.error(message, e)
    }

    // :: The client's files

    private class KeptFile(val file: ChosenFile, val content: suspend () -> ByteArray)

    /** The files a local view kept for a presenter to read ([keepClientFile]), by their id. */
    private val keptFiles = concurrentMutableMapOf<String, KeptFile>()

    private val keptFileIds = AtomicLong(0L)

    /**
     * Keeps a file the user chose in a local view (Compose, a native view), for a presenter to read: the view sends
     * the [ChosenFile] this answers in its event, as a remote client sends the ones it keeps. A file read whole is
     * forgotten; one never read goes with the application.
     */
    fun keepClientFile(name: String, type: String?, size: Long, content: suspend () -> ByteArray): ChosenFile {
        val file = ChosenFile("k${keptFileIds.incrementAndFetch()}", name, size, type ?: "")
        keptFiles[file.id] = KeptFile(file, content)
        return file
    }

    /**
     * Asks for the content of a file the user chose ([ChosenFile]), at most [limit] bytes, and answers the call that
     * waits for it: what a [Delivery] starts with, `photo.start(app.clientFile(file, max))`. The request goes at once
     * — a remote client is asked in the answer to the message whose action asked — and the call, off the turn of the
     * actions, waits for the content to come (a remote client sends it in pieces on its connection). The client
     * forgets the file once it was read whole.
     *
     * The call fails with a [ClientFileException]: the file is larger than [limit] (by the size the client told, then
     * by what it sends), the client cannot read it or no longer holds it, or this host takes no files.
     */
    fun clientFile(file: ChosenFile, limit: Long): suspend () -> ByteArray {
        if (file.size > limit) {
            return { throw ClientFileException(ClientFileException.Reason.TOO_LARGE, "${file.name}: ${file.size} bytes, more than $limit") }
        }
        val call = requestClientFile(file, limit, head = false)
        return {
            requireOffTurn()
            val content = call()
            if (content.size > limit) {
                throw ClientFileException(ClientFileException.Reason.TOO_LARGE, "${file.name}: more than $limit bytes")
            }
            content
        }
    }

    /**
     * Asks for the first [bytes] bytes of a file the user chose, or all of it when it is shorter — to check what it is
     * by its content before reading it whole — as [clientFile] asks for the whole. The client keeps the file.
     */
    fun clientFileHead(file: ChosenFile, bytes: Int): suspend () -> ByteArray {
        val call = requestClientFile(file, bytes.toLong(), head = true)
        return {
            requireOffTurn()
            val content = call()
            if (content.size > bytes) content.copyOf(bytes) else content
        }
    }

    /**
     * Asks for the content of a file the user chose — at most [limit] bytes, or the first [limit] with [head] — and
     * answers the call that waits for it; a file read whole is forgotten. By default, from the files a local view kept
     * ([keepClientFile]); a remote host asks its client. A file kept here is read here, with a host or without one.
     */
    protected open fun requestClientFile(file: ChosenFile, limit: Long, head: Boolean): suspend () -> ByteArray {
        val installed = host
        // a file kept here is read here, host or not
        if (installed != null && !keptFiles.containsKey(file.id)) return installed.requestClientFile(file, limit, head)
        return readKeptFile(file, head)
    }

    private fun readKeptFile(file: ChosenFile, head: Boolean): suspend () -> ByteArray = {
        val kept = (if (head) keptFiles[file.id] else keptFiles.remove(file.id))
            ?: throw ClientFileException(ClientFileException.Reason.GONE, "${file.name}: not held")
        try {
            kept.content()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw ClientFileException(ClientFileException.Reason.UNREADABLE, "${file.name}: ${e.message}")
        }
    }

    private suspend fun requireOffTurn() {
        val mark = currentCoroutineContext()[ActionInProgress]
        check(mark?.app !== this || !mark.holdsTurn) {
            "A client's file is waited for off the turn of the actions, in a Delivery"
        }
    }

    /**
     * Deciphers a value a remote client ciphered with the key of its connection ([FormParam.ciphered], a password).
     * Only a remote host has that key: an application whose views run in the same process gets nothing ciphered, and
     * refuses it by default.
     */
    open fun decipherClientValue(text: String): String =
        host?.decipherClientValue(text)
            // an application with no remote client never gets a ciphered value: one that does is the server's mistake
            ?: throw UnsupportedOperationException("This application takes no ciphered values")

    /** Each live presenter; for the application and its tests, not for a screen. */
    protected fun forEachPresenter(action: (CubePresenter) -> Unit) {
        presenterMap.values.forEach(action)
    }

    protected fun getLastPlace(): CubePlace? = lastPlace

    companion object {
        /** How many calls of a [Delivery] of one application run at once; the others wait off the turn. */
        const val MAX_DELIVERIES_RUNNING = 4

        private val LOG = Log.getLogger("CubeApplication")
    }
}
