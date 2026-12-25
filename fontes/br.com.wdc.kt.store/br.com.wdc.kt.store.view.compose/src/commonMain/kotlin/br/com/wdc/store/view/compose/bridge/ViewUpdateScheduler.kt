package br.com.wdc.store.view.compose.bridge

import androidx.compose.runtime.MutableIntState
import br.com.wdc.framework.commons.log.Log
import br.com.wdc.store.presentation.StoreApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * The paint cycle of the Compose platform.
 *
 * A scope that changes marks dirty the view on screen that draws it (its updater, installed by [useScope]), and a
 * flush is scheduled on the presenters' dispatcher (once per round, like requestAnimationFrame on the web). An update
 * made outside any view action — the initial navigation, the continuation of a parallel launch, a timer — therefore
 * still reaches the screen; [safeCall] also flushes when the action ends. The flush runs the application's commitComputedState() once,
 * so the presenters compute the derived fields the views read, and then bumps the paint counter of each dirty view,
 * which recomposes it.
 *
 * Thread safety: the dirty set is touched only on the presenters' single-threaded dispatcher; a caller on another
 * thread (the composition, when a view leaves it) goes through [removeDirty], which launches on it.
 */
object ViewUpdateScheduler {

    private val LOG = Log.getLogger("ViewUpdateScheduler")

    private val dirtyViews = linkedSetOf<MutableIntState>()
    private var flushScheduled = false
    private var appProvider: (() -> StoreApplication?)? = null

    private val app: StoreApplication get() = appProvider!!.invoke()!!

    /** The application's serial dispatcher: each application instance has its own. */
    internal val presenterScope: CoroutineScope get() = app.presenterScope

    fun initialize(appProvider: () -> StoreApplication?) {
        this.appProvider = appProvider
    }

    /** Marks a view dirty. Called on presenterScope (where the scopes change). */
    internal fun markDirty(view: MutableIntState) {
        dirtyViews.add(view)
        if (!flushScheduled) {
            val scope = appProvider?.invoke()?.presenterScope ?: return
            flushScheduled = true
            scope.launch { flush() }
        }
    }

    /** A view left the screen. Safe to call from any thread. */
    internal fun removeDirty(view: MutableIntState) {
        appProvider?.invoke()?.presenterScope?.launch { dirtyViews.remove(view) }
    }

    internal fun safeCall(action: suspend () -> Unit) {
        val app = app
        app.presenterScope.launch {
            try {
                action()
            } catch (e: Exception) {
                app.alertUnexpectedError(LOG, "Unexpected error", e)
            } finally {
                flush()
            }
        }
    }

    /**
     * Paints the dirty views. Runs the application's commitComputedState() once, before taking them (what it changes
     * marks views dirty and joins this same cycle), then bumps each one's paint counter.
     */
    internal fun flush() {
        flushScheduled = false
        if (dirtyViews.isEmpty()) return

        try {
            appProvider?.invoke()?.commitComputedState()
        } catch (e: Exception) {
            LOG.error("commitComputedState error: ${e.message}", e)
        }

        val snapshot = dirtyViews.toList()
        dirtyViews.clear()

        for (view in snapshot) {
            view.intValue++
        }
    }
}
