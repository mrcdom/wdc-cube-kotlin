import React from 'react'
import type { ScopeCoordinator } from 'wdc-cube-kotlin-remote-bridge'
import type { IViewFactory } from './types.js'

/**
 * The React side of a coordinator: the registry of view factories, and the hooks that bind a component to its view's
 * binding and report it entering and leaving the screen to the coordinator's collector.
 */
export class ReactViews {
  private readonly coordinator: ScopeCoordinator
  private readonly factories = new Map<string, IViewFactory>()

  constructor(coordinator: ScopeCoordinator) {
    this.coordinator = coordinator
  }

  registerView(viewId: string, factory: IViewFactory) {
    this.factories.set(viewId, factory)
  }

  /** The element of a view, by the factory registered under its view id (the part of the vsid before `:`). */
  createView(vsid: string, props?: Record<string, unknown>) {
    const viewId = vsid.split(/:/g)[0]
    const factory = this.factories.get(viewId)
    if (!factory) {
      throw new Error(`No view registered for viewId: "${viewId}"`)
    }
    this.coordinator.viewBinding(vsid)
    return factory(vsid, props ?? {})
  }

  /** Hook: binds a function component to its view's scope; it repaints when a new scope arrives. */
  bindView<T>(vsid: string) {
    const coordinator = this.coordinator
    const viewBinding = coordinator.findView(vsid)
    if (!viewBinding) {
      throw new Error(`No scope for the view ${vsid}: the host released it`)
    }

    // a hook as a method of the coordinator's view class: called only from function components, in the same order
    // oxlint-disable-next-line react-hooks/rules-of-hooks
    const [, setUpdateCount] = React.useState(0)
    viewBinding.forceUpdate = () => setUpdateCount((count) => count + 1)

    // oxlint-disable-next-line react-hooks/rules-of-hooks -- as above
    React.useEffect(() => {
      // attached
      coordinator.viewGarbageCollector.mount(vsid)
      return () => {
        // detached
        coordinator.viewGarbageCollector.unmount(vsid)
      }
      // once per mount: a component draws one view for its whole life
      // oxlint-disable-next-line react-hooks/exhaustive-deps
    }, [])

    return { scope: viewBinding.getScope() as T, viewBinding }
  }
}
