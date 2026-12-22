/**
 * The key of the secure storage, shared by the pages of one origin. Follows the Java framework's test of the same
 * name.
 */
import { IDBFactory } from 'fake-indexeddb'
import 'fake-indexeddb/auto'

import { beforeEach, describe, expect, test, vi } from 'vitest'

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
})
