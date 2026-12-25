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
import { BaseViewClass, type ViewProps } from 'wdc-cube-kotlin-remote-bridge-react'
import {
  AlertEmitter,
  ConfirmEmitter,
  type AlertState,
  type ConfirmState,
} from '@root/generated/contract/br/com/wdc/framework/cube/Dialogs'
import { Colors, toPx } from '@root/theme'
import { StoreTokens } from '@root/tokens'
import { messages, translate } from '@root/i18n'
import type { MessageKey } from '@root/messages'

const TITLE_ID = 'store-dialog-title'
const MESSAGE_ID = 'store-dialog-message'

const paperSx = { borderRadius: toPx(StoreTokens.radius.md), minWidth: 320 }

// :: Confirmation

/**
 * A question over the screen: "No" and "Yes", the answer the user gives being an event of its view. Closing it any
 * other way (Escape, a click outside) is no.
 */
class ConfirmViewClass extends BaseViewClass<ViewProps, ConfirmState> {
  readonly send = new ConfirmEmitter(this)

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
    this.send.onYes()
  }

  readonly emitNo = () => {
    this.send.onNo()
  }
}

export const ConfirmView = BaseViewClass.FC(ConfirmViewClass, ConfirmEmitter.CLASS_ID)

// :: Alert

/** The framework's `AlertSeverity`, by its name. */
export type AlertSeverity = 'INFO' | 'SUCCESS' | 'WARNING' | 'ERROR'

/** How each severity reads: its icon, its colour (a design token, or the theme's for a warning) and its own title. */
const SEVERITIES: Record<AlertSeverity, { Icon: typeof InfoIcon; color: string; title: MessageKey }> = {
  INFO: { Icon: InfoIcon, color: Colors.Primary, title: 'dialog.alertTitleInfo' },
  SUCCESS: { Icon: CheckCircleIcon, color: Colors.SuccessColor, title: 'dialog.alertTitleSuccess' },
  WARNING: { Icon: WarningIcon, color: 'warning.main', title: 'dialog.alertTitleWarning' },
  ERROR: { Icon: ErrorIcon, color: Colors.Error, title: 'dialog.alertTitleError' },
}

/** A notice over the screen, with its severity's icon and colour, closed by "OK" or any other way. */
class AlertViewClass extends BaseViewClass<ViewProps, AlertState> {
  readonly send = new AlertEmitter(this)

  override render() {
    const { scope } = this
    // the contract types the severity as a string: a name this view does not know reads as INFO
    const severity = SEVERITIES[(scope.severity ?? 'INFO') as AlertSeverity] ?? SEVERITIES.INFO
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
            {messages.text('alert.ok')}
          </Button>
        </DialogActions>
      </Dialog>
    )
  }

  readonly emitClose = () => {
    this.send.onClose()
  }
}

export const AlertView = BaseViewClass.FC(AlertViewClass, AlertEmitter.CLASS_ID)
