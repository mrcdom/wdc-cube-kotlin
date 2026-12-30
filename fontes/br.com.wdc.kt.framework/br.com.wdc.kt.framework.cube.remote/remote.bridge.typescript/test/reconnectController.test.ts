/** What the reconnection does to the browser view's scope. */
import { afterEach, beforeEach, expect, test, vi } from 'vitest'

import { SESSION_ID_KEY } from '../src/ClientStorage'
import { BROWSER_VSID } from '../src/constants'
import { ScopeCoordinator } from '../src/ScopeCoordinator'

const apps: ScopeCoordinator[] = []

beforeEach(() => {
  // a tab that has its session id already: the coordinator asks the host for none
  sessionStorage.setItem(SESSION_ID_KEY, 'the-tab')
})

afterEach(() => {
  for (const app of apps.splice(0)) {
    app.reconnectController.close()
  }
  sessionStorage.clear()
})

function browserWithAnAttempt() {
  const app = new ScopeCoordinator('~rc:')
  apps.push(app)
  const browser = app.viewMap.get(BROWSER_VSID)!
  browser.setScope({ contentViewId: 'aaaaaaaaaaaa:1', error: { numAttempt: 1, delay: 0 } })
  const redraw = vi.fn()
  browser.forceUpdate = redraw
  return { app, browser, redraw }
}

test.each(['connected', 'reset'] as const)(
  '%s takes the attempt away and keeps the rest of the browser scope',
  (step) => {
    const { app, browser, redraw } = browserWithAnAttempt()

    app.reconnectController[step]()

    expect(browser.getScope()).toStrictEqual({ contentViewId: 'aaaaaaaaaaaa:1' })
    expect(redraw).toHaveBeenCalledTimes(1)
  },
)

test('a socket that opens keeps the attempt shown, with no time left, until its handshake is answered', () => {
  const { app, browser, redraw } = browserWithAnAttempt()
  app.reconnectController.count = 2
  ;(browser.getScope() as { error: unknown }).error = { numAttempt: 2, delay: 3000 }

  app.reconnectController.pause()

  expect(browser.getScope()).toStrictEqual({ contentViewId: 'aaaaaaaaaaaa:1', error: { numAttempt: 2, delay: 0 } })
  expect(redraw).toHaveBeenCalledTimes(1)
})

test('with no attempt shown, nothing is drawn again', () => {
  const { app, browser, redraw } = browserWithAnAttempt()
  app.reconnectController.reset()
  redraw.mockClear()

  app.reconnectController.pause()
  app.reconnectController.connected()

  expect(browser.getScope()).toEqual({ contentViewId: 'aaaaaaaaaaaa:1' })
  expect(redraw).not.toHaveBeenCalled()
})

test('a pause also stops the countdown: the next attempt starts from no delay', () => {
  const { app } = browserWithAnAttempt()
  app.reconnectController.delay = 4000

  app.reconnectController.pause()

  expect(app.reconnectController.delay).toBe(0)
})
