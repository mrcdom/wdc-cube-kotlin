package br.com.wdc.store.nativeui.web.views

import br.com.wdc.store.nativeui.web.util.messages
import br.com.wdc.store.nativeui.web.util.show
import br.com.wdc.store.presentation.presenter.RootScope
import br.com.wdc.store.nativeui.web.bridge.RenderSlot
import br.com.wdc.store.nativeui.web.bridge.ScopeProps
import br.com.wdc.store.nativeui.web.bridge.useScope
import mui.material.Alert
import mui.material.AlertVariant
import mui.material.Box
import mui.material.Snackbar
import mui.system.sx
import react.FC
import react.Key
import react.useEffect
import react.useRef
import react.useState
import web.cssom.*

/** How long the toast of an unexpected error stays. */
private const val TOAST_MILLIS = 6000

private class Toast(val seq: Int, val text: String)

/**
 * The root place: its content, the confirmation or alert over it ([RootScope.dialog], a view of its own from the
 * catalog), and the unexpected errors as a passing toast over it. A toast is shown when the count of errors changes
 * ([RootScope.errorSeq]), not when the root is drawn again for another reason; the same message twice is two toasts.
 * The screen stays as it was, and the view never writes to the scope.
 */
val RootView = FC<ScopeProps<RootScope>> { props ->
    val scope = useScope(props.scope)

    val seq = scope.errorSeq
    val seen = useRef(seq)
    var toast by useState<Toast?>(null)
    useEffect(seq) {
        if (seq != seen.current) {
            seen.current = seq
            val text = scope.errorMessage?.let(messages::show)
            if (!text.isNullOrBlank()) toast = Toast(seq, text)
        }
    }

    Box {
        sx {
            position = Position.relative
            minHeight = 100.vh
            display = Display.flex
            flexDirection = FlexDirection.column
        }

        RenderSlot { this.scope = scope.content }

        // The confirmation or alert on screen (ConfirmView, AlertView): a modal dialog over the content
        RenderSlot { this.scope = scope.dialog }

        Snackbar {
            key = toast?.seq?.let { Key(it.toString()) }
            open = toast != null
            autoHideDuration = TOAST_MILLIS
            // at the top, over the content, as in the other web clients
            anchorOrigin = js("({ vertical: 'top', horizontal: 'center' })")
            onClose = { _, _ -> toast = null }
            Alert {
                severity = "error"
                variant = AlertVariant.filled
                onClose = { toast = null }
                +(toast?.text ?: "")
            }
        }
    }
}
