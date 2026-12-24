import { type ClientStorage, SECURE_KEY_PREFIX } from './ClientStorage.js'
import { CAUTHED } from './constants.js'

const IDB_NAME = '_sec'
const IDB_STORE = 'k'
const IDB_KEY = 0
/** How long the page waits for IndexedDB before keeping the secure values in memory. */
const KEY_WAIT_MS = 3000
const IV_SIZE = 12

/**
 * The `secure` view of a Web Storage: each value AES-GCM ciphered, under `<namespace>sec.<key>` as
 * `Base64(IV ‖ ciphertext and tag)`, a new random IV per write.
 *
 * The AES-256 key is made with `extractable: false` and kept in the origin's IndexedDB (database `_sec`, store `k`):
 * its bytes never reach JavaScript, not even through `crypto.subtle.exportKey()`, so a script injected in the page can
 * use the page but cannot take the key, nor read the values outside it.
 *
 * {@link initialize} opens the key and deciphers what is kept into memory; after it, `get`, `set` and `remove` work on
 * that copy at once, and each write reaches the Web Storage in order, as soon as it is ciphered. A value that does not
 * decipher (another key, or tampered with) is dropped, unless it changed meanwhile. A `set` or a `remove` made while it
 * reads wins over what was kept, and a value set before the key was open is stored once it is. Without IndexedDB or Web
 * Crypto (a page on plain HTTP, some private modes), the values live in memory only.
 */
export class EncryptedLocalStorage implements ClientStorage {
  private readonly cache = new Map<string, string>()
  private cryptoKey: CryptoKey | null = null
  private readonly prefix: string
  private writes: Promise<void> = Promise.resolve()
  /** The keys set or removed while [initialize] reads what is kept: what was read does not undo them. */
  private touched: Set<string> | null = new Set()

  constructor(
    namespace = '',
    private readonly storage: Storage = localStorage,
  ) {
    this.prefix = `${namespace}${SECURE_KEY_PREFIX}`
  }

  get secure(): ClientStorage {
    return this
  }

  get(key: string): string | null {
    return this.cache.get(key) ?? null
  }

  set(key: string, value: string): void {
    this.cache.set(key, value)
    this.touched?.add(key)
    const cryptoKey = this.cryptoKey
    if (!cryptoKey) return
    this.writes = this.writes
      .then(async () => {
        const stored = await encryptValue(cryptoKey, value)
        // a later write of the same key may have come meanwhile: the last one wins
        if (this.cache.get(key) === value) this.storage.setItem(this.prefix + key, stored)
      })
      .catch(CAUTHED)
  }

  remove(key: string): void {
    this.cache.delete(key)
    this.touched?.add(key)
    this.writes = this.writes.then(() => this.storage.removeItem(this.prefix + key)).catch(CAUTHED)
  }

  all(): Record<string, string> {
    return Object.fromEntries(this.cache)
  }

  /** Opens the key and deciphers what is kept. Awaited before the values are read. */
  async initialize(): Promise<void> {
    if (this.touched === null) return // read once
    let key: CryptoKey
    try {
      key = await sharedKey()
    } catch {
      this.touched = null
      return // no IndexedDB or no Web Crypto: in memory only
    }
    this.cryptoKey = key
    // a value set before the key was open is kept now
    for (const short of this.touched ?? []) {
      const value = this.cache.get(short)
      if (value !== undefined) this.set(short, value)
    }

    const entries: { key: string; stored: string }[] = []
    for (let i = 0; i < this.storage.length; i++) {
      const rawKey = this.storage.key(i)
      if (!rawKey?.startsWith(this.prefix)) continue
      const stored = this.storage.getItem(rawKey)
      if (stored) entries.push({ key: rawKey.substring(this.prefix.length), stored })
    }
    await Promise.all(
      entries.map(async ({ key: short, stored }) => {
        const text = await decryptValue(key, stored)
        if (this.touched?.has(short)) return // set or removed meanwhile: that wins
        if (text === null) {
          // only if it still holds what was read: another tab's write meanwhile is kept
          if (this.storage.getItem(this.prefix + short) === stored) this.storage.removeItem(this.prefix + short)
        } else {
          this.cache.set(short, text)
        }
      }),
    )
    this.touched = null
  }
}

