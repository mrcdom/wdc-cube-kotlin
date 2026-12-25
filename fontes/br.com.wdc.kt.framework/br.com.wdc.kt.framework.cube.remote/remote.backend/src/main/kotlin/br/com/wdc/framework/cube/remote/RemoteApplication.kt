package br.com.wdc.framework.cube.remote

import br.com.wdc.framework.commons.log.Log

/**
 * An application whose presenters run on the server and whose views run in a browser: one per client session. The
 * application keeps extending its own application (a `CubeApplication`) and holds a [RemoteApplicationSupport],
 * which does the session's work — the views, the protocol, the history; the registry and the host talk to it through
 * [remote].
 *
 * ```kotlin
 * class ShopRemoteApplication(id: String, security: RemoteAppSecurity) : ShopApplication(), RemoteApplication {
 *     override val remote = RemoteApplicationSupport(id, this, content = rootScope, security = security)
 *
 *     // logs what failed, and shows the user the cause's message, worded by the client
 *     override fun alertUnexpectedError(logger: Log, message: String, e: Throwable) =
 *         remote.browser.alertUnexpectedError(logger, message, e)
 *
 *     // the client, told that more was coming (a load off the turn), is told nothing is
 *     override fun deliveriesSettled() = remote.deliveriesSettled()
 *
 *     override fun release() {
 *         remote.release()
 *         super.release()
 *     }
 * }
 * ```
 */
interface RemoteApplication {

    /** The session's work: views, protocol, history and life. */
    val remote: RemoteApplicationSupport

    /**
     * Whether the session outlives its connection. Without it, a closed WebSocket leaves the application
     * [RemoteApplicationSupport.GRACE_AFTER_DROP] for its client to come back, and then the registry releases it; with
     * it, the application waits for the client to reconnect, until it expires. Typically: a signed-in user's session.
     */
    fun keepsSessionWithoutConnection(): Boolean = false

    /** Shows an unexpected failure to the user, for instance in the browser's alert ([RemoteBrowserPresenter.alertUnexpectedError]). */
    fun alertUnexpectedError(logger: Log, message: String, e: Throwable)

    /** Releases the application: its presenters, and the session ([RemoteApplicationSupport.release]). */
    fun release()
}
