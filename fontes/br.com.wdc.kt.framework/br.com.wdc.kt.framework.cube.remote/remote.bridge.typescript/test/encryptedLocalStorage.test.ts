/**
 * The key of the secure storage, shared by the pages of one origin.
 */
import { IDBFactory } from 'fake-indexeddb'
import 'fake-indexeddb/auto'

import { beforeEach, describe, expect, test, vi } from 'vitest'

import { SECURE_KEY_PREFIX } from '../src/ClientStorage'

/** A `Storage` in memory, which two pages of one origin share like `localStorage`. */
class MemoryStorage implements Storage {
  private readonly data = new Map<string, string>()
  get length() {
    return this.data.size
  }
  clear() {
    this.data.clear()
  }
  getItem(key: string) {
    return this.data.get(key) ?? null
  }
  key(index: number) {
    return [...this.data.keys()][index] ?? null
  }
  removeItem(key: string) {
    this.data.delete(key)
  }
  setItem(key: string, value: string) {
    this.data.set(key, value)
  }
}

/** The storage as a page that just loaded has it: the module loaded anew, its key not opened yet. */
async function newPage(storage: Storage) {
  vi.resetModules()
  const { EncryptedLocalStorage } = await import('../src/EncryptedLocalStorage')
  return new EncryptedLocalStorage('', storage)
}

/** Waits for the values set to be encrypted and stored. */
async function stored(storage: Storage, count: number) {
  await vi.waitFor(() => expect(storage.length).toBe(count), { timeout: 5000 })
}

describe('EncryptedLocalStorage', () => {
  beforeEach(() => {
    // an origin with no key yet
    globalThis.indexedDB = new IDBFactory()
  })

  test('two pages that make the key at once keep one: what either stores, a later page reads', async () => {
    const shared = new MemoryStorage()
    const first = await newPage(shared)
    const second = await newPage(shared)
    await Promise.all([first.initialize(), second.initialize()])

    first.set('a', 'from the first')
    second.set('b', 'from the second')
    await stored(shared, 2)

    const later = await newPage(shared)
    await later.initialize()
    expect(later.get('a')).toBe('from the first')
    expect(later.get('b')).toBe('from the second')
  })

  test('a value that does not decipher is dropped, unless it changed while it was read', async () => {
    const shared = new MemoryStorage()
    const first = await newPage(shared)
    await first.initialize() // the key exists from here on
    shared.setItem(`${SECURE_KEY_PREFIX}stale`, 'not a value of this key')
    shared.setItem(`${SECURE_KEY_PREFIX}rewritten`, 'not a value of this key either')

    // another tab writes the second one right after this page read it
    const read = shared.getItem.bind(shared)
    shared.getItem = (key: string) => {
      const value = read(key)
      if (key === `${SECURE_KEY_PREFIX}rewritten` && value === 'not a value of this key either') {
        shared.setItem(key, 'written by another tab')
      }
      return value
    }

    const later = await newPage(shared)
    await later.initialize()
    expect(read(`${SECURE_KEY_PREFIX}stale`)).toBeNull()
    expect(read(`${SECURE_KEY_PREFIX}rewritten`)).toBe('written by another tab')
  })

  test('what is set or removed while the kept values are read wins over them, and reaches the storage', async () => {
    const shared = new MemoryStorage()
    const first = await newPage(shared)
    await first.initialize()
    first.set('removed', 'old')
    first.set('changed', 'old')
    await stored(shared, 2)

    const later = await newPage(shared)
    const reading = later.initialize()
    later.remove('removed')
    later.set('changed', 'new')
    later.set('added', 'new') // before the key is open
    await reading
    expect(later.get('removed')).toBeNull()
    expect(later.get('changed')).toBe('new')
    expect(later.get('added')).toBe('new')
    await stored(shared, 2)

    const third = await newPage(shared)
    await third.initialize()
    expect(third.get('removed')).toBeNull()
    expect(third.get('changed')).toBe('new')
    expect(third.get('added')).toBe('new')
  })

  test('a page loaded after the key was made uses it', async () => {
    const shared = new MemoryStorage()
    const first = await newPage(shared)
    await first.initialize()
    first.set('a', 'kept')
    await stored(shared, 1)

    const later = await newPage(shared)
    await later.initialize()
    expect(later.get('a')).toBe('kept')
  })

  test('without IndexedDB, the values stay in memory and nothing reaches the Web Storage', async () => {
    // a browser in a private mode: no IndexedDB, so no key
    ;(globalThis as { indexedDB?: unknown }).indexedDB = undefined
    const storage = new MemoryStorage()
    storage.setItem('kept', 'what another page left')
    const page = await newPage(storage)
    await page.initialize()

    page.set('token', 'abc')
    expect(page.get('token')).toBe('abc')
    page.remove('token')
    expect(page.get('token')).toBeNull()
    await new Promise((resolve) => setTimeout(resolve, 20))

    expect(storage.length).toBe(1)
    expect(storage.getItem('kept')).toBe('what another page left')
  })
})
