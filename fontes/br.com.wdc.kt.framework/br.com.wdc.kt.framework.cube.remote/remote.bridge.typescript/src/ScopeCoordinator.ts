import * as history from 'history'

import type { FormMapType } from './types.js'
import { NOOP_VOID, CAUTHED, BROWSER_VSID, INSECURE_MESSAGE, OUTDATED_MESSAGE, TAKEN_OVER_MESSAGE } from './constants.js'
import { SecretValue } from './SecretValue.js'
import { ViewBinding } from './ViewBinding.js'
import { DataSecurity } from './DataSecurity.js'
import type { ChannelCrypto } from './ChannelCrypto.js'
import { FlushRequestContext } from './FlushRequestContext.js'
import { ReconnectController } from './ReconnectController.js'
import { ViewGarbageCollector } from './ViewGarbageCollector.js'
import {
  type ClientStorage,
  LocalStorageClientStorage,
  RELOADED_KEY,
  SESSION_ID_KEY,
  WebClientStorage,
  SessionStorageClientStorage,
} from './ClientStorage.js'
import { EncryptedLocalStorage } from './EncryptedLocalStorage.js'

/** How long a tab waits, at most, before asking the host for a session id again. */
const SESSION_ID_RETRY_MAX_MS = 30_000

/** How long a tab waits for the host's answer to one request for a session id. */
const SESSION_ID_TIMEOUT_MS = 10_000

/**
 * The client side of one remote application: the session id, the security handshake, the WebSocket exchange, the
 * history and the bindings of the views the server publishes.
 *
 * It knows no UI technology. A technology binding (such as `wdc-cube-remote-bridge-react`) creates one coordinator, draws
 * each view from its binding (`viewBinding`, `findView`), sets `ViewBinding.forceUpdate` to repaint it, and tells the
 * collector when a view enters and leaves the screen (`viewGarbageCollector.mount`/`mark`).
 */
export class ScopeCoordinator {
  /** The session id: the tab's, kept in its `sessionStorage`; empty until the host gives a tab with none its own. */
  id: string
  readonly history = history.createHashHistory()

  /** The bindings of the views alive on this client, by vsid. */
  readonly viewMap = new Map<string, ViewBinding>()

  formMap: FormMapType = {}

  isConnected = false

  /**
   * Whether this page stopped: the host refused this client's protocol version (the page is out of date), or another
   * connection took the session over. Nothing more is sent; the browser's alert
   * says why, and its OK reloads the page.
   */
  outdated = false

  path = ''

  /**
   * Whether the next address the host gives is the page's first: it takes the place of the browser's entry (the
   * address the page was opened at) instead of adding one.
   */
  firstAddressDue = true
  baseWebSocketUrl = ''
  unlistenHistory = NOOP_VOID

  readonly dataSecurity: DataSecurity
  readonly contextExchanger: FlushRequestContext
  readonly reconnectController: ReconnectController
  /** Public: the technology binding reports views entering and leaving the screen. */
  readonly viewGarbageCollector: ViewGarbageCollector

  /** What the page keeps for the application while the tab lives (`sessionStorage`). */
  readonly sessionStore: ClientStorage
  /** What the page keeps for the application across visits (`localStorage`); `secure` ciphers it at rest. */
  readonly persistentStore: ClientStorage
  /** The ciphered views opened and read: the first message after a handshake waits for it. */
  private readonly storesReady: Promise<void>
  private readonly idReady: Promise<void>
  /** Counts the starts and stops: a start that waited for the id goes on only if nothing came after it. */
  private starts = 0

