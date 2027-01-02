# 0132. An address may take the place of the current history entry

- **Date:** 2026-12-26
- **Status:** Accepted. Amends [0084](0084-an-actions-progress-goes-at-once-with-the-address.md). Amended by [0144](0144-an-address-may-take-the-place-of-the-entries-back-to-where-a-place-began.md): the application may name a place whose entries just before the current one go too (`flipReplacing(upTo)`, `"uriReplaceUnder"`), each entry keeps the addresses before it in `history.state.trail`, in place of `before`, and a step back ends at its `popstate`, the newest address that came meanwhile written where it lands. Amended by [0169](0169-small-forms-settled-by-the-review-of-the-deviations.md): every bridge hears Back and Forward through `popstate`; the Kotlin/JS one no longer reads them at `hashchange`. Amended by [0202](0202-an-action-inside-a-navigation-publishes-no-address.md): an action inside a navigation no longer takes the mark.

## Context

[0084](0084-an-actions-progress-goes-at-once-with-the-address.md) gives each step of the user's one history entry: its first new address is pushed, and its later ones take that entry's place. Some steps should make no entry at all, because the entry they would leave behind is one Back should not return to:

- a form that saves and opens the record it made: Back would reopen the empty form;
- a dialog closed back to the screen it was opened from: Back would reopen the dialog, and the screen would be in the history twice;
- a tab switched: each tab would be an entry, and Back would walk through them;
- a navigation the application redirects: the address asked for is not where the user is.

Only the application knows which of its navigations these are; the address alone does not say. In the WDC Store, Back from the receipt of a purchase went to the cart that was just bought, now empty.

## Decision

- **The application marks the next address it publishes.** `CubeApplication.replaceHistoryEntry()` sets a mark; `CubeKeys.flipReplacing()` sets it and navigates (save-then-open, closing a dialog). A presenter that only changes a parameter it publishes (a tab) calls `replaceHistoryEntry()` in its event, and the address the action publishes when it ends takes the mark. The host that writes the address takes the mark with `takeHistoryReplace()` once per publication, whether the address changed or not, and before it reads the address, so a read that fails does not leave the mark to a later address. The mark goes with the next publication of the application, whoever makes it (see the consequences).
- **The remote host sends `"uriReplace": true` with that address.** `RemoteApplicationSupport` numbers its publications ([0092](0092-only-the-presenters-code-waits-for-the-turn-when-the-host-writes.md)) and keeps the number of the last one that was marked. A message that carries the address says `uriReplace` when that number is after the publication the last address message carried and not after the one it carries now. A redirect inside the marked navigation is covered too; the next address goes without it.
- **The client replaces the entry, or steps back onto it.** `uriReplace` is a *replace* in any step. Each *push* keeps, in `history.state.before`, the address of the entry it was made from. When a marked address equals the entry before, the client goes back one entry (`history.back()`) instead, so the same destination is never two entries in a row; the entry left stays as the Forward one. The client sets its address before it shows it, so the event that Back brings (`popstate` in the TypeScript bridge, `hashchange` in the Kotlin/JS one) finds the page at its address already and sends nothing to the host. The server keeps no history of its own: only the client knows the entry before. While a Back or Forward waits for its answer, the answer takes the entry's place anyway. Both browser clients do it: the TypeScript bridge and the Kotlin/JS one.
- **A client that does not know the flag adds the entry, as before.**
- **The local web hosts follow the same rule.** The WDC Store's Compose web and native web hosts take the mark in their `updateHistory`, replace the entry or step back, and push with `before` otherwise, through `history.pushState` instead of setting `location.hash`. Neither `pushState` nor `replaceState` tells `hashchange`; a step back does, later, so each host keeps the address it is stepping back to (`steppingBackTo`) until it lands: an action publishes its address twice (at its navigation's commit and at its end), and the second must find the address shown, not push the entry being left. The `hashchange` of the step back finds the address the host wrote and does nothing.
- **The Store uses it once:** the receipt shown after a purchase takes the place of the cart (`CartPresenter`, `flipReplacing`).

## Consequences

- No two entries for one destination, and no entry for a form already saved; the server stays out of the browser's history.
- A host with no browser history (desktop, Android, iOS) never takes the mark; it stays set, which is harmless, since nothing else reads it.
- The mark goes with the application's next publication, not with the action that set it. An action that sets it and then waits (`CubeApplication.await`, [0042](0042-what-a-failed-navigation-cannot-undo-waits-for-its-commit.md), such as a load waited for inside the action) lets other actions publish meanwhile, and the first of them takes the mark. Set it just before the address it is for: `flipReplacing()` does.
- The remote host keeps only the last marked publication. When one message carries several publications (one held back while a navigation runs), it says `uriReplace` if any of them was marked.
- A step back is asynchronous in a browser. A remote client that steps back on a progress address and gets the answer, with another address, before the browser moved, shows the answer on the entry being left; the event of the step back then sends that entry's address to the host (`-2`). No fixture covers it: the TypeScript harness's history moves at once. The Store's one use replaces, never steps back.
- `history.state.before` is the entry's at the time of the push: after Back, a replace and Forward, it may name an entry that was replaced, and a marked address equal to it steps back onto the replacement.
- Conformance fixtures `host/12-history-replace.json` and `client/26-history-replace.json`, identical in both repositories. The conformance application gains a root of its own whose presenter reads and publishes the tab (`ct-tab`; events `4` and `5`; the tab `moved` redirects to `there`). The client step `expectAddress` takes `at`, the entry the browser is at: the TypeScript harness's fake history says it, and the Kotlin/JS harness, in a real browser, counts its own pushes and Backs.

## Alternatives considered

- **The host keeps the history and tells the client how many entries to go back.** The host would guess what the browser holds; Back and Forward, reloads and other tabs make that guess wrong. The client knows its entries.
- **Replace every address of a navigation the application redirects.** Only some redirects should replace, and a tab or a closed dialog is no redirect.
