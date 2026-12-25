package br.com.wdc.store.view.remote.react.kotlin.views

import br.com.wdc.framework.cube.remote.bridge.react.RemoteViewProps
import br.com.wdc.framework.cube.remote.bridge.react.remoteView
import br.com.wdc.framework.cube.remote.bridge.react.useView
import br.com.wdc.store.design.StoreTokens
import br.com.wdc.store.i18n.*
import br.com.wdc.store.view.remote.react.kotlin.contract.presenter.useRootScope
import br.com.wdc.store.view.remote.react.kotlin.util.messages
import br.com.wdc.store.view.remote.react.kotlin.util.text
import mui.material.Alert
import mui.material.AlertVariant
import mui.material.Box
import mui.material.Snackbar
import mui.system.sx
import react.FC
import react.Fragment
import react.Key
import react.useEffect
import react.useRef
import react.useState
import web.cssom.px

/** How long the toast of an unexpected error stays. */
private const val TOAST_MILLIS = 6000

private class Toast(val seq: Int, val text: String)

/**
 * The root place: its content (the login or the home), the confirmation or alert over it (`dialogViewId`, one at a
 * time), and the unexpected errors as a passing toast over it. A toast
 * is shown when the count of errors changes (`errorSeq`), not when the root is drawn again for another reason; the
 * same message twice is two toasts. The screen stays as it was: the action failed and nothing changed.
 */
val RootView = FC<RemoteViewProps> { props ->
    val (state, _) = useRootScope(props)

    val seq = state.errorSeq ?: 0
    val errorMessage = state.errorMessage?.text()
    val seen = useRef(seq)
    var toast by useState<Toast?>(null)
    useEffect(seq) {
        if (seq != seen.current) {
            seen.current = seq
            if (!errorMessage.isNullOrEmpty()) toast = Toast(seq, errorMessage)
        }
    }

    val contentViewId = state.contentViewId
    if (contentViewId != null) {
        remoteView(contentViewId)
    } else {
        Box {
            sx { margin = StoreTokens.Spacing.Lg.px }
            Alert {
                severity = "error"
                +messages.homeMissingContent()
            }
        }
    }

    // keyed by its view: a dialog that follows another is a view of its own
    state.dialogViewId?.let { dialogViewId ->
        Fragment {
            key = Key(dialogViewId)
            remoteView(dialogViewId)
        }
    }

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
