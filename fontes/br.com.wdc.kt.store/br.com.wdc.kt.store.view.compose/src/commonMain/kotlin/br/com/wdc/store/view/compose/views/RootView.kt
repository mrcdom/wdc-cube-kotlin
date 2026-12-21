package br.com.wdc.store.view.compose.views

import br.com.wdc.store.presentation.presenter.RootScope
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import br.com.wdc.store.design.StoreTokens
import br.com.wdc.store.view.compose.bridge.useScope
import br.com.wdc.store.view.compose.bridge.RenderSlot
import br.com.wdc.store.i18n.*
import br.com.wdc.store.view.compose.i18n.LocalMessages
import br.com.wdc.store.view.compose.i18n.text

/**
 * The root place: its content, the confirmation or alert over it ([RootScope.dialog], a view of its own from the
 * catalog), and the unexpected errors as a passing snackbar over it. One is shown when the count of errors changes
 * ([RootScope.errorSeq]), not when the root is drawn again for another reason; the same message twice is two. The
 * screen stays as it was, and the view never writes to the scope.
 */
@Composable
fun RootView(scope: RootScope) {
    val messages = LocalMessages.current
    useScope(scope)

    val snackbar = remember { SnackbarHostState() }
    // the count when this view was made: an error from before it is not shown again
    var seen by remember { mutableIntStateOf(scope.errorSeq) }
    val seq = scope.errorSeq
    LaunchedEffect(seq) {
        if (seq != seen) {
            seen = seq
            val text = scope.errorMessage?.let(messages::text)
            // a new error takes the place of the one showing: this effect starts again, and the old one is cancelled
            if (!text.isNullOrBlank()) snackbar.showSnackbar(message = text, withDismissAction = true)
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        // Render the view of the first level
        RenderSlot(scope.content)

        // The confirmation or alert on screen (ConfirmView, AlertView): a modal window over the content
        RenderSlot(scope.dialog)

        SnackbarHost(
            hostState = snackbar,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(StoreTokens.Spacing.Lg.dp),
        )
    }
}
