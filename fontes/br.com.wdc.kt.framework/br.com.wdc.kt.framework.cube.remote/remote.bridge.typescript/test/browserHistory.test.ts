/** The page's address in the browser's history: the step back over the entries an address takes the place of. */
import { afterEach, beforeEach, expect, test } from 'vitest'

import { landed, placesUnder, resetHistory, showAddress } from '../src/BrowserHistory'
import type { FakeHistory } from './browserGlobals'

const history = () => globalThis.history as unknown as FakeHistory

/** What each `popstate` was: the end of the bridge's own step back, or a move the host would be told of. */
let moves: ('landed' | 'told')[] = []
const onPopState = () => moves.push(landed() ? 'landed' : 'told')

/** A page opened at `first`, then at each of `next` as a new entry. */
function opened(first: string, ...next: string[]) {
  history().reset(first)
  for (const uri of next) showAddress(uri, false, null)
}

/** Until the moves through the history on their way have come. */
const settled = () => new Promise((resolve) => setTimeout(resolve, 10))

beforeEach(() => {
  resetHistory()
  moves = []
  globalThis.addEventListener('popstate', onPopState)
})

afterEach(() => {
  globalThis.removeEventListener('popstate', onPopState)
})

test('a step back that lands on an entry of the same address still writes the address there', async () => {
  opened('list', 'record?id=7', 'page?id=7', 'record?id=7')

  showAddress('other', true, new Set(['record', 'page']))
  await settled()

  expect(history().hashes).toEqual(['#list', '#other', '#page?id=7', '#record?id=7'])
  expect(history().index).toBe(1)
  expect(moves).toEqual(['landed'])

  history().back()
  await settled()
  expect(moves).toEqual(['landed', 'told'])
})

test('an address that comes while a step back is on its way is written where it lands', async () => {
  opened('list', 'record?id=7', 'dialog?id=7')
  history().traversesLater = true

  showAddress('list?deleted=7', true, new Set(['record', 'dialog']))
  showAddress('list?deleted=7&shown=1', true, null)
  expect(globalThis.location.hash).toBe('#dialog?id=7')
  await settled()

  expect(history().hashes).toEqual(['#list', '#list?deleted=7&shown=1', '#dialog?id=7'])
  expect(history().index).toBe(1)
  expect(moves).toEqual(['landed'])
})

test('a second marked address while a step back is on its way starts no other step back', async () => {
  opened('list', 'record?id=7', 'page?id=7', 'dialog?id=7')
  history().traversesLater = true
  const under = new Set(['record', 'page', 'dialog'])

  showAddress('list', true, under)
  showAddress('list?deleted=7', true, under)
  await settled()

  expect(history().index).toBe(0)
  expect(history().hashes).toEqual(['#list?deleted=7', '#record?id=7', '#page?id=7', '#dialog?id=7'])
  expect(moves).toEqual(['landed'])
})

test('uriReplaceUnder is read only as a list of names', () => {
  expect([...placesUnder(['record', 7, null, 'dialog'])]).toEqual(['record', 'dialog'])
  expect(placesUnder('record').size).toBe(0)
  expect(placesUnder(7).size).toBe(0)
  expect(placesUnder({ length: 1, 0: 'record' }).size).toBe(0)
  expect(placesUnder(undefined).size).toBe(0)
})
