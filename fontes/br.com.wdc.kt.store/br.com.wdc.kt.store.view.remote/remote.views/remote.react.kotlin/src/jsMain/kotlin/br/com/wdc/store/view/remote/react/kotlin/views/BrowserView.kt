package br.com.wdc.store.view.remote.react.kotlin.views

import br.com.wdc.store.i18n.*
import br.com.wdc.store.view.remote.react.kotlin.util.messages
import br.com.wdc.framework.cube.remote.bridge.react.RemoteViewProps
import br.com.wdc.framework.cube.remote.bridge.react.remoteView
import br.com.wdc.framework.cube.remote.bridge.react.useView
import br.com.wdc.store.design.StoreTokens
import mui.material.Alert
import mui.material.AlertTitle
import mui.material.Box
import mui.material.Button
import mui.material.ButtonColor
import mui.material.CircularProgress
import mui.material.LinearProgress
import mui.material.Link
import mui.material.LinkUnderline
import mui.material.Size
import mui.material.Typography
import mui.material.styles.TypographyVariant
import mui.system.sx
import react.FC
import react.Fragment
import react.Key
import react.Props
import react.create
import react.dom.html.ReactHTML.span
import web.cssom.*

// :: Events of the browser view
private const val ON_ALERT_OK = 1

/**
 * The browser tab: the progress bar while a request waits, the "not connected" bar while the bridge reconnects, the
 * host's alert, and the content (the root view).
 */
val BrowserView = FC<RemoteViewProps> { props ->
    val bridge = useBridge()
    val scope = bridge.useView(props.vsid)

    // Keyed children: a bar that comes and goes must not shift the content, which would remount the whole page
    Box {
        if (scope.boolean("submitting")) {
            LinearProgress {
                key = Key("submitting")
                sx {
                    position = Position.fixed
                    top = 0.px
                    left = 0.px
                    right = 0.px
                    zIndex = integer(9999)
                }
            }
        }

        scope.obj("error")?.let { error ->
            ConnectionAlert {
                key = Key("connection")
                delay = error.int("delay") ?: 0
                onReconnectNow = { bridge.connect() }
            }
        }

        scope.obj("alertMessage")?.let { alert ->
            AppAlert {
                key = Key("alert")
                code = alert.int("id") ?: 0
                args = alert.strings("args").toTypedArray()
                stopped = bridge.outdated
                onDismiss = { bridge.submit(props.vsid, ON_ALERT_OK) }
            }
        }

        val contentViewId = scope.viewId("content")
        if (contentViewId != null) {
            Fragment {
                key = Key("content")
                remoteView(contentViewId)
            }
        } else {
            Box {
                key = Key("loading")
                sx {
                    display = Display.flex
                    justifyContent = JustifyContent.center
                    alignItems = AlignItems.center
                    minHeight = 100.vh
                }
                CircularProgress()
            }
        }
    }
}

// :: The host's alert

private external interface AppAlertProps : Props {
    var code: Int
    var args: Array<String>
    /** The page stopped: the alert is the bridge's own, its text in its first argument, and its OK reloads the page. */
    var stopped: Boolean
    var onDismiss: () -> Unit
}

/** The host's alert of an unexpected error ([br.com.wdc.framework.cube.remote.RemoteBrowserPresenter]). */
private const val ALERT_UNEXPECTED_ERROR = -1

private val AppAlert = FC<AppAlertProps> { props ->
    val args = props.args
    val message: String
    var detail: String? = null
    when (props.code) {
        // the host's unexpected error, its argument the cause's message; or, when the page stopped, the bridge's own
        ALERT_UNEXPECTED_ERROR -> {
            val first = args.getOrNull(0)?.takeIf { it.isNotEmpty() }
            message = when {
                props.stopped -> first ?: messages.errorUnexpected()
                first != null -> messages.errorUnexpectedWithCause(first)
                else -> messages.errorUnexpected()
            }
        }
        -2 -> {
            message = messages.connectionUriNotReachable(args.getOrNull(0))
            detail = args.getOrNull(1)
        }
        else -> message = args.getOrNull(0) ?: messages.errorUnexpected()
    }

    Alert {
        severity = "warning"
        sx { margin = StoreTokens.Spacing.Lg.px }
        action = Button.create {
            color = ButtonColor.inherit
            size = Size.small
            onClick = { props.onDismiss() }
            +messages.alertOk()
        }
        AlertTitle { +messages.alertTitle() }
        +message
        if (!detail.isNullOrEmpty()) {
            Typography {
                variant = TypographyVariant.body2
                sx { marginTop = StoreTokens.Spacing.Sm.px }
                +detail
            }
        }
    }
}

// :: The "not connected" bar

private external interface ConnectionAlertProps : Props {
    var delay: Int
    var onReconnectNow: () -> Unit
}

private val ConnectionAlert = FC<ConnectionAlertProps> { props ->
    Box {
        sx { textAlign = TextAlign.center }
        Alert {
            severity = "warning"
            asDynamic().icon = false
            sx {
                display = Display.inlineFlex
                borderRadius = "0 0 ${StoreTokens.Radius.Xs}px ${StoreTokens.Radius.Xs}px".unsafeCast<BorderRadius>()
                paddingTop = 0.px
                paddingBottom = 0.px
                paddingLeft = StoreTokens.Spacing.Md.px
                paddingRight = StoreTokens.Spacing.Md.px
            }

            Typography {
                component = span
                variant = TypographyVariant.body2
                sx { fontWeight = FontWeight.bold }
                +messages.connectionNotConnected()
            }
            +" "
            if (props.delay > 0) {
                var seconds = props.delay / 1000
                var minutes = 0
                if (seconds > 60) {
                    minutes = seconds / 60
                    seconds -= minutes * 60
                }
                Typography {
                    component = span
                    variant = TypographyVariant.body2
                    +(if (minutes > 0) messages.connectionReconnectingInMinutes(minutes, seconds) else messages.connectionReconnectingInSeconds(seconds))
                }
                +" "
                Link {
                    asDynamic().component = "button"
                    variant = TypographyVariant.body2
                    underline = LinkUnderline.always
                    onClick = { props.onReconnectNow() }
                    sx { cursor = Cursor.pointer; marginLeft = StoreTokens.Spacing.Sm.px }
                    +messages.connectionRetryNow()
                }
            } else {
                Typography {
                    component = span
                    variant = TypographyVariant.body2
                    +messages.connectionReconnectingNow()
                }
            }
            +"."
        }
    }
}
