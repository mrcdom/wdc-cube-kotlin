package br.com.wdc.store.view.remote.react.kotlin.views

import br.com.wdc.framework.cube.remote.bridge.react.RemoteViewProps
import br.com.wdc.framework.cube.remote.bridge.react.useView
import br.com.wdc.store.design.StoreTokens
import br.com.wdc.store.i18n.*
import br.com.wdc.store.view.remote.react.kotlin.contract.br.com.wdc.framework.cube.AlertSeverity
import br.com.wdc.store.view.remote.react.kotlin.contract.br.com.wdc.framework.cube.useAlertScope
import br.com.wdc.store.view.remote.react.kotlin.contract.br.com.wdc.framework.cube.useConfirmScope
import br.com.wdc.store.view.remote.react.kotlin.theme.StoreColors
import br.com.wdc.store.view.remote.react.kotlin.theme.jsObject
import br.com.wdc.store.view.remote.react.kotlin.util.messages
import br.com.wdc.store.view.remote.react.kotlin.util.text
import mui.icons.material.CheckCircle
import mui.icons.material.Error as ErrorIcon
import mui.icons.material.Info
import mui.icons.material.SvgIconComponent
import mui.icons.material.Warning
import mui.material.Button
import mui.material.ButtonColor
import mui.material.ButtonVariant
import mui.material.Dialog
import mui.material.DialogActions
import mui.material.DialogContent
import mui.material.DialogContentText
import mui.material.DialogTitle
import mui.material.Stack
import mui.material.StackDirection
import mui.system.responsive
import mui.system.sx
import react.ChildrenBuilder
import react.FC
import react.dom.html.ReactHTML.span
import web.cssom.AlignItems
import web.cssom.Color
import web.cssom.px
import web.dom.ElementId

private val TITLE_ID = ElementId("store-dialog-title")
private val MESSAGE_ID = ElementId("store-dialog-message")

/**
 * The modal both dialogs share: [close] for Escape and a click outside, the paper with [role] and `aria-modal`, and
 * the title and message tied to it for assistive technology.
 */
private fun ChildrenBuilder.storeDialog(role: String, close: () -> Unit, body: ChildrenBuilder.() -> Unit) {
    Dialog {
        open = true
        onClose = { _, _ -> close() }
        asDynamic()["aria-labelledby"] = TITLE_ID
        asDynamic()["aria-describedby"] = MESSAGE_ID
        asDynamic().slotProps = jsObject(
            "paper" to jsObject(
                "role" to role,
                "aria-modal" to true,
                "sx" to jsObject("borderRadius" to "${StoreTokens.Radius.Md}px", "minWidth" to 320),
            ),
        )
        body()
    }
}

private fun ChildrenBuilder.dialogMessage(text: String?) {
    DialogContent {
        DialogContentText {
            id = MESSAGE_ID
            +(text ?: "")
        }
    }
}

/** The framework's `ConfirmScope`: a question over the screen, "No" and "Yes" sent as events of its view. */
val ConfirmView = FC<RemoteViewProps> { props ->
    val (state, send) = useConfirmScope(props)
    // closing it any other way (Escape, a click outside) is no
    val no = { send.onNo() }

    storeDialog(role = "alertdialog", close = no) {
        DialogTitle {
            id = TITLE_ID
            +(state.title?.text() ?: messages.dialogConfirmTitle())
        }
        dialogMessage(state.message?.text())
        DialogActions {
            sx { paddingLeft = StoreTokens.Spacing.Xl.px; paddingRight = StoreTokens.Spacing.Xl.px; paddingBottom = StoreTokens.Spacing.Lg.px }
            Button {
                variant = ButtonVariant.outlined
                color = ButtonColor.secondary
                onClick = { no() }
                +messages.dialogNo()
            }
            Button {
                variant = ButtonVariant.contained
                color = ButtonColor.primary
                autoFocus = true
                onClick = { send.onYes() }
                +messages.dialogYes()
            }
        }
    }
}

/** How a severity reads: icon, color and its own title. */
private class Severity(val icon: SvgIconComponent, val color: String, val title: () -> String)

private fun severityOf(severity: AlertSeverity): Severity = when (severity) {
    AlertSeverity.INFO -> Severity(Info, StoreColors.Primary) { messages.dialogAlertTitleInfo() }
    AlertSeverity.SUCCESS -> Severity(CheckCircle, StoreColors.SuccessColor) { messages.dialogAlertTitleSuccess() }
    // no warning color among the design tokens: the theme's
    AlertSeverity.WARNING -> Severity(Warning, "warning.main") { messages.dialogAlertTitleWarning() }
    AlertSeverity.ERROR -> Severity(ErrorIcon, StoreColors.Error) { messages.dialogAlertTitleError() }
}

/** The framework's `AlertScope`: a notice over the screen, with its severity's icon and color, closed by "OK". */
val AlertView = FC<RemoteViewProps> { props ->
    val (state, send) = useAlertScope(props)
    // a severity this client does not know reads as information
    val kind = state.severity ?: AlertSeverity.INFO
    val severity = severityOf(kind)
    // closed by its button or any other way
    val close = { send.onClose() }
    val urgent = kind == AlertSeverity.WARNING || kind == AlertSeverity.ERROR

    storeDialog(role = if (urgent) "alertdialog" else "dialog", close = close) {
        DialogTitle {
            id = TITLE_ID
            Stack {
                direction = responsive(StackDirection.row)
                spacing = responsive(1)
                sx { alignItems = AlignItems.center }
                severity.icon { sx { color = severity.color.unsafeCast<Color>() } }
                span { +(state.title?.text() ?: severity.title()) }
            }
        }
        dialogMessage(state.message?.text())
        DialogActions {
            sx { paddingLeft = StoreTokens.Spacing.Xl.px; paddingRight = StoreTokens.Spacing.Xl.px; paddingBottom = StoreTokens.Spacing.Lg.px }
            Button {
                variant = ButtonVariant.contained
                color = ButtonColor.primary
                autoFocus = true
                onClick = { close() }
                +messages.alertOk()
            }
        }
    }
}
