import { type Component, type Element, createComponent, createStore, onCleanup, reconcile } from 'solid-js'
import type { ScopeCoordinator, ViewBinding } from 'wdc-cube-kotlin-remote-bridge'

/** Draws the view of a vsid, of the component registered for its vid. */
export type IViewFactory = (vsid: string, props: Record<string, unknown>) => Element

export type ViewProps = {
  vsid: string
  class?: string
}

/**
 * The Solid side of the bridge: the components registered for each vid, and the binding of a component to the scope it
 * draws. The coordinator knows no Solid: it keeps each view's scope, changed in place, and calls its `forceUpdate`. Here
 * each scope has one store, reconciled with the scope on every `forceUpdate`: a component reads the store's fields,
 * and only what reads a field that changed is drawn again. Every component bound to the same vsid reads the same store.
 */
export class SolidViews {
  private readonly viewFactory = new Map<string, IViewFactory>()
  private readonly stores = new WeakMap<ViewBinding, Record<string, unknown>>()
  /** How many components on screen draw each vsid: the view leaves the screen when the last one goes. */
  private readonly onScreen = new Map<string, number>()

  constructor(private readonly app: ScopeCoordinator) {}

  registerView(viewId: string, factory: IViewFactory) {
    this.viewFactory.set(viewId, factory)
  }

  /** The view of a vsid, drawn by the component registered for its vid; its scope is made empty if none came yet. */
  createView(vsid: string, props?: Record<string, unknown>) {
    const vid = vsid.split(/:/g)[0]
    const viewCreator = this.viewFactory.get(vid)
    if (!viewCreator) {
      throw new Error(`No view registered for viewId: "${vid}"`)
    }
    this.app.viewBinding(vsid)
    return viewCreator(vsid, props ?? {})
  }

  /**
   * Binds the calling component to the scope of a vsid: `scope` is a store whose fields follow the host's, read field
   * by field. The view is on screen until the component is disposed. A view the host released has no scope: drawing
   * it is a bug of the parent, which drew a view its scope no longer names.
   */
  bindView<T>(vsid: string) {
    const viewBinding = this.app.findView(vsid)
    if (!viewBinding) {
      throw new Error(`No scope for the view ${vsid}: the host released it`)
    }
    const scope = this.storeOf(viewBinding)

    this.enter(vsid)
    onCleanup(() => this.leave(vsid))

    return { scope: scope as T, viewBinding }
  }

  /** The store of a scope, made the first time a component binds it; a copy, so the store never writes the scope. */
  private storeOf(viewBinding: ViewBinding) {
    let store = this.stores.get(viewBinding)
    if (!store) {
      const [scope, setScope] = createStore<Record<string, unknown>>(structuredClone(viewBinding.getScope()))
      viewBinding.forceUpdate = () => setScope(reconcile(structuredClone(viewBinding.getScope())))
      store = scope
      this.stores.set(viewBinding, store)
    }
    return store
  }

  private enter(vsid: string) {
    const count = this.onScreen.get(vsid) ?? 0
    this.onScreen.set(vsid, count + 1)
    if (count === 0) {
      this.app.viewGarbageCollector.mount(vsid)
    }
  }

  private leave(vsid: string) {
    const count = (this.onScreen.get(vsid) ?? 1) - 1
    if (count > 0) {
      this.onScreen.set(vsid, count)
      return
    }
    this.onScreen.delete(vsid)
    this.app.viewGarbageCollector.unmount(vsid) // the browser's view is never dropped
  }
}

/** The factory of a registered component: it draws the component with its vsid. */
export function componentFactory(Component: Component<ViewProps>): IViewFactory {
  return (vsid, props) => createComponent(Component, { ...props, vsid } as ViewProps)
}
