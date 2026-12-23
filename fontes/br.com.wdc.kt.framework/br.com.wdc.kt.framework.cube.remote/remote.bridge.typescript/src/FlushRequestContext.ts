import type { ScopeCoordinator } from './ScopeCoordinator.js'
import type { BrowserScope, FormMapType } from './types.js'
import {
  BROWSER_VSID,
  CAUTHED,
  CLOSE_SESSION_INVALID,
  CLOSE_SESSION_REPLACED,
  CLOSE_UNSUPPORTED_PROTOCOL,
  KEEP_ALIVE_INTERVAL,
  PENDING_HOLD_MS,
  PROTOCOL_VERSION,
} from './constants.js'
import { SecretValue } from './SecretValue.js'

/** What the host sends that a page draws (the rest of a message is the channel's). */
type HostMessage = {
  requestId?: number
  uri?: string
  pending?: boolean
  scopes?: Parameters<ScopeCoordinator['applyScopes']>[0]
  releasedViews?: string[]
  /** Sent once after a reconnect: every view the host still has. */
  activeViews?: string[]
}

export class FlushRequestContext {
  private readonly app: ScopeCoordinator
  /** A page shown again checks its connection at once (a focus alone is no sign the page was away, as in Java). */
  private readonly onVisibilityChange = () => {
    if (!document.hidden) {
      this.keepAliveNow()
    }
  }

  socket: WebSocket | null
  /**
   * Whether the hello (with the handshake's `clientKey`) went out on the current socket, and whether the host answered
   * it. Requests wait for the answer, which says up to which request the host already ran: sent before it, they could
   * reach a host that has not taken the handshake. The host runs a request once, so one sent again is harmless.
   */
  private helloSent = false
  private helloAnswered = false
  /**
   * Whether the host answered a handshake of this page, on any of its sockets. Until then none of the page's requests
   * went out, so the host has run none: the handshake says the page is new (`newPage`), and the host counts requests
   * from the start — it may hold the count of the page before, when a reload kept the session. After it, the page says
   * it is not new, even if it still saw no request answered: the ones it sent on a socket that dropped may have run,
   * and the host answers with the last one that did.
   */
  private pageAnswered = false
  requestMap = new Map<number, FormMapType>()
  lastSentRequestId = -1
  requestCount = 0
  lastProcessedId = -1

  /** The request of the last Back or Forward whose answer has not been drawn; `null` when none waits. */
  historyRequestId: number | null = null
  keepAliveHandler = 0
  pendingKeepAlive = 0
  private submittingTimer = 0
  private submittingTimeout = 0
  private userRequestIds = new Set<number>()
  /**
   * The messages held since one that followed a step of the user's and said more is coming (`"pending": true` with a
   * `uri`), in the order they came; `null` when nothing is held. They are drawn together when one comes that does not say so, or
   * after `PENDING_HOLD_MS`: the user sees the screen they were on, then the new one with its data.
   */
  private held: HostMessage[] | null = null
  private holdTimer = 0

  /**
   * The step of the user's each message came in: `in` while one runs (an action's progress), `ends` for the message
   * that answers it. Each request of the user's is a step: two clicks before an answer are two, and the answer to the
   * first ends its step. Taken as the message arrives, before its answered requests are dropped, and read when it is
   * drawn, which a hold may delay.
   */
  private readonly steps = new WeakMap<HostMessage, 'in' | 'ends'>()

  /** The running step has made a new entry in the browser's history: its later addresses take the place of it. */
  private stepAddressShown = false
  /** The messages going out, one after the other: each waits for its secrets to be ciphered. */
  private sending: Promise<void> = Promise.resolve()
  /**
   * What the page keeps, ciphered, for the first message after the handshake that was answered: the host starts the
   * session with it (a sign-in kept from an earlier visit). `null` once it went, or with no handshake answered.
   */
  private storageForTheHost: Promise<Record<string, Record<string, string>> | null> | null = null
  /** What the host changed in the page's storage, kept in the order it came. */
  private keeping: Promise<void> = Promise.resolve()

  constructor(app: ScopeCoordinator) {
    this.app = app
    this.socket = null

    document.addEventListener('visibilitychange', this.onVisibilityChange)
  }

