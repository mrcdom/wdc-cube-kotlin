package br.com.wdc.framework.cube


import br.com.wdc.framework.commons.concurrent.concurrentMutableMapOf
import br.com.wdc.framework.commons.log.Log
import kotlin.concurrent.Volatile
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext

internal class CubeNavigation<T : CubeApplication>(app: CubeApplication) {

    @Suppress("UNCHECKED_CAST")
    internal val app: T = app as T

    /** The application's presenters as they are now: a navigation that waited for another sees the ones it left. */
    private val curPresenterMap: Map<Int, CubePresenter> get() = app.presenterMap
    internal val newPresenterMap: MutableMap<Int, CubePresenter> = HashMap()

    internal var reflowCount: Int = 1

    /** The place of the last accepted presenter: it is the current place after the commit. */
    private var acceptedPlace: CubePlace? = null
    private val steps: MutableList<CubePlace> = ArrayList()

    /**
     * The first values of the scope fields this navigation changed — or the navigation it redirects, whose journal it
     * takes over —: a failure gives them back ([ScopeJournal]). A field reaches it through its scope's application,
     * whose current navigation this is.
     */
    internal var journal: ScopeJournal = ScopeJournal()
        private set

    /**
     * What runs once the composition is accepted ([CubeApplication.afterCommit]); handed to the navigation that
     * interrupts this one, like the journal.
     */
    private var effects: MutableList<() -> Unit> = ArrayList()

    /** Going back, or running the effects: an effect asked for from here on runs at once. */
    private var effectsDone = false

    /**
     * It failed and is releasing what it made and giving the fields back: what its presenters ask as they leave is no
     * part of any composition. Read from any thread; only that long, since a [Delivery] cannot tell who asks.
     */
    @Volatile
    internal var isGoingBack = false
        private set

    /** A probe's trial ([NavigationProbe]): everything but the commit, then undone as a failure would be. */
    internal var trial = false

    /** The commit started: from then on, a failure leaves the new composition as it is. */
    private var committed = false

    /** The journal a change goes to: none once the commit started, since nothing is given back from then on. */
    internal val openJournal: ScopeJournal? get() = if (committed) null else journal
    private var notInterrupted: Boolean = true


    fun step(place: CubePlace): CubeNavigation<T> {
        steps.add(place)
        return this
    }

    suspend fun execute(targetIntent: CubeIntent): Boolean {
        // asked inside a trial after a redirect of it failed and gave the slot back: it must not commit either
        if (currentCoroutineContext()[Marker]?.navigation?.let { it.app === app && it.trial } == true) trial = true
        val probe = app.probe
        if (probe != null && !trial && app.navigation == null) {
            try {
                probe.beforeNavigation(app, steps.toList(), targetIntent)
            } catch (e: CancellationException) {
                // the navigation the trial was made for will not follow it: it ends here, publishing the address as one
                // cancelled without a probe does, and whoever waits for it gives up
                try {
                    app.updateHistory()
                } catch (historyFailed: Throwable) {
                    joined(e, historyFailed)
                } finally {
                    app.abandonTrial()
                }
                throw e
            }
        }
        if (!join(targetIntent)) {
            return false
        }
        try {
            // the intent names where the navigation goes, for every step: each presenter knows its own place
            steps.lastOrNull()?.let { targetIntent.place = it }
            var result = true
            val nextPresenters = ArrayList<PresenterHolder>()

            for (i in steps.indices) {
                if (!result) break

                val place = steps[i]
                val deepest = i == steps.size - 1

                val holder = PresenterHolder()
                holder.id = place.id
                holder.deepest = deepest

                val presenter = curPresenterMap[place.id] ?: newPresenterMap[place.id]
                if (presenter == null) {
                    val newPresenter = place.createPresenter(app)
                    // bound by an AbstractPresenter when it is made; bound here too for one that implements CubePresenter itself
                    newPresenter.scope.attachTo(app)
                    newPresenterMap[place.id] = newPresenter
                    holder.presenter = newPresenter
                    holder.initialize = true
                } else {
                    holder.presenter = presenter
                    holder.initialize = false
                }

                nextPresenters.add(holder)
                // false = the presenter was accepted, but the composition stops at it: it is the current place
                acceptedPlace = place

                val presenterInStep = holder.presenter!!
                val goAhead = applyIn { presenterInStep.applyParameters(targetIntent, holder.initialize, holder.deepest) }
                if (!goAhead || !notInterrupted) {
                    result = false
                    break
                }
            }

            if (notInterrupted) {
                if (trial) throw TrialEnd()
                committed = true
                commit(nextPresenters)
            }
            return result
        } catch (caught: Throwable) {
            // an Error too: whatever the failure, the slot is given back, or no navigation would ever run again. A
            // failure after the commit started (a release, the history) is not undone: the new composition stands
            if (notInterrupted && !committed) {
                rollback(caught)
            }
            throw caught
        }
    }