/**
 * The origin's key, opened once for every view: two views that open an empty database at the same time would each
 * make a key, and what was ciphered with the one not kept could never be read again.
 */
let keyPromise: Promise<CryptoKey> | null = null

function sharedKey(): Promise<CryptoKey> {
  keyPromise ??= openOrCreateKey().catch((error: unknown) => {
    keyPromise = null
    throw error
  })
  return keyPromise
}

/**
 * The key kept in IndexedDB, made and kept there the first time. Two pages making it at once keep the first one: the
 * other reads it back. A database that does not answer in [KEY_WAIT_MS] (another tab holding an old version, a stalled
 * store) does not hold the page: the values stay in memory.
 */
function openOrCreateKey(): Promise<CryptoKey> {
  if (typeof crypto === 'undefined' || !crypto.subtle || typeof indexedDB === 'undefined') {
    return Promise.reject(new Error('No Web Crypto or no IndexedDB'))
  }
  return new Promise((resolve, reject) => {
    // the database once open: closed on every outcome, the limit's included, so it blocks no later upgrade
    let opened: IDBDatabase | undefined
    const close = () => {
      opened?.close()
      opened = undefined
    }
    const timer = setTimeout(() => {
      close()
      reject(new Error('IndexedDB did not answer'))
    }, KEY_WAIT_MS)
    const done = (key: CryptoKey) => {
      clearTimeout(timer)
      resolve(key)
    }
    const fail = (error: unknown) => {
      clearTimeout(timer)
      reject(error instanceof Error ? error : new Error(String(error)))
    }
    const open = indexedDB.open(IDB_NAME, 1)
    open.onupgradeneeded = () => open.result.createObjectStore(IDB_STORE)
    open.onerror = () => fail(open.error)
    open.onblocked = () => fail(new Error('IndexedDB is blocked'))
    open.onsuccess = () => {
      const db = (opened = open.result)
      const kept = (key: CryptoKey) => {
        close()
        done(key)
      }
      const failed = (error: unknown) => {
        close()
        fail(error)
      }
      const read = (then: (found: CryptoKey | undefined) => void) => {
        try {
          const get = db.transaction(IDB_STORE, 'readonly').objectStore(IDB_STORE).get(IDB_KEY)
          get.onerror = () => failed(get.error)
          get.onsuccess = () => then(get.result as CryptoKey | undefined)
        } catch (error) {
          failed(error)
        }
      }
      read((found) => {
        if (found) {
          kept(found)
          return
        }
        crypto.subtle
          .generateKey({ name: 'AES-GCM', length: 256 }, false, ['encrypt', 'decrypt'])
          .then((key) => {
            const add = db.transaction(IDB_STORE, 'readwrite').objectStore(IDB_STORE).add(key, IDB_KEY)
            add.onsuccess = () => kept(key)
            // another page kept its key first: that one is the site's
            add.onerror = (event) => {
              event.preventDefault()
              read((theirs) => (theirs ? kept(theirs) : failed(add.error)))
            }
          })
          .catch(failed)
      })
    }
  })
}

async function encryptValue(key: CryptoKey, text: string): Promise<string> {
  const iv = crypto.getRandomValues(new Uint8Array(IV_SIZE))
  const ciphered = new Uint8Array(
    await crypto.subtle.encrypt({ name: 'AES-GCM', iv }, key, new TextEncoder().encode(text)),
  )
  const combined = new Uint8Array(IV_SIZE + ciphered.length)
  combined.set(iv, 0)
  combined.set(ciphered, IV_SIZE)
  let binary = ''
  for (const byte of combined) binary += String.fromCharCode(byte)
  return btoa(binary)
}

/** The text of a value [encryptValue] made, or `null` when it does not decipher. */
async function decryptValue(key: CryptoKey, stored: string): Promise<string | null> {
  try {
    const binary = atob(stored)
    const bytes = new Uint8Array(binary.length)
    for (let i = 0; i < binary.length; i++) bytes[i] = binary.charCodeAt(i)
    const plain = await crypto.subtle.decrypt(
      { name: 'AES-GCM', iv: bytes.slice(0, IV_SIZE) },
      key,
      bytes.slice(IV_SIZE),
    )
    return new TextDecoder().decode(plain)
  } catch {
    return null
  }
}
