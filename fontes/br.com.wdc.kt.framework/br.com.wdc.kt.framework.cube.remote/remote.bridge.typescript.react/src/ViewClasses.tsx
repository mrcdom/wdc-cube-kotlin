import React from 'react'
import type { ViewProps } from './types.js'
import type { EmitterClass, StateOf, ViewBinding } from 'wdc-cube-kotlin-remote-bridge'

const ZERO_DEPS: React.DependencyList = []

/** Binds a function component to the scope of a vsid (a hook). */
export type Bind = (vsid: string) => { scope: unknown; viewBinding: ViewBinding }

/**
 * A view as a class, for the scope of its emitter `E`: `scope` is its state (`S`, the emitter's own unless the view keeps
 * more on it), `send` its events. Registered under its emitter (`bridge.register(CartEmitter, CartView)`), which makes
 * the function component that draws it.
 */
export abstract class BaseViewClass<E, S extends StateOf<E> = StateOf<E>, P extends ViewProps = ViewProps> {
  vsid!: string
  scope!: S
  send!: E
  viewBinding!: ViewBinding
  initialized!: boolean

  abstract render(props: P, initial?: boolean): React.ReactNode

  protected forceUpdate() {
    this.viewBinding.forceUpdate()
  }
}

/** A view class for the scope of the emitter `E`, whatever the state and the props it declares. */
// oxlint-disable-next-line typescript/no-explicit-any -- any view class's state and props, which differ from view to view
export type ViewClass<E = any> = new (props: any) => BaseViewClass<E, any, any>

/** Whether what is registered is a view class rather than a function component. */
export function isViewClass(View: unknown): View is ViewClass {
  return typeof View === 'function' && View.prototype instanceof BaseViewClass
}

/** The function component that draws a view class, bound with its emitter. */
export function classComponent(ctor: ViewClass, Emitter: EmitterClass<unknown>, bind: Bind) {
  return function View(props: ViewProps) {
    const make = () => {
      const view = new ctor(props)
      view.send = new Emitter(view)
      return view
    }
    // one instance for the component's whole life, made from its first props, with its emitter bound to it
    // oxlint-disable-next-line react-hooks/exhaustive-deps
    const memo = React.useMemo(make, ZERO_DEPS)

    const { scope, viewBinding } = bind(props.vsid)
    memo.vsid = props.vsid
    memo.scope = scope as never
    memo.viewBinding = viewBinding

    if (memo.initialized) {
      return memo.render(props, false)
    }

    memo.initialized = true
    return memo.render(props, true)
  }
}

/** A piece of a view as a class, with no scope of its own. */
export abstract class BasePanelClass<P> {
  initialized!: boolean

  abstract render(props: P, initial?: boolean): React.ReactNode

  static FC<P>(ctor: new (props: P) => BasePanelClass<P>) {
    return Panel

    function Panel(props: P) {
      // one instance for the component's whole life, made from its first props
      // oxlint-disable-next-line react-hooks/exhaustive-deps
      const memo = React.useMemo(() => new ctor(props), ZERO_DEPS)

      if (memo.initialized) {
        return memo.render(props, false)
      }

      memo.initialized = true
      return memo.render(props, true)
    }
  }
}
