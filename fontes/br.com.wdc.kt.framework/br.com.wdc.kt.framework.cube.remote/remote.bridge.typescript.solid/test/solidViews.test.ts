/**
 * The binding of Solid components to their views' scopes, with Solid's reactive core and no DOM: a component is a
 * function run under a root, what it draws is an effect, and disposing the root takes it off the screen.
 */
import { type Component, Loading, createComponent, createEffect, createRoot, flush, lazy } from 'solid-js'
import { beforeEach, expect, test, vi } from 'vitest'

import { BROWSER_VSID, ScopeCoordinator } from 'wdc-cube-kotlin-remote-bridge'
import { SolidViews, componentFactory, type ViewProps } from '../src/SolidViews.js'

type Scope = { title?: string; count?: number; item?: { name: string; price: number }; rowsViewIds?: string[] }

const VIEW = 'aaaaaaaaaaaa'
const ROW = 'bbbbbbbbbbbb'

beforeEach(() => {
  sessionStorage.clear()
  sessionStorage.setItem('app_id', 'solid-views')
})

/** Draws a vsid's view under a root, counting the runs of what reads each field; `dispose` takes it off the screen. */
function draw(views: SolidViews, vsid: string) {
  const runs = { title: 0, count: 0, name: 0 }
  const seen: { title?: string; count?: number; name?: string } = {}
  let scope!: Scope
  const dispose = createRoot((dispose) => {
    scope = views.bindView<Scope>(vsid).scope
    createEffect(
      () => scope.title,
      (title) => {
        runs.title++
        seen.title = title
      },
    )
    createEffect(
      () => scope.count,
      (count) => {
        runs.count++
        seen.count = count
      },
    )
    createEffect(
      () => scope.item?.name,
      (name) => {
        runs.name++
        seen.name = name
      },
    )
    return dispose
  })
  flush()
  return { runs, seen, scope, dispose }
}

test('a patch draws again only what reads the field it changed', () => {
  const app = new ScopeCoordinator()
  const views = new SolidViews(app)
  app.applyScopes([{ '#': `${VIEW}:1`, title: 'Cart', count: 1, item: { name: 'Tea', price: 2 } }])
  const view = draw(views, `${VIEW}:1`)
  expect(view.runs).toEqual({ title: 1, count: 1, name: 1 })

  app.applyScopes([{ '#': `${VIEW}:1`, '~': true, count: 2 }])
  flush()
  expect(view.seen.count).toBe(2)
  expect(view.runs).toEqual({ title: 1, count: 2, name: 1 })

  app.applyScopes([{ '#': `${VIEW}:1`, '~': true, item: { name: 'Tea', price: 3 } }])
  flush()
  expect(view.scope.item?.price).toBe(3)
  expect(view.runs).toEqual({ title: 1, count: 2, name: 1 }) // the name did not change

  view.dispose()
})

test('a whole scope replaces the one before: a field it does not carry is gone', () => {
  const app = new ScopeCoordinator()
  const views = new SolidViews(app)
  app.applyScopes([{ '#': `${VIEW}:1`, title: 'Cart', count: 1 }])
  const view = draw(views, `${VIEW}:1`)

  app.applyScopes([{ '#': `${VIEW}:1`, title: 'Receipt' }])
  flush()
  expect(view.seen).toEqual({ title: 'Receipt', count: undefined, name: undefined })
  expect('count' in view.scope).toBe(false)

  view.dispose()
})

test('the store is a copy: what Solid writes never reaches the scope the coordinator keeps', () => {
  const app = new ScopeCoordinator()
  const views = new SolidViews(app)
  const item = { name: 'Tea', price: 2 }
  app.applyScopes([{ '#': `${VIEW}:1`, item }])
  const view = draw(views, `${VIEW}:1`)

  app.applyScopes([{ '#': `${VIEW}:1`, item: { name: 'Coffee', price: 5 } }])
  flush()
  expect(view.seen.name).toBe('Coffee')
  expect(item).toEqual({ name: 'Tea', price: 2 })

  view.dispose()
})

test('a vsid drawn in two places: both follow its scope, and it leaves the screen when the last one goes', () => {
  const app = new ScopeCoordinator()
  const views = new SolidViews(app)
  app.applyScopes([{ '#': `${VIEW}:1`, count: 1 }])
  const first = draw(views, `${VIEW}:1`)
  const second = draw(views, `${VIEW}:1`)

  app.applyScopes([{ '#': `${VIEW}:1`, '~': true, count: 2 }])
  flush()
  expect(first.seen.count).toBe(2)
  expect(second.seen.count).toBe(2)

  app.viewGarbageCollector.released([`${VIEW}:1`])
  first.dispose()
  expect(app.findView(`${VIEW}:1`)).not.toBeNull()
  second.dispose()
  expect(app.findView(`${VIEW}:1`)).toBeNull()
})

