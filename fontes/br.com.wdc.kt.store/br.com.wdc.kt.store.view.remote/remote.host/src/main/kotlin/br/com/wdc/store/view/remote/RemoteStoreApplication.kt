package br.com.wdc.store.view.remote

import br.com.wdc.framework.api.server.LocalActionRunner
import br.com.wdc.framework.cube.remote.RemoteAppSecurity
import br.com.wdc.framework.cube.remote.RemoteApplication
import br.com.wdc.framework.cube.remote.RemoteHosting
import br.com.wdc.store.api.impl.StoreApiImpls
import br.com.wdc.store.api.impl.StoreCaller
import br.com.wdc.framework.domain.security.AuthenticationService
import br.com.wdc.store.presentation.StoreApplication
import br.com.wdc.store.presentation.presenter.signOutIfChanged
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob

/**
 * The WDC Store as a remote application (`framework-cube-remote-backend`): its application, with a remote session
 * around it. The session's work — views, protocol, history, life, the client's hooks — is the framework's
 * ([RemoteHosting], [RemoteApplicationSupport][br.com.wdc.framework.cube.remote.RemoteApplicationSupport]); what is
 * the Store's is here: that a signed-in user's session outlives its connection, that the user is signed out when their
 * sessions are ended ([RemoteUserSessions]), and that its actions run here. It holds an API session like any client
 * ([session]): its actions run for the user its access token names.
 */
class RemoteStoreApplication(id: String, private val hosting: RemoteHosting<RemoteStoreApplication>) :
    StoreApplication(), RemoteApplication {

    companion object {
        /** Where the sign-outs of released pages run: in this process, on blocking calls to the database. */
        private val SIGN_OUTS = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        /**
         * The Store's remote sessions, signed with [security]: one hosting per host, whose registry the controllers
         * serve. Its limits come from the configuration ([RemoteHosting.withLimits]).
         */
        fun hosting(security: RemoteAppSecurity): RemoteHosting<RemoteStoreApplication> {
            lateinit var hosting: RemoteHosting<RemoteStoreApplication>
            hosting = RemoteHosting(security) { id -> RemoteStoreApplication(id, hosting) }
            return hosting
        }
    }

    /**
     * The session, whose host stands for the browser: the loads on its I/O threads (the server's actions run
     * in-process here and block on the database; on [presenterScope] they would hold its one thread), the files the
     * user chose and the ciphered password from the page, the tab's storage (the saved cart) and the site's (the
     * persistent sign-in, through its secure view), and the address.
     */
    override val remote = hosting.attach(this, id, content = rootScope)

    init {
        useHost(remote.clientHost())
    }

    /**
     * Inside the server: each action runs here, for the user the session's access token names — as it would over
     * HTTP: an expired token is refused the same way, and the runner renews the session the same way, once. The
     * sign-ins count against the address of the socket's client, as over REST; none while no socket is attached.
     * Each runs in the language and time zone the browser told ([clientLocale]), at the application's [clock].
     */
    override val actions = LocalActionRunner(
        StoreApiImpls.invoker,
        session = { session },
        clientAddress = { clientAddress },
        locale = { clientLocale },
        clock = { clock },
    ) { token ->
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

    /**
     * The page is gone for good, once: its loads stop, and [StoreApplication.release] ends its session on the server,
     * keeping the persistent sign-in in the user's browser for the next visit.
     */
    override fun release() = hosting.release(this) { super.release() }

    override fun releaseSignOutScope(): CoroutineScope = SIGN_OUTS

}
