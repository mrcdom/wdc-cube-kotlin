# 0087. The handshake carries no `ping`

- **Date:** 2026-12-23
- **Status:** Accepted; amended by [0092](0092-only-the-presenters-code-waits-for-the-turn-when-the-host-writes.md): only the derived fields wait for the turn of the actions, and the answers and the flush write at once. Note (2026-12-23): Java's React bridge now also asks for a numeric `requestId` in the first message, and has `client/21`

## Context

Both Kotlin clients (the TypeScript bridge and the Kotlin/JS bridge) sent `"ping": true` in the handshake, and the host echoed it back in the answer. The clients used the echo for one thing: to recognize the answer to the handshake. That answer says the last request the host ran, and the client drops its queue up to there and sends the rest again.

Nothing else needed the field.

- The host always answers a handshake, because the answer carries its key (`serverKey`). A `ping` did not change that.
- The keep-alive is a request that brings an event (the browser view's event 2), and the host answers every request that brings an event, the first time it comes. The keep-alive needs no `ping` either.

The host tests used `{"requestId": n, "ping": true}` as "a message the host always answers", even under an id already run. The conformance fixtures had the field in every handshake. `host/01-handshake.json` used a bare `ping` as its keep-alive, and `host/05-what-a-client-gets-wrong.json` checked that a `ping` that is no boolean is discarded.

The 8.39 report told the Java framework that Kotlin had no `ping`. That was wrong. Java removed it from its host (its ADR 0066) and from all five of its clients (its ADR 0067), and then asked Kotlin to do the same. With the field gone from both sides, `host/01` and `host/05` were the only fixtures that still differed between the two copies.

Java changed two more things in the same step.

- **A message with no form data (the keep-alive) does not wait for the turn of the actions.** In Kotlin, every message synced its form data inside `app.runAction`, even when it had none. So a keep-alive that arrived during a slow action outside a request (a load's answer, a sign-out navigation the mesh starts) waited for that action to finish before its event ran. (The dispatcher already extends the session's life for every message before it is read; what waited was the keep-alive's own event.)
- **A client checks that the first message on a socket is an answer to its hello.** Java's React bridge (`handleHandshakeAnswer`) refuses a first message without a `serverKey` or with another `protocol`, and closes the socket.

## Decision

**The `ping` field leaves the protocol.** The 30 fixtures Java has are now its copy, byte for byte; `client/21` (below) is new here, for Java to copy. Apart from the `ping` field and the formatting of `client/05-plain-http.json`, the two copies were already the same.

- **The clients.** The hello carries no `ping`. The first message on a socket is the answer to its handshake, because the host sends nothing on a socket before answering it. Each bridge takes that first message as the answer.
- **The host.** It neither checks nor echoes the field. `RemoteProtocol.malformed` no longer looks at it, and `respond` no longer answers a message only because it carries one. A `ping` is one more unknown field, which the host ignores.
- **A message with no form data does not wait for the turn of the actions.** The host takes a message's form data inside `app.runAction` only when one of its values is a map for a view the session has. This is the same test the Java host makes. Without form data, the keep-alive's event (bound with `bindUnguarded`, ADR 0073) runs as it comes.
- **The answer is written in the turn of the actions.** Building an answer computes the presenters' derived fields (`commitComputedState`) and takes the dirty views. Done while an action outside a request is still making its screen, it would ship a screen halfway, or one a rollback then undoes. So `sendResponse` builds and sends the answer inside `app.runAction`, and so does the answer to a handshake on a started session (`acceptHandshake`). The registry's flush, which writes a screen outside any message with its derived fields, does it in the turn too: it tries the turn without waiting (`CubeApplication.tryRunAction`), and while an action holds it, the flush waits for the next one, as it already did during a navigation (`FlushTest.aChangeMadeByAnActionNoMessageStarted_goesOutOnceTheActionEnds`). The progress of a message's own events is written without the derived fields, as before (ADR 0074). This is what the Java host gets from its lock: its `commitComputedState`, on the answers and on the flush, takes the lock that its actions hold. The keep-alive's event does not wait. Only its answer does.
- **The handshake's answer waits out of the dispatcher's lock.** The dispatcher attaches the connection inside its endpoint's lock, so a takeover coming at the same time waits for the attach. The answer, which may now wait for an action, goes out after that lock is let go of (`RemoteApplicationSupport.HandshakeAnswer`); the session's message lock stays held in between, so nothing else reaches the socket before the answer. A takeover or a close of the same session does not wait for the action (`DispatcherHandshakeTest`).
- **A client refuses a first message that answers no hello**, as Java's React bridge does, and a little stricter: it also asks for a numeric `requestId`, which Java's bridge reads with a fallback. A first message without a string `serverKey`, with another `protocol` or without a numeric `requestId` makes the client close the socket without sending anything on it. Then it connects again, as after any failed attempt. The fixture `client/21-a-first-message-that-answers-no-handshake.json` checks this. The host's refusal of the version (`unsupported-protocol`) is read before this check, as before.
- **The tests.** Where a test needs a message the host answers, it sends a keep-alive (`"event": ["7b32e816a191:0:2"]`). It uses a request id not yet run, unless the answer owes something anyway (a key, the live views). A request already run is not answered again, and a `ping` used to get around that rule.

## Consequences

- The two frameworks speak the same protocol, field for field, and the conformance fixtures are the same files on both sides (Java copies `client/21` from here).
- The protocol version stays at 2. Version 2 has not been released, so no client that is out speaks it.
- A client that still sends `ping` is not refused. The host ignores the field, as it ignores any field it does not know (`RemoteProtocolTest.aPing_isOneMoreFieldTheHostDoesNotKnow_andTheMessageRunsAsAny`). Neither client of this repository sends it.
- The keep-alive's event runs even while a slow action outside a request goes on. Its answer goes out when the action ends (`RemoteProtocolTest.aKeepAlive_duringAnActionOutsideARequest_isAnsweredOnlyWhenTheActionEnds`). The host still runs one message at a time (`messageLock`), so a keep-alive also waits behind a message in progress, as in Java.
- A reconnection's handshake answer also waits for an action outside a request, and so does a screen the registry flushes outside a message. Neither holds the dispatcher's lock meanwhile.
- While a message waits for the turn to write its answer, it holds `messageLock`. A progress flush meanwhile finds the lock taken and leaves the change to the next message, as it already did while a message with form data waited for its turn.
- For Java: the stricter `requestId` check of the first message, and `client/21`. Java's flush already writes in the turn.

## Status notes on earlier decisions

- ADR 0026: a `ping` that is no boolean is no longer a malformed message.
- ADR 0073: Java's keep-alive is no longer a protocol `ping`.
- ADR 0083: the conformance README no longer says that `ping` goes in the handshake.
