import { readdirSync, readFileSync } from 'node:fs'
import { join } from 'node:path'
import { afterEach, beforeEach, describe, it } from 'vitest'
import { ScopeCoordinator } from '../src/ScopeCoordinator'
import { type ChannelCrypto, NobleChannelCrypto, WebChannelCrypto } from '../src/ChannelCrypto'
import { BROWSER_VSID } from '../src/constants'
import { FixtureMatcher } from './FixtureMatcher'

/**
 * Runs every client fixture of `conformance/client/` against this client, with a fake WebSocket: the runner plays the
 * host, the coordinator is the client under test. Each fixture runs with both channel cryptographies, as in the Java
 * framework: Web Crypto, and the pure JavaScript one a page served on plain HTTP takes.
 */

/**
 * The channel cryptography of each run. A page without Web Crypto (`noWebCrypto`) has only the pure JavaScript one:
 * its fixtures run in the pure JS run alone, as in the Java framework.
 */
const cryptos: { name: string; make: (noWebCrypto: boolean) => ChannelCrypto | null }[] = [
  { name: 'Web Crypto', make: (noWebCrypto) => (noWebCrypto ? null : new WebChannelCrypto(hostSubtle)) },
  { name: 'pure JS', make: () => new NobleChannelCrypto() },
]

const FIXTURES = join(__dirname, '..', '..', 'conformance', 'client')

/** The sockets the client opened, newest last; what it sent on each. */
class FakeWebSocket {
  static readonly CONNECTING = 0
  static readonly OPEN = 1
  static readonly CLOSING = 2
  static readonly CLOSED = 3
  static readonly opened: FakeWebSocket[] = []

  readyState = FakeWebSocket.CONNECTING
  readonly sent: string[] = []
  onopen: ((event: Event) => void) | null = null
  onmessage: ((event: MessageEvent) => void) | null = null
  onclose: ((event: CloseEvent) => void) | null = null
  onerror: ((event: Event) => void) | null = null

  constructor(readonly url: string) {
    if ([...retired].some((id) => url.endsWith(`/dispatcher/${id}`))) return
    FakeWebSocket.opened.push(this)
    setTimeout(() => {
      this.readyState = FakeWebSocket.OPEN
      this.onopen?.(new Event('open'))
    }, 0)
  }

  send(text: string) {
    this.sent.push(text)
  }

  close() {
    if (this.readyState === FakeWebSocket.CLOSED) return
    this.readyState = FakeWebSocket.CLOSED
    setTimeout(() => this.onclose?.(new CloseEvent('close', { code: 1000 })), 0)
  }
}

const delay = (ms: number) => new Promise((resolve) => setTimeout(resolve, ms))

/** The message without the browser's keep-alive events; `null` if nothing but its request id is left. */
function withoutKeepAlives(message: Record<string, unknown>): Record<string, unknown> | null {
  const events = message.event as string[] | undefined
  if (events) {
    const kept = events.filter((it) => it !== `${BROWSER_VSID}:2`)
    if (kept.length === 0) delete message.event
    else message.event = kept
  }
  return Object.keys(message).every((key) => key === 'requestId') ? null : message
}

/** The host's Web Crypto: a fixture may take it from the page (`noWebCrypto`), never from the host it plays. */
const hostSubtle = globalThis.crypto.subtle

/** `"$serverKey"`: a new P-256 public key, as a host makes one to answer the handshake. */
async function withServerKey(message: Record<string, unknown>) {
  if (message.serverKey === '$serverKey') {
    const pair = await hostSubtle.generateKey({ name: 'ECDH', namedCurve: 'P-256' }, true, ['deriveBits'])
    const spki = new Uint8Array(await hostSubtle.exportKey('spki', pair.publicKey))
    message.serverKey = btoa(String.fromCharCode(...spki))
  }
  return message
}

/** The page's store of a scope of the protocol's `storage`. */
function storeOf(client: ScopeCoordinator, scope: string) {
  if (scope === 'session') return client.sessionStore
  if (scope === 'persistent') return client.persistentStore
  if (scope === 'persistent-secure') return client.persistentStore.secure
  throw new Error(`no storage scope ${scope}`)
}

/** [message] with its `storage` deciphered with the connection's key: a fixture names the values in clear. */
async function storagePlain(client: ScopeCoordinator, message: Record<string, unknown>) {
  const storage = message.storage as Record<string, Record<string, string>> | undefined
  if (storage) {
    for (const entries of Object.values(storage)) {
      for (const [key, value] of Object.entries(entries)) entries[key] = await client.dataSecurity.b64Decipher(value)
    }
  }
  return message
}

/** [message] with its `storage` ciphered with the connection's key, as a host sends it; `null` stays a removal. */
async function storageCiphered(client: ScopeCoordinator, message: Record<string, unknown>) {
  const storage = message.storage as Record<string, Record<string, string | null>> | undefined
  if (storage) {
    // the key of the handshake the client is completing
    for (const entries of Object.values(storage)) {
      for (const [key, value] of Object.entries(entries)) {
        if (value !== null) entries[key] = await client.dataSecurity.b64Cipher(value)
      }
    }
  }
  return message
}

