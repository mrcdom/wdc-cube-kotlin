package br.com.wdc.framework.cube

import br.com.wdc.framework.commons.log.Log
import kotlinx.coroutines.CancellationException
import kotlin.concurrent.Volatile

/**
 * What every presenter has: the application, its scope (given when it is made) and the guarded actions. The presenter only makes
 * scopes: drawing them, and letting go of what drew them once they leave the screen, is up to the rendering
 * technology.
 *
 * An action is bound once, in the constructor, into a field of the scope (`scope.onBuy = action { onBuy() }`). The
 * guard catches whatever the body did not handle and hands it to [onActionFailure] (by default
 * [CubeApplication.alertUnexpectedError]); at the end, failing or not, the application republishes the address
 * ([CubeApplication.updateHistory]), since the action may have changed what the presenters publish. Expected failures
 * (an invalid item, an offline database) stay in the body, which turns them into messages of its own. The actions of
 * an application run one at a time ([CubeApplication.runAction]), even when one of them waits on I/O.
 *
 * An action a remote view fires is bound with its **event code**, and with how to read its values from the form data
 * ([FormParam]): `actionOf(2, FormParam.long("p.productId")) { onRemoveProduct(it) }`. The code goes to the presenter's scope,
 * or to [Scope] `target` (a scope inside it), which dispatches it ([Scope.dispatch]).
 */
abstract class AbstractPresenter<A : CubeApplication, S : Scope>(
    override val app: A,
    /** The scope this presenter shows, given when it is made: the actions bound with an event code go to it. */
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

    /** Marks the presenter released and unbinds the event codes it bound ([bindEvent]). */
    internal fun markReleased() {
        isReleased = true
        boundEvents.forEach { (target, code, handler) -> target.unbindEvent(code, handler) }
        boundEvents.clear()
    }

    /** The event codes this presenter bound, each with its scope and handler, to unbind them when it is released. */
    private val boundEvents = mutableListOf<Triple<Scope, Int, suspend (Map<String, Any?>) -> Unit>>()

    private fun bindEvent(target: Scope, eventCode: Int, handler: suspend (Map<String, Any?>) -> Unit) {
        target.onEvent(eventCode, handler)
        boundEvents += Triple(target, eventCode, handler)
    }

    /** Nothing to let go of by default; a presenter that listens to something stops listening here. */
    override fun release() {}

    // :: Actions

    protected fun action(fn: suspend () -> Unit): Action = Action { guard { fn() } }

    protected fun <T> actionOf(fn: suspend (T) -> Unit): ActionOf<T> = ActionOf { guard { fn(it) } }

    protected fun <T, U> actionOf2(fn: suspend (T, U) -> Unit): ActionOf2<T, U> =
        ActionOf2 { first, second -> guard { fn(first, second) } }

    // :: Actions a remote view fires, by event code

    protected fun action(eventCode: Int, target: Scope = scope, fn: suspend () -> Unit): Action =
        action(fn).also { action -> bindEvent(target, eventCode) { action() } }

    protected fun <T> actionOf(eventCode: Int, param: FormParam<T>, target: Scope = scope, fn: suspend (T) -> Unit): ActionOf<T> =
        actionOf(fn).also { action -> bindEvent(target, eventCode) { action(param.read(it)) } }

    protected fun <T, U> actionOf2(
        eventCode: Int,
        first: FormParam<T>,
        second: FormParam<U>,
        target: Scope = scope,
        fn: suspend (T, U) -> Unit,
    ): ActionOf2<T, U> =
        actionOf2(fn).also { action -> bindEvent(target, eventCode) { action(first.read(it), second.read(it)) } }

    /**
     * Handles an event code of a remote view by hand, for an action whose values the form data can't give (they
     * arrive by [Scope.sync] first): `onEvent(1) { onSubmit() }`.
     */
    protected fun onEvent(eventCode: Int, target: Scope = scope, handler: suspend (Map<String, Any?>) -> Unit) {
        bindEvent(target, eventCode, handler)
    }

    /**
     * A failure the action did not handle: it goes to the application ([CubeApplication.alertUnexpectedError]), which
     * decides what the user sees of it — by default it is only logged.
     */
    protected open fun onActionFailure(caught: Exception) {
        app.alertUnexpectedError(log, "Unexpected error", caught)
    }

    internal suspend fun guard(block: suspend () -> Unit) = app.runAction {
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
