package br.com.wdc.framework.cube.remote

import br.com.wdc.framework.commons.log.Log
import br.com.wdc.framework.cube.AbstractPresenter
import br.com.wdc.framework.cube.CubeApplication
import br.com.wdc.framework.cube.Scope
import kotlinx.coroutines.CancellationException

/**
 * Binds the browser tab's actions ([BrowserScope]) with their event codes, as a presenter binds its scope's: the
 * remote view of the tab is a plain [RemoteViewImpl]. It is not a place: the session ([RemoteApplicationSupport])
 * creates it with itself, around the application's root scope ([content]).
 */
class RemoteBrowserPresenter(
    app: CubeApplication,
    private val session: RemoteApplicationSupport,
    content: Scope,
) : AbstractPresenter<CubeApplication, BrowserScope>(app, BrowserScope()) {

    companion object {
        private val LOG = Log.getLogger("RemoteBrowserPresenter")

        /** The id of the browser's view: always instance 0. */
        const val BROWSER_VSID = "${BrowserScope.CLASS_ID}:0"

        /**
         * The alert of an unexpected error ([alertUnexpectedError]); its argument, when there is one, is the cause's
         * message. A client stopping its page shows its own text under the same id.
         */
        const val ALERT_UNEXPECTED_ERROR = -1
    }


    /** What runs when the user dismisses the alert on screen. */
    private var alertAction: () -> Unit = {}

    init {
        scope.content = content
        scope.onAlertOk.bind { dismissAlert() }
        // the keep-alive is no step of the user's: it runs no guarded action and does not publish the address again,
        // so its answer carries no `uri` of its own and never starts a hold on the client
        scope.onKeepAlive.bindUnguarded { session.extendLife() }
        scope.onStart.bind { start(it) }
        scope.onHistoryChanged.bind { goTo(it) }
    }

    /**
     * Shows the client an unexpected error: alert `-1`, with the cause's message as its only
     * argument when there is one. The client words the alert in its user's language; what failed ([message]) and the
     * stack trace stay in the server's log.
     */
    fun alertUnexpectedError(logger: Log, message: String, cause: Throwable?) {
        val logged = message.ifBlank { "Unexpected error" }
        if (cause != null) logger.error(logged, cause) else logger.error(logged)
        val causeMessage = cause?.message
        if (causeMessage.isNullOrBlank()) alert({}, ALERT_UNEXPECTED_ERROR) else alert({}, ALERT_UNEXPECTED_ERROR, causeMessage)
    }

    /** Shows the alert of [code] (the client turns it and [args] into its text); [action] runs when it is dismissed. */
    fun alert(action: () -> Unit, code: Int, vararg args: Any?) {
        val previous = alertAction
        alertAction = {
            previous()
            action()
        }
        // a new instance every time: the same message again is still a new alert
        scope.alertMessage = BrowserAlert(code, args.map { it?.toString().orEmpty() })
    }

    private fun dismissAlert() {
        try {
            scope.alertMessage = null
            alertAction()
        } finally {
            alertAction = {}
        }
    }

    /**
     * A start that fails shows the alert of an unexpected error, as a failed event does: the navigation was already
     * undone, and the page still draws what it has, the root and the alert.
     */
    private suspend fun start(path: String?) {
        try {
            session.safeGo(path)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            app.alertUnexpectedError(LOG, "The page's start failed", e)
        } finally {
            session.updateAllViews()
        }
    }

    /** A move of the browser's history: a failure reaches the event's guard, which shows the alert. */
    private suspend fun goTo(path: String?) = session.safeGo(path)
}
