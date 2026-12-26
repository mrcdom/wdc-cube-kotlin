/**
 * Runs the client fixtures of the remote protocol (conformance/client/*.json, see conformance/README.md) against
 * the bridge, with a fake WebSocket the runner drives as the host and a fake tab history. Each fixture runs with both
 * channel cryptography implementations: Web Crypto and the pure JS one for plain HTTP.
 */
import { readdirSync, readFileSync } from 'node:fs'
import { join } from 'node:path'
import { afterEach, beforeEach, describe, expect, test, vi } from 'vitest'

import { type ChannelCrypto, NobleChannelCrypto, WebChannelCrypto } from '../src/ChannelCrypto.js'
import { ClientRunner, type Step, started } from './ClientRunner.js'
import { FakeWebSocket } from './remoteHost.js'

/** The client fixtures; `CONFORMANCE_CLIENT_FIXTURES` names another folder of them (a mutated copy, say). */
const FIXTURES = process.env.CONFORMANCE_CLIENT_FIXTURES ?? join(__dirname, '..', '..', 'conformance', 'client')

type Fixture = { description: string; steps: Step[] }

const fixtures = readdirSync(FIXTURES)
  .filter((name) => name.endsWith('.json'))
  .sort()
  .map((name) => ({ name, fixture: JSON.parse(readFileSync(join(FIXTURES, name), 'utf8')) as Fixture }))

/**
 * The channel cryptography of each run. A page without Web Crypto (`noWebCrypto`, plain HTTP) takes the pure JS one, as
 * the bridge does where `crypto.subtle` is missing (ADR 0023), in both runs.
 */
const cryptos: { name: string; make: (noWebCrypto: boolean) => ChannelCrypto | null }[] = [
  {
    name: 'Web Crypto',
    make: (noWebCrypto) => (noWebCrypto ? new NobleChannelCrypto() : new WebChannelCrypto(crypto.subtle)),
  },
  { name: 'pure JS', make: () => new NobleChannelCrypto() },
]

beforeEach(() => {
  sessionStorage.clear()
  localStorage.clear()
  FakeWebSocket.instances = []
  vi.stubGlobal('WebSocket', FakeWebSocket)
})

afterEach(() => {
  for (const socket of FakeWebSocket.instances) {
    socket.hostClose(1000)
  }
  for (const app of started.splice(0)) {
    app.onStop()
    app.reconnectController.close()
  }
  vi.unstubAllGlobals()
})

for (const { name: cryptoName, make } of cryptos) {
  describe(`conformance (${cryptoName})`, () => {
    test('has fixtures', () => {
      expect(fixtures.length).toBeGreaterThan(0)
    })

    for (const { name, fixture } of fixtures) {
      const needsNoWebCrypto = fixture.steps.some((step) => step.start?.noWebCrypto === true)
      const run = needsNoWebCrypto && make(true) === null ? test.skip : test
      run(`${name}: ${fixture.description}`, { timeout: 30_000 }, async () => {
        const runner = new ClientRunner(make)
        for (const [index, step] of fixture.steps.entries()) {
          try {
            await runner.run(step)
          } catch (error) {
            throw new Error(`step ${index + 1} ${JSON.stringify(step)}: ${(error as Error).message}`, { cause: error })
          }
        }
      })
    }
  })
}
