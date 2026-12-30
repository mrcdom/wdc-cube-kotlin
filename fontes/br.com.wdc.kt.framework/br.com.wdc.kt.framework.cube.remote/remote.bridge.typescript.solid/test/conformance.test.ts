/**
 * Client fixtures of the remote protocol run with Solid views on screen. In 13-scope-patch the browser's view and the
 * content view it names follow every scope and patch the host sends, field by field, as the coordinator keeps them; in
 * 07-reconnection the browser's view shows the failed attempt while the page connects again. The protocol's own
 * package runs every fixture; these check the Solid side on top of it.
 */
import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { createEffect, createRoot, flush, snapshot } from 'solid-js'
import { afterEach, beforeEach, expect, test, vi } from 'vitest'

import { BROWSER_VSID } from 'wdc-cube-kotlin-remote-bridge'
import { NobleChannelCrypto } from '../../remote.bridge.typescript/src/ChannelCrypto.js'
import { ClientRunner, type Step, started } from '../../remote.bridge.typescript/test/ClientRunner.js'
import { FakeWebSocket, waitFor } from '../../remote.bridge.typescript/test/remoteHost.js'
import { SolidViews } from '../src/SolidViews.js'

const fixture = (name: string) => join(__dirname, '..', '..', 'conformance', 'client', name)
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
  const { steps } = JSON.parse(readFileSync(fixture('13-scope-patch.json'), 'utf8')) as { steps: Step[] }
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

test("07-reconnection with Solid views on screen: the browser's view shows the attempt, and the page connects again", async () => {
  const { steps } = JSON.parse(readFileSync(fixture('07-reconnection.json'), 'utf8')) as { steps: Step[] }
  const runner = new ClientRunner(() => new NobleChannelCrypto())
  let browser: Record<string, unknown> | null = null
  const attempts: unknown[] = []
  const disposers: (() => void)[] = []

  for (const [index, step] of steps.entries()) {
    await runner.run(step)
    const app = runner.page

    // the browser's view is on screen from its first scope: each failed attempt is drawn on it
    if (!browser && app.findView(BROWSER_VSID)?.getScope().contentViewId) {
      const views = new SolidViews(app)
      disposers.push(
        createRoot((dispose) => {
          browser = views.bindView<Record<string, unknown>>(BROWSER_VSID).scope
          createEffect(
            () => (browser!.error as { numAttempt?: number } | undefined)?.numAttempt,
            (attempt) => {
              attempts.push(attempt)
            },
          )
          return dispose
        }),
      )
    }

    flush()
    if (browser && step.expectScope) {
      expect(snapshot(browser), `step ${index + 1}`).toEqual(app.findView(BROWSER_VSID)!.getScope())
    }
  }

  // connected again: the next check takes the attempt away, and the browser's view follows
  const kept = runner.page.findView(BROWSER_VSID)!
  await waitFor(() => !('error' in kept.getScope()), 2000)
  flush()
  expect(attempts[0]).toBeUndefined() // connected: no attempt shown
  expect(attempts).toContain(1) // the drop, drawn
  expect(snapshot(browser!)).not.toHaveProperty('error')
  expect(snapshot(browser!)).toEqual(kept.getScope())
  disposers.forEach((dispose) => dispose())
}, 15_000)
