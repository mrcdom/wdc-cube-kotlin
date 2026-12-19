package br.com.wdc.store.presentation.presenter

import br.com.wdc.framework.cube.Scope
import br.com.wdc.framework.commons.log.Log
import br.com.wdc.framework.commons.serialization.JsonInputFactory
import br.com.wdc.framework.commons.serialization.JsonOutputFactory
import br.com.wdc.framework.commons.storage.SessionStorage
import br.com.wdc.framework.cube.CubeApplication
import br.com.wdc.framework.cube.CubeIntent
import br.com.wdc.framework.cube.CubeTreePlace
import br.com.wdc.framework.cube.PresenterBase
import br.com.wdc.framework.cube.ScopeSlot
import br.com.wdc.framework.domain.exception.UnauthenticatedException
import br.com.wdc.store.domain.security.AuthenticationService
import br.com.wdc.store.domain.security.SessionListener
import br.com.wdc.store.presentation.i18n.Message
import br.com.wdc.store.presentation.i18n.errorUnexpected
import br.com.wdc.store.presentation.i18n.errorUnexpectedWithCause
import br.com.wdc.store.presentation.presenter.open.OpenKeys
import br.com.wdc.framework.domain.action.ActionRunner
import br.com.wdc.store.presentation.presenter.open.login.LoginKeys
import br.com.wdc.store.presentation.presenter.open.login.structs.Subject
import br.com.wdc.store.presentation.presenter.restricted.RestrictedKeys
import br.com.wdc.store.presentation.presenter.restricted.cart.CartKeys
import br.com.wdc.store.presentation.presenter.restricted.cart.CartManager
import br.com.wdc.store.presentation.presenter.restricted.home.HomeKeys
import br.com.wdc.store.presentation.presenter.restricted.products.ProductKeys
import br.com.wdc.store.presentation.presenter.restricted.receipt.ReceiptKeys
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * The root presenter of the WDC Store: the root of its place tree ([RootKeys.PLACE] is [CubeTreePlace.ROOT]). It owns
 * the page frame — the slot where the first level shows its view, and the unexpected-error alert ([scope]) — restores
 * the session on its first navigation, and takes part in every navigation before the first place
 * ([applyParameters]); it is the presenter of the root view ([PresenterBase]), so the view layers paint it like any
 * other. It extends [CubeApplication] because the root presenter is what holds the whole structure up: the presenters
 * alive, the navigation, the places an address can name ([PLACES]). Each platform extends it with what it needs (session
 * storage, history).
 */
abstract class RootPresenter : CubeApplication(PLACES), PresenterBase {

    /**
     * Single-threaded coroutine scope for presenter actions.
     * limitedParallelism(1) guarantees serial execution per application instance,
     * while allowing different application instances to run in parallel.
     *
     * One coroutine that fails does not take the scope with it (after a plain job is cancelled by a failing child,
     * nothing launched in it runs any more: no click, no navigation): the failure nobody caught becomes the
     * unexpected-error alert.
     */
    val presenterScope = CoroutineScope(
        SupervisorJob() +
            Dispatchers.Default.limitedParallelism(1) +
            CoroutineExceptionHandler { _, failure ->
                alertUnexpectedError(
                    logger = LOG,
                    message = "Unexpected error",
                    e = failure,
                )
            },
    )

    val sessionStorage: SessionStorage by lazy { createSessionStorage() }

    /**
     * The server's actions ([br.com.wdc.store.domain.action.StoreActions]): the only way the presenters reach the
     * data. Inside the server it runs them there, for [subject] ([br.com.wdc.framework.domain.action.LocalActionRunner]);
     * in a client it sends them to the server, for the session's user
     * ([br.com.wdc.framework.domain.action.HttpActionRunner]). Each platform gives its own.
     */
    abstract val actions: ActionRunner

    var subject: Subject? = null

    var cart: CartManager? = null

    // :: The page frame

    /** What the root view shows: the view of the first level, and the unexpected-error alert. Each view layer draws it. */
    override val scope = RootScope()


    private val contentSlot = ScopeSlot { if (scope.content !== it) scope.content = it }

    override val app: CubeApplication get() = this

