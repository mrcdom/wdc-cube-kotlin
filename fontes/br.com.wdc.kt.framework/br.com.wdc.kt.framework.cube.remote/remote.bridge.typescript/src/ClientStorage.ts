/**
 * What a page keeps for the application, by key: the host reads it in the first message after each handshake and
 * changes it in its answers (`storage`, ciphered with the connection's key). Two scopes, as on the host's side:
 *
 * - session ({@link SessionStorageClientStorage}): `sessionStorage`, while the tab lives (a reload keeps it);
 * - persistent ({@link LocalStorageClientStorage}): `localStorage`, across visits.
 *
 * `secure` is the view for what must be protected at rest, such as a sign-in kept between visits: AES-GCM with a key
 * the page cannot export ({@link EncryptedLocalStorage}).
 */
export interface ClientStorage {
  /** The view for what must be protected at rest (`this` when this one already is). */
  readonly secure: ClientStorage

  get(key: string): string | null
  set(key: string, value: string): void
  remove(key: string): void

  /** Every entry of this view, for the first message after a handshake. */
  all(): Record<string, string>
}

/** Prefix, inside a page's namespace, of the keys of the `secure` view: the plain views leave them out of `all()`. */
export const SECURE_KEY_PREFIX = 'sec.'

/** The tab's session id, kept by the bridge in `sessionStorage` outside any namespace. */
export const SESSION_ID_KEY = 'app_id'

/** Set while the page reloads for a session the host refused, kept by the bridge as [SESSION_ID_KEY] is. */
export const RELOADED_KEY = 'app_reloaded_for_session'

/** The bridge's own keys: a session storage of an empty namespace neither lists them nor lets the host change them. */
export const BRIDGE_SESSION_KEYS: ReadonlySet<string> = new Set([SESSION_ID_KEY, RELOADED_KEY])

/** A storage that lives in memory only: where there is no Web Storage, or when Web Crypto cannot protect a value. */
export class InMemoryClientStorage implements ClientStorage {
  private readonly data = new Map<string, string>()

  get secure(): ClientStorage {
    return this
  }

  get(key: string): string | null {
    return this.data.get(key) ?? null
  }

  set(key: string, value: string): void {
    this.data.set(key, value)
  }

  remove(key: string): void {
    this.data.delete(key)
  }

  all(): Record<string, string> {
    return Object.fromEntries(this.data)
  }
}

/**
 * A view over a Web Storage, inside [namespace]: the prefix of every key it keeps there, which keeps one page's
 * entries apart from another's on the same origin.
 */
export abstract class WebClientStorage implements ClientStorage {
  private secureView: ClientStorage | null = null

  protected constructor(
    private readonly namespace: string,
    private readonly secureFactory: () => ClientStorage,
    private readonly bridgeKeys: ReadonlySet<string> = new Set(),
  ) {}

  protected abstract backing(): Storage

  get secure(): ClientStorage {
    return (this.secureView ??= this.secureFactory())
  }

  /** Whether [key] is not the application's: the secure view's (`sec.`), or one the bridge keeps for itself. */
  reserves(key: string): boolean {
    return key.startsWith(SECURE_KEY_PREFIX) || this.bridgeKeys.has(this.namespace + key)
  }

  get(key: string): string | null {
    return this.backing().getItem(this.namespace + key)
  }

  set(key: string, value: string): void {
    if (this.isBridgeKey(key)) return
    this.backing().setItem(this.namespace + key, value)
  }

  remove(key: string): void {
    if (this.isBridgeKey(key)) return
    this.backing().removeItem(this.namespace + key)
  }

  /** The bridge's own keys are not the application's to write, as in the Java framework: refused, with a warning. */
  private isBridgeKey(key: string): boolean {
    if (!this.bridgeKeys.has(this.namespace + key)) return false
    console.warn(`[storage] the session scope may not write the bridge's own key: ${key}`)
    return true
  }

  all(): Record<string, string> {
    const backing = this.backing()
    const result: Record<string, string> = {}
    for (let i = 0; i < backing.length; i++) {
      const rawKey = backing.key(i)
      if (rawKey === null || !rawKey.startsWith(this.namespace)) continue
      const key = rawKey.substring(this.namespace.length)
      if (this.reserves(key)) continue
      const value = backing.getItem(rawKey)
      if (value !== null) result[key] = value
    }
    return result
  }
}

/** The session scope: `sessionStorage`, while the tab lives. */
export class SessionStorageClientStorage extends WebClientStorage {
  constructor(namespace = '', secureFactory: () => ClientStorage = () => new InMemoryClientStorage()) {
    super(namespace, secureFactory, BRIDGE_SESSION_KEYS)
  }

  protected backing() {
    return sessionStorage
  }
}

/** The persistent scope: `localStorage`, across visits. */
export class LocalStorageClientStorage extends WebClientStorage {
  constructor(namespace = '', secureFactory: () => ClientStorage = () => new InMemoryClientStorage()) {
    super(namespace, secureFactory)
  }

  protected backing() {
    return localStorage
  }
}
