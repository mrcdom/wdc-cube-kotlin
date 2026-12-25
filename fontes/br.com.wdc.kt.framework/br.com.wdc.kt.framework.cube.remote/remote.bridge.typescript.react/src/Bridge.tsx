import React from 'react'
import { type BridgeOptions, ScopeCoordinator, BROWSER_VSID } from 'wdc-cube-kotlin-remote-bridge'
import { ReactViews } from './ReactViews.js'
import type { IViewFactory, ViewComponent } from './types.js'

let instance: { coordinator: ScopeCoordinator; views: ReactViews } | null = null
let configuration: { storageNamespace: string; options: BridgeOptions } = { storageNamespace: '', options: {} }
/**
 * The page's coordinator and view registry, made on first use from what {@link bridge.configure} gave: importing the
 * package does nothing (it can be imported where there is no browser, as in server rendering or tests).
 */
function state() {
  if (!instance) {
    const coordinator = new ScopeCoordinator(configuration.storageNamespace, configuration.options)
    instance = { coordinator, views: new ReactViews(coordinator) }
  }
  return instance
}

const coordinator = () => state().coordinator
const views = () => state().views

/** The bridge's public API: what a React shell and its views use to render scopes and send events. */
const bridge = new (class {
  getBaseUrl() {
    return coordinator().baseWebSocketUrl
  }

  getScope<T>(vsid: string) {
    const viewBinding = coordinator().viewMap.get(vsid)
    return viewBinding ? (viewBinding.getScope() as T) : ({} as T)
  }

  connect() {
    coordinator().connect()
  }

  /**
   * How the page's bridge is made, before anything else uses it: the prefix of the keys this page keeps in the
   * browser's storage for the application, apart from another page's on the same origin (`''` by default), and the
   * alerts in the user's language, or the channel's cryptography ({@link BridgeOptions}). The page's storage is read
   * when the bridge is first used: a later call throws.
   */
  configure(storageNamespace = '', options: BridgeOptions = {}) {
    if (instance) throw new Error('The bridge is configured before it is first used')
    configuration = { storageNamespace, options }
  }

  /**
   * Whether the page stopped (the host refused its version, another tab took its session over, the host no longer
   * knows it, or the browser cannot make the key pair): the browser's alert `CLIENT_ALERT_ID` is then the bridge's
   * own, its text in its first argument. Otherwise that alert is the host's unexpected error, whose argument, when there
   * is one, is the cause's message.
   */
  isStopped() {
    return coordinator().outdated
  }

  submit(vsid: string, eventId: number) {
    coordinator().submit(vsid, eventId)
  }

  submitSilent(vsid: string, eventId: number) {
    coordinator().submitSilent(vsid, eventId)
  }

  /** Sets a form field of a view for the next request. */
  setFormField(vsid: string, fieldName: string, fieldValue: unknown) {
    coordinator().setFormField(vsid, fieldName, fieldValue)
  }

  /** Sets a secret form field of a view (a password): it travels ciphered with the session's key. */
  setSecretFormField(vsid: string, fieldName: string, fieldValue: string) {
    coordinator().setSecretFormField(vsid, fieldName, fieldValue)
  }

  registerView(viewId: string, factory: IViewFactory) {
    views().registerView(viewId, factory)
  }

  registerComponent(Component: ViewComponent) {
    // Memoized: a parent repaint does not repaint the child views(). Cube views are independent; each one repaints
    // itself when its own state arrives (bindView's forceUpdate), and a parent only repaints a child it swaps.
    const View = React.memo(Component)
    views().registerView(Component.VIEW_ID, (vsid, props) => <View vsid={vsid} {...props} />)
  }

  registerComponents(...components: ViewComponent[]) {
    for (const Component of components) {
      this.registerComponent(Component)
    }
  }

  createView(vsid: string | null | undefined, props?: Record<string, unknown>) {
    if (!vsid) {
      return null
    }
    return views().createView(vsid, props)
  }

  createBrowserView() {
    return views().createView(BROWSER_VSID)
  }

  bindView<T>(vsid: string) {
    return views().bindView<T>(vsid)
  }

  onStart() {
    coordinator().onStart()
  }

  onStop() {
    coordinator().onStop()
  }
})()

export default bridge