    /** Both the application (every presenter's) and the root presenter (none of its own) have one. */
    override fun commitComputedState() {
        super<CubeApplication>.commitComputedState()
    }

    // :: Getters and Setters

    fun getRootPlace(): CubeTreePlace = RootKeys.PLACE


    // :: API

    /**
     * Logs the failure with its stack trace and shows the user only what failed and the cause's message. A call
     * refused because the session was lost is not shown: the user is already on the way to the login
     * ([sessionListener]).
     */
    override fun alertUnexpectedError(logger: Log, message: String, e: Throwable) {
        if (e is UnauthenticatedException && subject == null) {
            logger.info("{}: the session was lost", message)
            return
        }
        scope.errorMessage = unexpectedError(e)
        scope.errorSeq++
        logger.error(errorText(message, e), e)
    }

    /** What the user sees for an unexpected error, in their language: that it happened, and the cause's message. */
    fun unexpectedError(e: Throwable): Message {
        val cause = e.message
        return if (cause.isNullOrBlank()) Message.errorUnexpected() else Message.errorUnexpectedWithCause(cause = cause)
    }

    /** The diagnostic text of an unexpected error, for the log: what failed, and the cause's message when there is one. */
    protected fun errorText(message: String, e: Throwable): String =
        if (e.message.isNullOrBlank()) message else "$message: ${e.message}"

    /**
     * Starts a navigation nobody clicked for — the first one, an address the browser changed, the way to the login
     * when the session is lost — in [presenterScope], as an action of the application: it waits for the one in
     * progress instead of navigating in the middle of it. Whatever it fails with, an [Error] too, becomes the
     * unexpected-error alert. Every entry point starts its navigations through here.
     */
    fun launchNavigation(navigate: suspend () -> Unit): Job = launchAction(navigate)

    /**
     * Runs [work] as an action of the application, from outside one — a timer, a listener —: one at a time with the
     * others, and so never in the middle of a navigation that runs as an action (the guarded actions,
     * [launchNavigation]), which a failure would undo along with what [work] changed.
     * A failure is shown as the unexpected-error alert.
     */
    fun launchAction(work: suspend () -> Unit): Job = presenterScope.launch {
        try {
            runAction(work)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            alertUnexpectedError(
                logger = LOG,
                message = "Launched action failed",
                e = e,
            )
        }
    }

    /**
     * The application's part in every navigation: on the first one, restores the session;
     * the root alone shows nothing, so it goes on to the restricted area, with the intent in transit; otherwise, offers the slot
     * of the first level.
     */
    override suspend fun applyParameters(intent: CubeIntent, initialization: Boolean, deepest: Boolean): Boolean {
        if (initialization) {
            restoreSubjectFromSession()
        }

        if (deepest) {
            // the root alone shows nothing: the restricted area decides (the home, or the login without a user)
            RestrictedKeys(this, intent).flip()
            return false
        }
        RootKeys(this, intent).parentSlot = contentSlot
        return true
    }


    companion object {
        private val LOG = Log.getLogger("RootPresenter")

        /** Where [sessionStorage] keeps the signed-in user. */
        const val SUBJECT_KEY = "subject"

        /** Where [sessionStorage] keeps the session's tokens ([AuthenticationService.writeAuthState]). */
        const val AUTH_STATE_KEY = "authState"

        /**
         * Every place an address can name, given to [CubeApplication], which resolves addresses among them. Listed
         * by hand: each keys class declares its own place, and a place is created when its keys are first used —
         * this list creates them all before the first navigation. The root (the application itself) is not in it:
         * an address that names no place goes to the root, which goes on to the home.
         */
        val PLACES: List<CubeTreePlace> = listOf(
            OpenKeys.PLACE,
            LoginKeys.PLACE,
            RestrictedKeys.PLACE,
            HomeKeys.PLACE,
            CartKeys.PLACE,
            ProductKeys.PLACE,
            ReceiptKeys.PLACE,
        )
    }

    protected abstract fun createSessionStorage(): SessionStorage

    /**
     * Deciphers what a remote view sent ciphered with the session's key (the password typed at the login). Only the
     * remote host has that key: in an app whose views run in the same process, nothing comes ciphered, and nothing
     * calls this.
     */
    open fun b64Decipher(b64Text: String): String =
        throw UnsupportedOperationException("Only a remote view sends ciphered values")

