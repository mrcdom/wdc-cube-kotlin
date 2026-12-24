# 0123. One handshake path, the one a socket takes

- **Date:** 2026-12-24
- **Status:** Accepted

## Context

A review of 2026-12-24 found two handshakes in the remote host. `RemoteDispatcher`, which every socket goes through, checks the version, agrees the key, and makes the session on the first message after the handshake. `RemoteApplicationSupport` had one of its own as well, in the clientKey branches of `receive` and `dispatch` (with `acceptProtocol`, `InvalidClientKey` and a session-level `refuse`). Only the host's tests used it, so they proved a path production never takes, and the two could drift apart without any test noticing.

## Decision

- **The handshake is `RemoteDispatcher`'s alone.** The session takes only the messages after it: `receive(connection, request)` and `sendResponse(request)` refuse a handshake (`IllegalArgumentException`), and `sendResponse` on a session for which the dispatcher has never accepted a handshake fails (`IllegalStateException`) instead of answering `unsupported-protocol`. `receive` gives no answer to a connection that is not the one attached, and reads nothing from it; it returns `false` only when the session was let go of, the caller's sign to make the session anew.
- **The session's own handshake is removed:** the clientKey branches of `receive` and `dispatch`, `acceptProtocol`, `InvalidClientKey` and the session-level `refuse`, along with the internal `RemoteDataSecurity.forget`, which lost its only caller. The public members of the released 0.5.0 stay: `RemoteDataSecurity.handshake(clientKey)` (now the dispatcher's own two steps), `receive`, `sendResponse`, `wsSession`, `attach` and `detach`.
- **The host's tests handshake as a socket does**, through `RemoteDispatcher` on an in-process connection (`TestClient`, `TestConnection` in the module's tests), and so does the Store host's `HostileClientTest`.

## Consequences

- One path is tested, and it is the one production takes. The tests now also check the `4002`, `4004` and `1011` closes, a replaced connection's late handshake being ignored, and the session refusing a handshake.
- A transport that handed a handshake to `receive` or `sendResponse` must hand it to `RemoteDispatcher`. The ABI is unchanged.
- A request id the dispatcher discards as malformed (`0.5`, `1e20`) no longer reaches the session in a test.
