package br.com.wdc.store.nativeui.ios.views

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
import br.com.wdc.store.nativeui.ios.IosNativeStoreApplication
import br.com.wdc.store.nativeui.ios.toolkit.AbstractViewIos
import br.com.wdc.store.presentation.i18n.Message
import platform.UIKit.UIAlertAction
import platform.UIKit.UIAlertActionStyleCancel
import platform.UIKit.UIAlertActionStyleDefault
import platform.UIKit.UIAlertController
import platform.UIKit.UIAlertControllerStyleAlert
import platform.UIKit.UIView
import platform.UIKit.UIViewController
import platform.darwin.DISPATCH_TIME_NOW
import platform.darwin.NSEC_PER_MSEC
import platform.darwin.dispatch_after
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue
import platform.darwin.dispatch_time

/**
 * A dialog of the application ([br.com.wdc.store.presentation.presenter.RootScope.dialog]) drawn as a
 * [UIAlertController], presented over whatever is on screen. The view is made once per scope, and so is its
 * controller: a repaint only brings the title and the message up to date. The root view holds this view while the
 * scope is its dialog; when it is another or none, this view is released and takes the controller off the screen
 * unanswered (the answer, if any, has already been given).
 *
 * The controller is presented after the drawing that made it: the dialog that just left may still be on its way off
 * the screen, and UIKit presents one controller at a time.
 */
abstract class DialogViewIos<S : Scope>(viewId: String, app: IosNativeStoreApplication, scope: S) :
    AbstractViewIos<S>(viewId, app, scope) {

    private var controller: UIAlertController? = null

    /** Whether the controller was handed to UIKit. */
    private var presented = false

    /** Whether the user answered with one of its buttons: it then leaves the screen on its own. */
    private var answered = false

    /** The title on screen: the scope's own, or the view's default. */
    protected abstract fun titleText(): String

    /** The message on screen. */
    protected abstract fun messageText(): String

    /** The buttons, each with what it calls in the scope. */
    protected abstract fun buttons(): List<UIAlertAction>

    /** Nothing of this view is part of the screen's layout: the dialog is the controller. */
    override fun createView(): UIView = UIView()

    override fun doUpdate() {
        val current = controller
        if (current != null) {
            current.title = titleText()
            current.message = messageText()
            return
        }
        val made = UIAlertController.alertControllerWithTitle(titleText(), messageText(), UIAlertControllerStyleAlert)
        buttons().forEach(made::addAction)
        controller = made
        dispatch_async(dispatch_get_main_queue()) { presentWhenFree() }
    }

    /** A button of the dialog: it leaves the screen, and [answer] runs as an action. */
    protected fun button(title: String, cancel: Boolean, context: String, answer: suspend () -> Unit): UIAlertAction =
        UIAlertAction.actionWithTitle(title, if (cancel) UIAlertActionStyleCancel else UIAlertActionStyleDefault) { _ ->
            if (!answered && !released) {
                answered = true
                safeAction(context, answer)
            }
        }

    /** Presents the controller over the topmost one, once no other is on its way in or out. */
    private fun presentWhenFree() {
        val made = controller ?: return
        if (released || presented) return
        val top = topController()
        if (top == null || top.beingDismissed || top.beingPresented) {
            dispatch_after(dispatch_time(DISPATCH_TIME_NOW, 100L * NSEC_PER_MSEC.toLong()), dispatch_get_main_queue()) {
                presentWhenFree()
            }
            return
        }
        presented = true
        top.presentViewController(made, animated = true, completion = null)
    }

    /** The controller on top of the window that shows the root view. */
    private fun topController(): UIViewController? {
        var top = app.viewOf(app.rootScope).rootView.window?.rootViewController ?: return null
        while (true) top = top.presentedViewController ?: return top
    }

    override fun onRelease() {
        val made = controller ?: return
        controller = null
        if (presented && !answered) made.dismissViewControllerAnimated(true, completion = null)
    }
}

/** A [ConfirmScope]: "No" (the cancel button) and "Yes". */
class ConfirmViewIos(app: IosNativeStoreApplication, scope: ConfirmScope<Message>) :
    DialogViewIos<ConfirmScope<Message>>("confirm-view", app, scope) {

    override fun titleText(): String = scope.title?.let(::textOf) ?: messages.dialogConfirmTitle()

    override fun messageText(): String = textOf(scope.message)

    override fun buttons(): List<UIAlertAction> = listOf(
        button(messages.dialogNo(), cancel = true, context = "confirm-no") { scope.onNo() },
        button(messages.dialogYes(), cancel = false, context = "confirm-yes") { scope.onYes() },
    )
}

/** An [AlertScope]: "OK"; the severity picks the default title. */
class AlertViewIos(app: IosNativeStoreApplication, scope: AlertScope<Message>) :
    DialogViewIos<AlertScope<Message>>("alert-view", app, scope) {

    override fun titleText(): String = scope.title?.let(::textOf) ?: when (scope.severity) {
        AlertSeverity.INFO -> messages.dialogAlertTitleInfo()
        AlertSeverity.SUCCESS -> messages.dialogAlertTitleSuccess()
        AlertSeverity.WARNING -> messages.dialogAlertTitleWarning()
        AlertSeverity.ERROR -> messages.dialogAlertTitleError()
    }

    override fun messageText(): String = textOf(scope.message)

    override fun buttons(): List<UIAlertAction> = listOf(
        button(messages.commonOk(), cancel = false, context = "alert-close") { scope.onClose() },
    )
}
