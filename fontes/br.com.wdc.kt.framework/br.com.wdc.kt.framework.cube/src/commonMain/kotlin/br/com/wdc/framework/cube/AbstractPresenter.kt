package br.com.wdc.framework.cube

import br.com.wdc.framework.commons.log.Log
import kotlin.concurrent.Volatile
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.properties.PropertyDelegateProvider
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KMutableProperty0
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
 * ([CubeApplication.updateHistory]), since the action may have changed what the presenters publish; inside a navigation,
 * the navigation does when it ends. Expected failures
 * (an invalid item, an offline database) stay in the body, which turns them into messages of its own. The actions of
 * an application run one at a time ([CubeApplication.runAction]), even when one of them waits on I/O.
 * An event of a scope inside the presenter's (a segment, a row) is bound the same way: `row.onRemove.bind { … }`. A
 * released presenter unbinds what it bound, so a scope that outlives it takes the next presenter's.
 *
 * A presenter may make children ([ChildPresenter]): presenters with no place, each taking care of a piece of its
 * screen with state of its own. They are released with it, their own children first.
 */
@OptIn(ExperimentalAtomicApi::class)
abstract class AbstractPresenter<A : CubeApplication, S : Scope>(
    override val app: A,
    /** The scope this presenter shows, given when it is made. */
    final override val scope: S,
) : PresenterBase {

    init {
        // the scope belongs to the presenter's application: while a navigation runs, its changes go to its journal;
        // and to this presenter, under whose guard what the user types in it runs
        scope.attachTo(app, this)
    }

    private val log by lazy { Log.getLogger(this::class.simpleName ?: "Presenter") }

    /**
     * Whether a navigation, the application's [release][CubeApplication.release], or for a child its owner or the
     * undo of a failed navigation, let go of this presenter: an answer that comes after it (a [Delivery], a dialog) is
     * not applied.
     */
    @Volatile
    var isReleased: Boolean = false
        private set

    // :: Children

    /**
     * The children alive ([ChildPresenter]), in the order they were made: made with the first child and let go
     * with the last, so a presenter with none pays for no list, no lock and no copy. Read and changed holding [childLock].
     */
    @Volatile
    private var childList: MutableList<ChildPresenter<*, *, *>>? = null

    /**
     * Guards [isReleased] against [childList]: a child is taken by an owner not yet released, or refused. Each section
     * is a few assignments and calls out of nothing, so a spin is enough.
     */
    private val childLock = AtomicBoolean(false)

    private inline fun <T> withChildLock(block: () -> T): T {
        while (!childLock.compareAndSet(false, true)) {
            // another thread is in a section of a few assignments
        }
        try {
            return block()
        } finally {
            childLock.store(false)
        }
    }

    /** [child] was made under this presenter: it is released with it, unless let go first. */
    internal fun adopt(child: ChildPresenter<*, *, *>) {
        withChildLock {
            check(!isReleased) { "${this::class.simpleName} was released: it takes no child ${child::class.simpleName}" }
            (childList ?: ArrayList<ChildPresenter<*, *, *>>().also { childList = it }).add(child)
        }
    }

    /** The children alive, in the order they were made; empty for a presenter that never made one. */
    internal fun children(): List<ChildPresenter<*, *, *>> =
        if (childList == null) emptyList() else withChildLock { childList.orEmpty().toList() }

    private fun forget(child: ChildPresenter<*, *, *>) {
        withChildLock {
            val list = childList ?: return
            list.remove(child)
            // as before the first one: a failed navigation that made it leaves nothing behind
            if (list.isEmpty()) childList = null
        }
    }

    /**
     * Lets go of [child], one this presenter made and no longer shows (a tab the user left, a panel closed): it is
     * released with the children it made in turn, and nothing it bound runs again. Inside a navigation it is let go
     * once the navigation is accepted ([CubeApplication.afterCommit]), so a navigation that fails finds it as it was;
     * at once otherwise. A child is released without this call too, when this presenter is. It is not
     * `child.release()`, the hook a presenter overrides to free what it holds, which marks nothing released.
     *
     * @throws IllegalArgumentException for a child of another presenter
     */
    protected fun releaseChild(child: ChildPresenter<*, *, *>) {
        require(child.owner === this) { "${child::class.simpleName} is not a child of ${this::class.simpleName}" }
        app.afterCommit { child.leave() }
    }

    /**
     * This presenter leaves, whoever let it go (a navigation, the application's release, its owner, the undo of a
     * failed navigation): it is marked released and the events it bound are let go, its children leave, last made
     * first, then its own [release] runs, and the application is told ([Dialogs] takes away what it asked). Once
     * only; a failure of `release()` is logged, and the others still leave.
     */
    internal fun leave() {
        val wasReleased = withChildLock {
            val was = isReleased
            isReleased = true
            was
        }
        if (wasReleased) return
        unbinders.forEach { it() }
        unbinders.clear()
        if (this is ChildPresenter<*, *, *>) owner.forget(this)
        val leaving = children()
        for (child in leaving.asReversed()) child.leave()
        try {
            release()
        } catch (caught: Exception) {
            log.error("Releasing ${this::class.simpleName}: ${caught.message}")
        }
        app.presenterReleased(this)
    }

    /**
     * The derived state of this presenter's children, each with its own children first, then its own: an owner that
     * computes from what its children computed finds it done. A failure of one is logged, and the others still
     * compute.
     */
    internal fun commitComputedStateWithChildren() {
        if (childList != null) {
            for (child in children()) child.commitComputedStateWithChildren()
        }
        try {
            commitComputedState()
        } catch (caught: Exception) {
            log.error("commitComputedState of ${this::class.simpleName}: ${caught.message}")
        }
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

    // :: The presenter's own state

    /**
     * What this presenter keeps for itself and no view reads (the tabs it holds, the record as the server answered it,
     * who it tells of a change), in a property of its own, starting at [initial]:
     *
     * ```kotlin
     * private var row: CustomerRow? by state(null)
     * private var tabs: Map<Tab, TabPresenter> by state(emptyMap())
     * ```
     *
     * A navigation that fails takes it back, as it does a field of the scope, where a plain `var` would keep what the
     * navigation left. It is no part of the scope: it goes to no client, a change to it draws nothing, and it may hold
     * anything. Its name, the property's, is for the messages.
     */
    protected fun <T> state(initial: T): PropertyDelegateProvider<AbstractPresenter<*, *>, ReadWriteProperty<Any?, T>> =
        PropertyDelegateProvider { _, property -> scope.state(property.name, initial) }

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
     * What the presenter does when the user changes [property], a form field of this scope ([Scope.field],
     * [Scope.liveField]), once: `scope.onInput(scope::postalCode) { onPostalCode(it) }`. It runs guarded, as an
     * event's body, and only when the value changed. A field the presenter has nothing to do with needs none: it holds
     * what the user typed, for the presenter to read when it needs it (a save). A released presenter lets go of the
     * reactions it bound on its own scope, as of its events.
     *
     * @throws IllegalArgumentException if [property] is no form field of this scope
     * @throws IllegalStateException if one is bound already
     */
    protected fun <T> Scope.onInput(property: KMutableProperty0<T>, fn: suspend (T) -> Unit) {
        val body: suspend (T) -> Unit = { guard { fn(it) } }
        val unbind = bindInput(property, body)
        if (this === scope) unbinders += unbind
    }

    /**
     * The checks of the form this presenter's scope holds, run as one ([FormChecks]): made once, in a field, with each
     * field's checks. They run after each input of a checked field, guarded as the field's reaction; a released
     * presenter lets go of them.
     */
    protected fun formChecks(): FormChecks =
        FormChecks(scope, guard = { guard(it) }, onRelease = { unbinders += it })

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
            app.actionEnded()
        }
    }
}
