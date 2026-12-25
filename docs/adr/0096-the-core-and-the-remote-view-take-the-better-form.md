# 0096. The core and the remote view take the better form

- **Date:** 2026-12-23
- **Status:** Accepted; amends [0075](0075-a-page-on-plain-http-ciphers-with-pure-javascript.md); amended by [0097](0097-the-typescript-bridges-names-are-the-clearest.md): the page stops by `stop(reason)`, and the insecure text is an option of `bridge.configure`; amends [0062](0062-a-value-set-again-equal-is-no-change-and-a-field-is-drawn-again-alone.md)

## Context

A review of 2026-12-23 found points where the core and the remote view could do better. The project owner accepted them as a block ("core and remote"). The owner also decided three points that had no clear winner: how an address is written, how a field says that it holds scopes, and what a page does when the browser cannot make the key pair of its connection.

- **The address.** `QueryStringBuilder` wrote a space as `+`, escaped `~` and left `*` as it was. RFC 3986 makes a space `%20`, leaves `~` as it is and escapes `*`. A parameter whose value is blank could be left out, or written (`a=`), so it reads back empty, not absent.
- **The clock of the changes.** `stamp()`, which reads the clock that every field's change ticks, was a function of each scope, though there is one clock.
- **A field of another scope.** `touch(property)` and `setSilently(property, value)` took any property and looked its name up among this scope's fields. Given a field of another scope (`other::count`), they stamped or wrote this scope's field of the same name.
- **The count of the navigations.** `navigationsStarted` counted the navigations that started, but not a redirect, which takes the place of the navigation it interrupts. The host's write ([ADR 0092](0092-only-the-presenters-code-waits-for-the-turn-when-the-host-writes.md)) did not depend on it: a redirect runs only inside a navigation already counted, and the host reads the count before it checks that no navigation is under way.
- **The remote view's start.** When the first navigation of a session failed, `start()` drew nothing. The page stayed without its views until something else changed.
- **An alert with a `null` argument** showed the text `null`.
- **An out-of-date page.** The TypeScript bridge stopped when the host refused its version, but a reconnection already planned still ran, and so did a keep-alive check. The page reconnected once more after it had stopped.
- **A key pair that cannot be made.** The bridges closed the socket and connected again, without an end: each attempt failed the same way. Since [ADR 0075](0075-a-page-on-plain-http-ciphers-with-pure-javascript.md), a page on plain HTTP makes its key pair with the pure JavaScript cryptography, so this happens only in a browser that cannot make one at all.
- **Which fields hold scopes.** A field declared with `scopes()` holds a list of scopes: its rows belong to the application and go to the client as views (`<name>ViewIds`). A plain field (`prop`, `keptProp`) holds one scope or values. A field could instead declare nothing and look for scopes in each value it sets, in the value or inside any collection. As it was, a list of scopes in a plain field was a mistake found late: the rows were not bound to the application, and only a remote view failed, when it wrote the scope, while the local views drew without them.

## Decision

- **An address is written as RFC 3986 says**: each byte of its UTF-8 is percent-encoded, but not the unreserved characters (letters, digits, `-`, `.`, `_`, `~`). A space is `%20`. An empty value is still written (`a=`): leaving it out loses the difference between empty and absent. The parser still reads `+` as a space, so an address written before still reads the same.
- **`Scope.stamp()` reads the one clock**, and is a function of the companion. The companion becomes public for it; the functions it holds that write a scope as JSON stay internal.
- **`touch` and `setSilently` refuse a field of another scope** (`IllegalArgumentException`), and nothing is stamped or written. The scope finds which field the property is by reading it once, with a probe of the calling thread: a read or a probe on another thread at the same time neither passes nor fails it (`FieldOwnerAcrossThreadsTest`). A read of a field looks for a probe only while one runs.
- **`navigationsStarted` counts the redirects too**, so that the count says what its name says.
- **The remote view's start draws the views whether its navigation succeeds or fails** (`updateAllViews()` after the start).
- **An alert's `null` argument goes as an empty text.**
- **An out-of-date page does not reconnect**: when the bridge stops, the planned reconnection is dropped (`reconnectController.reset()`). A reconnection's countdown and the opening of a socket do nothing on a page that stopped, and its keep-alive sends nothing, as any request of a stopped page. This applies to both bridges.
- **A key pair that cannot be made stops the page.** The bridge does not send the handshake: it stops, as for a host of another version, and shows the reason in the browser's alert. The text is English by default (`INSECURE_MESSAGE`, "This page needs a secure connection (HTTPS) to work.") and the application may replace it (`setInsecureMessage` in the TypeScript bridge, `insecureMessage` in the Kotlin one). The Store passes its catalog's `connection.insecurePage`. In the TypeScript bridge, a failure to send the handshake is no longer taken for a key pair that cannot be made. The fixture `client/24-a-key-pair-the-browser-cannot-make.json` covers it, with the runner's new start option `keyPairFails` and the new step `expectNoReconnect`, which waits past the first wait before a reconnection.
- **A field says that it holds scopes.** A list of scopes goes in a field declared with `scopes()`. A plain field refuses one (`IllegalArgumentException`, which names `scopes()`), as its first value and as any value set later. A list of values is no list of scopes, nor is a single scope, which a plain field still holds as the view of a segment. The field looks one level into an `Iterable`; an array, a map or a list of lists of scopes still fails only when a remote view writes it.

## Consequences

- An address that held a space shows `%20` where it showed `+`. A link written before reads the same, but an address signed before, which held a space, a `~` or a `*`, no longer verifies: the clients and the host check the signature against the address as it is written again. It then opens as an address that does not verify does. The Store's parameters are numbers, so its links are not affected. Between hosts of two versions during a rolling deploy, the same holds.
- A scope's code that touched a field of another scope now fails where it acted on this scope's field of the same name. Nothing in the framework or in the Store did that.
- A failed first navigation of a remote session leaves the page with its views drawn, not with nothing. The start logs the failure and raises no alert, and an alert set inside the failed navigation is undone with it.
- A browser that cannot make a key pair at all shows a message and stops, where it tried again forever. The user reloads the page by the alert's OK.
- A scope that puts a list of scopes in a plain field fails as soon as the value goes in, by the field's name, in every view, where only a remote view failed, and later. Nothing in the Store or in the framework's tests did that. Each set of a plain field looks through a list it is given, once.
