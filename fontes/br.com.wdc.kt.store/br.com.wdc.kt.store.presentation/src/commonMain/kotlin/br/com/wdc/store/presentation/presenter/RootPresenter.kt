package br.com.wdc.store.presentation.presenter

import br.com.wdc.framework.cube.AbstractCubePresenter
import br.com.wdc.framework.cube.CubeIntent
import br.com.wdc.framework.cube.ScopeSlot
import br.com.wdc.store.presentation.StoreApplication
import br.com.wdc.store.presentation.presenter.restricted.RestrictedKeys

/**
 * The presenter of the root of the place tree ([RootKeys.PLACE]): the page frame. It takes part in every navigation
 * before the first place: on the first one it restores the session; alone, it shows nothing and goes on to the
 * restricted area; otherwise it offers the first level the slot where its view shows. Its scope is the application's
 * [StoreApplication.rootScope], which a view layer binds before the first navigation.
 */
class RootPresenter(app: StoreApplication) : AbstractCubePresenter<StoreApplication, RootScope>(app, app.rootScope) {

    private val contentSlot = ScopeSlot { if (scope.content !== it) scope.content = it }

    override suspend fun applyParameters(intent: CubeIntent, initialization: Boolean, deepest: Boolean): Boolean {
        if (initialization) {
            app.resumeSession()
        }

        if (deepest) {
            // the root alone shows nothing: the restricted area decides (the home, or the login without a user)
            RestrictedKeys(app, intent).flip()
            return false
        }
        RootKeys(app, intent).withParentSlot(contentSlot)
        return true
    }
}