    // :: Session

    /**
     * The user signed in: keeps who it is and the session's tokens, here and between runs ([sessionStorage]), and
     * listens to the session from now on.
     */
    open fun startSession(subject: Subject) {
        this.subject = subject
        val out = JsonOutputFactory.createStringOutput()
        subject.writeExternal(out.output)
        sessionStorage.set(SUBJECT_KEY, out.resultString())
        saveAuthState()
        AuthenticationService.BEAN.getOrNull()?.setSessionListener(sessionListener)
    }

    /**
     * Undoes a sign-in whose first screen could not open: the server revokes the session, and the user is forgotten
     * here and between runs. The saved cart stays, for the same user to find after signing in.
     */
    suspend fun undoSignIn() {
        try {
            AuthenticationService.BEAN.getOrNull()?.signOut()
        } finally {
            forgetSubject()
        }
    }

    /** The user signs out: the server revokes the session, and nothing of it stays here, not even the saved cart. */
    suspend fun endSession() {
        AuthenticationService.BEAN.getOrNull()?.signOut()
        subject = null
        sessionStorage.clear()
    }

    /**
     * The session's tokens change when the client renews it, and the old refresh token stops working: the ones kept
     * between runs are replaced each time. When the server will not renew the session, the user is forgotten and
     * goes to the login, with a word on why; the saved cart stays, for the same user to find after signing in.
     */
    private val sessionListener = object : SessionListener {

        override fun sessionRenewed() {
            if (subject != null) saveAuthState()
        }

        override fun sessionLost() {
            if (subject == null) return
            LOG.info("The session of user {} was lost", subject?.id)
            forgetSubject()
            // after the call that found it out: that one fails, and this navigation waits for it
            launchNavigation { goToLoginExpired() }
        }
    }

    /**
     * The user's session ended without the user asking: the user is forgotten and goes to the login, with a word on
     * why. Nothing happens without a user. A client app does the same from its [sessionListener]; where the presenters
     * run on the server (a remote view), the host asks for it when the user's sessions are ended. It navigates: call
     * it as an action of the application ([launchNavigation]), never in the middle of another.
     */
    suspend fun expireSession() {
        if (subject == null) return
        LOG.info("The session of user {} expired", subject?.id)
        forgetSubject()
        goToLoginExpired()
    }

    /** Forgets who is signed in and the session's tokens; the saved cart stays. */
    private fun forgetSubject() {
        subject = null
        sessionStorage.remove(SUBJECT_KEY)
        sessionStorage.remove(AUTH_STATE_KEY)
    }

    private suspend fun goToLoginExpired() {
        LoginKeys(this).apply { sessionExpired = true }.flip()
    }

    private fun saveAuthState() {
        val authService = AuthenticationService.BEAN.getOrNull() ?: return
        val out = JsonOutputFactory.createStringOutput()
        authService.writeAuthState(out.output)
        sessionStorage.set(AUTH_STATE_KEY, out.resultString())
    }

    private fun restoreSubjectFromSession() {
        if (subject != null) return

        val json = sessionStorage.getString(SUBJECT_KEY) ?: return
        try {
            val inp = JsonInputFactory.createStringInput(json).input
            val stored = Subject()
            stored.readExternal(inp)
            if (stored.id != null) {
                subject = stored
            }
        } catch (e: Exception) {
            LOG.error("restoreSubjectFromSession", e)
            sessionStorage.remove(SUBJECT_KEY)
        }

        restoreAuthStateFromSession()
        if (subject != null) {
            AuthenticationService.BEAN.getOrNull()?.setSessionListener(sessionListener)
        }
    }

    private fun restoreAuthStateFromSession() {
        val json = sessionStorage.getString(AUTH_STATE_KEY) ?: return
        try {
            val authService = AuthenticationService.BEAN.getOrNull() ?: return
            val inp = JsonInputFactory.createStringInput(json).input
            authService.readAuthState(inp)
        } catch (e: Exception) {
            LOG.error("restoreAuthStateFromSession", e)
            sessionStorage.remove(AUTH_STATE_KEY)
        }
    }
}
