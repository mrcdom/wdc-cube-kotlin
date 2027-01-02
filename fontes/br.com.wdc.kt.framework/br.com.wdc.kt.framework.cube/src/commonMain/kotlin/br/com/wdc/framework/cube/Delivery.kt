package br.com.wdc.framework.cube

import br.com.wdc.framework.commons.concurrent.ProgressSink
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.incrementAndFetch

/**
 * A call that runs off the turn of the actions — a load from the server — and whose answer comes back in a turn of its
 * own, to the presenter that started it. Made by the presenter ([AbstractPresenter.delivery]), once, in a field,
 * and started as often as the screen needs: `purchasesLoad.start { actions.run(PurchasesPageQuery(page, size)) }`.
 *
 * While the call runs, the screen keeps answering: the other actions, Back, another start. The answer is applied as
 * an action is — guarded, one at a time with the others ([CubeApplication.runAction]), the address republished — and
 * only when it is still wanted:
 *
 * - a start inside a navigation runs once the navigation is accepted ([CubeApplication.afterCommit]): a navigation
 *   that fails starts nothing, and leaves a load on its way before it as it was: its answer is still wanted;
 * - a later start, or [cancel], makes the earlier answers stale: only the last start's answer is applied (the page
 *   asked last, not the one that came last); inside a navigation, once it is accepted, and of several starts there
 *   only the last one runs its call;
 * - once the presenter is released, no answer is applied.
 *
 * What the call needs of the screen is read when it is started, not inside the call: the call runs off the turn,
 * while the actions change the screen. What the answer reads of the screen is the screen as it is when it comes.
 *
 * While a call is on its way, a remote client is told that more is coming, and holds a navigation until it comes, so
 * the screen arrives with what it needs ([CubeApplication.deliveriesPending]). A load the screen does not need to show
 * up — data that only completes it — is [complementary]: it is not counted, the navigation is drawn at once, and its
 * answer comes after, as any change does. It starts as any other, only once the navigation is accepted.
 *
 * A long call can tell how far it got: a delivery made with [reporting] hands its call a [Progress], whose reports go
 * to the presenter as the answer does, each in a turn of the actions, guarded the same way — none for a released
 * presenter, for a start no longer the last, or after the answer. Reports that come faster than their turns are merged:
 * the newest wins. [Progress.wanted] tells the call whether its answer is still wanted, so it can stop early. A report
 * changes nothing in what a navigation waits for: a counted delivery is pending until its answer.
 *
 * The calls of one application run at most [CubeApplication.MAX_DELIVERIES_RUNNING] at a time; the others wait off
 * the turn. Where a call runs is the application's choice ([CubeApplication.startOffTurn]).
 */
