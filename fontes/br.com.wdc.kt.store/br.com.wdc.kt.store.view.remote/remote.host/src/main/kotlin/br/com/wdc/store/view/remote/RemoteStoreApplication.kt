package br.com.wdc.store.view.remote

import br.com.wdc.framework.api.server.LocalActionRunner
import br.com.wdc.framework.commons.storage.ClientStorage
import br.com.wdc.framework.cube.AlertScope
import br.com.wdc.framework.cube.ConfirmScope
import br.com.wdc.framework.cube.Scope
import br.com.wdc.framework.cube.remote.RemoteAppSecurity
import br.com.wdc.framework.cube.remote.RemoteApplication
import br.com.wdc.framework.cube.remote.RemoteApplicationRegistry
import br.com.wdc.framework.cube.remote.RemoteApplicationSupport
import br.com.wdc.store.api.impl.StoreApiImpls
import br.com.wdc.store.api.impl.StoreCaller
import br.com.wdc.store.domain.security.AuthenticationService
import br.com.wdc.store.presentation.StoreApplication
import br.com.wdc.store.presentation.presenter.RootScope
import br.com.wdc.store.presentation.presenter.open.login.LoginScope
import br.com.wdc.store.presentation.presenter.restricted.cart.CartItemScope
import br.com.wdc.store.presentation.presenter.restricted.cart.CartScope
import br.com.wdc.store.presentation.presenter.restricted.home.HomeScope
import br.com.wdc.store.presentation.presenter.restricted.home.ProductsPanelScope
import br.com.wdc.store.presentation.presenter.restricted.home.PurchasesPanelScope
import br.com.wdc.store.presentation.presenter.restricted.products.ProductScope
import br.com.wdc.store.presentation.presenter.restricted.receipt.ReceiptScope
import br.com.wdc.store.presentation.presenter.signOutIfChanged
import kotlin.reflect.KClass
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * The WDC Store as a remote application (`framework-cube-remote-backend`): its application, with a remote session
 * around it. The session's work — views, protocol, history, life — is the framework's ([RemoteApplicationSupport]); what is
 * the Store's is here: which client component paints each of its scopes ([VIDS]), that a signed-in user's session
 * outlives its connection, that the user is signed out when their sessions are ended ([RemoteUserSessions]), and the
 * text of an unexpected error. It holds an API session like any client ([session]): its actions run here, for the
 * user its access token names.
 */
class RemoteStoreApplication(id: String, security: RemoteAppSecurity) : StoreApplication(), RemoteApplication {

    companion object {
        /** Where the sign-outs of released pages run: in this process, on blocking calls to the database. */
        private val SIGN_OUTS = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        /**
         * The vid of the framework's confirmation ([ConfirmScope]): it is generic, so the Store gives it a vid here, as
         * it gives the alert's ([ALERT_VID]). Both go in the root's `dialogViewId`.
         */
        const val CONFIRM_VID = "3c7f1a9d5e20"

        /** The vid of the framework's alert ([AlertScope]): see [CONFIRM_VID]. */
        const val ALERT_VID = "a1e27b04c9d6"

        /**
         * The vid of each scope the Store shows: each Store scope declares the one of the client component that paints
         * it; the framework's dialogs take theirs from above.
         */
        val VIDS: Map<KClass<out Scope>, String> = mapOf(
            RootScope::class to RootScope.VID,
            LoginScope::class to LoginScope.VID,
            HomeScope::class to HomeScope.VID,
            ProductScope::class to ProductScope.VID,
            CartScope::class to CartScope.VID,
            CartItemScope::class to CartItemScope.VID,
            ReceiptScope::class to ReceiptScope.VID,
            ProductsPanelScope::class to ProductsPanelScope.VID,
            PurchasesPanelScope::class to PurchasesPanelScope.VID,
            ConfirmScope::class to CONFIRM_VID,
            AlertScope::class to ALERT_VID,
        )

        /**
         * The Store's remote sessions, signed with [security]: one registry per host, with at most [maxSessions] alive
         * at once ([RemoteApplicationRegistry.UNLIMITED] for no limit).
         */
        fun registry(
            security: RemoteAppSecurity,
            maxSessions: Int = RemoteApplicationRegistry.UNLIMITED,
        ): RemoteApplicationRegistry =
            RemoteApplicationRegistry(security, maxSessions) { id -> RemoteStoreApplication(id, security) }
    }

    override val remote = RemoteApplicationSupport(id, this, VIDS, content = rootScope, security = security)

    /** The tab's storage, in the user's browser: the saved cart. */
    override fun clientSessionStore(): ClientStorage = remote.clientStorage.session()

    /** The site's storage, in the user's browser: the persistent sign-in, through its secure view. */
    override fun clientPersistentStore(): ClientStorage = remote.clientStorage.persistent()

    /**
     * Inside the server: each action runs here, for the user the session's access token names — as it would over
     * HTTP: an expired token is refused the same way, and the runner renews the session the same way, once.
     */
    override val actions = LocalActionRunner(StoreApiImpls.invoker, session = { session }) { token ->
        StoreCaller.of(token?.let { AuthenticationService.BEAN.getOrNull()?.resolveToken(it) })
    }

    /** A signed-in user's session waits for the client to reconnect; an anonymous one ends with its connection. */
    override fun keepsSessionWithoutConnection(): Boolean = subject != null

    // :: The user

    /**
     * The sessions of [userId] were ended: if that is the user here, and their session no longer stands, the user is
     * forgotten and the page goes to the login, saying the session expired ([signOutIfChanged]). As an action of this
     * application, after the one in progress — a sign-in that started before the change is checked once it ends. The
     * browser sees it at the registry's next flush.
     *
     * The notice names a user, not a moment, and may arrive late (another instance's link that was down; on
     * PostgreSQL, this instance's own notice coming back): a page signed in after the change has a session of its
     * own, which still stands, and stays signed in.
     */
    fun signOutUser(userId: Long): Job = launchNavigation {
        if (subject?.id == userId) signOutIfChanged()
    }

    /** Signs the user out unless their session still stands: for when a notice that their sessions ended may have been missed. */
    fun signOutUserIfChanged(): Job = launchNavigation { signOutIfChanged() }

    /** What the client ciphered with the session's key (the login's password). */
    override fun decipherClientValue(text: String): String = remote.dataSecurity.b64Decipher(text)

    override fun updateHistory() = remote.updateHistory()

    /**
     * The loads off the turn of this page: on the IO threads, since the server's actions run in-process here and
     * block on the database (on [presenterScope] they would hold its one thread); cancelled with the page.
     */
    private val offTurn = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun startOffTurn(call: suspend () -> Unit) {
        offTurn.launch { call() }
    }

    /** The last load answered: the client, told more was coming, is told nothing is. */
    override fun deliveriesSettled() = remote.deliveriesSettled()

    /**
     * The page is gone for good: its loads stop, and [StoreApplication.release] ends its session on the server, keeping
     * the persistent sign-in in the user's browser for the next visit.
     */
    override fun release() {
        try {
            offTurn.cancel()
            remote.release()
        } finally {
            super.release()
        }
    }

    override fun releaseSignOutScope(): CoroutineScope = SIGN_OUTS

}
