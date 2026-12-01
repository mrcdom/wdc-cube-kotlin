package br.com.wdc.framework.cube

import br.com.wdc.framework.commons.log.Log
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

class CubeNavigation<T : CubeApplication> internal constructor(app: CubeApplication) {

    @Suppress("UNCHECKED_CAST")
    internal val app: T = app as T

    internal val curPresenterMap: MutableMap<Int, CubePresenter> = app.presenterMap
    internal val newPresenterMap: MutableMap<Int, CubePresenter> = HashMap()

    internal var reflowCount: Int = 1

    /** The place of the last accepted presenter: it is the current place after the commit. */
    private var acceptedPlace: CubePlace? = null
    private var sourceIntent: CubeIntent = app.newIntent()
    private val steps: MutableList<CubePlace> = ArrayList()
    private var notInterrupted: Boolean = true

    /**
     * The navigation a presenter asked for while this one, having failed, was putting it back: it runs once this
     * one is over. Only the last request stays.
     */
    private var followUp: FollowUp? = null

    /** Whether this navigation is the follow-up of one that failed: when it fails too, it has no follow-up. */
    private var isFollowUp: Boolean = false

    fun step(place: CubePlace): CubeNavigation<T> {
        steps.add(place)
        return this
    }

    suspend fun execute(targetIntent: CubeIntent): Boolean {
        if (!join(targetIntent)) {
            return false
        }
        try {
            var result = true
            val nextPresenters = ArrayList<PresenterHolder>()

            // the application first: it is the root of the tree, before every step
            val initialization = !app.applied
            val appGoesOn = applyIn { app.applyParameters(targetIntent, initialization, steps.isEmpty()) }
            app.applied = true
            if (!appGoesOn || !notInterrupted) {
                result = false
            }

            for (i in steps.indices) {
                if (!result) break

                val place = steps[i]
                val deepest = i == steps.size - 1

                targetIntent.place = place

                val holder = PresenterHolder()
                holder.id = place.id
                holder.deepest = deepest

                val presenter = curPresenterMap[place.id] ?: newPresenterMap[place.id]
                if (presenter == null) {
                    val factory = place.presenterFactory<T>()
                    val newPresenter = factory(app)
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
                commit(nextPresenters)
            }
            return result
        } catch (caught: Throwable) {
            // an Error too: whatever the failure, the slot is given back, or no navigation would ever run again
            if (notInterrupted) {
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
     * - Requested by a presenter the current one, having failed, is putting back (a guard that no longer accepts
     *   where the application was): it cannot wait for the current one, which only ends after that presenter
     *   returns. It gives up for now (`false`) and runs when the current one is over ([rollback]).
     *
     * @return `false` when it gave up and must not navigate
     */
    private suspend fun join(targetIntent: CubeIntent): Boolean {
        val current = app.navigation
        if (current == null) {
            app.startNavigation(this)
            return true
        }
        val context = currentCoroutineContext()
        if (context[Restoring]?.navigation === current) {
            if (current.isFollowUp) {
                // one follow-up per failure: a follow-up that fails and asks for another would never end
                LOG.warn("Navigation to ${steps.lastOrNull()?.placeName} dropped: the one before it failed twice")
            } else {
                current.followUp = FollowUp(this, targetIntent)
            }
            return false
        }
        if (context[Marker]?.navigation === current) {
            // checked before interrupting: the current one, still whole, rolls back and gives the slot back
            if (current.reflowCount > 10) {
                throw IllegalStateException("Navigation recursion detected")
            }
            current.interrupt()
            reflowCount = current.reflowCount + 1
            // a redirect of a follow-up is still that follow-up
            isFollowUp = current.isFollowUp
            newPresenterMap.putAll(current.newPresenterMap)
            app.replaceNavigation(this)
            return true
        }
        app.waitingNavigation = this
        while (app.navigation != null) {
            val committed = app.awaitNavigation()
            if (app.waitingNavigation !== this) {
                return false // a newer request took the slot
            }
            if (!committed) {
                app.waitingNavigation = null
                return false // the navigation this request depended on failed
            }
        }
        app.waitingNavigation = null
        app.startNavigation(this)
        return true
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

    /** Marks, in the coroutine context, the failed navigation that is putting the presenters back ([rollback]). */
    private class Restoring(val navigation: CubeNavigation<*>) : AbstractCoroutineContextElement(Restoring) {
        companion object Key : CoroutineContext.Key<Restoring>
    }

    /** A navigation requested during a [rollback], with the intent it was to run with. */
    private class FollowUp(val navigation: CubeNavigation<*>, val intent: CubeIntent)

    /**
     * Puts back what was there, releases what this navigation created and gives the slot back. A navigation a
     * presenter asks for while it is put back (see [join]) runs after that, once: the failure of this navigation is
     * still the one its caller gets, and a failure of the follow-up goes along with it, suppressed.
     */
    private suspend fun rollback(caught: Throwable) {
        try {
            try {
                // a coroutine already cancelled cannot enter withContext: it restores what it can without the mark
                if (currentCoroutineContext().isActive) {
                    withContext(Restoring(this)) { restore(caught) }
                } else {
                    restore(caught)
                }
            } catch (cancelled: CancellationException) {
                caught.addSuppressed(cancelled)
            } finally {
                // Release all created presenters (leaf-first)
                if (newPresenterMap.isNotEmpty()) {
                    releasePresenters(newPresenterMap)
                }
            }
        } finally {
            app.updateHistory()
            app.endNavigation(success = false)
        }

        val next = followUp ?: return
        followUp = null
        if (caught is CancellationException) return
        try {
            next.navigation.isFollowUp = true
            next.navigation.execute(next.intent)
        } catch (otherCaught: Throwable) {
            LOG.debug("Navigation requested while restoring: ${otherCaught.message}")
            if (otherCaught !== caught) caught.addSuppressed(otherCaught)
        }
    }

    /** Restores the application, then the original presenters; what fails here goes along with [caught]. */
    private suspend fun restore(caught: Throwable) {
        try {
            app.applyParameters(sourceIntent, false, false)
        } catch (otherCaught: Throwable) {
            LOG.debug("Restoring source state of the application: ${otherCaught.message}")
            if (otherCaught !== caught) caught.addSuppressed(otherCaught)
        }
        val presenterIds = curPresenterMap.keys.sorted().toList()
        for (i in presenterIds.indices) {
            val presenterId = presenterIds[i]
            try {
                val presenter = curPresenterMap[presenterId]
                if (presenter != null) {
                    presenter.applyParameters(sourceIntent, false, i == presenterIds.size - 1)
                } else {
                    LOG.debug("Missing presenter for ID=$presenterId")
                }
            } catch (otherCaught: Throwable) {
                LOG.debug("Restoring source state: ${otherCaught.message}")
                if (otherCaught !== caught) caught.addSuppressed(otherCaught)
            }
        }
    }

    private fun commit(nextPresenters: List<PresenterHolder>) {
        try {
            // Build the final presenter map from accepted presenters
            val finalMap = HashMap<Int, CubePresenter>()
            for (holder in nextPresenters) {
                finalMap[holder.id] = holder.presenter!!
                newPresenterMap.remove(holder.id)
                curPresenterMap.remove(holder.id)
            }

            // Release non-accepted created and replaced presenters (leaf-first)
            curPresenterMap.putAll(newPresenterMap)
            if (curPresenterMap.isNotEmpty()) {
                releasePresenters(curPresenterMap)
            }

            // Update the existing map in-place (preserves thread-safe wrapper)
            app.presenterMap.clear()
            app.presenterMap.putAll(finalMap)
        } finally {
            app.lastPlace = acceptedPlace
            app.endNavigation(success = true)
            app.updateHistory()
        }
    }

    private class PresenterHolder {
        var id: Int = 0
        var presenter: CubePresenter? = null
        var initialize: Boolean = false
        var deepest: Boolean = false
    }

    companion object {
        private val LOG = Log.getLogger("CubeNavigation")

        private fun releasePresenters(presenterMap: MutableMap<Int, CubePresenter>) {
            val presenterIds = presenterMap.keys.sortedDescending().toList()

            for (presenterId in presenterIds) {
                val presenter = presenterMap.remove(presenterId)
                if (presenter != null) {
                    try {
                        presenter.release()
                    } catch (caught: Exception) {
                        LOG.error("Releasing presenter: ${caught.message}")
                    }
                }
            }
        }
    }
}
