import React from 'react'
import {
  type BridgeOptions,
  BROWSER_VID,
  BROWSER_VSID,
  type BrowserScope,
  type ChosenFile,
  type DownloadValue,
  type EmitterClass,
  type FileProgress,
  ON_ALERT_OK,
  ScopeCoordinator,
  type StateOf,
  type ViewBinding,
} from 'wdc-cube-kotlin-remote-bridge'
import { ReactViews } from './ReactViews.js'
import type { IViewFactory, ViewProps } from './types.js'
import { type ViewClass, classComponent, isViewClass } from './ViewClasses.js'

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

  /**
   * Sends a view's event, with the form fields set since the last one; whether it went. While the page is not
   * connected it is refused, and the fields set for it are dropped: nothing the user did meanwhile runs later.
   */
  submit(vsid: string, eventId: number): boolean {
    return coordinator().submit(vsid, eventId)
  }

  /** As `submit`, without the activity indicator. Whether it went. */
  submitSilent(vsid: string, eventId: number): boolean {
    return coordinator().submitSilent(vsid, eventId)
  }

  /** Sets a form field of a view for the next request. */
  setFormField(vsid: string, fieldName: string, fieldValue: unknown) {
    coordinator().setFormField(vsid, fieldName, fieldValue)
  }

  /**
   * What the user typed in a field of a view's form (the generated emitters' writers call it): it goes in the form data
   * and the view's scope holds it, so a view binds the field directly (`value={scope.street}`).
   */
  setField(vsid: string, name: string, value: unknown) {
    coordinator().setField(vsid, name, value)
  }

  /** Sets a secret form field of a view (a password): it travels ciphered with the session's key. */
  setSecretFormField(vsid: string, fieldName: string, fieldValue: string) {
    coordinator().setSecretFormField(vsid, fieldName, fieldValue)
  }

  /** Keeps the files the user chose and tells what an event sends of them (the generated emitters call it). */
  chooseFiles(files: Iterable<Blob & { name?: string }> | ArrayLike<Blob & { name?: string }>): ChosenFile[] {
    return coordinator().chooseFiles(files)
  }

  /** Tells `listener` how each file the host reads goes out; returns what stops telling it. */
  onFileProgress(listener: (progress: FileProgress) => void): () => void {
    return coordinator().onFileProgress(listener)
  }

  /** The address a download is fetched at, or `null` for none (for a link). */
  downloadUrl(download: DownloadValue | null | undefined): string | null {
    return coordinator().downloadUrl(download)
  }

  /** Saves a download (opens it, when inline) once, however often the view draws it. */
  saveDownload(download: DownloadValue | null | undefined) {
    coordinator().saveDownload(download)
  }

  registerView(viewId: string, factory: IViewFactory) {
    views().registerView(viewId, factory)
  }

  /**
   * Registers what draws the views of a scope: under its emitter (`CartEmitter`, whose `CLASS_ID` names them), or under
   * the view id itself (`CartId`, for a component that comes on demand, or a scope with no emitter). A view class is
   * bound with that emitter, so it is registered under it alone. Each view is memoized: a parent drawn again does not
   * draw its children again; each view draws itself when its own scope arrives (bindView), and a parent draws a child
   * again only when it swaps it.
   */
  register<E>(Emitter: EmitterClass<E>, View: React.ComponentType<ViewProps> | ViewClass<E>): void
  register(viewId: string, View: React.ComponentType<ViewProps>): void
  register(scope: EmitterClass<unknown> | string, View: React.ComponentType<ViewProps> | ViewClass) {
    const viewId = typeof scope === 'string' ? scope : scope.CLASS_ID
    if (isViewClass(View)) {
      if (typeof scope === 'string') {
        throw new Error(`The view class ${View.name} is registered under its emitter, not the view id ${scope}`)
      }
      View = classComponent(View, scope, (vsid) => views().bindView(vsid))
    }
    const Memo = React.memo(View as React.ComponentType<ViewProps>)
    views().registerView(viewId, (vsid, props) => <Memo vsid={vsid} {...props} />)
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

  /**
   * Binds the calling function component to its view's scope (a hook): `scope` is its state, and `send` the scope's
   * emitter, bound to the view (`const { scope, send } = bridge.bindView(props, CartEmitter)`). With a vsid alone it
   * gives the scope, typed by the caller.
   */
  bindView<E>(view: { readonly vsid: string }, Emitter: EmitterClass<E>): BoundView<StateOf<E>> & { send: E }
  bindView<T>(vsid: string): BoundView<T>
  bindView(view: string | { readonly vsid: string }, Emitter?: EmitterClass<unknown>) {
    if (typeof view === 'string') {
      return views().bindView(view)
    }
    const bound = views().bindView(view.vsid)
    // one emitter for the component's whole life: bindView is a hook, called from function components only
    // oxlint-disable-next-line react-hooks/rules-of-hooks, react-hooks/exhaustive-deps
    const send = React.useMemo(() => new Emitter!(view), [])
    return { ...bound, send }
  }

  onStart() {
    coordinator().onStart()
  }

  onStop() {
    coordinator().onStop()
  }
})()

export default bridge

/** A view bound to its scope. */
type BoundView<T> = { scope: T; viewBinding: ViewBinding }

/** The events of the browser's view, which no generated contract holds: the view drawn under it is the page's own. */
export class BrowserEmitter {
  static readonly CLASS_ID = BROWSER_VID
  declare readonly state: BrowserScope

  constructor(private readonly view: { readonly vsid: string }) {}

  /** The alert's OK: a page that stopped reloads. */
  readonly onAlertOk = () => bridge.submit(this.view.vsid, ON_ALERT_OK)
}
