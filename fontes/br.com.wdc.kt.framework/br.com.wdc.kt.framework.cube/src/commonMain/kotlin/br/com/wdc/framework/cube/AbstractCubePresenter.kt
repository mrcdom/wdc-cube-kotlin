package br.com.wdc.framework.cube

/** A presenter of a place: navigation creates it, steps it with [applyParameters] and releases it. */
open class AbstractCubePresenter<A : CubeApplication, S : Scope>(app: A, scope: S) : AbstractPresenter<A, S>(app, scope), CubePresenter {

    override suspend fun applyParameters(intent: CubeIntent, initialization: Boolean, deepest: Boolean): Boolean = true

    /**
     * A call off the turn of the actions whose answer comes to this presenter ([Delivery]): [done] with the value,
     * [failed] with a failure (by default, the failure goes on as an action's would, to [onActionFailure]). Make it
     * once, in a field, and start it as often as the screen needs.
     */
    protected fun <T> delivery(
        failed: suspend (Exception) -> Unit = { throw it },
        done: suspend (T) -> Unit,
    ): Delivery<T> = Delivery(this, done, failed)
}
