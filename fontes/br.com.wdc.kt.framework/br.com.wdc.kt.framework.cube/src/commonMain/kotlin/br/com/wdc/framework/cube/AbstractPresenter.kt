package br.com.wdc.framework.cube

import br.com.wdc.framework.commons.log.Log
import kotlin.concurrent.Volatile
import kotlinx.coroutines.CancellationException

/**
 * What every presenter has: the application, its scope (given when it is made) and the guarded actions. The presenter only makes
 * scopes: drawing them, and letting go of what drew them once they leave the screen, is up to the rendering
 * technology.
 *
 * The scope declares its events ([ScopeEvent]: `val onBuy = event(1)`), each with its event code and the values it reads
 * from the form data a remote view sends ([FormParam]). The presenter binds each once, in its constructor
 * (`scope.onBuy.bind { onBuy() }`, the member extensions below), and its guard runs the body. The guard catches whatever the body did not handle and hands it to [onActionFailure] (by default
 * [CubeApplication.alertUnexpectedError]); at the end, failing or not, the application republishes the address
 * ([CubeApplication.updateHistory]), since the action may have changed what the presenters publish. Expected failures
 * (an invalid item, an offline database) stay in the body, which turns them into messages of its own. The actions of
 * an application run one at a time ([CubeApplication.runAction]), even when one of them waits on I/O.
 * An event of a scope inside the presenter's (a segment, a row) is bound the same way: `row.onRemove.bind { … }`. A
 * released presenter unbinds what it bound, so a scope that outlives it takes the next presenter's.
 */
abstract class AbstractPresenter<A : CubeApplication, S : Scope>(
    override val app: A,
    /** The scope this presenter shows, given when it is made. */
    final override val scope: S,
) : PresenterBase {

    init {
        // the scope belongs to the presenter's application: while a navigation runs, its changes go to its journal
        scope.attachTo(app)
    }

    private val log by lazy { Log.getLogger(this::class.simpleName ?: "Presenter") }

    /**
     * Whether a navigation, or the application's [release][CubeApplication.release], let go of this presenter: an
     * answer that comes after it (a [Delivery], a dialog) is not applied.
     */
    @Volatile
    var isReleased: Boolean = false
        private set

    /** Marks the presenter released and unbinds the events it bound. */
    internal fun markReleased() {
        isReleased = true
        unbinders.forEach { it() }
        unbinders.clear()
    }

    /** How to unbind each event of its own scope this presenter bound, when it is released. */
    private val unbinders = mutableListOf<() -> Unit>()

    /**
     * Unbinds an event of the presenter's own scope when it is released: that scope may outlive it (the root's, which
     * the application keeps), and takes the bodies of the next presenter. A segment or a row is made by its presenter
     * and goes with it; its events stay bound, and the guard runs nothing once the presenter is released.
     */
    private fun ScopeEvent.unbindOnRelease(unbind: () -> Unit) {
        if (owner === scope) unbinders += unbind
    }

    /** Nothing to let go of by default; a presenter that listens to something stops listening here. */
    override fun release() {}

    // :: Actions

    protected fun action(fn: suspend () -> Unit): Action = Action { guard { fn() } }

    protected fun <T> actionOf(fn: suspend (T) -> Unit): ActionOf<T> = ActionOf { guard { fn(it) } }

    protected fun <T, U> actionOf2(fn: suspend (T, U) -> Unit): ActionOf2<T, U> =
        ActionOf2 { first, second -> guard { fn(first, second) } }

    protected fun <T, U, V> actionOf3(fn: suspend (T, U, V) -> Unit): ActionOf3<T, U, V> =
        ActionOf3 { first, second, third -> guard { fn(first, second, third) } }

    // :: The events of the scopes, bound to what they do

    /** Binds the event to [fn], guarded: `scope.onBuy.bind { onBuy() }`. Once; a released presenter unbinds it. */
    protected fun Event.bind(fn: suspend () -> Unit) {
        val body: suspend () -> Unit = { guard { fn() } }
        bindBody(body)
        unbindOnRelease { unbindBody(body) }
    }

    /** Binds the event to [fn], guarded: `scope.onOpenProduct.bind { onOpenProduct(it) }`. */
    protected fun <T> EventOf<T>.bind(fn: suspend (T) -> Unit) {
        val body: suspend (T) -> Unit = { guard { fn(it) } }
        bindBody(body)
        unbindOnRelease { unbindBody(body) }
    }

    /** Binds the event to [fn], guarded: `scope.onEnter.bind { userName, password -> onEnter(userName, password) }`. */
    protected fun <T, U> EventOf2<T, U>.bind(fn: suspend (T, U) -> Unit) {
        val body: suspend (T, U) -> Unit = { first, second -> guard { fn(first, second) } }
        bindBody(body)
        unbindOnRelease { unbindBody(body) }
    }

    /** Binds the event to [fn], guarded, as the two-value one. */
    protected fun <T, U, V> EventOf3<T, U, V>.bind(fn: suspend (T, U, V) -> Unit) {
        val body: suspend (T, U, V) -> Unit = { first, second, third -> guard { fn(first, second, third) } }
        bindBody(body)
        unbindOnRelease { unbindBody(body) }
    }

    /**
     * Binds the event to [fn] with no guard: it runs outside the turn of the actions and does not republish the
     * address. For what is no step of the user's (a remote view's keep-alive).
     */
    protected fun Event.bindUnguarded(fn: suspend () -> Unit) {
        bindBody(fn)
        unbindOnRelease { unbindBody(fn) }
    }

    /**
     * A call off the turn of the actions whose answer comes to this presenter ([Delivery]): [done] with the value,
     * [failed] with a failure (by default, the failure goes on as an action's would, to [onActionFailure]). Make it
     * once, in a field, and start it as often as the screen needs.
     */
    protected fun <T> delivery(
        failed: suspend (Exception) -> Unit = { throw it },
        done: suspend (T) -> Unit,
    ): Delivery<T> = Delivery(this, done, failed)

    /**
     * A failure the action did not handle: it goes to the application ([CubeApplication.alertUnexpectedError]), which
     * decides what the user sees of it — by default it is only logged.
     */
    protected open fun onActionFailure(caught: Exception) {
        app.alertUnexpectedError(log, "During an action of ${this::class.simpleName}", caught)
    }

    /**
     * Runs [block] as an action of the application, once it has its turn: nothing, if the presenter was released by then
     * (a click on a screen that is gone, or one that waited for the turn behind the navigation that left it).
     */
    internal suspend fun guard(block: suspend () -> Unit) = app.runAction {
        if (isReleased) {
            log.debug("An action of a released presenter: nothing runs")
            return@runAction
        }
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onActionFailure(e)
        } finally {
            app.updateHistory()
        }
    }
}
