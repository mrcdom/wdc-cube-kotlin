# 0070. The live views after a reconnection, and a limit to the sessions

- **Date:** 2026-12-22
- **Status:** Accepted; the client's own collection it mentions was removed by [ADR 0089](0089-the-host-says-which-views-exist.md). Since [0082](0082-the-hosts-protocol-is-in-its-core-and-a-session-is-made-from-the-first-message.md) the host fixtures it names are `host/09-active-views.json` and `host/10-active-views-of-a-session-made-anew.json`, and the `4003` comes after the handshake's answer, from the message that would make the session.

## Context

Two things the Java framework had and Kotlin did not, both about the remote view, and one that neither had.

**Views released while the socket was down.** The host tells the client which views it let go of (`releasedViews`), once, in the next message it writes. When that message goes to a socket that is going away, the write may fail without a word, or succeed and never arrive. The host has already forgotten those views, and the client keeps them. Kotlin's client collects a view it no longer shows after a few seconds unless something holds it. A view still on screen, or held by a scope the host will not send again, stays for good, and so does its binding.

Java sends `activeViews` (every view the host has) in the first answer after a reconnection (`resetForReconnect`), and also in the answers to the keep-alive: on the first one of each session (its clock starts at zero) and then every five minutes.

**Sessions without end.** Each session of the remote view is an application in the host's memory. Java has a limit (`maxInstances`): at it, the request for an id answers `503 {"error":"capacity_exceeded"}` and a socket that would make a session is closed with `4003`. [ADR 0063](0063-one-wire-with-the-java-framework.md) took Java's close codes and kept `4003` for a full host, but Kotlin had no limit to send it.

## Decision

- **The live views, once, after a reconnection.** A handshake on a session that had started, or from a page that is not new, marks `activeViews` due. The first answer written after it lists every view the host has, after `scopes` and `releasedViews`. If that answer cannot be sent, a later one carries the list: the next flush, when views wait to go again, or else the answer to the client's next message (its keep-alive comes within 15 s).
  - The list replaces the releases still pending, so the handshake clears them.
  - A page that says it is not new (`newPage: false`) gets the list even when the host makes its session anew under the same id: the host let the old session go (a drop, an expiry, a restart), and the page still holds its views and never heard of their release. The list goes in the answer that starts the re-made session, after its scopes, and not in the answer to the handshake: view ids repeat across sessions, so a list made before the start would name only the browser's view and the page would mark as released views the new session is about to send again. The clients also clear a view's released mark when the host sends that view again (`ViewGarbageCollector.sent`). Java lists the views within the first keep-alive of the new session, which comes later and repeats every five minutes.
  - A new page holds no view, and gets no list.
  - The client drops every view it has, in its map or among those waiting to be collected, that the list leaves out, except the browser's own. Each one goes at once, or when it leaves the screen, exactly as if `releasedViews` had named it.
  - Both bridges do this (`ViewGarbageCollector.active`). Fixtures `host/08-active-views.json`, `host/09-active-views-of-a-session-made-anew.json`, `client/16-active-views.json` and `client/18-active-views-of-a-session-made-anew.json` check it; `client/17-capacity-exceeded.json` checks the `4003` close.
- **Not every five minutes.** A list only helps when the host may have lost releases, and that happens only on a socket that went away. In between, `releasedViews` already says everything, and the client's own collection handles views it stopped showing.
- **A limit to the sessions.**
  - `RemoteApplicationRegistry` takes `maxSessions` (`UNLIMITED`, `-1`, or any number below 1, for no limit; a second constructor keeps the old form, with no limit) and tells whether it `isFull`.
  - At the limit, `getOrCreate` refuses to make a session (`CapacityExceededException`). A session it already has is returned as before.
  - The transport closes that socket with `4003` (`RemoteProtocol.CLOSE_CAPACITY_EXCEEDED`, `capacity_exceeded`), without answering its handshake.
  - `SessionInitController` answers `503 {"error":"capacity_exceeded"}`. It now takes the registry rather than its key.
  - The Store reads `server.maxSessions` (Java's key) from the work directory's configuration.
- **The limit holds when sessions are asked for at once.** With a limit, sessions are made one at a time: the check and the creation run under one lock, so two pages cannot both find the last place. Java checks and then creates, so several at once can pass the limit. Without a limit nothing is locked, as before. With one, making a session is serialized: cheap, since it makes the application and does not navigate.
- **A session keeps its place a moment after its socket closes.** A session that does not outlive its connection (the Store's without a signed-in user) was released as soon as its socket closed. On a full host, a network that dropped for a moment cost the page its place: another page took it, and the page's reconnection got `4003` and waited up to 2 min. Now the close cuts its life to `RemoteApplicationSupport.GRACE_AFTER_DROP` (30 s, `shortenLife`), and the registry's cleanup, which runs every 30 s, releases it once past that, only if no socket holds it (as it already did for an expired session). A client that comes back in time finds its session, and its life is whole again. A session that signs a user in during the grace also gets its whole life back (`waitsAfterDrop`): the cleanup keeps it once it outlives its connection. This is for every host, with a limit or without: a page also keeps its screen across a short drop. Java releases such a session at once too (`isImmediateRelease`).
- **A full host is the client's ordinary drop.** Neither bridge treats `4003` apart: the bridge connects again with the same id, waiting longer after each attempt (`min(2 s × n, 2 min)`), and shows the attempt on the browser's scope. A `503` to the request for an id is asked again from 1 s, doubling up to 30 s, with a warning in the console, as it already was. Fixture `client/17-capacity-exceeded.json` checks it.

## Consequences

- A client that reconnects drops the views the host no longer has, even when it never heard of their release. The host sends one list per reconnection, never otherwise.
- An instance holds at most the sessions it is told to. The pages past the limit wait and try again, and they get in when a session is released (its client went away more than 30 s before, or it expired).
- A page without a signed-in user that leaves holds its session, and its place, up to a minute more: 30 s of grace and up to 30 s until the cleanup runs.
- A page without a signed-in user that reloads within the grace keeps its session: the new page finds it under the same id, and the start answer draws it from scratch.
- The `store_remote_sessions` gauge counts the sessions in their grace too.
- `SessionInitController.configure` takes a `RemoteApplicationRegistry`; `RemoteApplicationRegistry` has a new constructor parameter. Both are part of 0.6.0, which has not been released.
- The client conformance tests now let go of each fixture's client at its end. A client still waiting to reconnect (after a few failed attempts it waits a while) opened a socket that the next fixture took for its own, and `client/16` failed because of it.
- The limit is no defense against a client that opens sessions on purpose: the request for an id and the socket need no sign-in, so one that holds many fills the host for everyone, as in Java. It bounds memory, not abuse.
- For Java: drop the five-minute `activeViews` and its first keep-alive, send the list once after a reconnection or to a page that is not new, in the answer that starts its session, clear a resent view's released mark in the clients, keep a session that does not outlive its connection a moment after its socket closes, and make the check and the creation of a session one step (relato 8.31).