/**
 * The sessions of the clients a fixture let go of: a reconnection one still had due — after a few failed attempts it
 * waits a while — opens a socket a later fixture would take for its own. No socket of theirs counts.
 */
const retired = new Set<string>()

function letGo(client: ScopeCoordinator) {
  client.onStop()
  // a client let go of before it had an id opens no socket under one
  if (client.id) retired.add(client.id)
}

async function runFixture(
  fixture: { steps: Record<string, any>[] },
  makeCrypto: (noWebCrypto: boolean) => ChannelCrypto | null,
) {
  const matcher = new FixtureMatcher()
  let client: ScopeCoordinator | null = null
  let socket: FakeWebSocket | null = null
  let seen = 0
  let reloaded = false
  // the browser's entries when the fixture's page started
  let historyBase = 0
  // a new tab, with Web Crypto even if the last fixture failed without it
  sessionStorage.clear()
  localStorage.clear()
  delete (globalThis.crypto as unknown as Record<string, unknown>).subtle

  const nextSent = async () => {
    for (let attempt = 0; attempt < 250; attempt++) {
      while (socket && seen < socket.sent.length) {
        const message = withoutKeepAlives(JSON.parse(socket.sent[seen++]))
        if (message) return await storagePlain(client!, message)
      }
      await delay(20)
    }
    throw new Error('nothing was sent')
  }

  for (const [index, step] of fixture.steps.entries()) {
    try {
      if (step.start) {
        window.location.hash = step.start.hash
        sessionStorage.removeItem('app_id')
        const before = FakeWebSocket.opened.length
        if (client) letGo(client)
        if (step.start.noWebCrypto) {
          // as on a page served on plain HTTP; the fixture's end gives it back
          Object.defineProperty(globalThis.crypto, 'subtle', { value: undefined, configurable: true })
        }
        const channelCrypto = makeCrypto(step.start.noWebCrypto === true)
        if (!channelCrypto) throw new Error('no channel cryptography for this page')
        // a page whose browser cannot make the key pair (`keyPairFails`), whatever its cryptography
        const pageCrypto: ChannelCrypto =
          step.start.keyPairFails === true
            ? { newKeyAgreement: () => Promise.reject(new Error('no key pair')) }
            : channelCrypto
        client = new ScopeCoordinator('', { channelCrypto: pageCrypto })
        for (const [scope, entries] of Object.entries(
          (step.start.kept ?? {}) as Record<string, Record<string, string>>,
        )) {
          for (const [key, value] of Object.entries(entries)) storeOf(client, scope).set(key, value)
        }
        client.reloadPage = () => {
          reloaded = true
        }
        reloaded = false
        client.onStart()
        for (let attempt = 0; attempt < 250 && FakeWebSocket.opened.length === before; attempt++) await delay(20)
        if (FakeWebSocket.opened.length === before) throw new Error('the client opened no socket')
        socket = FakeWebSocket.opened[FakeWebSocket.opened.length - 1]
        seen = 0
        historyBase = window.history.length
      } else if (step.expectSent) {
        matcher.match(step.expectSent, await nextSent())
      } else if (step.expectNothingSent) {
        await delay(500)
        while (socket && seen < socket.sent.length) {
          const message = withoutKeepAlives(JSON.parse(socket.sent[seen++]))
          if (message) throw new Error(`expected nothing sent, got ${JSON.stringify(message)}`)
        }
      } else if (step.receive) {
        const message = await storageCiphered(
          client!,
          await withServerKey(matcher.substitute(step.receive) as Record<string, unknown>),
        )
        socket!.onmessage!(new MessageEvent('message', { data: JSON.stringify(message) }))
        await delay(50)
      } else if (step.expectKept) {
        await delay(50)
        for (const [scope, entries] of Object.entries(step.expectKept as Record<string, unknown>)) {
          matcher.match(entries, storeOf(client!, scope).all(), `$.${scope}`)
        }
      } else if (step.setField) {
        client!.setFormField(step.setField.vsid, step.setField.name, step.setField.value)
      } else if (step.fire) {
        client!.submit(step.fire.vsid, step.fire.event)
      } else if (step.expectScope) {
        const vsid = matcher.substitute(step.expectScope.vsid) as string
        const binding = client!.viewMap.get(vsid)
        if (!binding) throw new Error(`no view ${vsid}`)
        matcher.match(step.expectScope.scope, binding.getScope())
      } else if (step.mount) {
        client!.viewGarbageCollector.mount(matcher.substitute(step.mount) as string)
      } else if (step.unmount) {
        const vsid = matcher.substitute(step.unmount) as string
        const binding = client!.viewMap.get(vsid)
        if (!binding) throw new Error(`no view ${vsid} to take off the screen`)
        client!.viewGarbageCollector.mark(binding)
      } else if (step.expectNoView) {
        const vsid = matcher.substitute(step.expectNoView) as string
        if (client!.viewMap.has(vsid)) throw new Error(`the view ${vsid} is still there`)
      } else if (step.closeSocket !== undefined) {
        socket!.readyState = FakeWebSocket.CLOSED
        socket!.onclose!(new CloseEvent('close', { code: step.closeSocket }))
        await delay(50)
      } else if (step.socketError) {
        socket!.onerror!(new Event('error'))
      } else if (step.expectReconnect) {
        const before = FakeWebSocket.opened.length
        for (let attempt = 0; attempt < 250 && FakeWebSocket.opened.length === before; attempt++) await delay(20)
        if (FakeWebSocket.opened.length === before) throw new Error('the client did not connect again')
        socket = FakeWebSocket.opened[FakeWebSocket.opened.length - 1]
        seen = 0
      } else if (step.expectNoReconnect) {
        // longer than the first wait before a reconnection (2 s)
        const before = FakeWebSocket.opened.length
        await delay(3000)
        if (FakeWebSocket.opened.length !== before) throw new Error('the client connected again')
      } else if (step.expectAddress) {
        const hash = `#${step.expectAddress.hash}`
        if (window.location.hash !== hash) throw new Error(`expected address ${hash}, was ${window.location.hash}`)
        const entries = window.history.length - historyBase
        if (entries !== step.expectAddress.entries) {
          throw new Error(`expected ${step.expectAddress.entries} entries added, were ${entries}`)
        }
      } else if (step.back) {
        const from = window.location.hash
        window.history.back()
        for (let attempt = 0; attempt < 100 && window.location.hash === from; attempt++) await delay(20)
        if (window.location.hash === from) throw new Error('the browser did not go back')
      } else if (step.expectReload !== undefined) {
        if (reloaded !== step.expectReload) throw new Error(`expected reload = ${step.expectReload}`)
      } else if (step.expectOutdated !== undefined) {
        if (client!.outdated !== step.expectOutdated) throw new Error(`expected outdated = ${step.expectOutdated}`)
      } else {
        throw new Error(`unknown step ${JSON.stringify(step)}`)
      }
    } catch (e) {
      throw new Error(`step ${index + 1}: ${(e as Error).message}`, { cause: e })
    }
  }
  if (client) letGo(client)
  delete (globalThis.crypto as unknown as Record<string, unknown>).subtle
}