  /** The request just submitted is a Back or Forward of the browser's: its answer gives the entry the browser is at. */
  historyRequested() {
    this.historyRequestId = this.requestCount - 1
  }

  submit(formMap: FormMapType, vsid: string, eventId: number, silent = false) {
    this.cancelPendingKeepAlive()

    formMap.requestId = this.requestCount++
    if (!formMap.event) {
      formMap.event = [vsid + ':' + eventId]
    } else {
      formMap.event.push(vsid + ':' + eventId)
    }
    this.requestMap.set(formMap.requestId, formMap)

    if (!silent) {
      this.userRequestIds.add(formMap.requestId)
    }

    this.resetKeepAliveTimer()
    this.flush()
  }

  flush() {
    type RequestObjType = {
      requestId: number
      event: string[]
    }

    const { socket, lastSentRequestId, requestCount, requestMap } = this

    if (socket && socket.readyState === WebSocket.OPEN && this.helloAnswered) {
      // the first message after the handshake goes even with nothing queued: it brings what the page keeps
      if (this.storageForTheHost && lastSentRequestId + 1 >= requestCount) {
        this.app.onKeepAlive()
        return
      }
      const requestObj: Partial<RequestObjType> & Record<string, unknown> = {
        event: [],
      }
      let hasData = false
      for (let i = lastSentRequestId + 1; i < requestCount; i++) {
        const requestItemObj = requestMap.get(i)
        if (!requestItemObj) {
          continue
        }

        const keys = Object.keys(requestItemObj)
        for (let j = 0; j < keys.length; j++) {
          const key = keys[j]
          const value = requestItemObj[key] as unknown
          if (value) {
            if ('event' === key) {
              const valueArray = value as string[]
              for (let k = 0; k < valueArray.length; k++) {
                requestObj.event!.push(valueArray[k])
              }
            } else {
              let formData = requestObj[key] as object
              if (!formData) {
                formData = {}
                requestObj[key] = formData
              }
              Object.assign(formData, value as object)
            }
          }
        }
        requestObj.requestId = i

        this.lastSentRequestId = i

        hasData = true
      }

      if (hasData) {
        const storage = this.storageForTheHost
        this.storageForTheHost = null
        this.send(socket, requestObj, storage)
        if (this.userRequestIds.size > 0) {
          this.setSubmitting(true)
        }
      }
    }
  }

  /**
   * Sends [message] on [socket] after the messages before it, with its secrets ciphered with that socket's key, and
   * with what the page keeps when [storage] says so. If the socket is gone by then, it is not sent: its requests stay
   * queued, and go again after the next handshake, which brings the storage again.
   */
  private send(
    socket: WebSocket,
    message: Record<string, unknown>,
    storage: Promise<Record<string, Record<string, string>> | null> | null = null,
  ) {
    const app = this.app
    this.sending = this.sending
      .then(async () => {
        if (storage) {
          const kept = await storage
          if (kept) message.storage = kept
        }
        for (const [key, formData] of Object.entries(message)) {
          if (key === 'storage') continue
          if (key === 'event' || key === 'requestId' || !formData || typeof formData !== 'object') continue
          const fields = formData as Record<string, unknown>
          for (const [name, value] of Object.entries(fields)) {
            if (value instanceof SecretValue) {
              fields[name] = await app.dataSecurity.b64Cipher(value.text)
            }
          }
        }
        if (this.socket === socket && socket.readyState === WebSocket.OPEN) {
          socket.send(JSON.stringify(message))
        }
      })
      .catch(CAUTHED)
  }

