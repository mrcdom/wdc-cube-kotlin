package br.com.wdc.framework.cube

import br.com.wdc.framework.commons.log.Log
import kotlinx.coroutines.CancellationException

/** How an alert reads: the views pick its icon and color from it. */
enum class AlertSeverity {
    /** Something to know, neither good nor bad. */
    INFO,

    /** What the user asked for was done. */
    SUCCESS,

    /** Something may need the user's attention. */
    WARNING,

    /** What the user asked for failed. */
    ERROR,
}

/**
 * A question to the user, answered yes or no: shown by [Dialogs.confirm]. [M] is the application's message type, as in
 * [ScopeError]. A remote view sends event 1 for yes and 2 for no; closing it any other way is no.
 */
class ConfirmScope<M : Any> internal constructor(message: M, title: M?) : Scope() {
    companion object {
        /**
         * The id of the client component that draws a confirmation: the framework's own, the same in every application.
         */
        const val CLASS_ID = "5d1c8e3a9f27"
    }

    var title: M? by prop(title)
        internal set
    var message: M by prop(message)
        internal set

    /** Yes: bound by [Dialogs], and by nobody else. */
    val onYes: Event = event(1)

    /** No: bound by [Dialogs], and by nobody else. */
    val onNo: Event = event(2)
}

/**
 * A notice the user closes: shown by [Dialogs.alert]. [M] is the application's message type, as in [ScopeError]. A
 * remote view sends event 1 when it is closed, by its button or any other way.
 */
class AlertScope<M : Any> internal constructor(severity: AlertSeverity, message: M, title: M?) : Scope() {
    companion object {
        /**
         * The id of the client component that draws an alert: the framework's own, the same in every application.
         */
        const val CLASS_ID = "a84f2b6c03d9"
    }

    var severity: AlertSeverity by prop(severity)
        internal set
    var title: M? by prop(title)
        internal set
    var message: M by prop(message)
        internal set

    /** Closed: bound by [Dialogs], and by nobody else. */
    val onClose: Event = event(1)
}

/**
 * The application's confirmations and alerts: one on screen at a time, the others waiting in the order they were
 * asked for. The application makes one, with where its scope goes (a field of its root scope), and its presenters ask
 * through it:
 *
 * ```kotlin
 * var dialog: Scope? by keptProp(null)                                // in the root scope
 * val dialogs = Dialogs<Message>(this) { rootScope.dialog = it }       // in the application
 *
 * app.dialogs.confirm(this, Message.removeItemQuestion(name)) { yes ->  // in a presenter
 *     if (yes) remove(itemId)
 * }
 * ```
 *
 * The field is kept ([Scope.keptProp]): the dialogs are not part of what a failed navigation gives back. A dialog asked
 * inside a navigation comes once the navigation is accepted ([CubeApplication.afterCommit]); one that fails asks
 * nothing. Ask from an action or a navigation of the presenter, in the turn of the actions.
 *
 * Asking does not wait: the action that asks ends, and the turn of the actions goes on. The answer comes in a turn of
 * its own, guarded as an action of the presenter that asked (a failure reaches its `onActionFailure`, and the address
 * is republished), after the dialog has left the screen, so the answer may ask again. A navigation accepted — the user
 * went somewhere else, Back included — takes away unanswered every dialog asked before it; so does the release of the
 * presenter that asked. An answer that comes twice (a double click) counts once.
 *
 * Why not [CubeApplication.await] in the asking action: the action would stay suspended while the user thinks, holding
 * what it read of the screen, and a navigation would have to cancel it in the middle. `await` fits a wait that is
 * part of one action's work; a question the user may never answer is a dialog.
 */
class Dialogs<M : Any>(private val app: CubeApplication, private val show: (Scope?) -> Unit) {

    private class Entry(val owner: AbstractPresenter<*, *>, val scope: Scope)

    private val queue = ArrayDeque<Entry>()

    init {
        app.whenPresenterReleased { released -> dropAll(released) }
        app.whenNavigationAccepted { dropAll() }
    }

    /** The dialog on screen, if any. */
    val current: Scope? get() = queue.firstOrNull()?.scope

    /** How many dialogs are on screen or waiting. */
    val size: Int get() = queue.size

    /**
     * Asks [owner]'s question: [answer] gets `true` for yes, `false` for no (closed any other way included). [title]
     * left out, the view uses its own.
     */
    fun confirm(owner: AbstractPresenter<*, *>, message: M, title: M? = null, answer: suspend (Boolean) -> Unit) {
        val scope = ConfirmScope(message, title)
        val entry = Entry(owner, scope)
        scope.onYes.bindBody { answered(entry) { answer(true) } }
        scope.onNo.bindBody { answered(entry) { answer(false) } }
        enqueue(entry)
    }

    /** Shows [owner]'s notice; [closed] runs when the user closes it. */
    fun alert(
        owner: AbstractPresenter<*, *>,
        severity: AlertSeverity,
        message: M,
        title: M? = null,
        closed: suspend () -> Unit = {},
    ) {
        val scope = AlertScope(severity, message, title)
        val entry = Entry(owner, scope)
        scope.onClose.bindBody { answered(entry) { closed() } }
        enqueue(entry)
    }

    /** Inside a navigation, once it is accepted: one that fails asks nothing, as it starts no load. */
    private fun enqueue(entry: Entry) = app.afterCommit {
        if (entry.owner.isReleased) return@afterCommit
        queue.addLast(entry)
        if (queue.size == 1) show(entry.scope)
    }

    /**
     * The dialog on screen was answered: it leaves, the next one comes, and then its owner gets the answer, guarded as
     * its action. If the next one cannot come up, that is the application's unexpected error and the queue is
     * emptied, so no dialog is left on screen that answers nothing; the user's answer still reaches its owner. The
     * address is published again either way.
     */
    private suspend fun answered(entry: Entry, answer: suspend () -> Unit) = app.runAction {
        if (queue.firstOrNull() !== entry) {
            app.updateHistory()
            return@runAction
        }
        queue.removeFirst()
        try {
            show(queue.firstOrNull()?.scope)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            app.alertUnexpectedError(LOG, "Showing the next dialog", e)
            queue.clear()
            try {
                show(null)
            } catch (cleared: Exception) {
                joined(e, cleared)
            }
        }
        if (entry.owner.isReleased) app.updateHistory() else entry.owner.guard(answer)
    }

    private fun dropAll(owner: PresenterBase) {
        val shown = queue.firstOrNull()
        if (!queue.removeAll { it.owner === owner }) return
        val next = queue.firstOrNull()
        if (next !== shown) show(next?.scope)
    }

    /** The user went somewhere else: what was asked before goes away unanswered. */
    private fun dropAll() {
        if (queue.isEmpty()) return
        queue.clear()
        show(null)
    }

    private companion object {
        val LOG = Log.getLogger("Dialogs")
    }
}
