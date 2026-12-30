/** What the bridge keeps in each entry it makes: the addresses of the entries before it, the first to the last. */
type EntryState = { trail?: string[] }

/** How many addresses before it an entry keeps: a replace goes back over no more entries than these. */
const TRAIL_LIMIT = 32

/**
 * The address the page is to be at once a step back it asked for lands (`history.go` goes later); `null` when none
 * is on its way. While one is, a newer address takes its place here, and is written when the step back lands.
 */
let steppingBackTo: string | null = null

function trailOf(state: unknown): string[] {
  const trail = (state as EntryState | null)?.trail
  return Array.isArray(trail) ? trail : []
}

/** The place an address names: its text before the `?`, without the `#`. */
function placeOf(hash: string): string {
  const end = hash.indexOf('?')
  return (end < 0 ? hash : hash.substring(0, end)).replace(/^#/, '')
}

/** The names in `uriReplaceUnder`: its strings when it is a list, none otherwise. */
export function placesUnder(value: unknown): ReadonlySet<string> {
  return new Set(Array.isArray(value) ? value.filter((name): name is string => typeof name === 'string') : [])
}

/**
 * Shows `uri` as the page's address. The page's first one and the answer to a Back or Forward take the place of the
 * browser's entry (`replace`): the first would otherwise leave behind the address the page was opened at, which Back
 * would revisit, and the answer to a Back is the entry the browser is at. Any other address is a new entry, which
 * keeps the addresses of the entries before it, the last 32; the address the page is at already, none.
 *
 * An address that replaces as the application asked (`asked`: the places whose entries go too, `uriReplaceUnder`,
 * none for the current entry alone; `null` when it did not ask) takes the place of the current entry and of the
 * entries just before it under those places: it steps back to the entry before them when it is that address
 * (`history.go(-(n + 1))`), or else to the earliest of them (`history.go(-n)`), so Back from there does not come to
 * the entries left. While that step back is on its way, every address, marked or not, only becomes the one written
 * where it lands: none starts another step or makes an entry. {@link landed} ends it at its `popstate`, which tells
 * the host nothing. Whether the address changed.
 */
export function showAddress(uri: string, replace: boolean, asked: ReadonlySet<string> | null): boolean {
  const hash = `#${uri}`
  if (steppingBackTo !== null) {
    const changed = steppingBackTo !== hash
    steppingBackTo = hash
    return changed
  }
  if (globalThis.location.hash === hash) return false
  const state = globalThis.history.state as EntryState | null
  if (replace && asked !== null) {
    const trail = trailOf(state)
    let under = 0
    while (under < trail.length && asked.has(placeOf(trail[trail.length - 1 - under]))) under++
    if (trail[trail.length - 1 - under] === hash) {
      steppingBackTo = hash
      globalThis.history.go(-(under + 1))
    } else if (under > 0) {
      steppingBackTo = hash
      globalThis.history.go(-under)
    } else {
      globalThis.history.replaceState(state, '', hash)
    }
  } else if (replace) {
    globalThis.history.replaceState(state, '', hash)
  } else {
    const next: EntryState = { trail: [...trailOf(state), globalThis.location.hash].slice(-TRAIL_LIMIT) }
    globalThis.history.pushState(next, '', hash)
  }
  return true
}

/**
 * Whether this `popstate` ends a step back {@link showAddress} took: the newest address takes the place of the entry
 * the browser came to, when it is not that entry's already, and the host, which published it, is told nothing.
 * `popstate` comes with every move through the history, also between two entries of the same address.
 */
export function landed(): boolean {
  if (steppingBackTo === null) return false
  if (globalThis.location.hash !== steppingBackTo) {
    globalThis.history.replaceState(globalThis.history.state, '', steppingBackTo)
  }
  steppingBackTo = null
  return true
}

/** Forgets a step back still on its way: the page starts again. */
export function resetHistory() {
  steppingBackTo = null
}