  open(url: string) {
    // a page that stopped opens no socket: the host already told it it cannot go on
    if (this.app.outdated) {
      return
    }
    if (this.socket && (this.socket.readyState === WebSocket.OPEN || this.socket.readyState === WebSocket.CONNECTING)) {
      return
    }

    // the socket's handlers below are functions of their own, with their own `this`
    // oxlint-disable-next-line typescript/no-this-alias
    const me = this
    const app = this.app

    this.helloSent = false
    this.helloAnswered = false
    const socket = (this.socket = new WebSocket(url, ['wdc']))
    ;(socket as unknown as Record<string, unknown>).withCredentials = true

    // the browser may tell the end of a socket twice — an error, then the close: it ends once
    let ended = false
    const handleDisconnect = (cause: unknown) => {
      if (ended) {
        return
      }
      ended = true
      // the end of a socket another one replaced says nothing of the connection
      if (this.socket !== null && this.socket !== socket) {
        return
      }
      this.drawHeld()
      this.socket = null
      this.helloSent = false
      this.helloAnswered = false
      this.storageForTheHost = null
      app.isConnected = false
      this.stopKeepAliveChecks()
      this.userRequestIds.clear()
      // the step that ran ends here: its requests go again, and their answers make no step of their own
      this.stepAddressShown = false
      this.setSubmitting(false)
      // an out-of-date page does not come back by reconnecting
      if (!app.outdated) {
        app.reconnectController.reconnect(cause)
      }
    }

    socket.onopen = () => {
      app.isConnected = true
      this.initKeepAliveChecks()
      this.keepAliveNow()

      // Each socket agrees on its own key: the hello carries a new public key, the answer brings the host's.
      const sendHello = (clientKey?: string) => {
        if (this.socket !== socket || socket.readyState !== WebSocket.OPEN) {
          return
        }
        socket.send(
          JSON.stringify({
            requestId: this.lastProcessedId,
            newPage: !this.pageAnswered,
            path: app.path,
            clientKey,
            protocol: PROTOCOL_VERSION,
          }),
        )
        // The queued requests go with the answer, from the last one the host processed.
        this.helloSent = true
      }

      app.dataSecurity.startHandshake().then(
        (clientKey) => {
          try {
            sendHello(clientKey)
          } catch (error) {
            // the hello could not be sent (the socket closed meanwhile): not the page's fault, the next connection
            // tries again
            console.warn('Remote bridge: the hello could not be sent', error)
            socket.close()
          }
        },
        (error) => {
          // no key pair, so no handshake a host takes, and trying again fails the same way (a page on plain HTTP has a
          // key pair too, from the pure JavaScript cryptography): stop, and tell the user why
          console.warn('Remote bridge: the key pair of the handshake could not be made', error)
          app.stop('insecure')
          socket.close()
        },
      )
    }

    socket.onerror = (error) => {
      handleDisconnect(error)
    }

    socket.onclose = (event: CloseEvent) => {
      // the host does not know this session: a new page, with the session the host plants with it
      // only the current socket's: a socket this page already let go of says nothing about the session it has now
      if (event.code === CLOSE_SESSION_INVALID && this.socket === socket) {
        this.drawHeld()
        app.sessionInvalid()
        return
      }
      // another connection took the session over (another tab with the same id): this page stops. A socket this
      // page itself replaced is not told so
      if (event.code === CLOSE_SESSION_REPLACED && this.socket === socket) {
        app.stop('takenOver')
      }
      // the host does not speak this page's version: out of date, also when the answer that said so was lost
      if (event.code === CLOSE_UNSUPPORTED_PROTOCOL && this.socket === socket && !app.outdated) {
        app.stop('outdated')
      }
      handleDisconnect(event)
    }

    // Log messages from the server
    socket.onmessage = (e) => {
      // a message of a socket this page already replaced says nothing about the one it has now: taken for its
      // handshake's answer, it would open the queue before the host answered
      if (this.socket !== socket) return
      // a message that is no JSON object is none of the protocol's: discarded, as the host discards one
      let response
      try {
        response = JSON.parse(e.data)
      } catch (error) {
        console.warn('A message that is no JSON was discarded', error)
        return
      }
      if (response === null || typeof response !== 'object' || Array.isArray(response)) {
        return
      }
      // the connection is back once the host answers past the handshake: the answer to the hello comes before the
      // session is made, and a session the host could not make closes the socket after it (1011)
      if (app.reconnectController.count > 0 && !response.serverKey) {
        app.reconnectController.reset()
      }

      // the host does not speak this client's version (`protocols` says which it does): the page is out of date
      if (response.error === 'unsupported-protocol') {
        console.warn(
          `Remote bridge: the host speaks protocol ${JSON.stringify(response.protocols)}, this page ${PROTOCOL_VERSION}`,
        )
        app.stop('outdated')
        me.stopKeepAliveChecks()
        me.setSubmitting(false)
        socket.close()
        return
      }

      // the first message on the socket answers the hello: one that is no such answer (no key, another version, no
      // id) comes from no host this page can talk to, and the socket goes, as in the Java framework's bridges
      if (
        me.helloSent &&
        !me.helloAnswered &&
        (typeof response.serverKey !== 'string' ||
          response.protocol !== PROTOCOL_VERSION ||
          typeof response.requestId !== 'number')
      ) {
        console.warn('Remote bridge: an answer to the handshake was expected, not', response)
        socket.close()
        return
      }

      // the first message on this socket answers the hello: the requests that waited can go
      const helloAnswer = me.helloSent && !me.helloAnswered
      if (helloAnswer) {
        me.helloAnswered = true
        me.pageAnswered = true
        app.sessionAccepted()
      }

      // the answer to the hello says the last request the host ran: the ones after it go again
      if (helloAnswer) {
        me.lastSentRequestId = response.requestId
        // the host ran, under this session, requests this page did not make (another page's): this page numbers
        // its next one after them, or the host would take it for one already run
        if (response.requestId >= me.requestCount) {
          me.requestCount = response.requestId + 1
        }
      }

      if (me.userRequestIds.size > 0) {
        me.steps.set(response, Math.min(...me.userRequestIds) <= response.requestId ? 'ends' : 'in')
      }
      for (let i = me.lastProcessedId + 1; i <= response.requestId; i++) {
        me.requestMap.delete(i)
        me.userRequestIds.delete(i)
        me.lastProcessedId = i
      }

      if (response.serverKey) {
        const handshake = app.dataSecurity.completeHandshake(response.serverKey, app.id)
        handshake.catch(CAUTHED)
        // the first message after the handshake brings what the page keeps, ciphered with the new key
        me.storageForTheHost = handshake
          .then(() => app.storageForTheHost())
          .catch((error: unknown) => {
            CAUTHED(error) // it goes without the storage
            return null
          })
      }

      me.hold(response)

      // what the host changed in the page's storage: deciphered with this connection's key, kept in order
      if (response.storage && typeof response.storage === 'object') {
        const entries = app.decipherStorageDelta(response.storage)
        me.keeping = me.keeping.then(() => app.storeDeciphered(entries)).catch(CAUTHED)
      }

      me.flush()
      // a held screen stays busy: the user does not act on a screen whose data is still coming
      me.setSubmitting(me.userRequestIds.size > 0 || me.held !== null)
    }
  }