/** The host's `/api/session/init`: another id at each call, as the host signs them. */
let sessionIds = 0
const fakeSessionInit = (async (url: string | URL | Request) => {
  if (String(url).endsWith('/api/session/init')) {
    return new Response(JSON.stringify({ appId: `session-${++sessionIds}` }), { status: 200 })
  }
  return new Response('', { status: 404 })
}) as typeof fetch

describe('client conformance fixtures', () => {
  let realWebSocket: typeof WebSocket
  let realFetch: typeof fetch

  beforeEach(() => {
    realWebSocket = globalThis.WebSocket
    realFetch = globalThis.fetch
    globalThis.WebSocket = FakeWebSocket as unknown as typeof WebSocket
    globalThis.fetch = fakeSessionInit
  })

  afterEach(() => {
    globalThis.WebSocket = realWebSocket
    globalThis.fetch = realFetch
  })

  it('a tab with no session id asks the host for its own: two tabs that start at once get one each', async () => {
    sessionStorage.clear()
    const before = FakeWebSocket.opened.length
    const first = new ScopeCoordinator()
    sessionStorage.clear() // the other tab's sessionStorage
    const second = new ScopeCoordinator()
    first.onStart()
    second.onStart()
    for (let attempt = 0; attempt < 250 && FakeWebSocket.opened.length < before + 2; attempt++) await delay(20)
    first.onStop()
    second.onStop()

    if (!first.id || !second.id || first.id === second.id) {
      throw new Error(`the tabs' ids: ${first.id}, ${second.id}`)
    }
    const urls = FakeWebSocket.opened.slice(before).map((socket) => socket.url)
    if (!urls[0]?.endsWith(`/dispatcher/${first.id}`) || !urls[1]?.endsWith(`/dispatcher/${second.id}`)) {
      throw new Error(`the sockets: ${urls.join(', ')}`)
    }
  })

  const files = readdirSync(FIXTURES)
    .filter((it) => it.endsWith('.json'))
    .sort()
  it('has fixtures', () => {
    if (files.length === 0) throw new Error(`no client fixtures in ${FIXTURES}`)
  })
  for (const { name, make } of cryptos) {
    for (const file of files) {
      const fixture = JSON.parse(readFileSync(join(FIXTURES, file), 'utf8'))
      const needsNoWebCrypto = fixture.steps.some((step: Record<string, any>) => step.start?.noWebCrypto === true)
      const run = needsNoWebCrypto && make(true) === null ? it.skip : it
      run(`${file} (${name})`, async () => {
        await runFixture(fixture, make)
      })
    }
  }
})
