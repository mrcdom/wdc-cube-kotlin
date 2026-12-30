/**
 * The client side of the conformance fixtures (conformance/client/*.json): runs a fixture's steps against a page's
 * bridge, with a fake WebSocket it drives as the host and a fake tab history. The conformance test runs every fixture
 * through it; a binding's test runs one with views drawn on the scopes it brings.
 */
import { expect } from 'vitest'

import { ScopeCoordinator, type ClientLocale } from '../src/ScopeCoordinator.js'
import type { ChannelCrypto } from '../src/ChannelCrypto.js'
import type { ClientStorage } from '../src/ClientStorage.js'
import type { FakeHistory } from './browserGlobals.js'
import { FixtureMatcher } from './FixtureMatcher.js'
import {
  FakeWebSocket,
  HostKeys,
  hostCipher,
  hostDecipher,
  socketEvent,
  waitFor,
  withoutKeepAlives,
} from './remoteHost.js'

/** How long `expectNothingSent` watches the socket. */
const QUIET_MS = 300
/** How long `expectReconnect` waits for the new socket: the second attempt in a row waits 4 s. */
const RECONNECT_WAIT_MS = 8000
/** How long `expectNoReconnect` watches for a new socket: longer than the first wait before a reconnection (2 s). */
const NO_RECONNECT_WAIT_MS = 3000

// oxlint-disable-next-line typescript/no-explicit-any -- a fixture's step, read as JSON
export type Step = Record<string, any>

/** The pages the runner started: a test stops them when it ends. */
export const started: ScopeCoordinator[] = []

const history = () => globalThis.history as unknown as FakeHistory
const delay = (ms: number) => new Promise((resolve) => setTimeout(resolve, ms))

/** Waits until `check` stops throwing, then checks once more, so that a failure says what was there. */
async function eventually(check: () => void, timeoutMs = 3000) {
  await waitFor(() => {
    try {
      check()
      return true
    } catch {
      return false
    }
  }, timeoutMs).catch(() => undefined)
  check()
}

// :: Runner

export class ClientRunner {
  private readonly matcher = new FixtureMatcher()
  private app: ScopeCoordinator | null = null
  private socket: FakeWebSocket | null = null
  /** How many of the socket's messages the steps read. */
  private consumed = 0
  /** The key of the socket's connection, once its handshake was answered. */
  private key: Buffer | null = null
  private reloaded = false
  /** The history's length when the page started. */
  private historyBase = 0
  /** The browser's language and time zone, as the fixture gives them. */
  private localeNow: ClientLocale = {}
  /** The entry the browser was at when the page started. */
  private historyIndexBase = 0
  /** What lets the reads of the files chosen with `held` go on (`releaseFiles`). */
  private releaseReads: () => void = () => undefined
  private readonly readsHeld = new Promise<void>((resolve) => {
    this.releaseReads = resolve
  })

  constructor(private readonly makeCrypto: (noWebCrypto: boolean) => ChannelCrypto | null) {}

  private client() {
    if (!this.app) throw new Error('no page started')
    return this.app
  }

  /** The page the fixture started. */
  get page() {
    return this.client()
  }

  private current() {
    if (!this.socket) throw new Error('the client opened no connection')
    return this.socket
  }

  /** The next message the client sent, keep-alives left out, its storage deciphered. */
  private nextSent() {
    const sent = this.current().sent
    while (this.consumed < sent.length) {
      const message = withoutKeepAlives(sent[this.consumed++])
      if (message) {
        return this.storagePlain(message)
      }
    }
    return undefined
  }

  /** The message with its `storage` values deciphered with the connection's key: a fixture names them in clear. */
  private storagePlain(message: Record<string, unknown>) {
    const storage = message.storage as Record<string, Record<string, string>> | undefined
    if (!storage) {
      return message
    }
    if (!this.key) throw new Error('storage sent before the handshake was answered')
    const key = this.key
    const plain = Object.fromEntries(
      Object.entries(storage).map(([scope, entries]) => [
        scope,
        Object.fromEntries(Object.entries(entries).map(([name, value]) => [name, hostDecipher(key, value)])),
      ]),
    )
    return { ...message, storage: plain }
  }

