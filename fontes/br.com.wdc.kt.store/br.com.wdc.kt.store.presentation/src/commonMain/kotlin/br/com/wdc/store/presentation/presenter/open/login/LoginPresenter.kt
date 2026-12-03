package br.com.wdc.store.presentation.presenter.open.login

import kotlinx.coroutines.withContext
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.CancellationException
import br.com.wdc.framework.commons.lang.CoerceUtils
import br.com.wdc.framework.commons.log.Log
import br.com.wdc.framework.cube.AbstractCubePresenter
import br.com.wdc.framework.cube.CubeIntent
import br.com.wdc.framework.cube.ScopeSlot
import br.com.wdc.framework.domain.exception.TooManyRequestsException
import br.com.wdc.store.domain.exception.OfflineException
import br.com.wdc.store.presentation.i18n.Message
import br.com.wdc.store.presentation.i18n.errorConnectionFailed
import br.com.wdc.store.presentation.i18n.errorDatabaseOffline
import br.com.wdc.store.presentation.i18n.errorSessionExpired
import br.com.wdc.store.presentation.i18n.errorTooManySignIns
import br.com.wdc.store.presentation.i18n.errorTooManySignInsSeconds
import br.com.wdc.store.presentation.i18n.errorUserOrPasswordNotRecognized
import br.com.wdc.store.presentation.presenter.RootPresenter
import br.com.wdc.store.presentation.presenter.open.login.calls.CredentialsCheck
import br.com.wdc.store.presentation.presenter.restricted.home.HomeKeys

class LoginPresenter(app: RootPresenter) : AbstractCubePresenter<RootPresenter>(app) {

    companion object {
        private val LOG = Log.getLogger("LoginPresenter")
    }

    // :: Public Instance Fields

    val scope = bind(LoginScope())

    // :: Internal Instance Fields

    private var ownerSlot: ScopeSlot? = null

    init {
        scope.onEnter = action(1) { onEnter() }
        scope.onSync(::sync)
    }

    // :: Cube API

    override suspend fun applyParameters(intent: CubeIntent, initialization: Boolean, deepest: Boolean): Boolean {
        // read on every call: a reused presenter goes where its parent puts it now, not where it was first put
        ownerSlot = LoginKeys(app, intent).parentSlot

        ownerSlot?.setScope(scope)

        if (LoginKeys(app, intent).sessionExpired) {
            alertSessionExpired()
        }

        return false
    }

    // :: Messages

    private fun alertUserOrPasswordNotRecognize() {
        scope.errorCode = 1
        scope.errorMessage = Message.errorUserOrPasswordNotRecognized()
    }

    private fun alertDatabaseIsOffline() {
        scope.errorCode = 4
        scope.errorMessage = Message.errorDatabaseOffline()
    }

    private fun alertTooManyAttempts(retryAfterSeconds: Long?) {
        scope.errorCode = 6
        scope.errorMessage = if (retryAfterSeconds != null) {
            Message.errorTooManySignInsSeconds(seconds = retryAfterSeconds)
        } else {
            Message.errorTooManySignIns()
        }
    }

    private fun alertSessionExpired() {
        scope.errorCode = 7
        scope.errorMessage = Message.errorSessionExpired()
    }

    /** The credentials were right, but the first screen could not open: the sign-in was undone, and the login says why. */
    private fun alertHomeFailed(caught: Throwable) {
        scope.errorCode = 8
        scope.errorMessage = app.unexpectedError(caught)
    }

    private fun alertConnectionError(caught: Throwable) {
        scope.errorCode = 5
        scope.errorMessage = Message.errorConnectionFailed()
    }

    // :: User Actions

    /**
     * What a remote view sends before firing enter (1): what the user typed, with the password ciphered with the
     * session's key.
     */
    private fun sync(formData: Map<String, Any?>) {
        if (formData.containsKey("userName")) {
            scope.userName = CoerceUtils.asString(formData["userName"])
        }
        if (formData.containsKey("password")) {
            scope.password = app.b64Decipher(CoerceUtils.asString(formData["password"]) ?: "")
        }
    }

    private suspend fun onEnter() {
        scope.loading = true
        scope.errorCode = 0
        scope.errorMessage = null

        val subject = try {
            CredentialsCheck(
                userName = scope.userName ?: "",
                password = scope.password ?: "",
            ).run()
        } catch (caught: Exception) {
            scope.loading = false
            when (caught) {
                is OfflineException -> alertDatabaseIsOffline()
                is TooManyRequestsException -> alertTooManyAttempts(caught.retryAfterSeconds)
                else -> {
                    LOG.error("onEnter", caught)
                    alertConnectionError(caught)
                }
            }
            return
        }

        if (subject == null || subject.id == null) {
            scope.loading = false
            app.subject = null
            alertUserOrPasswordNotRecognize()
            return
        }

        // The credentials are checked apart from the way to the home: the home may fail to open (the navigation is
        // then undone, and the login is back as it was), and then the sign-in is undone too, and the login says so.
        // The fields stay disabled (loading) until the home opened or the sign-in was undone.
        app.startSession(subject)
        try {
            HomeKeys(app).flip()
            scope.loading = false
        } catch (caught: Throwable) {
            // whatever stopped the home — an Error, a cancellation too —, nobody is left signed in on the login
            withContext(NonCancellable) {
                try {
                    app.undoSignIn()
                } catch (undoFailed: Exception) {
                    caught.addSuppressed(undoFailed)
                }
            }
            scope.loading = false
            if (caught !is Exception || caught is CancellationException) throw caught
            LOG.error("The home did not open after the sign-in", caught)
            alertHomeFailed(caught)
        }
    }
}
