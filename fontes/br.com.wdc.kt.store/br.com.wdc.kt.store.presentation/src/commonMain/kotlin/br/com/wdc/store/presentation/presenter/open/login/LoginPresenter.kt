package br.com.wdc.store.presentation.presenter.open.login

import br.com.wdc.framework.api.Api
import br.com.wdc.framework.api.ApiException
import br.com.wdc.framework.api.session.SessionStructs
import br.com.wdc.framework.commons.log.Log
import br.com.wdc.framework.cube.AbstractCubePresenter
import br.com.wdc.framework.cube.CubeIntent
import br.com.wdc.framework.cube.ScopeError
import br.com.wdc.store.presentation.StoreApplication
import br.com.wdc.store.presentation.i18n.Message
import br.com.wdc.store.presentation.i18n.errorConnection
import br.com.wdc.store.presentation.i18n.errorDatabaseOffline
import br.com.wdc.store.presentation.i18n.errorSigninSessionEnded
import br.com.wdc.store.presentation.i18n.errorSigninTooMany
import br.com.wdc.store.presentation.i18n.errorSigninTooManySeconds
import br.com.wdc.store.presentation.i18n.errorSigninUnrecognized
import br.com.wdc.store.presentation.presenter.restricted.home.HomeKeys
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

class LoginPresenter(app: StoreApplication) : AbstractCubePresenter<StoreApplication, LoginScope>(app, LoginScope()) {

    companion object {
        private val LOG = Log.getLogger("LoginPresenter")
    }

    // :: Public Instance Fields


    // :: Internal Instance Fields

    init {
        scope.onEnter.bind { userName, password -> onEnter(userName, password) }
    }

    // :: Cube API

    override suspend fun applyParameters(intent: CubeIntent, initialization: Boolean, deepest: Boolean): Boolean {
        // read on every call: a reused presenter goes where its parent puts it now, not where it was first put
        val keys = LoginKeys(app, intent)
        keys.showInParent(scope)

        if (keys.sessionExpired) {
            alertSessionExpired()
        }

        return true
    }

    // :: Messages
    // The codes: 1 unrecognized, 4 database offline, 5 connection, 7 too many, 8 the Home failed,
    // 9 session ended. 6 (access denied) is not used: the sign-in declares no `api.FORBIDDEN`.

    private fun alertUserOrPasswordNotRecognize() {
        scope.error = ScopeError(1, Message.errorSigninUnrecognized())
    }

    private fun alertDatabaseIsOffline() {
        scope.error = ScopeError(4, Message.errorDatabaseOffline())
    }

    private fun alertTooManyAttempts(retryAfterSeconds: Long?) {
        val message = if (retryAfterSeconds != null) {
            Message.errorSigninTooManySeconds(seconds = retryAfterSeconds)
        } else {
            Message.errorSigninTooMany()
        }
        scope.error = ScopeError(7, message)
    }

    private fun alertSessionExpired() {
        scope.error = ScopeError(9, Message.errorSigninSessionEnded())
    }

    /** The credentials were right, but the first screen could not open: the sign-in was undone, and the login says why. */
    private fun alertHomeFailed(caught: Throwable) {
        scope.error = ScopeError(8, app.unexpectedError(caught))
    }

    private fun alertConnectionError(caught: Throwable) {
        scope.error = ScopeError(5, Message.errorConnection())
    }

    // :: User Actions

    private suspend fun onEnter(userName: String?, password: String) {
        scope.userName = userName
        if (userName.isNullOrBlank()) {
            // nobody is named so: refused here as a user not recognized, without asking the server
            app.subject = null
            alertUserOrPasswordNotRecognize()
            return
        }
        scope.loading = true
        scope.error = null

        val signedIn = try {
            app.session.signIn(userName, password)
        } catch (caught: CancellationException) {
            scope.loading = false
            throw caught
        } catch (caught: Error) {
            // a broken machine is not the login's to explain, but the fields are not left disabled behind it
            scope.loading = false
            throw caught
        } catch (caught: Exception) {
            scope.loading = false
            app.subject = null
            // the application ended while the sign-in was on its way: the session ended with it, and no one is told
            if (app.session.isClosed) return
            when ((caught as? ApiException)?.error) {
                SessionStructs.Error.INVALID_CREDENTIALS -> alertUserOrPasswordNotRecognize()
                Api.Error.UNAVAILABLE -> alertDatabaseIsOffline()
                // the seconds to wait come with the refusal
                Api.Error.TOO_MANY_REQUESTS -> alertTooManyAttempts((caught as ApiException).params["seconds"]?.toLongOrNull())
                else -> {
                    LOG.error("onEnter", caught)
                    alertConnectionError(caught)
                }
            }
            return
        }

        // The credentials are checked apart from the way to the home: the home may fail to open (the navigation is
        // then undone, and the login is back as it was), and then the sign-in is undone too, and the login says so.
        // The fields stay disabled (loading) until the home opened or the sign-in was undone. The start of the session
        // is inside: what the application reads for its user there may fail too, and the sign-in is undone the same way.
        try {
            app.startSession(signedIn.user, signedIn.persistentToken)
            HomeKeys(app).flip()
            scope.loading = false
        } catch (caught: Throwable) {
            // whatever stopped the home — an Error, a cancellation too —, nobody is left signed in on the login
            withContext(NonCancellable) {
                try {
                    app.undoSignIn()
                } catch (undoFailed: Exception) {
                    if (undoFailed !== caught) caught.addSuppressed(undoFailed)
                }
            }
            scope.loading = false
            if (caught !is Exception || caught is CancellationException) throw caught
            LOG.error("The home did not open after the sign-in", caught)
            alertHomeFailed(caught)
        }
    }
}
