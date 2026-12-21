package br.com.wdc.store.nativeui.web.views

import br.com.wdc.framework.cube.AlertScope
import br.com.wdc.framework.cube.AlertSeverity
import br.com.wdc.framework.cube.ConfirmScope
import br.com.wdc.store.design.StoreTokens
import br.com.wdc.store.i18n.*
import br.com.wdc.store.nativeui.web.bridge.ScopeProps
import br.com.wdc.store.nativeui.web.bridge.safeCall
import br.com.wdc.store.nativeui.web.bridge.useScope
import br.com.wdc.store.nativeui.web.theme.StoreColors
import br.com.wdc.store.nativeui.web.theme.jsObject
import br.com.wdc.store.nativeui.web.util.messages
import br.com.wdc.store.nativeui.web.util.show
import br.com.wdc.store.presentation.i18n.Message
import mui.icons.material.CheckCircle
import mui.icons.material.Info
import mui.icons.material.Warning
import mui.material.Button
import mui.material.ButtonVariant
import mui.material.Dialog
import mui.material.DialogActions
import mui.material.DialogContent
import mui.material.DialogContentText
import mui.material.DialogTitle
import mui.system.sx
import react.FC
import react.Props
import react.PropsWithChildren
import react.useId
import web.cssom.*
import mui.icons.material.Error as ErrorIcon

/** The Store's dialogs carry its messages ([br.com.wdc.store.presentation.presenter.RootPresenter.dialogs]). */
private fun textOf(message: Any?): String? = (message as Message?)?.let(messages::show)

/** What the dialogs share: a modal window over the screen, labelled by its title and described by its message. */
private external interface DialogFrameProps : PropsWithChildren {
    var title: String
    var message: String

    /** Escape, a click outside: what the dialog's own way out means. */
    var onDismiss: () -> Unit

    /** An alert's severity: its icon goes before the title. */
    var severity: AlertSeverity?
}

/**
 * A MUI `Dialog`: `role="dialog"` with `aria-modal`, the focus held inside while it is open and given back when it
 * goes, Escape and a click on the backdrop reported as [DialogFrameProps.onDismiss]. It is open while it is on screen:
 * the presenter takes it away (the root's slot draws nothing), not the view.
 */
private val DialogFrame = FC<DialogFrameProps> { props ->
    val titleId = useId()
    val messageId = useId()

    Dialog {
        open = true
        onClose = { _, _ -> props.onDismiss() }
        asDynamic()["aria-labelledby"] = titleId
        asDynamic()["aria-describedby"] = messageId
        asDynamic().PaperProps = jsObject(
            "aria-modal" to "true",
            "sx" to jsObject("borderRadius" to "${StoreTokens.Radius.Lg}px", "minWidth" to "280px"),
        )

        DialogTitle {
            id = titleId
            // a flex row of the heading itself: no block element inside the h2
            sx {
                fontWeight = FontWeight.bold
                display = Display.flex
                alignItems = AlignItems.center
                gap = StoreTokens.Spacing.Sm.px
            }
            props.severity?.let { severity -> SeverityIcon { this.severity = severity } }
            +props.title
        }
        DialogContent {
            DialogContentText {
                id = messageId
                sx { color = StoreColors.OnSurface.unsafeCast<Color>() }
                +props.message
            }
        }
        DialogActions {
            sx { padding = Padding(0.px, StoreTokens.Spacing.Xl.px, StoreTokens.Spacing.Lg.px, StoreTokens.Spacing.Xl.px) }
            +props.children
        }
    }
}

/**
 * A question answered yes or no, over the screen ([br.com.wdc.store.presentation.presenter.RootScope.dialog]).
 * Closing it any other way (Escape, a click outside) is no. "No" takes the focus: Enter does not say yes by
 * accident. An answer that comes twice counts once.
 */
val ConfirmView = FC<ScopeProps<ConfirmScope<*>>> { props ->
    val scope = useScope(props.scope)

    DialogFrame {
        title = textOf(scope.title) ?: messages.dialogConfirmTitle()
        message = textOf(scope.message).orEmpty()
        onDismiss = { safeCall { scope.onNo() } }

        Button {
            variant = ButtonVariant.outlined
            autoFocus = true
            onClick = { safeCall { scope.onNo() } }
            sx { borderRadius = StoreTokens.Radius.Md.px; textTransform = None.none }
            +messages.dialogNo()
        }
        Button {
            variant = ButtonVariant.contained
            onClick = { safeCall { scope.onYes() } }
            sx { borderRadius = StoreTokens.Radius.Md.px; textTransform = None.none }
            +messages.dialogYes()
        }
    }
}

/**
 * A notice over the screen ([br.com.wdc.store.presentation.presenter.RootScope.dialog]), with an icon and a colour
 * for its severity. Closing it any other way (Escape, a click outside) is closing it.
 */
val AlertView = FC<ScopeProps<AlertScope<*>>> { props ->
    val scope = useScope(props.scope)
    val severity = scope.severity

    DialogFrame {
        title = textOf(scope.title) ?: when (severity) {
            AlertSeverity.INFO -> messages.dialogAlertTitleInfo()
            AlertSeverity.SUCCESS -> messages.dialogAlertTitleSuccess()
            AlertSeverity.WARNING -> messages.dialogAlertTitleWarning()
            AlertSeverity.ERROR -> messages.dialogAlertTitleError()
        }
        message = textOf(scope.message).orEmpty()
        onDismiss = { safeCall { scope.onClose() } }
        this.severity = severity

        Button {
            variant = ButtonVariant.contained
            autoFocus = true
            onClick = { safeCall { scope.onClose() } }
            sx { borderRadius = StoreTokens.Radius.Md.px; textTransform = None.none }
            +messages.commonOk()
        }
    }
}

private external interface SeverityIconProps : Props {
    var severity: AlertSeverity
}

/** The icon of each severity, in its colour from the design tokens (there is no warning colour: it takes the secondary). */
private val SeverityIcon = FC<SeverityIconProps> { props ->
    val color = when (props.severity) {
        AlertSeverity.INFO -> StoreColors.Primary
        AlertSeverity.SUCCESS -> StoreColors.SuccessColor
        AlertSeverity.WARNING -> StoreColors.Secondary
        AlertSeverity.ERROR -> StoreColors.Error
    }.unsafeCast<Color>()
    val icon = when (props.severity) {
        AlertSeverity.INFO -> Info
        AlertSeverity.SUCCESS -> CheckCircle
        AlertSeverity.WARNING -> Warning
        AlertSeverity.ERROR -> ErrorIcon
    }
    icon {
        asDynamic()["aria-hidden"] = true
        sx { fontSize = 28.px; this.color = color }
    }
}