test("a view the host released can't be bound: its scope is not made again", () => {
  const app = new ScopeCoordinator()
  const views = new SolidViews(app)
  app.applyScopes([{ '#': `${VIEW}:1`, title: 'A' }])
  draw(views, `${VIEW}:1`).dispose()

  app.viewGarbageCollector.released([`${VIEW}:1`])

  expect(() => createRoot(() => views.bindView(`${VIEW}:1`))).toThrow(/released/)
  expect(app.viewMap.has(`${VIEW}:1`)).toBe(false)
})

test("a view released while on screen goes when it leaves the screen; the browser's view stays", () => {
  const app = new ScopeCoordinator()
  const views = new SolidViews(app)
  app.applyScopes([{ '#': `${VIEW}:1`, title: 'A' }])
  const browser = draw(views, BROWSER_VSID)
  const view = draw(views, `${VIEW}:1`)

  app.viewGarbageCollector.released([`${VIEW}:1`, BROWSER_VSID])
  expect(app.findView(`${VIEW}:1`)).not.toBeNull()

  view.dispose()
  browser.dispose()
  expect(app.findView(`${VIEW}:1`)).toBeNull()
  expect(app.findView(BROWSER_VSID)).not.toBeNull()
})

test('a view sent again after it was released is a new scope with a new store', () => {
  const app = new ScopeCoordinator()
  const views = new SolidViews(app)
  app.applyScopes([{ '#': `${VIEW}:1`, title: 'A' }])
  draw(views, `${VIEW}:1`).dispose()
  app.viewGarbageCollector.released([`${VIEW}:1`])

  app.applyScopes([{ '#': `${VIEW}:1`, title: 'B' }])
  const view = draw(views, `${VIEW}:1`)
  expect(view.seen.title).toBe('B')

  app.applyScopes([{ '#': `${VIEW}:1`, '~': true, title: 'C' }])
  flush()
  expect(view.seen.title).toBe('C')
  view.dispose()
})

test('createView draws the component registered for the vid with its vsid; an unknown vid throws', () => {
  const app = new ScopeCoordinator()
  const views = new SolidViews(app)
  const drawn: string[] = []
  const Row = (props: ViewProps) => {
    drawn.push(props.vsid)
    return null
  }
  views.registerView(ROW, componentFactory(Row))

  const dispose = createRoot((dispose) => {
    views.createView(`${ROW}:1`)
    views.createView(`${ROW}:2`)
    return dispose
  })

  expect(drawn).toEqual([`${ROW}:1`, `${ROW}:2`])
  expect(app.findView(`${ROW}:2`)).not.toBeNull()
  expect(() => views.createView('cccccccccccc:1')).toThrow(/No view registered/)
  dispose()
})

test('the bridge registers a view under its emitter, and binds it with the emitter: its scope and its events', async () => {
  const { default: bridge } = await import('../src/Bridge.js')
  class CardEmitter {
    static readonly CLASS_ID = 'dddddddddddd'
    declare readonly state: { title?: string }
    constructor(readonly view: { readonly vsid: string }) {}
  }
  const bound: { title?: string; send?: CardEmitter }[] = []
  bridge.register(CardEmitter, (props) => {
    const { scope, send } = bridge.bindView(props, CardEmitter)
    bound.push({ title: scope.title, send })
    return null
  })

  const dispose = createRoot((dispose) => {
    bridge.createView(`${CardEmitter.CLASS_ID}:1`)
    return dispose
  })

  expect(bound).toHaveLength(1)
  expect(bound[0].send).toBeInstanceOf(CardEmitter)
  expect(bound[0].send!.view.vsid).toBe(`${CardEmitter.CLASS_ID}:1`)
  dispose()
})

test('a view that comes on demand: its scope is kept and updated meanwhile, and it starts from the latest state', async () => {
  const app = new ScopeCoordinator()
  const views = new SolidViews(app)
  let scriptCame!: (module: { default: Component<ViewProps> }) => void
  const script = new Promise<{ default: Component<ViewProps> }>((resolve) => (scriptCame = resolve))
  const Lazy = lazy(() => script)
  views.registerView(
    VIEW,
    componentFactory((props) =>
      createComponent(Loading, {
        fallback: 'coming',
        get children() {
          return createComponent(Lazy, props)
        },
      }),
    ),
  )
  const drawn: unknown[] = []
  const unwrap = (value: unknown): unknown => (typeof value === 'function' ? unwrap(value()) : value)
  app.applyScopes([{ '#': `${VIEW}:1`, title: 'Cart', count: 1 }])
  const dispose = createRoot((dispose) => {
    const view = views.createView(`${VIEW}:1`)
    createEffect(
      () => unwrap(view),
      (value) => void drawn.push(value),
    )
    return dispose
  })
  flush()
  expect(drawn).toEqual(['coming'])

  app.applyScopes([{ '#': `${VIEW}:1`, '~': true, count: 2 }])
  scriptCame({
    default: (props) => {
      const { scope } = views.bindView<Scope>(props.vsid)
      return (() => `${scope.title} ${scope.count}`) as never
    },
  })
  await vi.waitFor(() => expect(drawn.at(-1)).toBe('Cart 2'))

  dispose()
})
