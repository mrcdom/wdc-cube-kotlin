# 0144. An address may take the place of the entries back to where a place began

- **Date:** 2026-12-30
- **Status:** Accepted. Amends [0132](0132-an-address-may-take-the-place-of-the-current-history-entry.md). Amended by [0169](0169-small-forms-settled-by-the-review-of-the-deviations.md): the Kotlin/JS bridge, too, reads the user's Back and Forward at `popstate`. Amended by [0201](0201-a-failed-navigation-leaves-a-load-on-its-way.md) (the probe's trial leaves the mark).

## Context

[0132](0132-an-address-may-take-the-place-of-the-current-history-entry.md) lets an address take the place of the current history entry, or go back to the entry before when it is that one. That is enough when what goes away is one entry: a dialog closed, a form saved. It is not when an action ends a place that has entries of its own. A record deleted from a dialog over it, after the user opened pages inside it, leaves those pages behind:

1. `list` (the record was opened from here)
2. `record?id=7`
3. `page?id=7` (a page inside the record)
4. `dialog?id=7` (the confirmation)

Going to the list in the place of entry 4 leaves entries 2 and 3. Back goes to a record that no longer exists.

Only the application knows which place an action ends. The client knows only addresses, and the server keeps no history: the browser's Back and Forward change it without the server knowing.

## Decision

- **The application names the place whose entries go too.** `CubeApplication.replaceHistoryEntries(upTo)` marks the next address: it takes the place of the current entry and of the entries just before it whose place is under `upTo` (`place in upTo`, `CubePlace.contains`). For a navigation, `CubeKeys.flipReplacing(upTo)`: `CustomerListKeys(app).flipReplacing(CustomerDetailKeys.PLACE)`. A place the application does not list is refused (`IllegalArgumentException`). The host takes the mark once per publication with `takeHistoryReplacement()`, a `HistoryReplace` (`upTo`, `placesUnder`), `null` for a new entry. `replaceHistoryEntry()` is that mark with no place (`HistoryReplace.CURRENT`). `takeHistoryReplace()` stays and gives the same mark as a `Boolean`, for a host that replaces the current entry alone.
- **The host sends the names of the places under it.** With `"uriReplace": true` the remote host sends `"uriReplaceUnder"`: the names of the application's places under `upTo`, `upTo` among them, sorted. It keeps the last marked publication's number and its mark in one immutable value, written in the turn of the actions and read once per message, so a message never pairs one publication's number with another's mark. The server still keeps no history.
- **Each entry keeps the addresses before it.** A *push* keeps, in `history.state.trail`, the addresses of the entries before the new one: the trail of the entry it was made from, plus that entry's address, the last 32. `history.state.before` is gone; the entry before is the trail's last address.
- **The client counts back and lands.** For a marked address, the client counts the entries at the end of the trail whose place is one of `uriReplaceUnder`. The place is the address's text before its `?`. If the address equals the entry before those, the client goes back to that entry (`history.go(-(n + 1))`; with none under the place, `history.go(-1)`, 0132's step back). Otherwise it goes back to the earliest of them (`history.go(-n)`) and writes the address there. With no entry under the place and the entry before another address, or without `uriReplaceUnder`, it replaces the current entry, as in 0132. `uriReplaceUnder` counts only as a list, and only its strings. Both browser clients do it, each with a `BrowserHistory` of its own.
- **A step back ends at its `popstate`.** The browser makes `history.go` later. Its `popstate` comes with every move through the history, also between two entries of the same address, which brings no `hashchange` (a record, a page inside it, the record again, then a replace up to the record lands on an entry of the address the page is at). So both clients end their step back at `popstate`. Since [0169](0169-small-forms-settled-by-the-review-of-the-deviations.md) both also read the user's Back and Forward at `popstate`, the Kotlin/JS one too, where it read them at `hashchange`. The step back tells the host nothing: the host published that address.
- **While a step back is on its way, the newest address waits for it.** Every address that comes meanwhile, marked or not (a load's answer after the marked progress message, a second marked replace), only becomes the address the client is to be at: it starts no other step back, makes no entry and writes nothing on the entry being left. When the step back lands, the client writes the newest address in the entry it came to (`replaceState`), unless that entry has it already. A second marked replace does not apply on top: it takes the place of the entry the first one lands on, whatever places it names.
- **The local hosts and the test host apply the same rule.** The WDC Store's Compose web and native web hosts keep the same trail in `history.state`, step back the same way, end the step back at `popstate`, and keep the newest address meanwhile (`steppingBackTo`, set while a step back is on its way), which they write where it lands. `TestHost`'s `TestHistory` applies the rule to its entries with `HistoryReplace.entriesBefore`, over the 32 entries before the current one at most, as a trail keeps them, so an application test asserts what Back would find (`history().entries`, `currentIndex`). Its moves are at once, so nothing waits in it.

## Consequences

- A record deleted from a dialog over it, after its tabs or its pages, leaves no entry of its own: Back from the list goes where the user was before the record.
- The entries the client went back over stay ahead of it, as with 0132's step back: the browser drops forward entries only on a new *push*, so Forward can still reach them.
- A replace goes back over at most the 32 entries a trail keeps: with more under the place, it lands on the earliest of the 32, and the entry before them is not stepped back onto. Each entry's state holds up to 32 addresses.
- A trail is what the entries were when the entry was made. After Back, a replace of 0132 and Forward, the trail names the entry replaced by its old address: the count goes by that address's place, and a marked address equal to the old one steps back onto the entry that now has another.
- Some entries have no trail, or one out of date: an entry made before this version (it has a `before`), one made by a hash typed by hand, and the page's first entry. A marked address on an entry with no trail replaces it and steps back onto none. After a reload, the older entries keep their trails, which may be out of date as above, but they belong to the document before the reload: a step back to one of them loads the page again there, at that entry's address, instead of bringing `popstate`, and the address that was to replace is not written.
- While a step back is on its way, the user's own Back or Forward is taken for its end. The step back itself is short: one move of the browser's.
- A client that does not know `uriReplaceUnder` replaces the current entry alone, as with 0132. A client with no browser history ignores both fields.
- The WDC Store does not use it yet: no action of the Store ends a place with entries of its own.
- Conformance fixtures `host/15-history-replace-up-to.json` and `client/28-history-replace-up-to.json`. The conformance application gains the places `record`, its child `dialog`, and `other`, beside `record`, and event `9`, which goes to a tab in the place of the entries under `record`. The Kotlin/JS harness counts `history.go` among the moves it tracks; the TypeScript harness's fake history gains `go`, which may move on a later task, as a browser's does (`traversesLater`). Each bridge's `BrowserHistory` tests cover a step back onto an entry of the address the page is at, an address that comes while a step back is on its way, a second marked replace meanwhile, and a `uriReplaceUnder` that is no list of names; the Kotlin/JS ones run in the test browser, whose `history.go` moves later.

## Alternatives considered

- **The host sends a count of entries to go back.** The host would need each tab's history, which Back and Forward change without telling it.
- **Each entry keeps its place's path, sent with every address.** Every `uri` would carry a field more, not only the marked one.
