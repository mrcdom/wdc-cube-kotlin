import type { Component } from 'solid-js'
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
import { type IViewFactory, SolidViews, type ViewProps, componentFactory } from './SolidViews.js'

let instance: { coordinator: ScopeCoordinator; views: SolidViews } | null = null
let configuration: { storageNamespace: string; options: BridgeOptions } = { storageNamespace: '', options: {} }

/**
 * The page's coordinator and view registry, made on first use from what {@link publicApp.configure} gave: importing
 * the package does nothing (it can be imported where there is no browser, as in server rendering or tests).
 */
function state() {
  if (!instance) {
    const coordinator = new ScopeCoordinator(configuration.storageNamespace, configuration.options)
    instance = { coordinator, views: new SolidViews(coordinator) }
  }
  return instance
}

const coordinator = () => state().coordinator
const views = () => state().views

/** The bridge's public API: what a Solid shell and its views use to draw scopes and send events. */
const publicApp = new (class {
  /**
   * How the page's bridge is made, before anything else uses it: the prefix of the keys this page keeps in the
   * browser's storage, apart from another page's on the same origin (`''` by default), and the alerts in the user's
   * language, or the channel's cryptography ({@link BridgeOptions}). The bridge is made when it is first used: a later
   * call throws.
   */
  configure(storageNamespace = '', options: BridgeOptions = {}) {
    if (instance) {
      throw new Error('The bridge is configured before it is first used')
    }
    configuration = { storageNamespace, options }
  }

  getBaseUrl() {
    return coordinator().baseWebSocketUrl
  }

  getScope<T>(vsid: string) {
    const viewBinding = coordinator().viewMap.get(vsid)
    return viewBinding ? (viewBinding.getScope() as T) : ({} as T)
  }

  /**
   * Whether the page stopped — the host refused its version, another tab took its session over, or it can't be
   * secured: the browser view's alert is the bridge's own text, and its OK reloads the page.
   */
  isStopped() {
    return coordinator().outdated
  }

  connect() {
    coordinator().connect()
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

  /**
   * What the user typed in a field of a view's form (the generated emitters' writers call it): it goes in the form data
   * and the view's scope holds it, so a view binds the field directly (`value={scope.street}`).
   */
  setField(vsid: string, name: string, value: unknown) {
    coordinator().setField(vsid, name, value)
  }

  /** A value that goes out ciphered with the key of the connection it goes on (a password). */
  setSecretFormField(vsid: string, fieldName: string, fieldValue: string) {
    coordinator().setSecretFormField(vsid, fieldName, fieldValue)
  }

  setFormField(vsid: string, fieldName: string, fieldValue: unknown) {
    coordinator().setFormField(vsid, fieldName, fieldValue)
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
   * Registers the component that draws the views of a scope: under its emitter (`CartEmitter`, whose `CLASS_ID` names
   * them), or under the view id itself (`CartId`, for a component that comes on demand, or a scope with no emitter).
   */
  register(scope: EmitterClass<unknown> | string, View: Component<ViewProps>) {
    views().registerView(typeof scope === 'string' ? scope : scope.CLASS_ID, componentFactory(View))
  }

  /**
   * The view of a vsid, or nothing for none. Called in JSX with the vsid read from the scope
   * (`{bridge.createView(scope.bodyViewId)}`): a new vsid makes a new view, and the same one keeps the view it has.
   */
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
   * Binds the calling component to its view's scope: `scope` is a store read field by field, and `send` the scope's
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
    return { ...bound, send: new Emitter!(view) }
  }

  onStart() {
    coordinator().onStart()
  }

  onStop() {
    coordinator().onStop()
  }
})()

export default publicApp

/** A view bound to its scope. */
type BoundView<T> = { scope: T; viewBinding: ViewBinding }

/** The events of the browser's view, which no generated contract holds: the view drawn under it is the page's own. */
export class BrowserEmitter {
  static readonly CLASS_ID = BROWSER_VID
  declare readonly state: BrowserScope

  constructor(private readonly view: { readonly vsid: string }) {}

  /** The alert's OK: a page that stopped reloads. */
  readonly onAlertOk = () => publicApp.submit(this.view.vsid, ON_ALERT_OK)
}