  /** What the host sends: `$serverKey` a new host key, the `storage` values ciphered with the connection's key. */
  private hostMessage(template: unknown) {
    const message = this.matcher.substitute(template) as Record<string, unknown>
    if (message.serverKey === '$serverKey') {
      const hello = [...this.current().sent].reverse().find((sent) => typeof sent.clientKey === 'string')
      if (!hello) throw new Error('$serverKey with no handshake sent')
      const host = new HostKeys()
      this.key = host.deriveKey(hello.clientKey as string, this.client().id)
      message.serverKey = host.serverKey
    }
    const storage = message.storage as Record<string, Record<string, unknown>> | undefined
    if (storage) {
      if (!this.key) throw new Error('storage received before the handshake was answered')
      const key = this.key
      message.storage = Object.fromEntries(
        Object.entries(storage).map(([scope, entries]) => [
          scope,
          Object.fromEntries(
            // a value that is not a text goes as it is: `null`, a removal, and any other the host may send
            Object.entries(entries).map(([name, value]) => [
              name,
              typeof value === 'string' ? hostCipher(key, value) : value,
            ]),
          ),
        ]),
      )
    }
    return message
  }

  /** The file, its reads waiting until `releaseFiles`: each piece the page cuts of it reads its bytes only then. */
  private heldReads(file: File): File {
    const slice = file.slice.bind(file)
    file.slice = (start?: number, end?: number, type?: string) => {
      const piece = slice(start, end, type)
      piece.arrayBuffer = () => this.readsHeld.then(() => Blob.prototype.arrayBuffer.call(piece))
      return piece
    }
    return file
  }

  private store(scope: string): ClientStorage {
    const app = this.client()
    switch (scope) {
      case 'session':
        return app.sessionStore
      case 'persistent':
        return app.persistentStore
      case 'persistent-secure':
        return app.persistentStore.secure
      default:
        throw new Error('Unknown storage scope: ' + scope)
    }
  }

  /** The page before a reload is gone: it stops, and its socket says nothing more. */
  private leavePage() {
    const app = this.app
    if (app) {
      app.onStop()
      app.reconnectController.close()
    }
    const socket = this.socket
    if (socket) {
      socket.onopen = socket.onmessage = socket.onclose = socket.onerror = null
      socket.readyState = FakeWebSocket.CLOSED
    }
  }

