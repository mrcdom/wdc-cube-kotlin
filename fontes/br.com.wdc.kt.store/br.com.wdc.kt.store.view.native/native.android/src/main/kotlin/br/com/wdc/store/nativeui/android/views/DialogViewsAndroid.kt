package br.com.wdc.store.nativeui.android.views

import android.view.View
import androidx.appcompat.app.AlertDialog
import br.com.wdc.framework.cube.AlertScope
import br.com.wdc.framework.cube.AlertSeverity
import br.com.wdc.framework.cube.ConfirmScope
import br.com.wdc.framework.cube.Scope
import br.com.wdc.store.i18n.commonOk
import br.com.wdc.store.i18n.dialogAlertTitleError
import br.com.wdc.store.i18n.dialogAlertTitleInfo
import br.com.wdc.store.i18n.dialogAlertTitleSuccess
import br.com.wdc.store.i18n.dialogAlertTitleWarning
import br.com.wdc.store.i18n.dialogConfirmTitle
import br.com.wdc.store.i18n.dialogNo
import br.com.wdc.store.i18n.dialogYes
import br.com.wdc.store.nativeui.android.AndroidNativeStoreApplication
import br.com.wdc.store.nativeui.android.toolkit.AbstractViewAndroid
import br.com.wdc.store.presentation.i18n.Message
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * A dialog of the application ([br.com.wdc.store.presentation.presenter.RootScope.dialog]) drawn as a Material
 * [AlertDialog] over the activity. The view is made once per scope, and so is its dialog: a repaint only brings the
 * title and the message up to date. The root view holds this view while the scope is its dialog; when it is another or
 * none, this view is released and takes the dialog off the screen unanswered (the answer, if any, has already been
 * given). Closing it any other way (the back button, a tap outside) answers as the negative button does.
 */
abstract class DialogViewAndroid<S : Scope>(viewId: String, app: AndroidNativeStoreApplication, scope: S) :
    AbstractViewAndroid<S>(viewId, app, scope) {

    private var dialog: AlertDialog? = null

    /** Whether the user answered (a button, back, a tap outside): the dialog then leaves the screen on its own. */
    private var answered = false

    /** The title on screen: the scope's own, or the view's default. */
    protected abstract fun titleText(): String

    /** The message on screen. */
    protected abstract fun messageText(): String

    /** Sets the dialog's buttons, each answering through [answer]. */
    protected abstract fun MaterialAlertDialogBuilder.addButtons()

    /** What closing the dialog without a button means. */
    protected abstract suspend fun dismissed()

    /** Nothing of this view is part of the screen's layout: the dialog has a window of its own. */
    override fun createView(): View = View(RootViewAndroid.appContext)

    override fun doUpdate() {
        val current = dialog
        if (current != null) {
            current.setTitle(titleText())
            current.setMessage(messageText())
            return
        }
        dialog = MaterialAlertDialogBuilder(RootViewAndroid.appContext)
            .setTitle(titleText())
            .setMessage(messageText())
            .apply { addButtons() }
            .setOnCancelListener { answer("dialog-dismissed") { dismissed() } }
            .show()
    }

    /** The user answered: once, as an action. */
    protected fun answer(context: String, action: suspend () -> Unit) {
        if (answered || released) return
        answered = true
        safeAction(context, action)
    }

    override fun onRelease() {
        val shown = dialog ?: return
        dialog = null
        answered = true
        shown.dismiss()
    }
}

/** A [ConfirmScope]: "No" and "Yes"; closing it any other way is no. */
class ConfirmViewAndroid(app: AndroidNativeStoreApplication, scope: ConfirmScope<Message>) :
    DialogViewAndroid<ConfirmScope<Message>>("confirm-view", app, scope) {

    override fun titleText(): String = translate(scope.title) ?: messages.dialogConfirmTitle()

    override fun messageText(): String = translate(scope.message)!!

    override fun MaterialAlertDialogBuilder.addButtons() {
        setNegativeButton(messages.dialogNo()) { _, _ -> answer("confirm-no") { scope.onNo() } }
        setPositiveButton(messages.dialogYes()) { _, _ -> answer("confirm-yes") { scope.onYes() } }
    }

    override suspend fun dismissed() = scope.onNo()
}

/** An [AlertScope]: "OK"; the severity picks the default title. Closing it any other way closes it too. */
class AlertViewAndroid(app: AndroidNativeStoreApplication, scope: AlertScope<Message>) :
    DialogViewAndroid<AlertScope<Message>>("alert-view", app, scope) {

    override fun titleText(): String = translate(scope.title) ?: when (scope.severity) {
        AlertSeverity.INFO -> messages.dialogAlertTitleInfo()
        AlertSeverity.SUCCESS -> messages.dialogAlertTitleSuccess()
        AlertSeverity.WARNING -> messages.dialogAlertTitleWarning()
        AlertSeverity.ERROR -> messages.dialogAlertTitleError()
    }

    override fun messageText(): String = translate(scope.message)!!

    override fun MaterialAlertDialogBuilder.addButtons() {
        setPositiveButton(messages.commonOk()) { _, _ -> answer("alert-close") { scope.onClose() } }
    }

    override suspend fun dismissed() = scope.onClose()
}
