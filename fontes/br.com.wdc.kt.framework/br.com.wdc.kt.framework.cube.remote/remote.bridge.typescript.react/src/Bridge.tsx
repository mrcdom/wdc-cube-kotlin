import React from 'react'
import { ScopeCoordinator, BROWSER_VSID } from 'wdc-cube-remote-bridge'
import { ReactViews } from './ReactViews.js'
import type { IViewFactory, ViewComponent } from './types.js'

let instance: { coordinator: ScopeCoordinator; views: ReactViews } | null = null
let storageNamespace = ''
/**
 * The page's coordinator and view registry, made on first use: importing the package does nothing (it can be imported
 * where there is no browser, as in server rendering or tests).
 */
function state() {
  if (!instance) {
    const coordinator = new ScopeCoordinator(storageNamespace)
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
    const binding = coordinator().viewMap.get(vsid)
    return binding ? (binding.getScope() as T) : ({} as T)
  }

  connect() {
    coordinator().connect()
  }

  /**
   * The prefix of the keys this page keeps in the browser's storage for the application, apart from another page's on
   * the same origin. Set before anything else uses the bridge: the page's storage is read when it is first used.
   */
  setStorageNamespace(namespace: string) {
    if (instance) throw new Error('The storage namespace is set before the bridge is first used')
    storageNamespace = namespace
  }

  /** The text of the alert shown when the host does not speak this client's version, in the user's language. */
  setOutdatedMessage(text: string) {
    coordinator().outdatedMessage = text
  }

  /** The text of the alert shown when another tab or window took this page's session over, in the user's language. */
  setTakenOverMessage(text: string) {
    coordinator().takenOverMessage = text
  }

  /** The text of the alert shown when the page cannot make the key of its connection, in the user's language. */
  setInsecureMessage(text: string) {
    coordinator().insecureMessage = text
  }

  /**
   * Whether the page stopped (the host refused its version, another tab took its session over, the host no longer
   * knows it, or the browser cannot make the key pair): the browser's alert `-1` is then the bridge's own, its text in its first argument. Otherwise an alert
   * `-1` is the host's unexpected error, whose argument, when there is one, is the cause's message.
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
    views().register(viewId, factory)
  }

  registerComponent(Component: ViewComponent) {
    // Memoized: a parent repaint does not repaint the child views(). Cube views are independent; each one repaints
    // itself when its own state arrives (bindView's forceUpdate), and a parent only repaints a child it swaps.
    const View = React.memo(Component)
    views().register(Component.VIEW_ID, (vsid, props) => <View vsid={vsid} {...props} />)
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
    return views().create(vsid, props)
  }

  createBrowserView() {
    return views().create(BROWSER_VSID)
  }

  bindView<T>(vsid: string) {
    return views().useBinding<T>(vsid)
  }

  onStart() {
    coordinator().onStart()
  }

  onStop() {
    coordinator().onStop()
  }
})()

export default bridge
