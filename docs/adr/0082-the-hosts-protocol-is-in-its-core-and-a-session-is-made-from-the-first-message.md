# 0082. The host's protocol is in its core, and a session is made from the first message

- **Date:** 2026-12-22
- **Status:** Accepted. Amends [0056](0056-what-the-application-keeps-on-the-client.md) (where the session is made) and [0060](0060-a-session-that-could-not-be-made-closes-with-1011.md) (who closes with `1011`). Follows the Java framework's `RemoteDispatcher`.

## Context

The protocol between the sockets and the sessions lived in the Javalin module (`DispatcherHandler`, in `framework-cube-remote-backend-javalin`): the session id's check, the handshake's refusals, the close codes, the take-over of a session by a new socket and the wait for a client whose socket closed. Another web server would have had to write it all again, and the host fixtures could not run through it: they called the session directly. To hand a message to a session that had just been let go of, `DispatcherHandler` tried again in a loop with `Thread.sleep(2)`, for up to two seconds.

The session was also made at the handshake, before the message that brings what the client keeps (`storage`). Its first navigation already waited for that message (ADR 0056), but a host at its most sessions (`maxSessions`) refused the socket before answering the handshake, and a session whose application could not be made closed the socket before the handshake's answer.

The Java framework had already moved both: its `RemoteDispatcher`, in the core, takes each socket, message and close from any web server, agrees each connection's key, and makes the session from the first message after the handshake. Nothing of the platform keeps the two apart.

## Decision

**The protocol is in the core (`RemoteDispatcher`), and a session is made from the first message after the handshake, as in Java.**

- **The dispatcher.** `RemoteDispatcher(registry)`, in `framework-cube-remote-backend`, takes `connected(appId, connection)`, `received(appId, connection, text)` and `closed(appId, connection)`. It keeps one endpoint per session id: the connection that is the session's, the key it agreed, its handshake, and whether the first message after it is still to come. It:
  - checks the session id's signature, and closes a socket of an id the host did not make with `4001`;
  - closes with `4004` a connection another one takes the session from;
  - refuses a handshake of another version, and any message before an accepted handshake, with `unsupported-protocol` and `4002`;
  - closes with `4001` a handshake whose key it cannot read, and forgets the key of the connection before;
  - discards, with a line in the log, a message that is no message of the protocol;
  - leaves a session that does not outlive its socket `GRACE_AFTER_DROP` when that socket closes, as before.
- **Javalin only adapts.** `DispatcherController` hands the route's callbacks to the dispatcher, with one `JavalinWebSocketConnection` per socket. It also pings each socket and logs a socket's error. `DispatcherHandler` is gone.
- **The key.** The dispatcher agrees each connection's key (`RemoteDataSecurity.agree`). A session the host has takes it in its handshake (`RemoteApplicationSupport.acceptHandshake`), which answers with the host's key, version, address and every view, as before.
- **A session is made from the first message after the handshake.** The handshake of a session the host does not have is answered with the host's key and version alone. The next message makes the session (`registry.getOrCreate`), with the handshake's address and the connection's key (`RemoteApplicationSupport.begin`), and is then read like any other. That message brings what the client keeps; the Store reads its kept sign-in there. A session made from a later message leaves what the client keeps for its next handshake, as in Java.
- **A full host and a session that cannot be made answer after the handshake.** `4003` and `1011` now come from the message that would make the session, after the handshake's answer.
- **No wait in a loop.** A session let go of while a connection came (`claimIfIdle`) leaves the registry, and is made anew at once; let go of twice in a row, the connection closes with `1011` and the page connects again.
- **One step with a takeover.** The handshake's attach to a session, and the attach of a session made from the first message, run under the endpoint's lock with the check that the connection is still the session's, as in Java: a handshake or a first message of a connection a newer one replaced never attaches it. A key the host cannot read forgets the session's key only if no newer connection took it over.
- **The fixtures run through the dispatcher.** `HostConformanceTest` runs each host fixture through `RemoteDispatcher` on a connection the test holds, as Java's does. A step may say `expectClosed: <code>`. `host/08-invalid-client-key.json` is new, the same file and number as Java's; the active views' fixtures, which only this repository has, move to 09 and 10. `client/17-capacity-exceeded.json` has the handshake answered before the `4003`.
- **The fixtures here are the canonical ones.** The TypeScript bridge's package carries them, under `conformance/`, copied at its `prepack`. The Java framework is to check its copy against the published package (report 8.39); today it reads a copy of its own.

## Consequences

- Another web server needs only a route that calls the dispatcher.
- A client sees the handshake's answer before a `4003` or a `1011`; both bridges already reconnect on them.
- A connection is told apart from another by identity: a route must hand over the same `WebSocketConnection` for each callback of one socket. Java compares an `id()`. A route must also say when its socket is closed (`isOpen`, `true` by default): a session attached to a closed socket is let go of by the cleanup only when that says so.
- What is not the same as in Java: a session that does not outlive its socket waits `GRACE_AFTER_DROP` for its client when the socket closes (ADR 0070); Java releases at that close a session with no user signed in (or every session, with its registry's immediate release).
- `RemoteApplicationSupport.sendResponse` still reads a handshake by itself, for the tests that drive a session without a socket.