    fun interrupt() {
        notInterrupted = false
    }

    /**
     * Takes the current navigation slot.
     *
     * - None running: starts.
     * - Requested from inside the current one (the coroutine context marks it: it is a presenter in
     *   `applyParameters`): it is a redirect — interrupts the current one and inherits the presenters it created.
     * - Requested from outside: waits for the current one to finish. Only the last request waits; an earlier one
     *   gives up (`false`), and the waiting one also gives up if the current one fails.
     *
     * @return `false` when it gave up and must not navigate
     */
    private suspend fun join(targetIntent: CubeIntent): Boolean {
        if (app.takeSlotIfFree(this)) return true
        val current = app.navigation
        val context = currentCoroutineContext()
        if (current != null && context[Marker]?.navigation === current) {
            // checked before interrupting: the current one, still whole, rolls back and gives the slot back
            if (current.reflowCount > 10) {
                throw IllegalStateException("Navigation recursion detected")
            }
            current.interrupt()
            reflowCount = current.reflowCount + 1
            // and its journal: a failure goes back to the composition from before the first navigation of the chain
            journal = current.journal
            // and what waits for the commit, and, for a probe, that it must not commit
            effects = current.effects
            trial = current.trial
            newPresenterMap.putAll(current.newPresenterMap)
            app.replaceNavigation(this)
            return true
        }
        return app.waitForSlot(this)
    }

    /**
     * `applyParameters` with this navigation marked in the context: a `navigate` made in there is a redirect.
     * The failure is caught inside `withContext` and rethrown outside, so it arrives as the same instance (with
     * `-ea`, the exception that crosses `withContext` is replaced by a copy).
     */
    private suspend fun applyIn(apply: suspend () -> Boolean): Boolean {
        var failure: Throwable? = null
        val result = withContext(Marker(this)) {
            try {
                apply()
            } catch (e: Throwable) {
                failure = e
                false
            }
        }
        failure?.let { throw it }
        return result
    }

    /** Marks, in the coroutine context, the navigation whose `applyParameters` is running. */
    private class Marker(val navigation: CubeNavigation<*>) : AbstractCoroutineContextElement(Marker) {
        companion object Key : CoroutineContext.Key<Marker>
    }

    /**
     * Keeps [effect] for the commit; `false` when the navigation is going back or already running its effects, and it
     * should run at once.
     */
    internal fun addEffect(effect: () -> Unit): Boolean {
        if (effectsDone) return false
        effects += effect
        return true
    }

    /**
     * Puts the composition from before back as it was, without walking the places again: the presenters this
     * navigation created are released (leaves first), every scope field it changed gets back its first value
     * ([ScopeJournal]) and is drawn again where that differs, and the slot is given back — whatever fails here, which
     * goes along with [caught]. No `applyParameters` runs on the way back, so no rule that depends on data (a guard)
     * can lead elsewhere. What the navigation asked to run once accepted ([CubeApplication.afterCommit]) never runs. A
     * first navigation that fails releases the root presenter it made: the next one makes another (`initialization`
     * again).
     */
    private fun rollback(caught: Throwable) {
        // what waited for the commit never runs; an effect a release asks for from here on runs at once
        effectsDone = true
        effects.clear()
        isGoingBack = true
        try {
            // the presenters made for the failed composition go first: what their release changes is undone too
            try {
                if (newPresenterMap.isNotEmpty()) {
                    releasePresenters(app, newPresenterMap)
                }
            } catch (releaseFailed: Throwable) {
                joined(caught, releaseFailed)
            }
            try {
                journal.undo()
            } catch (undoFailed: Throwable) {
                joined(caught, undoFailed)
            }
        } finally {
            isGoingBack = false
            try {
                // a probe's trial publishes nothing: the navigation that follows it does
                if (!trial) app.updateHistory()
            } catch (historyFailed: Throwable) {
                joined(caught, historyFailed)
            } finally {
                // a probe's trial is no end: whoever waits for the slot waits for the navigation that follows it
                app.endNavigation(success = false, trial = trial)
            }
        }
    }

