export const NOOP_VOID = () => void 0 as void

export const CAUTHED = (reason: unknown) => {
  console.error('Unexpected', reason)
}

export const BROWSER_VID = '7b32e816a191'
export const BROWSER_VSID = `${BROWSER_VID}:0`

/** The version of the remote protocol this client speaks: it goes in the handshake (`protocol`). */
export const PROTOCOL_VERSION = 2

/** What the user is told when the host does not speak this client's version. */
export const OUTDATED_MESSAGE = 'This page is out of date. Reload it to continue.'

/** What the user is told when the browser has no Web Crypto (a page on plain HTTP): the session can't be secured. */
export const INSECURE_MESSAGE = 'This page needs a secure connection (HTTPS) to work.'

/** What the user is told when another connection took this page's session over (another tab with the same id). */
export const TAKEN_OVER_MESSAGE = 'This page was opened in another tab or window. Reload it to continue here.'

/** The close code of a session id the host does not accept: the page reloads, to take the one the host gives. */
export const CLOSE_SESSION_INVALID = 4001

/** The close code of a host that does not speak this page's version (`unsupported-protocol`): the page is out of date. */
export const CLOSE_UNSUPPORTED_PROTOCOL = 4002

/** The close code of a socket another one took the session from: the page stops. */
export const CLOSE_SESSION_REPLACED = 4004

// Keepalive interval to prevent "Idle Timeout" errors
// Reduced to 15 seconds to ensure WebSocket stays active while page is open
export const KEEP_ALIVE_INTERVAL = 15 * 1000

/** The longest a message is held while the loads its screen waits for are on their way (`pending`). */
export const PENDING_HOLD_MS = 1000