  /**
   * @param storageNamespace the prefix of the keys this page keeps in the browser's storage, apart from another page's
   *   on the same origin (as `'store.react:'`)
   * @param options.channelCrypto the channel's cryptography: by default Web Crypto where the page has it, else the pure
   *   JavaScript one (as in the Java framework; the conformance runs each fixture with both)
   */
  constructor(storageNamespace = '', options: { channelCrypto?: ChannelCrypto } = {}) {
    this.dataSecurity = new DataSecurity(options.channelCrypto)
    this.viewMap.set(BROWSER_VSID, new ViewBinding(BROWSER_VSID))

    // each storage's secure view ciphers its values where it keeps them, as the Kotlin and the Java ones do
    const secure = new EncryptedLocalStorage(storageNamespace)
    const sessionSecure = new EncryptedLocalStorage(storageNamespace, sessionStorage)
    this.sessionStore = new SessionStorageClientStorage(storageNamespace, () => sessionSecure)
    this.persistentStore = new LocalStorageClientStorage(storageNamespace, () => secure)
    this.storesReady = Promise.all([secure.initialize(), sessionSecure.initialize()])
      .then(() => undefined)
      .catch(CAUTHED)

    // the tab's session id survives a reload; a tab with none asks the host for its own
    const kept = sessionStorage.getItem(SESSION_ID_KEY)
    this.id = kept ?? ''
    this.idReady = kept ? Promise.resolve() : this.newSessionId()

    const contextPath = location.pathname.split('/')[1]

    this.baseWebSocketUrl =
      (document.location.protocol === 'http:' ? 'ws://' : 'wss://') +
      document.location.host +
      '/' +
      (contextPath ?? 'unknown')

    const slashPos = this.baseWebSocketUrl.indexOf('/', 10)
    if (slashPos != -1) {
      this.baseWebSocketUrl = this.baseWebSocketUrl.substring(0, slashPos)
    }

    this.contextExchanger = new FlushRequestContext(this)
    this.reconnectController = new ReconnectController(this)
    this.viewGarbageCollector = new ViewGarbageCollector(this)
  }

  /**
   * Asks the host for a session id (`/api/session/init`), each answer another: two tabs that load at the same instant
   * never share one. A host that does not answer is asked again, waiting longer each time, up to 30 s.
   */
  private async newSessionId(): Promise<void> {
    for (let wait = 1000; ; wait = Math.min(wait * 2, SESSION_ID_RETRY_MAX_MS)) {
      try {
        const answer = await fetch('/api/session/init', {
          cache: 'no-store',
          signal: AbortSignal.timeout(SESSION_ID_TIMEOUT_MS),
        })
        if (!answer.ok) console.warn('Remote bridge: no session id from the host, HTTP', answer.status)
        else {
          const { appId } = (await answer.json()) as { appId?: unknown }
          if (typeof appId === 'string' && appId) {
            this.id = appId
            sessionStorage.setItem(SESSION_ID_KEY, appId)
            return
          }
          console.warn('Remote bridge: the host answered no session id')
        }
      } catch (error) {
        CAUTHED(error)
      }
      await new Promise((resolve) => setTimeout(resolve, wait))
    }
  }

  getBaseWebSocketUrl() {
    return this.baseWebSocketUrl
  }

  /** The binding of a view, created empty if the server has not published its scope yet. */
  viewBinding(vsid: string) {
    let binding = this.viewMap.get(vsid)
    if (!binding) {
      binding = new ViewBinding(vsid)
      this.viewMap.set(vsid, binding)
    }
    return binding
  }

  /** The binding of a live view; `null` if the server released it. */
  findView(vsid: string) {
    return this.viewMap.get(vsid) ?? null
  }

  connect() {
    this.reconnectController.checkNow()
  }

  onStart() {
    const start = ++this.starts
    const action = async () => {
      // the socket's address carries the session id; a stop while it was asked for leaves the page unstarted
      await this.idReady
      if (start !== this.starts) return
      this.assureContextExchangerIsConnected()

      this.unlistenHistory()
      this.unlistenHistory = this.history.listen(({ action, location }) => {
        if (action === 'POP') {
          const path = `${location.pathname}${location.search ? location.search : ''}`
          if (this.path !== path) {
            this.onHistoryChange(path)
          }
        }
      })

      const hash = window.location.hash
      this.path = hash && hash.length > 1 ? hash.substring(1) : '/'
      this.firstAddressDue = true

      this.setFormField(BROWSER_VSID, 'p.path', this.path)
      this.submit(BROWSER_VSID, -1)
    }

    action().catch(CAUTHED)
  }

