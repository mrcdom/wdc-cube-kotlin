import type { ScopeCoordinator } from './ScopeCoordinator.js'
import type { BrowserScope } from './types.js'
import { BROWSER_VSID } from './constants.js'

export class ReconnectController {
  app: ScopeCoordinator
  count = 0
  reconnectHandler = 0
  delay = 0
  cause: unknown

  constructor(app: ScopeCoordinator) {
    this.app = app
  }

  /** The session's socket address; read when a connection opens, once the session id is known. */
  get url() {
    return this.app.getBaseWebSocketUrl() + '/dispatcher/' + this.app.id
  }

  close() {
    clearInterval(this.reconnectHandler)
    this.reconnectHandler = 0
  }

  reconnect(cause: unknown) {
    const app = this.app

    this.count++
    this.delay = Math.min(2000 * this.count, 120000)
    this.cause = cause

    {
      const bvBinding = app.viewMap.get(BROWSER_VSID)
      if (bvBinding) {
        const bvScope = bvBinding.getScope() as BrowserScope
        bvScope.error = {
          cause: this.cause,
          numAttempt: this.count,
          delay: this.delay,
        }
        bvBinding.forceUpdate()
      }
    }

    if (this.reconnectHandler === 0) {
      this.reconnectHandler = window.setInterval(() => this.check(), 1000)
    }
  }

  check() {
    const app = this.app
    const bvBinding = app.viewMap.get(BROWSER_VSID)
    if (!bvBinding) {
      this.reset()
      return
    }

    if (app.isConnected) {
      this.reset()
      return
    }

    const bvScope = bvBinding.getScope() as BrowserScope
    bvScope.error = {
      cause: this.cause,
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
      window.setTimeout(app.assureContextExchangerIsConnected, 16)
    }
  }

  reset() {
    const app = this.app
    const browserView = app.viewMap.get(BROWSER_VSID)
    if (browserView) {
      const browserScope = browserView.getScope()
      browserScope.error = undefined
      browserView.setScope(browserScope)
    }

    this.count = 0
    this.delay = 0
    this.cause = null

    clearInterval(this.reconnectHandler)
    this.reconnectHandler = 0
  }

  checkNow() {
    this.delay = 0
    this.check()
  }
}