  async run(step: Step) {
    if ('start' in step) {
      const { hash, noWebCrypto, keyPairFails, kept, locale } = step.start as {
        hash: string
        noWebCrypto?: boolean
        keyPairFails?: boolean
        kept?: Record<string, Record<string, string>>
        locale?: ClientLocale
      }
      // the browser's language and time zone: none, unless the fixture gives them
      this.localeNow = locale ?? {}
      this.leavePage()
      history().reset(hash)
      const made = this.makeCrypto(noWebCrypto === true)
      if (!made) throw new Error('no channel cryptography for this page')
      // a browser that cannot make the connection's key pair, whatever the cryptography
      const channelCrypto: ChannelCrypto =
        keyPairFails === true ? { newKeyAgreement: () => Promise.reject(new Error('no key pair')) } : made
      const app = (this.app = new ScopeCoordinator('~cf:', { channelCrypto, locale: () => this.localeNow }))
      started.push(app)
      for (const [scope, entries] of Object.entries(kept ?? {})) {
        for (const [key, value] of Object.entries(entries)) {
          this.store(scope).set(key, value)
        }
      }
      app.reloadPage = () => {
        this.reloaded = true
      }
      this.reloaded = false
      this.key = null
      const before = this.socket
      app.onStart()
      this.socket = await waitFor(() => FakeWebSocket.latest() !== before && FakeWebSocket.latest())
      this.consumed = 0
      this.historyBase = history().length
      this.historyIndexBase = history().index
      this.socket.hostOpen()
    } else if ('expectSent' in step) {
      const message = await waitFor(() => this.nextSent())
      this.matcher.match(step.expectSent, message)
    } else if ('expectNothingSent' in step) {
      await delay(QUIET_MS)
      const left = this.current()
        .sent.slice(this.consumed)
        .map(withoutKeepAlives)
        .filter((message) => message !== null)
      this.consumed = this.current().sent.length
      expect(left).toEqual([])
    } else if ('receive' in step) {
      this.current().hostSend(this.hostMessage(step.receive))
      // the client handles what came before the next step looks
      const exchanger = this.client().contextExchanger
      for (let idle = exchanger.whenIdle(); ;) {
        await idle
        const next = exchanger.whenIdle()
        if (next === idle) break
        idle = next
      }
      await delay(20)
    } else if ('setField' in step) {
      const { vsid, name, value } = step.setField as { vsid: string; name: string; value: unknown }
      this.client().setFormField(this.matcher.substitute(vsid) as string, name, value)
    } else if ('chooseFiles' in step) {
      // the user chooses files: the page keeps them and the event's form data tells the host what they are
      const { vsid, name, files, expectChosen } = step.chooseFiles as {
        vsid: string
        name: string
        files: { name: string; type?: string; base64: string; held?: boolean }[]
        expectChosen?: unknown
      }
      const chosen = this.client().chooseFiles(
        files.map((file) => {
          const made = new File([Buffer.from(file.base64, 'base64')], file.name, { type: file.type ?? '' })
          return file.held === true ? this.heldReads(made) : made
        }),
      )
      if (expectChosen !== undefined) {
        this.matcher.match(expectChosen, chosen, '$.chosen')
      }
      this.client().setFormField(this.matcher.substitute(vsid) as string, name, chosen)
    } else if ('releaseFiles' in step) {
      this.releaseReads()
    } else if ('fire' in step) {
      const { vsid, event } = step.fire as { vsid: string; event: number }
      this.client().submit(this.matcher.substitute(vsid) as string, event)
    } else if ('expectScope' in step) {
      const { vsid, scope } = step.expectScope as { vsid: string; scope: unknown }
      const id = this.matcher.substitute(vsid) as string
      await eventually(() => {
        const view = this.client().viewMap.get(id)
        if (!view) throw new Error(`no view ${id}`)
        this.matcher.match(scope, view.getScope())
      })
    } else if ('mount' in step) {
      this.client().viewGarbageCollector.mount(this.matcher.substitute(step.mount) as string)
    } else if ('unmount' in step) {
      this.client().viewGarbageCollector.unmount(this.matcher.substitute(step.unmount) as string)
    } else if ('expectNoView' in step) {
      const id = this.matcher.substitute(step.expectNoView) as string
      expect(this.client().viewMap.has(id), `the view ${id} is still there`).toBe(false)
    } else if ('expectOutdated' in step) {
      const app = this.client()
      if (step.expectOutdated === true) {
        await waitFor(() => app.outdated, 1000).catch(() => undefined)
      }
      expect(app.outdated).toBe(step.expectOutdated)
      if (app.outdated) {
        // a page that stopped does not reconnect
        expect(app.reconnectController.reconnectHandler).toBe(0)
      }
    } else if ('closeSocket' in step) {
      this.current().hostClose(step.closeSocket as number)
      await delay(20)
    } else if ('socketError' in step) {
      this.current().onerror?.(socketEvent('error'))
    } else if ('expectNoReconnect' in step) {
      // longer than the first wait before a reconnection (2 s)
      const before = FakeWebSocket.instances.length
      await delay(NO_RECONNECT_WAIT_MS)
      expect(FakeWebSocket.instances.length, 'the client connected again').toBe(before)
    } else if ('expectReconnect' in step) {
      const before = this.current()
      this.socket = await waitFor(() => FakeWebSocket.latest() !== before && FakeWebSocket.latest(), RECONNECT_WAIT_MS)
      this.consumed = 0
      this.key = null
      this.socket.hostOpen()
    } else if ('expectKept' in step) {
      const kept = step.expectKept as Record<string, unknown>
      await eventually(() => {
        for (const [scope, entries] of Object.entries(kept)) {
          this.matcher.match(entries, this.store(scope).all(), `$.${scope}`)
        }
      }, 1000)
    } else if ('expectAddress' in step) {
      const { hash, entries, at } = step.expectAddress as { hash: string; entries: number; at?: number }
      expect(globalThis.location.hash).toBe(`#${this.matcher.substitute(hash)}`)
      expect(history().length - this.historyBase, 'the entries added').toBe(entries)
      if (at !== undefined) {
        expect(history().index - this.historyIndexBase, 'the entry the browser is at').toBe(at)
      }
    } else if ('setLocale' in step) {
      this.localeNow = step.setLocale as ClientLocale
    } else if ('back' in step) {
      const from = globalThis.location.hash
      history().back()
      await waitFor(() => globalThis.location.hash !== from)
      await delay(20) // the browser tells popstate after the address changed
    } else if ('expectReload' in step) {
      expect(this.reloaded).toBe(step.expectReload)
    } else {
      throw new Error('Unknown step: ' + JSON.stringify(step))
    }
  }
}
