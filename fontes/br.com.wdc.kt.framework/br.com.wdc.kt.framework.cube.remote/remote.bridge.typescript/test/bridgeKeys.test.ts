import { describe, expect, it } from 'vitest'
import { SessionStorageClientStorage, LocalStorageClientStorage } from '../src/ClientStorage'
import { ScopeCoordinator } from '../src/ScopeCoordinator'

describe("the bridge's own keys, in an empty namespace", () => {
  it("are not the application's session storage", () => {
    sessionStorage.clear()
    sessionStorage.setItem('app_id', 'the-tab-id')
    sessionStorage.setItem('app_reloaded_for_session', '1')
    sessionStorage.setItem('cart', '[1]')

    expect(new SessionStorageClientStorage().all()).toEqual({ cart: '[1]' })
    // under a namespace they were never inside it
    expect(new SessionStorageClientStorage('app:').all()).toEqual({})
    sessionStorage.clear()
  })

  it('stay the application’s own in the persistent storage', () => {
    localStorage.clear()
    localStorage.setItem('app_id', 'the application’s')
    expect(new LocalStorageClientStorage().all()).toEqual({ app_id: 'the application’s' })
    localStorage.clear()
  })

  it('cannot be changed by the host', () => {
    sessionStorage.clear()
    sessionStorage.setItem('app_id', 'the-tab-id')
    const page = new ScopeCoordinator()
    const entries = page.decipherStorageDelta({ session: { app_id: '', app_reloaded_for_session: '', cart: '' } })
    expect(entries.map((entry) => entry.key)).toEqual(['cart'])
    expect(sessionStorage.getItem('app_id')).toBe('the-tab-id')
    sessionStorage.clear()
  })
})
