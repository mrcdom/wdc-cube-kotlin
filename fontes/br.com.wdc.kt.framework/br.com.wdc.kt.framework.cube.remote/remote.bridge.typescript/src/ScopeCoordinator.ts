import type { BrowserScope, FormMapType } from './types.js'
import {
  CAUTHED,
  BROWSER_VSID,
  CLIENT_ALERT_ID,
  INSECURE_MESSAGE,
  ON_ALERT_OK,
  ON_HISTORY_CHANGE,
  ON_KEEP_ALIVE,
  ON_START,
  OUTDATED_MESSAGE,
  TAKEN_OVER_MESSAGE,
} from './constants.js'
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
  SECURE_KEY_PREFIX,
  SESSION_ID_KEY,
  WebClientStorage,
  SessionStorageClientStorage,
} from './ClientStorage.js'
import { EncryptedLocalStorage } from './EncryptedLocalStorage.js'
import { ClientFiles } from './ClientFiles.js'
import { landed, resetHistory } from './BrowserHistory.js'
import type { ChosenFile, DownloadValue, FileProgress } from './ClientFiles.js'

/** What a page may give its coordinator, besides the namespace of its storage. */
export type BridgeOptions = {
  /** The alert shown when the host does not speak this client's version ({@link OUTDATED_MESSAGE} by default). */
  outdatedMessage?: string
  /**
   * The alert shown when another connection took this page's session over (close code 4004: another tab with the same
   * session id; {@link TAKEN_OVER_MESSAGE} by default).
   */
  takenOverMessage?: string
  /** The alert shown when the browser cannot make the key pair of the connection ({@link INSECURE_MESSAGE} by default). */
  insecureMessage?: string
  /**
   * The channel's cryptography: by default Web Crypto where the page has it, else the pure JavaScript one (the
   * conformance runs each fixture with both).
   */
  channelCrypto?: ChannelCrypto
  /**
   * The language and time zone the page tells the host, read before each message; by default the browser's
   * (`navigator.language`, `Intl.DateTimeFormat().resolvedOptions().timeZone`).
   */
  locale?: () => ClientLocale
}

/** The client's language (a BCP 47 tag) and time zone (an IANA zone); a value the page does not know is left out. */
export type ClientLocale = { language?: string; timeZone?: string }

/** The browser's language and time zone. */
export function browserLocale(): ClientLocale {
  const language = typeof navigator !== 'undefined' ? navigator.language : undefined
  let timeZone: string | undefined
  try {
    timeZone = Intl.DateTimeFormat().resolvedOptions().timeZone
  } catch {
    timeZone = undefined
  }
  return { language: language || undefined, timeZone: timeZone || undefined }
}

/** Why a page stopped: the host refused its version, another tab took its session over, or it cannot be secured. */
export type StopReason = 'outdated' | 'takenOver' | 'insecure'

/** How long a tab waits, at most, before asking the host for a session id again. */
const SESSION_ID_RETRY_MAX_MS = 30_000

/** How long a tab waits for the host's answer to one request for a session id. */
const SESSION_ID_TIMEOUT_MS = 10_000

/**
 * The client side of one remote application: the session id, the security handshake, the WebSocket exchange, the
 * history and the bindings of the views the server publishes.
 *
 * It knows no UI technology. A technology binding (such as `wdc-cube-kotlin-remote-bridge-react`) creates one coordinator, draws
 * each view from its binding (`viewBinding`, `findView`), sets `ViewBinding.forceUpdate` to repaint it, and tells the
 * collector when a view enters and leaves the screen (`viewGarbageCollector.mount`/`unmount`).
 */
export class ScopeCoordinator {
  /** The session id: the tab's, kept in its `sessionStorage`; empty until the host gives a tab with none its own. */
  id: string

  /** The bindings of the views alive on this client, by vsid. */
  readonly viewMap = new Map<string, ViewBinding>()

  formMap: FormMapType = {}

  isConnected = false

  /**
   * Whether this page stopped ({@link stop}): the host refused this client's protocol version (the page is out of
   * date), another connection took the session over, or the browser cannot make the key pair of the connection.
   * Nothing more is sent; the browser's alert says why, and its OK reloads the page.
   */
  get outdated(): boolean {
    return this.stopped
  }

  private stopped = false

  path = ''

