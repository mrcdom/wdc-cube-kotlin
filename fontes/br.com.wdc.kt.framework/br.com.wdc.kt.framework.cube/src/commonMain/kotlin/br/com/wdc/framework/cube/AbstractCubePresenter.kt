package br.com.wdc.framework.cube

/** A presenter of a place: navigation creates it, steps it with [applyParameters] and releases it. */
open class AbstractCubePresenter<A : CubeApplication, S : Scope>(app: A, scope: S) : AbstractPresenter<A, S>(app, scope), CubePresenter {

    override suspend fun applyParameters(intent: CubeIntent, initialization: Boolean, deepest: Boolean): Boolean = true
}
