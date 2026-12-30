package br.com.wdc.store.presentation.presenter

import br.com.wdc.framework.api.Api
import br.com.wdc.framework.api.ApiException
import br.com.wdc.framework.api.session.SessionQuery
import br.com.wdc.framework.commons.log.Log
import br.com.wdc.framework.cube.AbstractCubePresenter
import br.com.wdc.framework.cube.CubeIntent
import br.com.wdc.framework.cube.ScopeSlot
import br.com.wdc.store.presentation.StoreApplication
import br.com.wdc.store.presentation.presenter.restricted.RestrictedKeys
import kotlinx.coroutines.CancellationException

/**
 * The presenter of the root of the place tree ([RootKeys.PLACE]): the page frame. It takes part in every navigation
 * before the first place: on the first one it restores the session; alone, it shows nothing and goes on to the
 * restricted area; otherwise it offers the first level the slot where its view shows. Its scope is the application's
 * [StoreApplication.rootScope], which a view layer binds before the first navigation.
 */
class RootPresenter(app: StoreApplication) : AbstractCubePresenter<StoreApplication, RootScope>(app, app.rootScope) {

    companion object {
        private val LOG = Log.getLogger("RootPresenter")
    }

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

    // :: The user changed

    /**
     * Signs the user out unless their session still stands, as the same user: for when the user's sessions were ended
     * — the password, the roles or the login changed, or the user was deleted — or such a notice may have been missed.
     * The session is asked for ([SessionQuery]); one the server ended takes the user to the login, as any action
     * refused for it does ([StoreApplication.actions]). A server that cannot answer leaves the user signed in: the
     * next action tells.
     */
    suspend fun signOutIfChanged() {
        val signedIn = app.subject ?: return
        try {
            val now = app.actions.run(SessionQuery()).user
            // the session stands, but for another user: this one's is gone all the same
            if (now.id != signedIn.id) app.runAction { app.sessionLost() }
        } catch (refused: ApiException) {
            // the session ended: already forgotten, on the way to the login
            if (refused.error != Api.Error.SESSION_EXPIRED) LOG.warn("The signed-in user could not be checked: {}", refused.message)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            LOG.warn("The signed-in user could not be checked: {}", e.message)
        }
    }
}