  /**
   * Whether the next address the host gives is the page's first: it takes the place of the browser's entry (the
   * address the page was opened at) instead of adding one.
   */
  firstAddressDue = true
  /**
   * Whether the browser's address changed while the page was not connected (a Back or Forward): the host was told
   * nothing, and the next address it gives takes the place of the entry the browser is at, so the two agree again.
   */
  addressMovedWhileDown = false
  baseWebSocketUrl = ''
  /** Listens to the browser's Back and Forward while the page is started (`popstate`). */
  private popStateHandler: ((event: PopStateEvent) => void) | null = null

  readonly dataSecurity: DataSecurity
  readonly contextExchanger: FlushRequestContext
  readonly reconnectController: ReconnectController
  /** Public: the technology binding reports views entering and leaving the screen. */
  readonly viewGarbageCollector: ViewGarbageCollector
  /** The files the user chose, until the host reads them. */
  readonly clientFiles = new ClientFiles()
  private readonly saved = new Set<string>()

  /** What the page keeps for the application while the tab lives (`sessionStorage`). */
  readonly sessionStore: ClientStorage
  /** What the page keeps for the application across visits (`localStorage`); `secure` ciphers it at rest. */
  readonly persistentStore: ClientStorage
  /** The ciphered views opened and read: the first message after a handshake waits for it. */
  private readonly storesReady: Promise<void>
  private readonly idReady: Promise<void>
  /** Counts the starts and stops: a start that waited for the id goes on only if nothing came after it. */
  private starts = 0
  private readonly outdatedMessage: string
  private readonly takenOverMessage: string
  private readonly insecureMessage: string
  /** The language and time zone the page tells the host ({@link BridgeOptions.locale}). */
  readonly locale: () => ClientLocale

  /**
   * @param storageNamespace the prefix of the keys this page keeps in the browser's storage, apart from another page's
   *   on the same origin (as `'store.react:'`)
   * @param options the alerts in the user's language, and the channel's cryptography ({@link BridgeOptions})
   */
  constructor(storageNamespace = '', options: BridgeOptions = {}) {
    this.dataSecurity = new DataSecurity(options.channelCrypto)
    this.outdatedMessage = options.outdatedMessage ?? OUTDATED_MESSAGE
    this.takenOverMessage = options.takenOverMessage ?? TAKEN_OVER_MESSAGE
    this.insecureMessage = options.insecureMessage ?? INSECURE_MESSAGE
    this.locale = options.locale ?? browserLocale
    this.viewMap.set(BROWSER_VSID, new ViewBinding(BROWSER_VSID))

    // each storage's secure view ciphers its values where it keeps them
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
        console.warn('Remote bridge: could not get a session id', error)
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
      // the secure storages are read before the first message ciphers them, and the socket's address carries the
      // session id; a stop meanwhile leaves the page unstarted
      await Promise.all([this.storesReady, this.idReady])
      if (start !== this.starts) return

      // the browser's Back and Forward (pushState and replaceState fire no popstate: no loop)
      this.unlistenHistory()
      resetHistory()
      const handler = () => {
        // the bridge's own step back over the entries an address took the place of
        if (landed()) return
        const hash = globalThis.location.hash
        const path = hash && hash.length > 1 ? hash.substring(1) : '/'
        if (this.path === path) return
        if (this.contextExchanger.down) {
          // not connected: the Back goes nowhere, and the host's address, once it answers, takes the entry back
          this.addressMovedWhileDown = true
          return
        }
        this.onHistoryChange(path)
      }
      globalThis.addEventListener('popstate', handler)
      this.popStateHandler = handler

      // the page's address goes in its start (`p.path`); the request waits for the socket's handshake
      const hash = globalThis.location.hash
      this.path = hash && hash.length > 1 ? hash.substring(1) : '/'
      this.firstAddressDue = true
      this.addressMovedWhileDown = false

      // the page's own request: it goes also while the page is not connected, with its field
      this.formDataOf(BROWSER_VSID)['p.path'] = this.path
      this.submit(BROWSER_VSID, ON_START)

      this.assureContextExchangerIsConnected()
    }

