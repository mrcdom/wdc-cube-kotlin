package br.com.wdc.store.view.remote

import br.com.wdc.framework.commons.log.Log
import br.com.wdc.framework.commons.storage.JvmSessionStorage
import br.com.wdc.framework.commons.storage.SessionStorage
import br.com.wdc.framework.cube.Scope
import br.com.wdc.framework.cube.remote.RemoteAppSecurity
import br.com.wdc.framework.cube.remote.RemoteApplication
import br.com.wdc.framework.cube.remote.RemoteApplicationRegistry
import br.com.wdc.framework.cube.remote.RemoteApplicationSupport
import br.com.wdc.store.domain.security.AuthenticationService
import br.com.wdc.store.persistence.security.AuthenticationServiceImpl
import br.com.wdc.store.presentation.presenter.RootPresenter
import br.com.wdc.store.presentation.presenter.RootScope
import br.com.wdc.store.presentation.presenter.open.login.LoginScope
import br.com.wdc.store.presentation.presenter.open.login.structs.Subject
import br.com.wdc.store.presentation.presenter.restricted.cart.CartItemScope
import br.com.wdc.store.presentation.presenter.restricted.cart.CartScope
import br.com.wdc.store.presentation.presenter.restricted.home.HomeScope
import br.com.wdc.store.presentation.presenter.restricted.home.ProductsPanelScope
import br.com.wdc.store.presentation.presenter.restricted.home.PurchasesPanelScope
import br.com.wdc.store.presentation.presenter.restricted.products.ProductScope
import br.com.wdc.store.presentation.presenter.restricted.receipt.ReceiptScope
import kotlin.reflect.KClass
import kotlinx.coroutines.Job

/**
 * The WDC Store as a remote application (`framework-cube-remote-backend`): its root presenter, with a remote session around
 * it. The session's work — views, protocol, history, life — is the framework's ([RemoteApplicationSupport]); what is
 * the Store's is here: which client component paints each of its scopes ([VIDS]), that a signed-in user's session
 * outlives its connection, that the user is signed out when their sessions are ended ([RemoteUserSessions]), and the
 * text of an unexpected error.
 */
class RemoteRootPresenter(id: String) : RootPresenter(), RemoteApplication {

    companion object {
        /**
         * The browser alert's code for a message of the catalog (`:store-i18n`): `args` = the key, then each argument's
         * name and value. The Store's clients translate it; -1 (a text) and -2 (an address not reachable) are the shell's.
         */
        const val ALERT_MESSAGE = -3

        /** The vid of each scope the Store shows: each scope declares the one of the client component that paints it. */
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
        )

        private val LOG = Log.getLogger("RemoteRootPresenter")

        /** The Store's remote sessions. */
        val REGISTRY = RemoteApplicationRegistry(::RemoteRootPresenter)
    }

    override val remote = RemoteApplicationSupport(id, this, VIDS, content = scope)

    override fun createSessionStorage(): SessionStorage = JvmSessionStorage()

    /** A signed-in user's session waits for the client to reconnect; an anonymous one ends with its connection. */
    override fun keepsSessionWithoutConnection(): Boolean = subject != null

    // :: The user

    /**
     * What the user was when they signed in here — login, roles and password, as one value
     * ([AuthenticationServiceImpl.userStamp]); `null` when nobody could say (no authentication service, or the user was gone by then).
     */
    private var signedInAs: String? = null

    override fun startSession(subject: Subject) {
        // the one of the row the sign-in was proved against; read now only when the sign-in brought none (and read
        // first: if the user cannot be read, nobody is signed in)
        val stamp = subject.stamp ?: subject.id?.let(::stampOf)
        super.startSession(subject)
        signedInAs = stamp
    }

    private fun stampOf(userId: Long): String? =
        (AuthenticationService.BEAN.getOrNull() as? AuthenticationServiceImpl)?.userStamp(userId)

    /**
     * The sessions of [userId] were ended: if that is the user here, and they are no longer what they signed in as,
     * the user is forgotten and the page goes to the login, saying the session expired. As an action of this
     * application, after the one in progress — a sign-in that started before the change, with what the user then was,
     * is signed out when it ends. The browser sees it at the registry's next flush.
     *
     * The notice names a user, not a moment, and may arrive late (another instance's link that was down; on
     * PostgreSQL, this instance's own notice coming back): a page signed in after the change, as what the user now is,
     * stays signed in.
     */
    fun signOutUser(userId: Long): Job = launchNavigation {
        if (subject?.id == userId) expireSessionIfTheUserChanged()
    }

    /**
     * Signs the user out unless they are still what they signed in as: for when a notice that their sessions ended
     * may have been missed. Compared by what the sessions stand on, so a login or roles changed and changed back
     * meanwhile pass; a password written meanwhile never does. A user that cannot be checked is signed out.
     */
    fun signOutUserIfChanged(): Job = launchNavigation { expireSessionIfTheUserChanged() }

    private suspend fun expireSessionIfTheUserChanged() {
        val userId = subject?.id ?: return
        val now = try {
            stampOf(userId)
        } catch (e: Exception) {
            LOG.warn("The user of session {} could not be checked: {}", RemoteAppSecurity.logName(remote.id), e.message)
            null
        }
        if (now == null || now != signedInAs) expireSession()
    }

    /** What the client ciphered with the session's key (the login's password). */
    override fun b64Decipher(b64Text: String): String = remote.dataSecurity.b64Decipher(b64Text)

    override fun updateHistory() = remote.updateHistory()

    /**
     * The browser's alert shows the error in the user's language: it goes as a message ([ALERT_MESSAGE]: the key, then
     * each argument's name and value), and the client translates it. What failed, and the stack trace, go to the server
     * log, never to the client.
     */
    override fun alertUnexpectedError(logger: Log, message: String, e: Throwable) {
        logger.error(errorText(message, e), e)
        val shown = unexpectedError(e)
        remote.browser.alert({}, ALERT_MESSAGE, shown.key, *shown.args.flatMap { (name, value) -> listOf(name, value) }.toTypedArray())
    }

    override fun release() {
        remote.release()
        super.release()
    }
}
