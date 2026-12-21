package br.com.wdc.store.view.compose.views

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import br.com.wdc.framework.cube.AlertScope
import br.com.wdc.framework.cube.AlertSeverity
import br.com.wdc.framework.cube.ConfirmScope
import br.com.wdc.store.design.StoreTokens
import br.com.wdc.store.i18n.*
import br.com.wdc.store.presentation.i18n.Message
import br.com.wdc.store.view.compose.bridge.safeCall
import br.com.wdc.store.view.compose.bridge.useScope
import br.com.wdc.store.view.compose.i18n.LocalMessages
import br.com.wdc.store.view.compose.i18n.text
import br.com.wdc.store.view.compose.theme.SuccessColor

/** The Store's dialogs carry its messages ([br.com.wdc.store.presentation.presenter.RootPresenter.dialogs]). */
private fun Messages.textOf(message: Any?): String? = (message as Message?)?.let { text(it) }

/**
 * A question answered yes or no, over the screen ([br.com.wdc.store.presentation.presenter.RootScope.dialog]).
 * Closing it any other way (Escape, a click outside, the back button) is no. It stays until the presenter takes it
 * away: an answer that comes twice counts once.
 */
@Composable
fun ConfirmView(scope: ConfirmScope<*>) {
    val messages = LocalMessages.current
    useScope(scope)

    AlertDialog(
        onDismissRequest = { safeCall { scope.onNo() } },
        shape = RoundedCornerShape(StoreTokens.Radius.Lg.dp),
        title = {
            Text(
                messages.textOf(scope.title) ?: messages.dialogConfirmTitle(),
                fontWeight = FontWeight.Bold,
            )
        },
        text = { Text(messages.textOf(scope.message).orEmpty()) },
        dismissButton = {
            OutlinedButton(
                onClick = { safeCall { scope.onNo() } },
                shape = RoundedCornerShape(StoreTokens.Radius.Md.dp),
            ) {
                Text(messages.dialogNo(), fontWeight = FontWeight.Medium)
            }
        },
        confirmButton = {
            Button(
                onClick = { safeCall { scope.onYes() } },
                shape = RoundedCornerShape(StoreTokens.Radius.Md.dp),
            ) {
                Text(messages.dialogYes(), fontWeight = FontWeight.Bold)
            }
        },
    )
}

/**
 * A notice over the screen ([br.com.wdc.store.presentation.presenter.RootScope.dialog]), with an icon and a colour
 * for its severity. Closing it any other way (Escape, a click outside, the back button) is closing it.
 */
@Composable
fun AlertView(scope: AlertScope<*>) {
    val messages = LocalMessages.current
    useScope(scope)

    val severity = scope.severity
    val (icon, tint) = severityLook(severity)
    val defaultTitle = when (severity) {
        AlertSeverity.INFO -> messages.dialogAlertTitleInfo()
        AlertSeverity.SUCCESS -> messages.dialogAlertTitleSuccess()
        AlertSeverity.WARNING -> messages.dialogAlertTitleWarning()
        AlertSeverity.ERROR -> messages.dialogAlertTitleError()
    }

    AlertDialog(
        onDismissRequest = { safeCall { scope.onClose() } },
        shape = RoundedCornerShape(StoreTokens.Radius.Lg.dp),
        icon = { Icon(icon, contentDescription = null, tint = tint) },
        iconContentColor = tint,
        title = {
            Text(messages.textOf(scope.title) ?: defaultTitle, fontWeight = FontWeight.Bold)
        },
        text = { Text(messages.textOf(scope.message).orEmpty()) },
        confirmButton = {
            Button(
                onClick = { safeCall { scope.onClose() } },
                shape = RoundedCornerShape(StoreTokens.Radius.Md.dp),
            ) {
                Text(messages.commonOk(), fontWeight = FontWeight.Bold)
            }
        },
    )
}

/** The icon and colour of each severity, from the design tokens (there is no warning colour: it takes the secondary). */
@Composable
private fun severityLook(severity: AlertSeverity): Pair<ImageVector, Color> = when (severity) {
    AlertSeverity.INFO -> Icons.Filled.Info to MaterialTheme.colorScheme.primary
    AlertSeverity.SUCCESS -> Icons.Filled.CheckCircle to SuccessColor
    AlertSeverity.WARNING -> Icons.Filled.Warning to MaterialTheme.colorScheme.secondary
    AlertSeverity.ERROR -> Icons.Filled.Error to MaterialTheme.colorScheme.error
}
