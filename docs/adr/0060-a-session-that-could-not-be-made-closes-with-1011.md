# 0060. A session that could not be made closes with 1011

- **Date:** 2026-12-22
- **Status:** Accepted. Amends [0056](0056-what-the-application-keeps-on-the-client.md) (what the host does with a session whose first navigation fails); follows the Java framework, whose host closes such a socket with `1011 session_not_made`. The taken-over code it names, `4002`, is `4004` since [0063](0063-one-wire-with-the-java-framework.md). Since [0082](0082-the-hosts-protocol-is-in-its-core-and-a-session-is-made-from-the-first-message.md) the `1011` is sent by the core's `RemoteDispatcher` (`RemoteProtocol.CLOSE_SESSION_NOT_MADE`), and `DispatcherHandler` is gone.

## Context

A remote session is made at its handshake, and its first navigation runs with the next message, which brings what the client keeps ([0056](0056-what-the-application-keeps-on-the-client.md)). When that navigation fails, the host releases the session. It then closed the socket with `4001`, the code of a session id it does not accept. The bridge forgot its id and reloaded the page, which asked for a new id and made a new session. The guard against reloading forever did not hold here: it stops a page refused again before a handshake was answered, and the host answers the handshake before the first navigation fails, which clears it (`sessionAccepted`). A session that kept failing to start reloaded the page again and again, with no wait between.

Two other ways a session could fail to be made closed nothing. A first navigation that failed from an `IOException` of the server's own (a database down: jOOQ, then the driver, then `ConnectException`) passed for a client that dropped under the answer: the session was released without a word, and the page's next keep-alive, with no session behind it, was refused as an outdated client's. And an application that could not even be built (its factory threw) left the handshake unanswered, and the page waiting.

The Java framework closes such a socket with `1011 session_not_made`, and its client connects again with its backoff.

## Decision

**The host closes the socket of a session it could not make with `1011`** (`session_not_made`, `DispatcherHandler.CLOSE_SESSION_NOT_MADE`), and logs it: when its first navigation fails (the session is released, as before), whatever the failure came from (the test that a failure is the client's drop comes after), and when its application cannot be made (`RemoteApplicationRegistry.getOrCreate` throws). `4001` stays for a session id the host does not accept.

**The client treats `1011` as a drop.** Both bridges already connected again on any close other than `4001` and `4002`: they keep the session id, do not reload, and the next handshake makes the session, with what the page keeps and the address it is at. Nothing in their close handling changes.

**The reconnection count starts again only when the host answers past the handshake.** Before, any message reset it, the answer to the handshake included, and so did the reconnection check finding the socket open. A session the host keeps failing to make answers the handshake and then closes: the count went back to zero each time, and the client tried again every 2 s. Now the answer to a handshake (it carries `serverKey`) does not reset the count, and a socket that is open only stops the countdown and hides the attempt (`ReconnectController.pause`), keeping the count. The wait grows as after any failed attempt (`min(2 s × n, 2 min)`).

## Consequences

- A page whose session cannot be made keeps trying, less and less often, and comes back on its own once the server can make it, without a reload and without blaming its version.
- The user sees the reconnection state on the browser's scope (`error`, with the attempt and the wait) meanwhile, as after a drop.
- A session that cannot be made because of the application itself (a bug in its first navigation) is tried for as long as the page stays open, up to every 2 minutes, with an error in the server's log each time.
- A client of another implementation must treat `1011` as a drop and reset its count only past the handshake; the bridges of this version do.
- Tests: `DispatcherControllerTest` — a session that fails to start closes with `1011`, and a new connection with the same id makes it; one that fails from a `ConnectException` closes with `1011` too (the test fails without the order of the checks); one whose application cannot be made closes with `1011`, and the next handshake makes it. The client fixture `conformance/client/12-session-not-made.json`, run by both bridges (no reload, a reconnection with the same id, and a second failure is the second attempt). The fixture fails in both bridges when the handshake's answer resets the count. It does not cover the reconnection check (`pause` instead of `reset` while the socket is open): with real timers, the socket usually closes before the check's next tick.

## Differences from the Java framework

- The Java client does not reset its count on the answer to the handshake (it handles that answer apart), but its reconnection check resets it when it finds the socket open. A check that ticks between the socket opening and the `1011` starts the count again. Reported to the Java framework (8.22).

## Rejected

- **Keep `4001` and reload.** A reload for every failure of the server, with no wait between.
