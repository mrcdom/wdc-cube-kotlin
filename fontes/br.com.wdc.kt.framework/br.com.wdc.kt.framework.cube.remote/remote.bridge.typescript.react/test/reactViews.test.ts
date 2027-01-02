/**
 * The binding of a function component to its view's scope, with React's hooks stood in for: the component's effect
 * runs at once, and its cleanup when the test unmounts it.
 */
import { beforeEach, expect, test, vi } from 'vitest'

const cleanups: (() => void)[] = []

vi.mock('react', () => ({
  default: {
    useState: (initial: unknown) => [initial, () => undefined],
    useMemo: (make: () => unknown) => make(),
    useEffect: (effect: () => (() => void) | void) => {
      const cleanup = effect()
      if (cleanup) cleanups.push(cleanup)
    },
  },
}))

import { BROWSER_VSID, ScopeCoordinator } from 'wdc-cube-kotlin-remote-bridge'
import { ReactViews } from '../src/ReactViews.js'
import { BaseViewClass, classComponent } from '../src/ViewClasses.js'

const unmountAll = () => cleanups.splice(0).forEach((cleanup) => cleanup())

beforeEach(() => {
  cleanups.length = 0
  sessionStorage.clear()
})

test("a view the host released can't be bound: its scope is not made again", () => {
  const app = new ScopeCoordinator()
  const views = new ReactViews(app)
  app.applyScopes([{ '#': 'aaaaaaaaaaaa:1', name: 'A' }])
  expect(views.bindView<{ name: string }>('aaaaaaaaaaaa:1').scope.name).toBe('A')
  unmountAll()

  app.viewGarbageCollector.released(['aaaaaaaaaaaa:1'])

  expect(() => views.bindView('aaaaaaaaaaaa:1')).toThrow(/released/)
  expect(app.findView('aaaaaaaaaaaa:1')).toBeNull()
})

test("a view released while on screen goes when it leaves the screen; the browser's view stays", () => {
  const app = new ScopeCoordinator()
  const views = new ReactViews(app)
  app.applyScopes([{ '#': 'aaaaaaaaaaaa:1', name: 'A' }])
  views.bindView(BROWSER_VSID)
  views.bindView('aaaaaaaaaaaa:1')

  app.viewGarbageCollector.released(['aaaaaaaaaaaa:1', BROWSER_VSID])
  expect(app.findView('aaaaaaaaaaaa:1')).not.toBeNull()

  unmountAll()
  expect(app.findView('aaaaaaaaaaaa:1')).toBeNull()
  expect(app.findView(BROWSER_VSID)).not.toBeNull()
})

test("a view class is drawn with its scope's state and its emitter, bound to the view", () => {
  class CardEmitter {
    static readonly CLASS_ID = 'dddddddddddd'
    declare readonly state: { title?: string }
    constructor(readonly view: { readonly vsid: string }) {}
  }
  class CardView extends BaseViewClass<CardEmitter> {
    render() {
      return [this.scope.title, this.send] as never
    }
  }
  const app = new ScopeCoordinator()
  const views = new ReactViews(app)
  app.applyScopes([{ '#': 'dddddddddddd:1', title: 'A' }])

  const View = classComponent(CardView, CardEmitter, (vsid) => views.bindView(vsid))
  const [title, send] = View({ vsid: 'dddddddddddd:1' }) as unknown as [string, CardEmitter]

  expect(title).toBe('A')
  expect(send).toBeInstanceOf(CardEmitter)
  expect(send.view.vsid).toBe('dddddddddddd:1')
  unmountAll()
})

test('a view that comes on demand: its scope is kept and updated until it is bound', () => {
  const app = new ScopeCoordinator()
  const views = new ReactViews(app)
  views.registerView('eeeeeeeeeeee', () => 'coming')
  app.applyScopes([{ '#': 'eeeeeeeeeeee:1', name: 'A', count: 1 }])
  expect(views.createView('eeeeeeeeeeee:1')).toBe('coming')

  app.applyScopes([{ '#': 'eeeeeeeeeeee:1', '~': true, count: 2 }])

  expect(views.bindView('eeeeeeeeeeee:1').scope).toMatchObject({ name: 'A', count: 2 })
  unmountAll()
})