  /**
   * Draws `response`, or holds it: a message that follows a step of the user's (the host sends `uri` with it) and says
   * more is coming is held, with the ones after it, until one does not say so or `PENDING_HOLD_MS` pass. Which loads
   * the screen waits for is the presenter's to say: one that only completes the screen is not counted, and does not
   * make the host say so (`Delivery.complementary`).
   */
  private hold(response: HostMessage) {
    const pending = response.pending === true
    if (this.held) {
      this.held.push(response)
      if (!pending) {
        this.drawHeld()
      }
      return
    }
    if (pending && response.uri) {
      this.held = [response]
      this.holdTimer = window.setTimeout(() => this.drawHeld(), PENDING_HOLD_MS)
      return
    }
    this.draw(response)
  }

  /** Draws what is held, in the order it came. */
  private drawHeld() {
    const held = this.held
    if (!held) {
      return
    }
    this.held = null
    window.clearTimeout(this.holdTimer)
    for (const response of held) {
      this.draw(response)
    }
    this.setSubmitting(this.userRequestIds.size > 0)
  }

  private draw(response: HostMessage) {
    const { app } = this
    const back = this.historyRequestId
    // while a Back or Forward waits for its answer, the browser is at the entry the user went to: an address from
    // before that answer (the one the answer to a handshake brings) changes nothing
    if (response.uri && (back === null || (typeof response.requestId === 'number' && response.requestId >= back))) {
      app.path = response.uri
      // the page's first address, and the answer to a Back, take the place of the browser's entry; so does every
      // address of a step after the one that made its entry (an action's progress, and then its answer): one entry
      // per step of the user's
      const step = this.steps.get(response)
      const replace = back !== null || app.firstAddressDue || (step !== undefined && this.stepAddressShown)
      if (showAddress(response.uri, replace) && step !== undefined) {
        this.stepAddressShown = true
      }
      app.firstAddressDue = false
      this.historyRequestId = null
    }
    if (this.steps.get(response) === 'ends') {
      this.stepAddressShown = false
    }

    if (response.scopes) {
      app.applyScopes(response.scopes)
    }

    // after the scopes that let go of them
    if (response.releasedViews) {
      app.viewGarbageCollector.released(response.releasedViews)
    }
    if (response.activeViews) {
      app.viewGarbageCollector.active(response.activeViews)
    }
  }

