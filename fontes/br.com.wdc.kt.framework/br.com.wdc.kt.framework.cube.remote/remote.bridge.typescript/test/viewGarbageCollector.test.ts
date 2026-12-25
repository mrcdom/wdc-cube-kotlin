import { describe, expect, it } from 'vitest'
import { ScopeCoordinator } from '../src/ScopeCoordinator'
import { BROWSER_VSID } from '../src/constants'

describe('ViewGarbageCollector', () => {
  it('drops a view on screen the host left out of its live views, once it leaves the screen', () => {
    const client = new ScopeCoordinator()
    client.applyScopes([{ '#': 'c0ffee000002:2', label: 'row' }])
    client.viewGarbageCollector.mount('c0ffee000002:2')

    client.viewGarbageCollector.active([])
    expect(client.viewMap.has('c0ffee000002:2')).toBe(true)
    client.viewGarbageCollector.unmount('c0ffee000002:2')
    expect(client.viewMap.has('c0ffee000002:2')).toBe(false)
  })

  it('keeps a view on screen the host sent again after it said it was released: a session made anew', () => {
    const client = new ScopeCoordinator()
    client.applyScopes([{ '#': 'c0ffee000002:2', label: 'old' }])
    client.viewGarbageCollector.mount('c0ffee000002:2')
    client.viewGarbageCollector.released(['c0ffee000002:2'])

    // the new session hands out the same id
    client.applyScopes([{ '#': 'c0ffee000002:2', label: 'new' }])
    client.viewGarbageCollector.unmount('c0ffee000002:2')
    expect(client.viewMap.has('c0ffee000002:2')).toBe(true)
  })

  it('keeps a view that leaves the screen without the host releasing it: the host may show it again', () => {
    const client = new ScopeCoordinator()
    client.applyScopes([{ '#': 'c0ffee000002:2', label: 'tab' }])
    client.viewGarbageCollector.mount('c0ffee000002:2')
    client.viewGarbageCollector.unmount('c0ffee000002:2')
    expect(client.viewMap.get('c0ffee000002:2')?.getScope()).toEqual({ '#': 'c0ffee000002:2', label: 'tab' })
  })
})

describe('ViewGarbageCollector and the browser view', () => {
  it('never drops the browser view: neither released nor taken off the screen', () => {
    const client = new ScopeCoordinator()
    client.viewGarbageCollector.mount(BROWSER_VSID)
    client.viewGarbageCollector.released([BROWSER_VSID])
    client.viewGarbageCollector.unmount(BROWSER_VSID)
    expect(client.viewMap.has(BROWSER_VSID)).toBe(true)
  })
})
