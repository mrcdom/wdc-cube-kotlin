# 0032. A page says whether it is new

- **Date:** 2026-12-01
- **Status:** Accepted (amends [0016](0016-versioned-remote-protocol.md) and [0028](0028-one-page-per-remote-session.md))

## Context

The handshake of the remote view channel carries the last request the page saw answered, `-1` when none. The host took `-1` for "a new page" and started counting its requests from the start — which is right for a page just loaded, whose counter restarts while the session may remember the requests of the page before.

But `-1` also meant "nothing answered yet": a page whose first requests ran, and whose socket dropped before any answer reached it, reconnected with `-1`. The host counted from the start and ran those requests again ([0028](0028-one-page-per-remote-session.md) left this case open: telling the two apart needs something in the handshake).

## Decision

**The handshake has an optional boolean, `newPage`. The protocol version stays 1.**

- **A client** sends `true` in every handshake until the host answers one of this page's handshakes, and `false` ever after (`RequestChannel.pageAnswered` in the Kotlin bridge, `FlushRequestContext.pageAnswered` in the TypeScript one). Repeating `true` is safe: a page sends requests only once a handshake of its own was answered.
- **The host** (`RemoteApplicationSupport.isNewPage`): with `true`, the count of requests run starts over; with `false` it never does, and the handshake is answered with the higher of the last request run and the handshake's own id — so with the last request run when the handshake carries `-1` — the page then drops those requests from its queue instead of sending them again; without the field, the rule of before holds (`-1` is a new page).
- A `newPage` that is not a boolean makes the message one out of the protocol's shape ([0026](0026-what-a-remote-client-gets-wrong-is-discarded.md)): discarded, with a warning.

No version was added because each side works with an older other side: a host that does not know the field ignores it, and a client that does not send it is served as before. Only a client and a host that both know it gain the fix. A new version would have made every host and client handle two.

## Consequences

- A request the host ran is not run again because its answer was lost before the page saw any.
- A session the host no longer has — expired, or of a user not signed in, released when its connection closed — is made anew, and the page's queued requests run there, once, as before.
- A client of the protocol written elsewhere should send the field; until it does, it keeps the case this record closes. The shared fixtures `host/06-new-page` and `client/09-drop-before-any-answer` say what is expected, and `client/01` and `client/07` now expect the field in the handshake.
