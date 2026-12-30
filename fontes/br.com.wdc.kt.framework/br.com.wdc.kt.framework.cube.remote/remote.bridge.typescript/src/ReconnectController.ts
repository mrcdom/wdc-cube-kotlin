import type { ScopeCoordinator } from './ScopeCoordinator.js'
import type { BrowserScope } from './types.js'
import { BROWSER_VSID } from './constants.js'

export class ReconnectController {
  app: ScopeCoordinator
  count = 0
  reconnectHandler: ReturnType<typeof globalThis.setInterval> | 0 = 0
  delay = 0

  constructor(app: ScopeCoordinator) {
    this.app = app
  }

  /**
   * The session's socket address, read when a connection opens, once the session id is known: it carries only the
   * id's route, the part before the dot, which opens nothing; the handshake proves the session with the whole id.
   */
  get url() {
    return this.app.getBaseWebSocketUrl() + '/dispatcher/' + routeOf(this.app.id)
  }

  close() {
    clearInterval(this.reconnectHandler)
    this.reconnectHandler = 0
  }

  /**
   * The socket dropped: one more failed attempt, shown on the browser's scope as data (`numAttempt`, `delay`), and the
   * countdown to the next one starts.
   */
  reconnect() {
    const app = this.app

    this.count++
    this.delay = Math.min(2000 * this.count, 120000)

    {
      const bvBinding = app.viewMap.get(BROWSER_VSID)
      if (bvBinding) {
        const bvScope = bvBinding.getScope() as BrowserScope
        bvScope.error = {
          numAttempt: this.count,
          delay: this.delay,
        }
        bvBinding.forceUpdate()
      }
    }

    if (this.reconnectHandler === 0) {
      this.reconnectHandler = globalThis.setInterval(() => this.check(), 1000)
    }
  }

  check() {
    const app = this.app
    // a page that stopped does not come back by reconnecting: a timer armed before it stopped ends here
    if (app.outdated) {
      this.reset()
      return
    }
    const bvBinding = app.viewMap.get(BROWSER_VSID)
    if (!bvBinding) {
      this.reset()
      return
    }

    // a socket is open: the attempts are counted until the host answers it past the handshake (a session it could
    // not make closes the socket after the handshake, and the next attempt waits longer)
    if (app.isConnected) {
      this.pause()
      return
    }

    const bvScope = bvBinding.getScope() as BrowserScope
    bvScope.error = {
      numAttempt: this.count,
      delay: this.delay,
    }

    if (this.delay > 0) {
      this.delay -= 1000
      if (this.delay < 0) this.delay = 0
      bvScope.error.delay = this.delay
    }

    bvBinding.forceUpdate()

    if (this.delay <= 0) {
      globalThis.setTimeout(app.assureContextExchangerIsConnected, 16)
    }
  }

  reset() {
    this.clearAttempt()

    this.count = 0
    this.delay = 0

    clearInterval(this.reconnectHandler)
    this.reconnectHandler = 0
  }

  /**
   * A socket opened: stops counting down, and keeps the count, since it may close again. The attempt stays on the
   * browser's scope, with no time left, until the handshake is answered ({@link connected}): until then the page
   * takes no event, and shows it.
   */
  pause() {
    this.delay = 0
    clearInterval(this.reconnectHandler)
    this.reconnectHandler = 0
    const browserView = this.app.viewMap.get(BROWSER_VSID)
    if (!browserView) return
    const browserScope = browserView.getScope() as BrowserScope
    if (!browserScope.error || browserScope.error.delay === 0) return
    browserScope.error = { numAttempt: this.count, delay: 0 }
    browserView.forceUpdate()
  }

  /** A handshake was answered: the page takes events again, and the attempt goes. The count stays. */
  connected() {
    this.clearAttempt()
  }

  checkNow() {
    this.delay = 0
    this.check()
  }

  /** Takes the attempt off the browser view, and draws it again only when one was shown. */
  private clearAttempt() {
    const browserView = this.app.viewMap.get(BROWSER_VSID)
    if (!browserView) return
    const browserScope = browserView.getScope()
    if (!('error' in browserScope)) return
    delete browserScope.error
    browserView.forceUpdate()
  }
}

/** The route of a session id: its part before the dot, which a socket's path and a download's address carry. */
export function routeOf(sessionId: string): string {
  const dot = sessionId.indexOf('.')
  return dot < 0 ? sessionId : sessionId.substring(0, dot)
}
