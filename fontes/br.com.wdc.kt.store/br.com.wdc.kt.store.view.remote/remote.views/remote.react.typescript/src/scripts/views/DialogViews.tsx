import React from 'react'
import Button from '@mui/material/Button'
import Dialog from '@mui/material/Dialog'
import DialogActions from '@mui/material/DialogActions'
import DialogContent from '@mui/material/DialogContent'
import DialogContentText from '@mui/material/DialogContentText'
import DialogTitle from '@mui/material/DialogTitle'
import Stack from '@mui/material/Stack'
import CheckCircleIcon from '@mui/icons-material/CheckCircle'
import ErrorIcon from '@mui/icons-material/Error'
import InfoIcon from '@mui/icons-material/Info'
import WarningIcon from '@mui/icons-material/Warning'
import bridge, { BaseViewClass, type ViewProps } from 'wdc-cube-remote-bridge-react'
import { Colors, toPx } from '@root/theme'
import { StoreTokens } from '@root/tokens'
import { messages, translate, type ScopeMessage } from '@root/i18n'
import type { MessageKey } from '@root/messages'

// :: Events

// of the confirmation: closing it any other way (Escape, a click outside) is no
const ON_YES = 1
const ON_NO = 2

// of the alert: closed by its button or any other way
const ON_CLOSE = 1

const TITLE_ID = 'store-dialog-title'
const MESSAGE_ID = 'store-dialog-message'

const paperSx = { borderRadius: toPx(StoreTokens.radius.md), minWidth: 320 }

// :: Confirmation

/** The framework's `ConfirmScope`: a question answered yes or no. */
export type ConfirmScope = {
  title?: ScopeMessage
  message?: ScopeMessage
}

/** A question over the screen: "No" and "Yes", the answer the user gives being an event of its view. */
class ConfirmViewClass extends BaseViewClass<ViewProps, ConfirmScope> {
  override render() {
    const { scope } = this
    return (
      <Dialog
        open
        onClose={this.emitNo}
        aria-labelledby={TITLE_ID}
        aria-describedby={MESSAGE_ID}
        slotProps={{ paper: { role: 'alertdialog', 'aria-modal': true, sx: paperSx } }}
      >
        <DialogTitle id={TITLE_ID}>{translate(scope.title) ?? messages.text('dialog.confirmTitle')}</DialogTitle>
        <DialogContent>
          <DialogContentText id={MESSAGE_ID}>{translate(scope.message)}</DialogContentText>
        </DialogContent>
        <DialogActions sx={{ px: 3, pb: 2 }}>
          <Button variant="outlined" color="secondary" onClick={this.emitNo}>
            {messages.text('dialog.no')}
          </Button>
          <Button variant="contained" color="primary" onClick={this.emitYes} autoFocus>
            {messages.text('dialog.yes')}
          </Button>
        </DialogActions>
      </Dialog>
    )
  }

  readonly emitYes = () => {
    bridge.submit(this.vsid, ON_YES)
  }

  readonly emitNo = () => {
    bridge.submit(this.vsid, ON_NO)
  }
}

export const ConfirmView = BaseViewClass.FC(ConfirmViewClass, '3c7f1a9d5e20')

// :: Alert

/** The framework's `AlertSeverity`, by its name. */
export type AlertSeverity = 'INFO' | 'SUCCESS' | 'WARNING' | 'ERROR'

/** The framework's `AlertScope`: a notice the user closes. */
export type AlertScope = {
  severity?: AlertSeverity
  title?: ScopeMessage
  message?: ScopeMessage
}

/** How each severity reads: its icon, its colour (a design token, or the theme's for a warning) and its own title. */
const SEVERITIES: Record<AlertSeverity, { Icon: typeof InfoIcon; color: string; title: MessageKey }> = {
  INFO: { Icon: InfoIcon, color: Colors.Primary, title: 'dialog.alertTitleInfo' },
  SUCCESS: { Icon: CheckCircleIcon, color: Colors.SuccessColor, title: 'dialog.alertTitleSuccess' },
  WARNING: { Icon: WarningIcon, color: 'warning.main', title: 'dialog.alertTitleWarning' },
  ERROR: { Icon: ErrorIcon, color: Colors.Error, title: 'dialog.alertTitleError' },
}

/** A notice over the screen, with its severity's icon and colour, closed by "OK". */
class AlertViewClass extends BaseViewClass<ViewProps, AlertScope> {
  override render() {
    const { scope } = this
    const severity = SEVERITIES[scope.severity ?? 'INFO'] ?? SEVERITIES.INFO
    const { Icon } = severity
    return (
      <Dialog
        open
        onClose={this.emitClose}
        aria-labelledby={TITLE_ID}
        aria-describedby={MESSAGE_ID}
        slotProps={{
          paper: {
            role: scope.severity === 'ERROR' || scope.severity === 'WARNING' ? 'alertdialog' : 'dialog',
            'aria-modal': true,
            sx: paperSx,
          },
        }}
      >
        <DialogTitle id={TITLE_ID}>
          <Stack direction="row" spacing={1} sx={{ alignItems: 'center' }}>
            <Icon sx={{ color: severity.color }} />
            <span>{translate(scope.title) ?? messages.text(severity.title)}</span>
          </Stack>
        </DialogTitle>
        <DialogContent>
          <DialogContentText id={MESSAGE_ID}>{translate(scope.message)}</DialogContentText>
        </DialogContent>
        <DialogActions sx={{ px: 3, pb: 2 }}>
          <Button variant="contained" color="primary" onClick={this.emitClose} autoFocus>
            {messages.text('common.ok')}
          </Button>
        </DialogActions>
      </Dialog>
    )
  }

  readonly emitClose = () => {
    bridge.submit(this.vsid, ON_CLOSE)
  }
}

export const AlertView = BaseViewClass.FC(AlertViewClass, 'a1e27b04c9d6')