@OptIn(ExperimentalAtomicApi::class)
class Delivery<T> internal constructor(
    private val owner: AbstractPresenter<*, *>,
    private val done: suspend (T) -> Unit,
    private val failed: suspend (Exception) -> Unit,
) {

    /**
     * The token of the last start or cancel asked: a counter that only goes up, never brought back by a failed
     * navigation, so the token of a start it undid is not given again.
     */
    private val asked = AtomicLong(0)

    /** The token of the last start or cancel that took effect: at once, or when its navigation was accepted. */
    private val lastStart = AtomicLong(0)

    /** The token of the last start whose answer came: its reports are no longer applied. */
    private val lastAnswered = AtomicLong(0)

    /** Not counted among the loads a navigation waits for. */
    private var complementary = false

    /** What gets the call's reports ([reporting]); `null` for a delivery that reports nothing. */
    private var progressed: (suspend (Any?) -> Unit)? = null

    /**
     * Marks the load as one the screen does not wait for: a remote client draws the navigation at once, and the answer
     * after. Called where the delivery is made, before it starts: `delivery<Page> { … }.complementary()`.
     */
    fun complementary(): Delivery<T> {
        complementary = true
        return this
    }

    /**
     * Makes the delivery one whose call reports how far it got: [progressed] gets each report, in a turn of the actions,
     * as `done` gets the answer. Called once, where the delivery is made; started through the [Reporting] it answers.
     */
    fun <P> reporting(progressed: suspend (P) -> Unit): Reporting<T, P> {
        @Suppress("UNCHECKED_CAST")
        this.progressed = progressed as suspend (Any?) -> Unit
        return Reporting(this)
    }

    /**
     * Starts [call]; the answer of any earlier start is no longer applied. While a navigation runs, even one of
     * another coroutine, both once it is accepted ([CubeApplication.afterCommit]), and neither when it fails.
     */
    fun start(call: suspend () -> T) = startWith { call }

    private fun startWith(callOf: (token: Long) -> suspend () -> T) {
        val counted = !complementary
        onceAccepted { token ->
            owner.app.deliver(callOf(token), { value, failure -> answer(token, value, failure) }, counted)
        }
    }

    /**
     * No answer of the starts so far is applied. While a navigation runs, even one of another coroutine, once it is
     * accepted ([CubeApplication.afterCommit]): one that fails gives up no load, whatever its presenters cancel as they
     * leave.
     */
    fun cancel() = onceAccepted {
        // making the earlier starts stale is all it does
    }

    /**
     * Makes the earlier starts stale and runs [effect] with the token they give way to: at once, or when the
     * navigation in progress is accepted, unless another start or cancel was asked after this one by then. Nothing on
     * the way back of a failed navigation: what it made asks nothing of what stays, as it leaves.
     */
    private fun onceAccepted(effect: (token: Long) -> Unit) {
        if (owner.app.navigation?.isGoingBack == true) return
        val token = asked.incrementAndFetch()
        owner.app.afterCommit {
            if (token == asked.load() && takeEffect(token)) effect(token)
        }
    }

    /** Makes [token] the last start; `false` when a later one, asked on another thread, already is. */
    private fun takeEffect(token: Long): Boolean {
        while (true) {
            val last = lastStart.load()
            if (last > token) return false
            if (lastStart.compareAndSet(last, token)) return true
        }
    }

    /** Waits for a turn of the actions; applies the answer only if it is still wanted. */
    private suspend fun answer(token: Long, value: T?, failure: Exception?) = owner.app.runAction {
        if (token != lastStart.load()) return@runAction
        lastAnswered.store(token)
        if (owner.isReleased) return@runAction
        owner.guard {
            @Suppress("UNCHECKED_CAST")
            if (failure == null) done(value as T) else failed(failure)
        }
    }

    /** Whether a call started with [token] is still wanted: the last start, unanswered, its presenter alive. */
    private fun wanted(token: Long): Boolean =
        token == lastStart.load() && token != lastAnswered.load() && !owner.isReleased

    /**
     * A delivery whose call reports how far it got ([Delivery.reporting]): made once, in a field, and started as often
     * as the screen needs.
     *
     * @param T the answer
     * @param P what the call reports
     */
    class Reporting<T, P> internal constructor(private val delivery: Delivery<T>) {

        /** As [Delivery.complementary]. */
        fun complementary(): Reporting<T, P> {
            delivery.complementary()
            return this
        }

        /** Starts [call], which reports through the [Progress] it gets; earlier starts are no longer wanted. */
        fun start(call: suspend (Progress<P>) -> T) = delivery.startWith { token ->
            val progress = Progress<P>(delivery, token)
            suspend { call(progress) }
        }

        /** As [Delivery.cancel]: no answer and no report of the starts so far is applied. */
        fun cancel() = delivery.cancel()
    }

    /**
     * Where a call reports how far it got. A report is applied in a turn of the actions, guarded as the answer is;
     * reports that come before their turn are merged, the newest wins. Safe to use from any thread. It is a
     * [ProgressSink]: the call hands it to an action that reports (`actions.run(action, progress)`), and the action's
     * reports come here; [ProgressSink.from] turns them into what the presenter shows.
     *
     * @param P what the call reports
     */
    class Progress<P> internal constructor(private val delivery: Delivery<*>, private val token: Long) :
        ProgressSink<P> {

        /** The newest report not yet applied; set while a turn to apply it is on its way. */
        private val latest = AtomicReference<Report<P>?>(null)

        /**
         * Whether the answer is still wanted: `false` once a later start (inside a navigation, once it is accepted),
         * [Delivery.cancel], the answer or the presenter's release made it stale. A long call checks it and stops early.
         */
        override val wanted: Boolean get() = delivery.wanted(token)

        /** Reports [value]; it replaces a report not yet applied. Nothing is reported once the call is not wanted. */
        override fun report(value: P) {
            if (!wanted) return
            // a turn is on its way while a report waits: only a report that finds the box empty asks for one
            if (latest.exchange(Report(value)) != null) return
            try {
                delivery.owner.app.deliverReport(::apply)
            } catch (e: Throwable) {
                latest.store(null) // no turn is on its way: the next report asks for one
                throw e
            }
        }

        /** Called in a turn of the actions. */
        private suspend fun apply() {
            val report = latest.exchange(null) ?: return
            if (token != delivery.lastStart.load() || token == delivery.lastAnswered.load()) return
            val owner = delivery.owner
            if (owner.isReleased) return
            val progressed = delivery.progressed ?: return
            owner.guard { progressed(report.value) }
        }
    }

    /** A report waiting for its turn: a box, so that a `null` report is told from none. */
    private class Report<P>(val value: P)
}
