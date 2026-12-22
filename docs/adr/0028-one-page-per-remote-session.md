# 0028. A remote session has one page, and a page is told when it is no longer the one

- **Date:** 2026-12-01
- **Status:** Accepted (amends [0016](0016-versioned-remote-protocol.md) and [0026](0026-what-a-remote-client-gets-wrong-is-discarded.md)); its last consequence — the case left open — is closed by [0032](0032-a-page-says-whether-it-is-new.md); the close code is `4004` since [0063](0063-one-wire-with-the-java-framework.md)

## Context

A session of the remote view channel is named by an id the page keeps in its `sessionStorage`. Nothing made that id one page's: a duplicated tab copies it, and two pages then talk to one session. The host served the last one to connect and ignored the other, whose socket stayed open — a page that showed no error and did nothing when clicked — and the two pages' request numbers got in each other's way.

The same review found, around it:

- a session could stay attached to a connection that had closed, and the clean-up then extended its life for good — an anonymous client could make as many as it liked;
- a message sent before any handshake made a session (and followed its address) before being refused;
- a request whose action changed nothing was never answered, so the page kept waiting for it;
- a session id could be made from any signed address: both were signed with the same key, with nothing telling one kind of signature from the other;
- what an answer that could not be sent carried — the host's key of the handshake, the views released — was lost.

## Decision

- **A connection another replaces is closed with code 4002** (reason `taken_over`; by the transport, `DispatcherHandler`). A bridge that gets it stops — nothing more is sent, no reconnection, no reload of its own — and tells the user through the browser's alert, with a text the application can replace (`takenOverMessage`); the alert's OK reloads the page, which takes the session back.
- **A page whose handshake is answered with a request id at or above its own counter numbers its next request after it**, so what it sends is not taken for a repeat.
- **A session attached to a closed connection is one with no connection** (`WebSocketConnection.isOpen`): it expires, and is released as idle, like any other.
- **Nothing is made before a handshake**: a message that is not one, on a connection that has not had one, is refused without creating a session (one that comes on a connection another replaced is not read at all).
- **A request with an event is answered the first time it comes**, even when nothing changed (`{"requestId": n}` and the address); a repeat is not run, and is answered only if something else is waiting to go.
- **What the host's key signs says what it is**: a session id signs `sid:` and its random part, an address signs `addr:` and its text (`RemoteAppSecurity`).
- **An answer that could not be sent takes nothing away from the next**: the handshake's key and version are cleared only once sent, and the released views go again.

The rules are in the conformance specification, with fixtures for both sides.

## Consequences

- Two pages cannot silently share a session: the older one says so.
- Session ids and signed addresses issued before this change stop validating: a page reloads once (4001), an old link opens the Home. Instances of different versions refuse each other's ids during a rolling deploy.
- A client of the protocol that ignores 4002 reconnects and takes the session back, and the two pages take turns.
- Hosts of the protocol in other languages that run the shared fixtures must answer event requests to pass them.
- One case is left as it was: a page that reconnects before any of its requests was answered is taken for a new page, and those requests run again. Telling the two apart needs a field in the handshake.
