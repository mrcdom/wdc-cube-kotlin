/**
 * The few browser globals the bridge reads, for running it in Node: Web Storage, the document, the location, the
 * window's listeners and the history. The WebSocket is installed by each test (FakeWebSocket); Web Crypto is Node's
 * own; there is no IndexedDB, so the encrypted storage works in memory.
 */

class MemoryStorage implements Storage {
  private readonly items = new Map<string, string>()

  get length() {
    return this.items.size
  }

  clear() {
    this.items.clear()
  }

  getItem(key: string) {
    return this.items.get(key) ?? null
  }

  key(index: number) {
    return [...this.items.keys()][index] ?? null
  }

  removeItem(key: string) {
    this.items.delete(key)
  }

  setItem(key: string, value: string) {
    this.items.set(key, String(value))
  }
}

const g = globalThis as Record<string, unknown>

Object.defineProperty(g, 'sessionStorage', { value: new MemoryStorage(), configurable: true, writable: true })
Object.defineProperty(g, 'localStorage', { value: new MemoryStorage(), configurable: true, writable: true })

const fakeLocation = {
  protocol: 'http:',
  host: 'localhost:8080',
  pathname: '/store/index.html',
  hash: '',
  reloads: 0,
  reload() {
    fakeLocation.reloads++
  },
}

Object.defineProperty(g, 'location', { value: fakeLocation, configurable: true, writable: true })
g.document = {
  cookie: '',
  hidden: false,
  location: fakeLocation,
  addEventListener() {},
  removeEventListener() {},
}

/** The window's listeners: the bridge listens to `popstate`. */
const listeners = new Map<string, Set<(event: unknown) => void>>()
g.addEventListener = (type: string, listener: (event: unknown) => void) => {
  let ofType = listeners.get(type)
  if (!ofType) {
    ofType = new Set()
    listeners.set(type, ofType)
  }
  ofType.add(listener)
}
g.removeEventListener = (type: string, listener: (event: unknown) => void) => {
  listeners.get(type)?.delete(listener)
}

/** The hash of an address given to `pushState`/`replaceState` (`#…`, or empty). */
function hashOf(url: string | URL | null | undefined) {
  const text = String(url ?? '')
  const at = text.indexOf('#')
  return at < 0 || at === text.length - 1 ? '' : text.substring(at)
}

/** The tab's history: its entries are hashes, the location shows the current one, and Back tells `popstate`. */
export class FakeHistory {
  private entries: { hash: string; state: unknown }[] = [{ hash: '', state: null }]
  private at = 0

  get length() {
    return this.entries.length
  }

  /** The entry the browser is at, counted from the first. */
  get index() {
    return this.at
  }

  get state() {
    return this.entries[this.at].state
  }

  /** A new page, opened at that hash: one entry. */
  reset(hash: string) {
    this.traversesLater = false
    this.entries = [{ hash: hash ? `#${hash}` : '', state: null }]
    this.at = 0
    this.show()
  }

  pushState(state: unknown, _unused: string, url?: string | URL | null) {
    this.entries.splice(this.at + 1)
    this.entries.push({ hash: hashOf(url), state: structuredClone(state) })
    this.at++
    this.show()
  }

  replaceState(state: unknown, _unused: string, url?: string | URL | null) {
    this.entries[this.at] = { hash: hashOf(url), state: structuredClone(state) }
    this.show()
  }

  back() {
    this.go(-1)
  }

  /**
   * Whether `go` moves on a later task, as a browser does: until then the location, the state and the index stay the
   * entry's being left. Otherwise it moves at once, and only `popstate` comes later.
   */
  traversesLater = false

  /** Goes that many entries forward (back, when negative), as far as there are entries, and tells `popstate`. */
  go(delta: number) {
    const to = Math.max(0, Math.min(this.entries.length - 1, this.at + delta))
    if (to === this.at) {
      return
    }
    const move = () => {
      this.at = to
      this.show()
    }
    if (!this.traversesLater) {
      move()
    }
    setTimeout(() => {
      if (this.traversesLater) {
        move()
      }
      for (const listener of [...(listeners.get('popstate') ?? [])]) {
        listener({ type: 'popstate', state: null })
      }
    }, 0)
  }

  /** The hashes of the entries, the first to the last. */
  get hashes() {
    return this.entries.map((entry) => entry.hash)
  }

  private show() {
    ;(globalThis.location as { hash: string }).hash = this.entries[this.at].hash
  }
}

g.history = new FakeHistory()

/** The host's session init: each call another signed id, as the host's own (`/api/session/init`). */
let sessionIds = 0
g.fetch = async (url: string) => {
  if (String(url).endsWith('/api/session/init')) {
    return new Response(JSON.stringify({ appId: `session-${++sessionIds}` }), { status: 200 })
  }
  return new Response('', { status: 404 })
}
