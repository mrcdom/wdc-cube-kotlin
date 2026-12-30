/** An alert of the browser's view: its id (`CLIENT_ALERT_ID` for the bridge's own) and its text's arguments. */
export type BrowserAlert = {
  id: number
  args?: string[]
}

/** The scope of the browser view (instance 0 of `BROWSER_VID`): the root of every screen. */
export type BrowserScope = {
  contentViewId?: string
  submitting?: boolean

  alertMessage?: BrowserAlert | null

  /**
   * The client's own: the connection dropped, and this is the attempt to connect again (the host never sends it). Data
   * only, like the rest of a scope: the socket's event stays out.
   */
  error?: {
    delay: number
    numAttempt: number
  }
}

/** The form fields queued for the next request, under each view's vsid, plus the request's own fields. */
export type FormMapType = {
  requestId?: number
  event?: string[]
} & Record<string, unknown>
