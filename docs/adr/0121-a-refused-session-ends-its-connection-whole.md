# 0121. A refused session ends its connection whole

- **Date:** 2026-12-24
- **Status:** Accepted

## Context

A review of 2026-12-24 found, in the remote bridges:

- When the host closes a connection with 4001 (it does not know the session) and the page is not out of date, the bridge reloads the page instead of reconnecting. The TypeScript bridge and the Kotlin/JS one ended that connection by hand, and left four things of it behind: the flag that the first message after the handshake is still due (`firstMessageDue`), the ids of the user's requests waiting for an answer (`userRequestIds`), the flag that a step's address was shown (`stepAddressShown`), and the activity indicator. Every other way a connection ends clears them. Where the reload does not happen (a test, the conformance runner, a page whose reload is stubbed), the next connection started with them.
- In the TypeScript bridge, `ScopeCoordinator.outdated` was a public field any code could set, though only `stop` should; the Kotlin/JS bridge already had a private setter.
- No test showed that, with no IndexedDB (a private mode), the encrypted storage keeps its values in memory and writes nothing to the Web Storage.

## Decision

- **A 4001 ends the connection as any other end does**, but without reconnecting: the socket, the handshake, first-message and step-address flags, the user's requests waiting and the activity indicator, the keep-alive checks; what is held is still drawn. In both bridges.
- **`outdated` can only be read** in the TypeScript bridge (a getter over a private flag), as in the Kotlin/JS one.
- **A test covers the encrypted storage without IndexedDB.**

## Consequences

- A page whose session is refused and that does not reload starts its next connection clean.
- TypeScript code that set `outdated` no longer compiles; `stop(reason)` is the way to stop a page.
- `encryptedLocalStorage.test.ts` gains the case with no IndexedDB.
