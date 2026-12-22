# 0063. One wire with the Java framework

- **Date:** 2026-12-22
- **Status:** Accepted. Amends [0016](0016-versioned-remote-protocol.md) (the view instance's name, the version refusal), [0028](0028-one-page-per-remote-session.md), [0058](0058-each-tab-asks-for-its-own-session-id.md) and [0060](0060-a-session-that-could-not-be-made-closes-with-1011.md) (the code of a connection taken over), and [0056](0056-what-the-application-keeps-on-the-client.md) (the reserved keys, on the host)

## Context

The Kotlin and the Java framework are the same architecture on two platforms. They differ only where a platform forces it; anywhere else, both take the better of the two solutions. A comparison of their remote protocols, message by message, found that they had drifted apart in what goes on the wire and in what the host does with a client it cannot serve:

- **The view instance.** Kotlin wrote it as `"id"`, the first field of every scope, and Java as `"#"`. `"id"` is also a natural name for a field: a scope with a field `id` (the starter's task) could not be written without the two meeting. `#` is not a name a Kotlin or Java property takes unless written in backticks.
- **The close codes.** Kotlin closed a connection another one took the session from with `4002`. Java used `4002` for a client whose version it does not speak, `4004` for a connection taken over, and kept `4003` for a host that is full. A client of one could not speak to a host of the other.
- **The version refusal.** The Kotlin host answered `unsupported-protocol` and left the socket open. The Java host closes it. Kotlin's page stopped all the same, on the answer; an answer lost on the way left it waiting.
- **The client key.** When a handshake brought a `clientKey` the Kotlin host could not read, the host went on with the key of the connection before, and ciphered the client's storage with a key the client no longer had. The Java host refuses such a handshake and closes the socket with `4001`.
- **The message a session is made from.** That message, the first after the handshake, starts the session where its address says. It also carries the page's start event (`-1`). Java does not run the events of that message. Kotlin ran them, and the start event navigated a second time.
- **The reserved keys.** The browser clients keep their secure values under the prefix `sec.`, next to the plain ones. Both bridges refuse such a key in a plain scope. The Java host refuses it as well, in what the application writes and in what the client sends. The Kotlin host took it.
- **The address signature.** The Kotlin host compared the signature of an address the browser went back to with `!=`, although `RemoteAppSecurity.verify`, which compares in constant time, was already there.
- **The browser's history.** The Kotlin bridges set `location.href` for every address, which adds an entry each time. The first one, a redirect from the address the page was opened at, left that address behind for Back to revisit. The Java React bridge replaces the entry for the first address and for the answer to a Back, and adds one for every other address; Java's TeaVM bridge still sets `location.href`.

## Decision

**The wire is Java's where Java's is better, and Kotlin's where Kotlin's is.**

- A scope's view instance goes as **`"#"`**, a name no field of a scope takes. Protocol 2 has not been published, so the version stays 2.
- **The close codes are Java's:** `4001` for a session the host does not accept, `4002` for a client it does not speak to, `4004` for a connection another one took the session from, and `1011` for a session it could not make ([0060](0060-a-session-that-could-not-be-made-closes-with-1011.md)). `4003`, a host that is full, comes with the cap on sessions. The codes live in `RemoteProtocol`, which does not depend on the transport, and `WebSocketConnection` gains `close(code, reason)`.
- The host **closes the socket with `4002`** after `unsupported-protocol`: after a refused handshake, and after a message that came before any handshake. Each bridge also takes the close as the refusal, in case the answer was lost.
- A handshake whose `clientKey` the host cannot read (not Base64, not a P-256 key) is **not answered**. The host forgets the key of the connection before and closes the socket with **`4001`**, so the page takes a new session.
- **The message a session is made from runs no events.** The session goes where its address (`p.path`) says, and no further. The message is answered as a request carried out, so the client neither waits for it nor sends it again. Its events were aimed at the views of a session the host no longer has, and the instance ids of a new session need not name the same views.
- The plain scopes of `RemoteClientStorage` **refuse the `sec.` keys**. The application cannot write one, and one the client sends in a plain scope is left out. The secure scope may use the prefix.
- `safeGo` checks the signature with **`RemoteAppSecurity.verify`**, in constant time.
- **Both bridges keep the history as Java's React bridge does.** The page's first address, and the answer to a Back or Forward, take the place of the browser's entry (`replaceState`). Any other address is a new entry (`pushState`). Two steps are Kotlin's own, and go to Java as well:
  - An address equal to the one the page is at adds no entry. The Kotlin host gives the address again after a reconnection, and an address published again with no change would otherwise add a duplicate entry.
  - While a Back or Forward waits for its answer, an address from before that answer changes nothing: the browser is at the entry the user went to. A Back while the socket is down is answered after the reconnection, and the answer to the handshake, which brings the address the host had, would otherwise take the place of that entry and cut off the one after it. The bridge keeps the id of the Back's request, and the address of an answer to it or to a later request takes the place of the entry.

Two new client fixtures run in both bridges: `client/14-history.json` and `client/15-back-across-a-drop.json`. They use two new steps, `expectAddress` (the hash, and how many entries the history gained) and `back`.

## Consequences

- A Kotlin client and a Java host, or a Java client and a Kotlin host, agree on what a scope is and on what each close code means.
- A client of the old wire, which reads `"id"` and takes `4002` for a session taken over, does not work with this host. Protocol 2 had not been published, so no such client exists outside this repository.
- A page that is refused stops on the close, even when the answer that said why was lost.
- A Back goes to the page the user was on, not to the address the page was opened at.
- A session's first message no longer navigates twice. An application that counted on its start event running after the session was made, to repeat the navigation, no longer gets that second navigation.
- A request the page sent while its socket was down, to a session the host has since lost (it restarted, or the page reached another instance), is answered as carried out and not run: the session made from it goes where the page is, and the user does it again. The Java host does the same.
- `WebSocketConnection.close` has no default: a transport says how it closes, so a refusal never leaves a page waiting on a socket that stays open.
- A key `sec.` may still be removed through a plain scope (the plain and the secure view of the persistent storage share their values), as in Java.
