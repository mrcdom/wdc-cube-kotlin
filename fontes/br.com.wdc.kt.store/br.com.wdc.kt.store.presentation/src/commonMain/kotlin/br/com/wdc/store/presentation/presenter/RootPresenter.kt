package br.com.wdc.store.presentation.presenter

import br.com.wdc.framework.api.ActionRunner
import br.com.wdc.framework.api.ApiException
import br.com.wdc.framework.commons.log.Log
import br.com.wdc.framework.cube.CubeApplication
import br.com.wdc.framework.cube.CubeIntent
import br.com.wdc.framework.cube.CubeTreePlace
import br.com.wdc.framework.cube.Dialogs
import br.com.wdc.framework.cube.PresenterBase
import br.com.wdc.framework.cube.Scope
import br.com.wdc.framework.cube.ScopeSlot
import br.com.wdc.framework.domain.exception.UnauthenticatedException
import br.com.wdc.store.api.session.SessionStructs.SignedIn
import br.com.wdc.store.presentation.i18n.ApiErrorMessages
import br.com.wdc.store.presentation.i18n.Message
import br.com.wdc.store.presentation.i18n.errorUnexpected
import br.com.wdc.store.presentation.i18n.errorUnexpectedWithCause
import br.com.wdc.store.presentation.presenter.open.OpenKeys
import br.com.wdc.store.presentation.presenter.open.login.LoginKeys
import br.com.wdc.store.presentation.presenter.open.login.structs.Subject
import br.com.wdc.store.presentation.presenter.restricted.RestrictedKeys
import br.com.wdc.store.presentation.presenter.restricted.cart.CartKeys
import br.com.wdc.store.presentation.presenter.restricted.cart.CartManager
import br.com.wdc.store.presentation.presenter.restricted.home.HomeKeys
import br.com.wdc.store.presentation.presenter.restricted.home.HomePresenter
import br.com.wdc.store.presentation.presenter.restricted.products.ProductKeys
import br.com.wdc.store.presentation.presenter.restricted.receipt.ReceiptKeys
import kotlin.concurrent.Volatile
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

    /** Where the persistent token of the last sign-in is kept: ciphered at rest, across runs. */
    private val tokenStore get() = clientPersistentStore().secure()

    /**
     * The server's actions ([br.com.wdc.store.api.StoreApi]): the only way the presenters reach the
     * data, for the user [session]'s access token names. Inside the server it runs them there (`LocalActionRunner`,
     * in `framework-api-server`); in a client it sends them to the server ([br.com.wdc.framework.api.HttpActionRunner]).
     * Each platform gives its own, over [session]: the runner sends its access token and renews it once when it is
     * refused as expired.
     */
    abstract val actions: ActionRunner

    /** The API session: the tokens every action that is not public carries ([StoreSession]). */
    val session = StoreSession { actions }.also { session ->
        // the renewal brings the roles the user has now: the screens offer what they allow, as a change of the state
        session.onRenewed = { runAction { subject?.roles = session.roles } }
    }

    var subject: Subject? = null

    var cart: CartManager? = null

    // :: The page frame

    /** What the root view shows: the view of the first level, and the unexpected-error alert. Each view layer draws it. */
    override val scope = RootScope()

    /** The confirmations and alerts the presenters ask for, one at a time over the screen. */
    val dialogs = Dialogs<Message>(this) { scope.dialog = it }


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
     * ([sessionLost]).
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

    /**
     * What the user sees for an unexpected error, in their language: an action's failure by the text of its code
     * ([ApiErrorMessages]); any other, that it happened and the cause's message.
     */
    fun unexpectedError(e: Throwable): Message {
        generateSequence(e) { it.cause }.filterIsInstance<ApiException>().firstOrNull()?.let { return ApiErrorMessages.of(it) }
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

    /** A load off the turn ([br.com.wdc.framework.cube.Delivery]) runs on [presenterScope], like everything else here. */
    override fun startOffTurn(call: suspend () -> Unit) {
        presenterScope.launch { call() }
    }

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
            resumeSession()
        }

        if (deepest) {
            // the root alone shows nothing: the restricted area decides (the home, or the login without a user)
            RestrictedKeys(this, intent).flip()
            return false
        }
        RootKeys(this, intent).parentSlot = contentSlot
        return true
    }


    /**
     * The sign-out a [release] started, to wait for before the process ends (the desktop waits for it when its window
     * closes); `null` while the application lives, or if it was released with no session.
     */
    var releaseSignOut: Job? = null
        private set

    /**
     * Whether [release] ran, on the host's thread. A session that opens after it (a sign-in under way) is signed out as
     * it opens, with the persistent sign-in a new sign-in made ([signOutLate]). Otherwise, what the application still
     * does on its way out touches neither the persistent sign-in nor what the client keeps.
     */
    @Volatile
    private var released = false

    /**
     * The application is gone for good: its session ends on the server too, instead of staying good until it expires.
     * The persistent sign-in stays: it is kept on the client, which opens a new session with it on the next run. The
     * sign-out starts here, off this application's actions, which end with it ([releaseSignOutScope]), and the
     * presenters are released at once; a host that ends the process waits for it ([releaseSignOut]). Once: a second
     * call only releases what is left.
     */
    override fun release() {
        if (!released) {
            released = true
            signOutReleased()
        }
        super.release()
    }

    /**
     * Where the sign-out of a released application runs: a scope of its own, since it outlives the application's.
     * A host whose actions run here, on blocking calls (the remote view's), gives one made for them.
     */
    protected open fun releaseSignOutScope(): CoroutineScope = RELEASE_SIGN_OUTS

    private fun signOutReleased() {
        if (session.isOpen) releaseSignOut = releaseSignOutScope().launch { session.signOut() }
    }

    companion object {
        private val LOG = Log.getLogger("RootPresenter")

        /** Where the sign-outs of released applications run: they outlive the application's own scope. */
        private val RELEASE_SIGN_OUTS = CoroutineScope(SupervisorJob() + Dispatchers.Default)

        /**
         * The key of the persistent token of the last sign-in, in the persistent store's secure view
         * ([clientPersistentStore]): it opens a new session on the next run ([StoreSession.resume]). Nothing else of
         * the session is kept: its tokens live as long as the app.
         */
        const val AUTH_TOKEN_KEY = "auth.token"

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

    /**
     * Deciphers what a remote view sent ciphered with the session's key (the password typed at the login). Only the
     * remote host has that key: in an app whose views run in the same process, nothing comes ciphered, and nothing
     * calls this.
     */
    open fun b64Decipher(b64Text: String): String =
        throw UnsupportedOperationException("Only a remote view sends ciphered values")

    // :: Session

    /**
     * The user signed in ([StoreSession.signIn], or a resume): keeps who it is, and the persistent token for the next
     * runs ([AUTH_TOKEN_KEY]). After the release, it keeps nothing ([signOutLate]).
     */
    open fun startSession(signedIn: SignedIn) {
        if (released) return signOutLate(signedIn)
        subject = Subject().also {
            it.id = signedIn.user.id
            it.nickName = signedIn.user.name
            it.roles = signedIn.user.roles.toSet()
        }
        signedIn.persistentToken?.let { tokenStore.set(AUTH_TOKEN_KEY, it) }
        // released meanwhile, on the host's thread, before this was kept: no one is left to keep it either
        if (released) {
            subject = null
            tokenStore.remove(AUTH_TOKEN_KEY)
            signOutLate(signedIn)
        }
    }

    /**
     * A session that opened after the application was released: nothing will use it, and no client is left to keep
     * the persistent sign-in it made, so both end. Only a new sign-in makes one; a resume makes none, and the client
     * keeps the token it resumed with.
     */
    private fun signOutLate(signedIn: SignedIn) {
        val madeNow = signedIn.persistentToken
        releaseSignOut = releaseSignOutScope().launch { session.signOut(madeNow) }
    }

    /**
     * Undoes a sign-in whose first screen could not open: the server ends the session, and the user is forgotten
     * here and between runs. The saved cart stays, for the same user to find after signing in.
     */
    suspend fun undoSignIn() {
        // released meanwhile: only its session ends, and the persistent sign-in stays, for the next run
        if (released) return session.signOut()
        try {
            session.signOut(tokenStore.get(AUTH_TOKEN_KEY))
        } finally {
            forgetSubject()
        }
    }

    /**
     * The user signs out: the server ends the session and the persistent sign-in, and nothing of it stays here, not
     * even the saved cart.
     */
    suspend fun endSession() {
        session.signOut(tokenStore.get(AUTH_TOKEN_KEY))
        subject = null
        tokenStore.remove(AUTH_TOKEN_KEY)
        clientSessionStore().remove(HomePresenter.CART_KEY)
    }

    /**
     * The server would not renew the session an action was refused with ([StoreSession.renew]): the user is
     * forgotten and goes to the login, with a word on why, after the action that found it out; the saved cart stays,
     * for the same user to find after signing in. Nothing happens without a user.
     */
    internal fun sessionLost() {
        // released meanwhile: the session is gone already, and the persistent sign-in stays, for the next run
        if (subject == null || released) return
        LOG.info("The session of user {} was lost", subject?.id)
        // the persistent sign-in goes with it on the server too: forgotten here, it must not stay good there
        val persistentToken = tokenStore.get(AUTH_TOKEN_KEY)
        forgetSubject()
        launchNavigation {
            if (persistentToken != null) session.signOut(persistentToken)
            goToLoginExpired()
        }
    }

    /**
     * The user's session ended without the user asking: the user is forgotten and goes to the login, with a word on
     * why. Nothing happens without a user. Where the presenters run on the server (a remote view), the host asks for
     * it when the user's sessions are ended. It navigates: call it as an action of the application
     * ([launchNavigation]), never in the middle of another.
     */
    suspend fun expireSession() {
        if (subject == null || released) return
        LOG.info("The session of user {} expired", subject?.id)
        session.signOut(tokenStore.get(AUTH_TOKEN_KEY))
        forgetSubject()
        goToLoginExpired()
    }

    /** Forgets who is signed in, the session and the persistent token; the saved cart stays. */
    private fun forgetSubject() {
        subject = null
        session.clear()
        tokenStore.remove(AUTH_TOKEN_KEY)
    }

    private suspend fun goToLoginExpired() {
        LoginKeys(this).apply { sessionExpired = true }.flip()
    }

    /** Whether the persistent token was tried already: once per run. */
    private var resumeTried = false

    /**
     * Signs in again with the persistent token of the last sign-in, if one is kept: a new session, for the user as
     * they are now. A token the server no longer takes is forgotten; a server that cannot be reached keeps it, for
     * the next run, and the app starts without a user. Once per run: the first navigation does it, and an entry point
     * that needs the session before (the web clients, for the key that signs their addresses) calls it first.
     */
    suspend fun resumeSession() {
        if (resumeTried || subject != null) return
        resumeTried = true
        val token = tokenStore.get(AUTH_TOKEN_KEY) ?: return
        val signedIn = try {
            session.resume(token)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            LOG.warn("The session could not be resumed: {}", e.message)
            return
        }
        if (signedIn == null) {
            LOG.info("The persistent token is no longer good")
            tokenStore.remove(AUTH_TOKEN_KEY)
            return
        }
        startSession(signedIn)
    }
}
