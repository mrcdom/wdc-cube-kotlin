package br.com.wdc.store.presentation

import br.com.wdc.framework.api.ActionRunner
import br.com.wdc.framework.api.Api
import br.com.wdc.framework.api.ApiException
import br.com.wdc.framework.commons.locale.ClientLocale
import br.com.wdc.framework.commons.log.Log
import br.com.wdc.framework.cube.CubeApplication
import br.com.wdc.framework.cube.CubeTreePlace
import br.com.wdc.framework.cube.Dialogs
import br.com.wdc.store.api.session.SessionStructs.SignedIn
import br.com.wdc.store.presentation.i18n.ApiErrorMessages
import br.com.wdc.store.presentation.i18n.Message
import br.com.wdc.store.presentation.i18n.errorUnexpected
import br.com.wdc.store.presentation.i18n.errorUnexpectedWithCause
import br.com.wdc.store.presentation.presenter.RootKeys
import br.com.wdc.store.presentation.presenter.RootScope
import br.com.wdc.store.presentation.presenter.StoreSession
import br.com.wdc.store.presentation.presenter.hasApiError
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
import kotlinx.datetime.TimeZone

/**
 * The application of the WDC Store: it holds the whole structure up — the presenters alive, the navigation, the places
 * an address can name ([PLACES]) — and what every presenter shares: the API session, the signed-in user ([subject]),
 * the cart, the dialogs, and the page frame's state ([rootScope]). The root of the place tree is a presenter like the
 * others ([br.com.wdc.store.presentation.presenter.RootPresenter], at [RootKeys.PLACE]): it shows that frame, restores
 * the session on the first navigation, and takes part in every navigation before the first place. Each platform
 * extends the application with what it needs (session storage, history).
 */
abstract class StoreApplication : CubeApplication(PLACES) {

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

    /**
     * Tells the application that its client is this device, in the platform's [language] (a tag, `null` for none)
     * and the system's time zone: a local view calls it before its first navigation. The actions run in them
     * ([clientLocale], sent with each call).
     */
    suspend fun useDeviceLocale(language: String?) {
        setClientLocale(ClientLocale(language, TimeZone.currentSystemDefault().id))
    }

    /** The API session: the tokens every action that is not public carries ([StoreSession]). */
    val session = StoreSession { actions }.also { session ->
        // the renewal brings the roles the user has now: the screens offer what they allow, as a change of the state
        // only when it is the subject's: a session replaced meanwhile (another user's sign-in) does not touch it
        session.onRenewed = {
            runAction { subject?.takeIf { it.id == session.userId }?.roles = session.roles }
        }
    }

    var subject: Subject? = null

    var cart: CartManager? = null

    // :: The page frame

    /**
     * What the root view shows: the view of the first level, the unexpected-error alert and the dialog. The root
     * presenter ([br.com.wdc.store.presentation.presenter.RootPresenter]) presents it; the application keeps it, so a
     * view layer binds the root view before the first navigation, and the alert and the dialogs reach it even while no
     * navigation has been accepted yet. Each view layer draws it.
     */
    val rootScope = RootScope()

    /** The confirmations and alerts the presenters ask for, one at a time over the screen. */
    val dialogs = Dialogs<Message>(this) { rootScope.dialog = it }

    // :: API

    /**
     * Logs the failure with its stack trace and shows the user only what failed and the cause's message. A call
     * refused because the session was lost is not shown: the user is already on the way to the login
     * ([sessionLost]).
     */
    override fun alertUnexpectedError(logger: Log, message: String, e: Throwable) {
        if (e.hasApiError(Api.Error.SESSION_EXPIRED) && subject == null) {
            logger.info("{}: the session was lost", message)
            return
        }
        rootScope.errorMessage = unexpectedError(e)
        rootScope.errorSeq++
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

    /**
     * A load off the turn ([br.com.wdc.framework.cube.Delivery]) runs where the [host][clientHost] runs it (a remote
     * session's I/O threads: its actions block on the database there), or else on [presenterScope], like everything
     * else here.
     */
    override fun startOffTurn(call: suspend () -> Unit) {
        val host = clientHost
        if (host != null) {
            host.startOffTurn(call)
        } else {
            presenterScope.launch { call() }
        }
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
        private val LOG = Log.getLogger("StoreApplication")

        /** Where the sign-outs of released applications run: they outlive the application's own scope. */
        private val RELEASE_SIGN_OUTS = CoroutineScope(SupervisorJob() + Dispatchers.Default)


        /**
         * Every place an address can name, given to [CubeApplication], which resolves addresses among them. Listed
         * by hand: each keys class declares its own place, and a place is created when its keys are first used —
         * this list creates them all before the first navigation. An address that names no place goes to the root
         * ([RootKeys.PLACE]), which goes on to the restricted area.
         */
        val PLACES: List<CubeTreePlace> = listOf(
            RootKeys.PLACE,
            OpenKeys.PLACE,
            LoginKeys.PLACE,
            RestrictedKeys.PLACE,
            HomeKeys.PLACE,
            CartKeys.PLACE,
            ProductKeys.PLACE,
            ReceiptKeys.PLACE,
        )
    }

    // :: Session

    /**
     * The user signed in ([StoreSession.signIn], or a resume): keeps who it is, and the persistent token for the next
     * runs ([StorageKeys.AUTH_TOKEN]). After the release, it keeps nothing ([signOutLate]).
     */
    open fun startSession(signedIn: SignedIn) {
        if (released) return signOutLate(signedIn)
        subject = Subject().also {
            it.id = signedIn.user.id
            it.nickName = signedIn.user.name
            it.roles = signedIn.user.roles.toSet()
        }
        signedIn.persistentToken?.let { tokenStore.set(StorageKeys.AUTH_TOKEN, it) }
        // released meanwhile, on the host's thread, before this was kept: no one is left to keep it either
        if (released) {
            subject = null
            tokenStore.remove(StorageKeys.AUTH_TOKEN)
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
            session.signOut(tokenStore.get(StorageKeys.AUTH_TOKEN))
        } finally {
            forgetSubject()
        }
    }

    /**
     * The user signs out: the server ends the session and the persistent sign-in, and nothing of it stays here, not
     * even the saved cart.
     */
    suspend fun endSession() {
        session.signOut(tokenStore.get(StorageKeys.AUTH_TOKEN))
        subject = null
        tokenStore.remove(StorageKeys.AUTH_TOKEN)
        clientSessionStore().remove(StorageKeys.CART)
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
        val persistentToken = tokenStore.get(StorageKeys.AUTH_TOKEN)
        forgetSubject()
        launchNavigation {
            if (persistentToken != null) session.signOut(persistentToken)
            goToLoginExpired()
        }
    }

    /** Forgets who is signed in, the session and the persistent token; the saved cart stays. */
    private fun forgetSubject() {
        subject = null
        session.clear()
        tokenStore.remove(StorageKeys.AUTH_TOKEN)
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
        val token = tokenStore.get(StorageKeys.AUTH_TOKEN) ?: return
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
            tokenStore.remove(StorageKeys.AUTH_TOKEN)
            return
        }
        startSession(signedIn)
    }
}
