import React from 'react'
import Alert from '@mui/material/Alert'
import Box from '@mui/material/Box'
import Snackbar from '@mui/material/Snackbar'
import bridge, { BaseViewClass, type ViewProps } from 'wdc-cube-remote-bridge-react'
import { messages, translate, type ScopeMessage } from '@root/i18n'

export type RootScope = {
  contentViewId?: string
  /** the confirmation or alert on screen, over the content (`ConfirmView`, `AlertView`) */
  dialogViewId?: string
  errorMessage?: ScopeMessage
  errorSeq?: number
}

/** How long the toast of an unexpected error stays. */
const TOAST_MILLIS = 6000

/**
 * The root place: its content, the confirmation or alert over it (`dialogViewId`, one at a time), and the unexpected errors as a passing toast over it. A toast is shown when the count of
 * errors changes (`errorSeq`), not when the root is drawn again for another reason; the same message twice is two
 * toasts. The screen stays as it was: the action failed and nothing changed.
 */
class RootViewClass extends BaseViewClass<ViewProps, RootScope> {
  override render({ className }: ViewProps) {
    const { scope } = this
    const seq = scope.errorSeq ?? 0
    // oxlint-disable-next-line react-hooks/rules-of-hooks -- render() runs as the body of BaseViewClass.FC
    const seen = React.useRef(seq)
    // oxlint-disable-next-line react-hooks/rules-of-hooks -- render() runs as the body of BaseViewClass.FC
    const [toast, setToast] = React.useState<{ seq: number; text: string } | null>(null)
    // oxlint-disable-next-line react-hooks/rules-of-hooks -- render() runs as the body of BaseViewClass.FC
    React.useEffect(() => {
      if (seq !== seen.current) {
        seen.current = seq
        if (scope.errorMessage) setToast({ seq, text: translate(scope.errorMessage) ?? '' })
      }
    }, [seq, scope.errorMessage])

    const content = scope.contentViewId ? (
      bridge.createView(scope.contentViewId)
    ) : (
      <Box className={className} sx={{ m: 2 }}>
        <Alert severity="error">{messages.text('browser.missingHomeContent')}</Alert>
      </Box>
    )

    return (
      <>
        {content}
        {scope.dialogViewId && (
          <React.Fragment key={scope.dialogViewId}>{bridge.createView(scope.dialogViewId)}</React.Fragment>
        )}
        <Snackbar
          key={toast?.seq}
          open={toast !== null}
          autoHideDuration={TOAST_MILLIS}
          onClose={() => setToast(null)}
          anchorOrigin={{ vertical: 'top', horizontal: 'center' }}
        >
          <Alert severity="error" variant="filled" onClose={() => setToast(null)}>
            {toast?.text}
          </Alert>
        </Snackbar>
      </>
    )
  }
}

export default BaseViewClass.FC(RootViewClass, 'f2d345c4a610')