  close() {
    if (this.socket) {
      this.socket.close()
      this.socket = null
    }
  }

  private initKeepAliveChecks() {
    this.stopKeepAliveChecks()
    this.keepAliveHandler = window.setTimeout(this.keepAlive, KEEP_ALIVE_INTERVAL)
  }

  private stopKeepAliveChecks() {
    window.clearTimeout(this.keepAliveHandler)
    this.keepAliveHandler = 0
  }

  private keepAliveNow() {
    this.cancelPendingKeepAlive()
    if (this.socket?.readyState === WebSocket.OPEN) {
      this.pendingKeepAlive = window.setTimeout(() => {
        this.pendingKeepAlive = 0
        this.app.onKeepAlive()
      }, 80)
    }
  }

  private cancelPendingKeepAlive() {
    if (this.pendingKeepAlive !== 0) {
      window.clearTimeout(this.pendingKeepAlive)
      this.pendingKeepAlive = 0
    }
  }

  private resetKeepAliveTimer() {
    if (this.keepAliveHandler !== 0) {
      this.stopKeepAliveChecks()
      this.keepAliveHandler = window.setTimeout(this.keepAlive, KEEP_ALIVE_INTERVAL)
    }
  }

  /**
   * The page stopped: no more keep-alives, no request of the user's on its way, and the activity indicator down, its
   * timers too, so that none raises it over the stop's alert.
   */
  halt() {
    this.stopKeepAliveChecks()
    this.cancelPendingKeepAlive()
    this.userRequestIds.clear()
    this.setSubmitting(false)
  }

  private setSubmitting(value: boolean) {
    if (value) {
      if (this.submittingTimer === 0) {
        this.submittingTimer = window.setTimeout(() => {
          this.submittingTimer = 0
          this.applySubmitting(true)
        }, 200)
      }
      if (this.submittingTimeout === 0) {
        this.submittingTimeout = window.setTimeout(() => {
          this.submittingTimeout = 0
          this.setSubmitting(false)
        }, 15_000)
      }
    } else {
      if (this.submittingTimer !== 0) {
        window.clearTimeout(this.submittingTimer)
        this.submittingTimer = 0
      }
      if (this.submittingTimeout !== 0) {
        window.clearTimeout(this.submittingTimeout)
        this.submittingTimeout = 0
      }
      this.applySubmitting(false)
    }
  }

  private applySubmitting(value: boolean) {
    const binding = this.app.viewMap.get(BROWSER_VSID)
    if (binding) {
      const scope = binding.getScope() as BrowserScope
      if (scope.submitting !== value) {
        scope.submitting = value
        binding.forceUpdate()
      }
    }
  }

  private readonly keepAlive = () => {
    this.stopKeepAliveChecks()
    this.keepAliveNow()
    this.keepAliveHandler = window.setTimeout(this.keepAlive, KEEP_ALIVE_INTERVAL)
  }
}

/**
 * Shows [uri] as the page's address. The first one of the page and the answer to a Back or Forward take the place of
 * the browser's entry ([replace]): the first would otherwise leave behind the address the page was opened at, which
 * Back would revisit, and the answer to a Back is the entry the browser is on. Any other address is a new entry; the
 * address the page is at already, none. Whether the address changed.
 */
function showAddress(uri: string, replace: boolean): boolean {
  const hash = `#${uri}`
  if (window.location.hash === hash) return false
  if (replace) window.history.replaceState(null, '', hash)
  else window.history.pushState(null, '', hash)
  return true
}
