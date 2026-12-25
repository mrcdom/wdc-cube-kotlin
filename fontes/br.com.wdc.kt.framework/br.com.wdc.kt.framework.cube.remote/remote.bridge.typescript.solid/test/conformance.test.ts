/**
 * A client fixture of the remote protocol (conformance/client/13-scope-patch.json) run with Solid views on screen: the
 * browser's view and the content view it names follow every scope and patch the host sends, field by field, as the
 * coordinator keeps them. The protocol's own package runs every fixture; this one checks the Solid side on top of it.
 */
import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { createEffect, createRoot, flush, snapshot } from 'solid-js'
import { afterEach, beforeEach, expect, test, vi } from 'vitest'

import { BROWSER_VSID } from 'wdc-cube-kotlin-remote-bridge'
import { NobleChannelCrypto } from '../../remote.bridge.typescript/src/ChannelCrypto.js'
import { ClientRunner, type Step, started } from '../../remote.bridge.typescript/test/ClientRunner.js'
import { FakeWebSocket } from '../../remote.bridge.typescript/test/remoteHost.js'
import { SolidViews } from '../src/SolidViews.js'

const FIXTURE = join(__dirname, '..', '..', 'conformance', 'client', '13-scope-patch.json')
const CONTENT = 'c0ffee000001:1'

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

test('13-scope-patch with Solid views on screen: each one follows its scope, field by field', async () => {
  const { steps } = JSON.parse(readFileSync(FIXTURE, 'utf8')) as { steps: Step[] }
  const runner = new ClientRunner(() => new NobleChannelCrypto())
  let views: SolidViews | null = null
  let content: Record<string, unknown> | null = null
  const counts: number[] = []
  const disposers: (() => void)[] = []

  for (const [index, step] of steps.entries()) {
    await runner.run(step)
    const app = runner.page
    views ??= new SolidViews(app)

    // the browser's view draws the content view it names, once the host sent it
    if (!content && app.findView(BROWSER_VSID)?.getScope().contentViewId === CONTENT) {
      disposers.push(
        createRoot((dispose) => {
          views!.bindView(BROWSER_VSID)
          content = views!.bindView<Record<string, unknown>>(CONTENT).scope
          createEffect(
            () => content!.count,
            (count) => {
              counts.push(count as number)
            },
          )
          return dispose
        }),
      )
    }

    flush()
    if (content && step.expectScope) {
      const kept = app.findView(CONTENT)!.getScope()
      expect(snapshot(content), `step ${index + 1}`).toEqual(kept)
    }
  }

  expect(counts).toEqual([0, 1, 2]) // the patch that removed `note` did not draw the count again
  disposers.forEach((dispose) => dispose())
})
