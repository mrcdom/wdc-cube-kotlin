import type { ScopeCoordinator } from './ScopeCoordinator.js'
import { BROWSER_VSID } from './constants.js'

/**
 * Drops the bindings of the views the server released, as the Java framework's bridges do: the server is the one
 * authority on which views exist. The technology binding reports a view entering the screen (`mount`) and leaving it
 * (`unmount`). A released view goes at once, or, if it is on screen, as soon as it leaves the screen. A view that leaves
 * the screen without being released stays: the server may still send it, and show it again.
 */
export class ViewGarbageCollector {
  private readonly app: ScopeCoordinator
  /** The views on screen now. */
  private readonly mountedViews = new Set<string>()
  /** The views the server let go of that were still on screen: dropped when they leave it. */
  private readonly releasedByServer = new Set<string>()

  constructor(app: ScopeCoordinator) {
    this.app = app
  }

  /** The view is on screen. */
  mount(vsid: string) {
    this.mountedViews.add(vsid)
  }

  /**
   * The server let go of these views (`releasedViews`): it will never send them again. Each one is dropped now, or
   * as soon as it leaves the screen.
   */
  released(vsids: string[]) {
    for (const vsid of vsids) {
      // the browser's view is the page's own: it lives as long as the page
      if (vsid === BROWSER_VSID) continue
      if (this.mountedViews.has(vsid)) {
        this.releasedByServer.add(vsid)
      } else {
        this.collect(vsid)
      }
    }
  }

  /**
   * The views the server still has (`activeViews`), sent once after a reconnect. A view it does not list was
   * released while the socket was down, and its `releasedViews` was lost with that socket: it is treated as
   * released now.
   */
  active(vsids: string[]) {
    const alive = new Set(vsids)
    this.released([...this.app.viewMap.keys()].filter((vsid) => !alive.has(vsid)))
  }

  /**
   * The server sent this view: it is alive, whatever it said before. A session made anew under the page's id hands
   * out the ids of the one it replaces, and a view released by the old one may come back from the new one.
   */
  sent(vsid: string) {
    this.releasedByServer.delete(vsid)
  }

  /** The view left the screen: dropped now if the server released it. The browser's view is never dropped. */
  unmount(vsid: string) {
    if (vsid === BROWSER_VSID) return
    this.mountedViews.delete(vsid)
    if (this.releasedByServer.has(vsid)) {
      this.collect(vsid)
    }
  }

  private collect(vsid: string) {
    this.app.viewMap.delete(vsid)
    this.releasedByServer.delete(vsid)
  }
}