  onStop() {
    this.starts++
    this.unlistenHistory()
    this.unlistenHistory = NOOP_VOID
  }

  onHistoryChange(path: string) {
    this.setFormField(BROWSER_VSID, 'p.path', path)
    this.submit(BROWSER_VSID, -2)
    this.contextExchanger.historyRequested()
  }

  onKeepAlive() {
    this.submit(BROWSER_VSID, 2)
  }

  applyScopes(scopeList: { '#': string }[]) {
    for (let i = 0, ilen = scopeList.length; i < ilen; i++) {
      const scope = scopeList[i]
      if (!scope || !scope['#']) {
        continue
      }
      const vsid = scope['#']
      this.viewGarbageCollector.sent(vsid)
      this.viewBinding(vsid).setScope(scope)
    }
  }

  /**
   * What the user is told when the host does not speak this client's version: {@link OUTDATED_MESSAGE} (English)
   * unless the application gives it in the user's language.
   */
  outdatedMessage: string = OUTDATED_MESSAGE

  /**
   * What the user is told when another connection took this page's session over (close code 4004: another tab with
   * the same session id): {@link TAKEN_OVER_MESSAGE} (English) unless the application gives it in the user's language.
   */
  takenOverMessage: string = TAKEN_OVER_MESSAGE

  /**
   * What the user is told when the page cannot make the key of its connection, so no host would take its handshake:
   * {@link INSECURE_MESSAGE} (English) unless the application gives it in the user's language.
   */
  insecureMessage: string = INSECURE_MESSAGE

  /** The page cannot make the key of its connection: stop, and tell the user through the browser's alert. */
  markInsecure() {
    this.stop(this.insecureMessage)
  }

  /** Another connection took the session over: stop, and tell the user through the browser's alert. */
  markTakenOver() {
    this.stop(this.takenOverMessage)
  }

  /** The host does not speak this client's version: stop, and tell the user through the browser's alert. */
  markOutdated() {
    this.stop(this.outdatedMessage)
  }

  /** This page can't go on ({@link outdated}): nothing more is sent, and the alert's OK reloads it. */
  private stop(message: string) {
    this.outdated = true
    this.reconnectController.reset()
    const browser = this.viewMap.get(BROWSER_VSID)
    if (browser) {
      browser.getScope().alertMessage = { id: -1, args: [message] }
      browser.forceUpdate()
    }
  }

  /** Reloads the page (the conformance runner stands in for it). */
  reloadPage: () => void = () => window.location.reload()

  /**
   * The host does not know this session (close code 4001: its key changed, or the session was made elsewhere). The
   * id kept in the tab is forgotten, so that the new page asks the host for another; if that one is
   * refused too, the page stops and tells the user, instead of reloading forever.
   */
  sessionInvalid() {
    sessionStorage.removeItem(SESSION_ID_KEY)
    if (sessionStorage.getItem(RELOADED_KEY)) {
      sessionStorage.removeItem(RELOADED_KEY)
      this.markOutdated()
      return
    }
    sessionStorage.setItem(RELOADED_KEY, '1')
    this.reloadPage()
  }

  /** The host accepted this page's session: a later refusal may reload it again. */
  sessionAccepted() {
    sessionStorage.removeItem(RELOADED_KEY)
  }

  submit(vsid: string, eventId: number) {
    if (this.outdated) {
      // the alert's OK: a new page brings a client the host speaks to
      if (vsid === BROWSER_VSID && eventId === 1) {
        this.reloadPage()
      }
      return
    }
    const oldFormMap = this.formMap
    this.formMap = {}
    const silent = vsid === BROWSER_VSID
    this.contextExchanger.submit(oldFormMap, vsid, eventId, silent)
  }

