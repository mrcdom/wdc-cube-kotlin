package br.com.wdc.store.presentation

import br.com.wdc.framework.api.ApiException
import br.com.wdc.framework.commons.locale.ClientLocale
import br.com.wdc.framework.commons.log.Log
import br.com.wdc.framework.cube.CubeApplication
import br.com.wdc.framework.cube.CubePresenter
import br.com.wdc.framework.cube.session.SessionApplication
import br.com.wdc.framework.cube.CubePlace
import br.com.wdc.framework.cube.Dialogs
import br.com.wdc.framework.api.session.SessionStructs.SessionUser
import br.com.wdc.store.api.session.IntentKeyQuery
import br.com.wdc.store.presentation.i18n.ApiErrorMessages
import br.com.wdc.store.presentation.i18n.Message
import br.com.wdc.store.presentation.i18n.errorUnexpected
import br.com.wdc.store.presentation.i18n.errorUnexpectedWithCause
import br.com.wdc.store.presentation.presenter.RootKeys
import br.com.wdc.store.presentation.presenter.RootScope
import br.com.wdc.store.presentation.presenter.RootPresenter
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
import br.com.wdc.store.presentation.presenter.restricted.receipt.ReceiptPresenter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZoneContext

/**
 * The application of the WDC Store: it holds the whole structure up — the presenters alive, the navigation, the places
 * an address can name ([PLACES]) — and what every presenter shares: the API session ([SessionApplication]), the
 * signed-in user as the screens greet them ([subject]),
 * the cart, the dialogs, and the page frame's state ([rootScope]). The root of the place tree is a presenter like the
 * others ([br.com.wdc.store.presentation.presenter.RootPresenter], at [RootKeys.PLACE]): it shows that frame, restores
 * the session on the first navigation, and takes part in every navigation before the first place. Each platform
 * extends the application with what it needs (session storage, history).
 */
abstract class StoreApplication : SessionApplication(PLACES, StorageKeys.AUTH_TOKEN) {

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

    /**
     * Tells the application that its client is this device, in the platform's [language] (a tag, `null` for none)
     * and the system's time zone: a local view calls it before its first navigation. The actions run in them
     * ([clientLocale], sent with each call).
     */
    suspend fun useDeviceLocale(language: String?) {
        setClientLocale(ClientLocale(language, TimeZoneContext.System.currentTimeZone().id))
    }

    /** Who is signed in, as the screens greet them: made from the session's user ([sessionStarted]). */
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

    /** The presenter of the page frame, which every navigation goes through; `null` before the first one made it. */
    val rootPresenter: RootPresenter?
        get() {
            var root: RootPresenter? = null
            forEachPresenter { if (it is RootPresenter) root = it }
            return root
        }

    /** The confirmations and alerts the presenters ask for, one at a time over the screen. */
    val dialogs = Dialogs<Message>(this) { rootScope.dialog = it }

    // :: API

    /**
     * Logs the failure with its stack trace and shows the user only what failed and the cause's message. A call
     * refused because the session was lost is not shown: the user is already on the way to the login
     * ([sessionLost], [endedTheSession]).
     */
    override fun alertUnexpectedError(logger: Log, message: String, e: Throwable) {
        if (endedTheSession(e)) {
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

    companion object {
        private val LOG = Log.getLogger("StoreApplication")

        /**
         * Every place an address can name, given to [CubeApplication], which resolves addresses among them. Listed
         * by hand: each keys class declares its own place, and a place is created when its keys are first used —
         * this list creates them all before the first navigation. An address that names no place goes to the root
         * ([RootKeys.PLACE]), which goes on to the restricted area.
         */
        val PLACES: List<CubePlace> = listOf(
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
     * The key that signs this client's addresses for its user ([IntentKeyQuery]); `null` without a user, in a
     * client that signs none ([signsItsAddresses]), or when it could not be read: the client then signs with its
     * anonymous key.
     */
    var intentSignKey: String? = null
        private set

    /**
     * Whether this client signs the addresses it puts in the browser's history with its user's key: the Compose web
     * and native web clients do, and read it after each sign-in.
     */
    protected open val signsItsAddresses: Boolean get() = false

    /**
     * The client told another time zone (a remote page tells its own after the Home may have loaded): the days the
     * screens show are made in it, so the purchases and the receipt on screen are read again.
     */
    override suspend fun clientLocaleChanged(previous: ClientLocale) {
        if (previous.timeZone == clientLocale.timeZone) return
        val live = mutableListOf<CubePresenter>()
        forEachPresenter { live += it }
        live.filterIsInstance<HomePresenter>().forEach { it.timeZoneChanged() }
        live.filterIsInstance<ReceiptPresenter>().forEach { it.timeZoneChanged() }
    }

    /**
     * The user signed in, or a session was resumed: the screens greet them, and a client that signs its addresses
     * reads its user's key.
     */
    override suspend fun sessionStarted(user: SessionUser) {
        subject = Subject().also {
            it.id = user.id
            it.nickName = user.name
            it.roles = user.roles.toSet()
        }
        if (signsItsAddresses) {
            intentSignKey = try {
                actions.run(IntentKeyQuery()).key.key
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                LOG.warn("The key that signs the addresses could not be read: {}", e.message)
                null
            }
        }
    }

    /**
     * The session ended. Signed out: nothing of it stays here, not even the saved cart. Undone, or lost: the saved cart
     * stays, for the same user to find after signing in; lost, the user goes to the login, with a word on why, after
     * the action that found it out.
     */
    override fun sessionEnded(how: SessionEnd) {
        subject = null
        intentSignKey = null
        when (how) {
            SessionEnd.SIGNED_OUT -> clientSessionStore().remove(StorageKeys.CART)
            SessionEnd.LOST -> launchNavigation { goToLoginExpired() }
            SessionEnd.UNDONE -> {}
        }
    }

    /**
     * A renewal brought the user as they are now, their name and their roles: the screens greet them so and offer
     * what the roles allow, only when it is the subject's.
     */
    override fun userRenewed(user: SessionUser) {
        subject?.takeIf { it.id == user.id }?.let {
            it.nickName = user.name
            it.roles = user.roles.toSet()
        }
    }

    private suspend fun goToLoginExpired() {
        LoginKeys(this).apply { sessionExpired = true }.flip()
    }
}