    /**
     * The new composition takes the place of the old: the presenters left out are released, the history follows, and
     * then what waited for the commit runs ([CubeApplication.afterCommit]); the slot is given back last, so a
     * navigation waiting for it starts only after the effects. The navigation is accepted by then: nothing an effect
     * changes is undone, and an effect an effect asks for runs at once. A failure of any of these reaches the caller
     * with the new composition kept; the effects all run regardless.
     */
    private fun commit(nextPresenters: List<PresenterHolder>) {
        var failure: Throwable? = null
        try {
            // the accepted presenters make the new map, which takes the place of the old at once: a reader off the
            // turn of the actions sees one composition or the other, never a mix
            val finalMap = concurrentMutableMapOf<Int, CubePresenter>()
            for (holder in nextPresenters) finalMap[holder.id] = holder.presenter!!
            val leftOut = HashMap<Int, CubePresenter>()
            for ((id, presenter) in curPresenterMap) if (finalMap[id] !== presenter) leftOut[id] = presenter
            for ((id, presenter) in newPresenterMap) if (finalMap[id] !== presenter) leftOut[id] = presenter
            app.presenterMap = finalMap
            newPresenterMap.clear()

            // then the ones left out, made by this navigation or replaced, are released (leaves first)
            if (leftOut.isNotEmpty()) {
                releasePresenters(app, leftOut)
            }
        } catch (releaseFailed: Throwable) {
            failure = releaseFailed
        }
        app.lastPlace = acceptedPlace
        app.navigationAccepted()?.let { listenersFailed ->
            failure = joined(failure, listenersFailed)
        }
        try {
            try {
                app.updateHistory()
            } catch (historyFailed: Throwable) {
                failure = joined(failure, historyFailed)
            }
            effectsDone = true
            val toRun = effects.toList()
            effects.clear()
            for (effect in toRun) {
                try {
                    effect()
                } catch (effectFailed: Throwable) {
                    failure = joined(failure, effectFailed)
                }
            }
        } finally {
            app.endNavigation(success = true)
        }
        failure?.let { throw it }
    }

    /**
     * How a probe's trial ends: as a failure at its last moment, so that it is undone. An [Error], so that the guard of
     * an action that redirects inside the navigation lets it by: it is no failure of that action.
     */
    internal class TrialEnd : Error("the trial of an undo probe")

    private class PresenterHolder {
        var id: Int = 0
        var presenter: CubePresenter? = null
        var initialize: Boolean = false
        var deepest: Boolean = false
    }

    companion object {
        private val LOG = Log.getLogger("CubeNavigation")

        /**
         * Whether the caller runs inside a navigation of [app] whose composition is not accepted, the redirect that
         * took its place included, or anywhere inside a probe's trial: the coroutine context tells it, so a coroutine
         * of someone else's is not inside.
         */
        internal suspend fun isComposing(app: CubeApplication): Boolean {
            val around = currentCoroutineContext()[Marker]?.navigation ?: return false
            if (around.app !== app) return false
            // a redirect takes over the journal of the navigation it interrupts: the same journal is the same chain
            val running = app.navigation
            return around.trial || (running != null && running.journal === around.journal && !running.committed)
        }

        private fun releasePresenters(app: CubeApplication, presenterMap: MutableMap<Int, CubePresenter>) {
            val presenterIds = presenterMap.keys.sortedDescending().toList()

            for (presenterId in presenterIds) {
                val presenter = presenterMap.remove(presenterId)
                if (presenter is AbstractPresenter<*, *>) {
                    // its children first, then itself
                    presenter.leave()
                } else if (presenter != null) {
                    try {
                        presenter.release()
                    } catch (caught: Exception) {
                        LOG.error("Releasing presenter: ${caught.message}")
                    }
                    app.presenterReleased(presenter)
                }
            }
        }
    }
}