    action().catch(CAUTHED)
  }

  onStop() {
    this.starts++
    this.unlistenHistory()
  }

  private unlistenHistory() {
    if (this.popStateHandler) {
      globalThis.removeEventListener('popstate', this.popStateHandler)
      this.popStateHandler = null
    }
  }

  /** The browser went Back or Forward: the host is told the entry's address; its answer takes that entry's place. */
  onHistoryChange(path: string) {
    this.setFormField(BROWSER_VSID, 'p.path', path)
    this.submit(BROWSER_VSID, ON_HISTORY_CHANGE)
    this.contextExchanger.historyRequested()
  }

  /** The browser view's keep-alive: a request of its own, which the host answers. */
  onKeepAlive() {
    this.submit(BROWSER_VSID, ON_KEEP_ALIVE)
  }

  applyScopes(scopeList: { '#': string; '~'?: boolean; [field: string]: unknown }[]) {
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
   * This page can't go on ({@link outdated}): nothing more is sent, no reconnection, and the browser's alert says why,
   * in the text the page gave for the reason ({@link BridgeOptions}); its OK reloads the page.
   */
  stop(reason: StopReason) {
    // the first reason stays: a page stops once
    if (this.stopped) return
    this.stopped = true
    // no keep-alive, no activity indicator, and no reconnection (with its `error`) any more
    this.contextExchanger.halt()
    this.reconnectController.reset()
    this.clientFiles.clear()
    const browser = this.viewMap.get(BROWSER_VSID)
    if (browser) {
      const text =
        reason === 'takenOver'
          ? this.takenOverMessage
          : reason === 'insecure'
            ? this.insecureMessage
            : this.outdatedMessage
      const scope = browser.getScope() as BrowserScope
      scope.alertMessage = { id: CLIENT_ALERT_ID, args: [text] }
      browser.forceUpdate()
    }
  }

  /** Reloads the page (the conformance runner stands in for it). */
  reloadPage: () => void = () => globalThis.location.reload()

  /**
   * The host does not know this session (close code 4001: its key changed, or the session was made elsewhere). The
   * id kept in the tab is forgotten, so that the new page asks the host for another; if that one is
   * refused too, the page stops and tells the user, instead of reloading forever.
   */
  sessionInvalid() {
    sessionStorage.removeItem(SESSION_ID_KEY)
    if (sessionStorage.getItem(RELOADED_KEY)) {
      sessionStorage.removeItem(RELOADED_KEY)
      this.stop('outdated')
      return
    }
    sessionStorage.setItem(RELOADED_KEY, '1')
    this.reloadPage()
  }

  /** The host accepted this page's session: a later refusal may reload it again. */
  sessionAccepted() {
    sessionStorage.removeItem(RELOADED_KEY)
  }

  /**
   * Sends a view's event, with the form fields set since the last one, and says whether it went. Refused while the
   * page is not connected (from a drop until a handshake is answered): no request is made, nothing waits for the
   * connection, and the fields set for it are dropped, so nothing the user did meanwhile runs later; the page shows the
   * connection's state from the browser's scope (`error`). The page's own requests (its start, the keep-alive) are not
   * refused.
   */
  submit(vsid: string, eventId: number): boolean {
    if (this.outdated) {
      // the alert's OK: a new page brings a client the host speaks to
      if (vsid === BROWSER_VSID && eventId === ON_ALERT_OK) {
        this.reloadPage()
      }
      return false
    }
    return this.send(vsid, eventId, vsid === BROWSER_VSID)
  }

  /** As {@link submit}, without the `submitting` flag. Whether it went. */
  submitSilent(vsid: string, eventId: number): boolean {
    if (this.outdated) {
      return false
    }
    return this.send(vsid, eventId, true)
  }

  private send(vsid: string, eventId: number, silent: boolean): boolean {
    const own = vsid === BROWSER_VSID && (eventId === ON_START || eventId === ON_KEEP_ALIVE)
    const oldFormMap = this.formMap
    this.formMap = {}
    if (this.contextExchanger.down && !own) {
      this.clientFiles.forgetIn(oldFormMap)
      return false
    }
    this.contextExchanger.submit(oldFormMap, vsid, eventId, silent)
    return true
  }

  /**
   * The page went down: the form fields its views set for an event that has not gone are dropped, with the files they
   * name, and none is kept until a handshake is answered ({@link submit}).
   */
  dropForm() {
    this.clientFiles.forgetIn(this.formMap)
    this.formMap = {}
  }

  /** Sets a form field of a view for the next request; while the page is not connected, none is kept. */
  setFormField(vsid: string, fieldName: string, fieldValue: unknown) {
    if (this.contextExchanger.down) return
    this.formDataOf(vsid)[fieldName] = fieldValue
  }

  /**
   * What the user typed in a field of a view's form (a generated emitter's writer): the value goes in the view's form
   * data and the view's scope holds it, both under the field's name, so the view shows what was typed and a value the
   * host writes back is a change it sees. While the page is not connected neither is kept (see {@link submit}).
   */
  setField(vsid: string, name: string, value: unknown) {
    if (this.contextExchanger.down) return
    this.setFormField(vsid, name, value)
    this.viewMap.get(vsid)?.setField(name, value)
  }

  /**
   * Sets a secret form field of a view (a password) for the next request: it travels ciphered with the session's key,
   * when its request goes out, with the key of that socket. While the page is not connected, none is kept.
   */
  setSecretFormField(vsid: string, fieldName: string, fieldValue: string) {
    if (this.contextExchanger.down) return
    this.formDataOf(vsid)[fieldName] = new SecretValue(fieldValue)
  }

  /**
   * Keeps the files the user chose, for the host to read when its presenter asks for them, and tells what an event
   * sends of them (each one's id, name, size and type); a generated emitter sends them so. While the page is not
   * connected, none is kept, and the list is empty ({@link submit}).
   */
  chooseFiles(files: Iterable<Blob & { name?: string }> | ArrayLike<Blob & { name?: string }>): ChosenFile[] {
    if (this.contextExchanger.down) return []
    return this.clientFiles.choose(files)
  }

  /** Tells `listener` how each file the host reads goes out; returns what stops telling it. */
  onFileProgress(listener: (progress: FileProgress) => void): () => void {
    return this.clientFiles.onProgress(listener)
  }

  /** The address a download is fetched at, or `null` for one with none. */
  downloadUrl(download: DownloadValue | null | undefined): string | null {
    if (!download?.url) {
      return null
    }
    const base = this.reconnectController.url.replace(/^ws/, 'http') + '/'
    return new URL(download.url, base).href
  }

  /**
   * Saves a download, or opens it when it is `inline`, once: a view that draws the same download again saves nothing
   * more (the host takes it out of its field once it is fetched).
   */
  saveDownload(download: DownloadValue | null | undefined) {
    const url = this.downloadUrl(download)
    if (!url || !download || this.saved.has(url)) {
      return
    }
    this.saved.add(url)
    const link = document.createElement('a')
    link.href = url
    if (download.inline) {
      link.target = '_blank'
      link.rel = 'noopener'
    } else {
      link.download = download.name ?? ''
    }
    link.style.display = 'none'
    document.body.appendChild(link)
    link.click()
    link.remove()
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
  decipherStorageDelta(delta: Record<string, unknown>): DecipheredStorageEntry[] {
    const entries: DecipheredStorageEntry[] = []
    const add = (scope: unknown, store: ClientStorage) => {
      if (!scope || typeof scope !== 'object') return
      for (const [key, ciphered] of Object.entries(scope as Record<string, unknown>)) {
        if (store instanceof WebClientStorage && store.reserves(key)) {
          console.warn(
            key.startsWith(SECURE_KEY_PREFIX)
              ? `Remote bridge: a plain scope's key may not start with ${SECURE_KEY_PREFIX}: ${key}`
              : `Remote bridge: the host may not write the bridge's own key: ${key}`,
          )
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

  /** Keeps what {@link decipherStorageDelta} gave, in order: a removal removes, a value that does not decipher is refused. */
  async storeDeciphered(entries: DecipheredStorageEntry[]): Promise<void> {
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

  /**
   * Deciphers and keeps what the host changed in the page's storage. The key of the connection is taken now: a caller
   * that must keep the deltas in order while the next one comes on another socket deciphers each one first
   * ({@link decipherStorageDelta}) and keeps them in order ({@link storeDeciphered}).
   */
  applyStorageDelta(delta: Record<string, unknown>): Promise<void> {
    return this.storeDeciphered(this.decipherStorageDelta(delta))
  }
}

/** An entry the host changed in the page's storage: its value being deciphered, or `null` for its removal. */
export type DecipheredStorageEntry = {
  store: ClientStorage
  key: string
  value: Promise<{ text: string } | { error: unknown }> | null
}