  submitSilent(vsid: string, eventId: number) {
    if (this.outdated) {
      return
    }
    const oldFormMap = this.formMap
    this.formMap = {}
    this.contextExchanger.submit(oldFormMap, vsid, eventId, true)
  }

  /** Sets a form field of a view for the next request. */
  setFormField(vsid: string, fieldName: string, fieldValue: unknown) {
    this.formDataOf(vsid)[fieldName] = fieldValue
  }

  /**
   * Sets a secret form field of a view (a password) for the next request: it travels ciphered with the session's key,
   * when its request goes out, with the key of that socket.
   */
  setSecretFormField(vsid: string, fieldName: string, fieldValue: string) {
    this.formDataOf(vsid)[fieldName] = new SecretValue(fieldValue)
  }

  private formDataOf(vsid: string): Record<string, unknown> {
    let formData = this.formMap[vsid] as Record<string, unknown>
    if (!formData) {
      formData = {}
      this.formMap[vsid] = formData
    }
    return formData
  }

  readonly assureContextExchangerIsConnected = () => {
    // no socket before the tab has its session id ([onStart] opens it then)
    if (!this.id) return
    this.contextExchanger.open(this.reconnectController.url)
  }
  // :: Storage

  /**
   * What the page keeps, for the first message after a handshake: each scope's entries, ciphered with the connection's
   * key; `null` when nothing is kept.
   */
  async storageForTheHost(): Promise<Record<string, Record<string, string>> | null> {
    await this.storesReady
    const result: Record<string, Record<string, string>> = {}
    const add = async (scope: string, store: ClientStorage) => {
      const entries = Object.entries(store.all())
      if (entries.length === 0) return
      const ciphered: Record<string, string> = {}
      for (const [key, value] of entries) ciphered[key] = await this.dataSecurity.b64Cipher(value)
      result[scope] = ciphered
    }
    await add('session', this.sessionStore)
    await add('persistent', this.persistentStore)
    await add('persistent-secure', this.persistentStore.secure)
    return Object.keys(result).length > 0 ? result : null
  }

  /**
   * Starts deciphering what the host changed in the page's storage, with the key of the connection it came on, taken
   * now: each entry with its value being deciphered, or `null` for a removal. A key that is not the application's in a
   * plain scope is refused: the secure view's own (`sec.`), which would be kept in the clear where the secure values
   * are, and, in an empty namespace, the bridge's own (the tab's session id).
   */
  decipherStorage(delta: Record<string, unknown>): StorageEntry[] {
    const entries: StorageEntry[] = []
    const add = (scope: unknown, store: ClientStorage) => {
      if (!scope || typeof scope !== 'object') return
      for (const [key, ciphered] of Object.entries(scope as Record<string, unknown>)) {
        if (store instanceof WebClientStorage && store.reserves(key)) {
          console.warn('Remote bridge: the host kept a reserved key in a plain storage', key)
          continue
        }
        entries.push({
          store,
          key,
          value:
            typeof ciphered === 'string' && ciphered
              ? this.dataSecurity.b64Decipher(ciphered).then(
                  (text) => ({ text }),
                  (error: unknown) => ({ error }),
                )
              : null,
        })
      }
    }
    add(delta['session'], this.sessionStore)
    add(delta['persistent'], this.persistentStore)
    add(delta['persistent-secure'], this.persistentStore.secure)
    return entries
  }

  /** Keeps what [decipherStorage] gave, in order: a removal removes, a value that does not decipher is refused. */
  async keep(entries: StorageEntry[]): Promise<void> {
    await this.storesReady
    for (const { store, key, value } of entries) {
      if (!value) {
        store.remove(key)
        continue
      }
      const deciphered = await value
      if ('text' in deciphered) store.set(key, deciphered.text)
      else CAUTHED(deciphered.error)
    }
  }
}

/** An entry the host changed in the page's storage: its value being deciphered, or `null` for its removal. */
export type StorageEntry = {
  store: ClientStorage
  key: string
  value: Promise<{ text: string } | { error: unknown }> | null
}
