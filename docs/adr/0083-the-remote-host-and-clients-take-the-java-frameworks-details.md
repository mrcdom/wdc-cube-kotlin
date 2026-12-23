# 0083. The remote host and clients take the Java framework's details

- **Date:** 2026-12-22
- **Status:** Accepted. Amends [0011](0011-remote-channel-security.md) (how the host signs) and [0022](0022-remote-alerts-in-the-users-language.md) (what the unexpected error's alert carries). Amended by [0087](0087-the-handshake-carries-no-ping.md): the handshake carries no `ping`. Amended by [0091](0091-the-client-address-comes-from-a-trusted-proxy.md): `X-Real-IP` is believed only from a trusted proxy. Amended by [0097](0097-the-typescript-bridges-names-are-javas-and-kotlins-best.md): the TypeScript bridge stops by `stop(reason)`, once.

## Context

After the host's protocol moved into its core ([ADR 0082](0082-the-hosts-protocol-is-in-its-core-and-a-session-is-made-from-the-first-message.md)), the final comparison with the Java framework still found smaller differences in the remote view. None of them comes from the platform, and in each one the Java side was the better choice or the Kotlin side had a defect:

- **Signatures.** Kotlin signed a session id and an address with the whole HMAC-SHA256 (32 bytes) of a prefix and the text (`sid:`, `addr:`). Java signs `<purpose>\n<text>` (`session-id`, `address`) and keeps 16 bytes. The two hosts' signatures differed, and Kotlin's addresses were longer for no gain: 128 bits is far beyond what can be guessed online.
- **The unexpected error's alert.** Kotlin's `RemoteBrowserPresenter.alertUnexpectedError(message)` sent the client *what failed*, a server text in English ("Buying a product"), and the client showed it as it came. Java sends only the cause's message, as the alert's one argument, and the client words the alert in its user's language. What failed stays in the log.
- **Routes under a context.** Java's socket and its session-id route also answer under each client's context (`/<ctx>/dispatcher/{id}`, `/<ctx>/api/session/init`), for a proxy that forwards only a client's context. Kotlin answered only at the root.
- **The client's address.** Java's connection knows the client's address (`X-Real-IP`, which the proxy in front overwrites, never the first item of `X-Forwarded-For`, which the client chooses; else the socket's), and its session exposes it. Kotlin's did not.
- **The TypeScript client** (and the Kotlin one, which did the same):
  - it reloaded on a `4001` from any socket, including one it had already let go of;
  - it also checked its connection on every window `focus`, which is no sign the page was away;
  - it read each message with an unguarded `JSON.parse`, so a message that was no JSON object broke the socket's handler;
  - it redrew the browser view on every `reset` and `pause` of the reconnection, attempt shown or not, left an `error: undefined` behind, and kept the countdown's `delay` on a `pause`;
  - its session scope hid the bridge's own keys (the session id, the reload guard) from `all()` and from the host's changes, but let the application write and remove them with `set` and `remove`.
- **The client conformance** ran only with the page's own channel cryptography. Java runs each fixture with both Web Crypto and the pure JavaScript one ([ADR 0075](0075-a-page-on-plain-http-ciphers-with-pure-javascript.md)), and has unit tests of its TypeScript bridge that ours lacked.
- **The conformance README** said a keep-alive carries `ping`. No client sends it there: the keep-alive is a request (the browser's event `2`), and every request is answered. It also did not say that alert `-1` is made by either side.

## Decision

**The remote host and both clients take the Java framework's choices on each point.**

- **Signatures as Java's.** `RemoteAppSecurity` signs HMAC-SHA256 of `<purpose>\n<text>`, with the purposes `session-id` and `address`, keeps its first 16 bytes and writes them in Base62. A session id is still `<random>.<signature>` with exactly one dot. The method names (`sign`/`verify`, Java's `signAddress`/`verifyAddress`) go to the names pass, with the rest of the API.
- **The unexpected error carries the cause.** `RemoteBrowserPresenter.alertUnexpectedError(logger, message, cause)` logs what failed with the stack trace, and raises alert `-1` (`ALERT_UNEXPECTED_ERROR`) with the cause's message as its one argument, or with none. The client words it: `error.unexpectedWithCause` with the cause, else `error.unexpected`. A bridge that stops still raises `-1` with its own whole text. The views tell the two apart by whether the bridge stopped: `bridge.isStopped()` in TypeScript (new, as Java's), `RemoteBridge.outdated` in Kotlin. The WDC Store does not use this alert for its own errors; they go to the root's toast ([ADR 0041](0041-an-unexpected-error-is-a-counted-toast.md)).
- **Routes under each context.** `DispatcherController.configure(config, registry, vararg contextPaths)` and `SessionInitController.configure(config, registry, vararg contextPaths)` register the root route and one under each context. The Store passes its Kotlin client's context, `remote-kotlin`, registers the session-id route before the routes of its deployed contexts' files (which would take `/remote-kotlin/api/session/init` first), and lets both routes past its landing-page redirect.
- **The client's address.** `WebSocketConnection.clientIp` (default `null`). `JavalinWebSocketConnection` reads it once, as the socket opens: `X-Real-IP`, else the socket's address. `RemoteApplicationSupport.clientIp` is the attached connection's, or `127.0.0.1` with none, as in Java. The Store's nginx sets `X-Real-IP` to the address that connected to it, and also routes and keeps out of its log a socket under a context. As in Java, an action run in the same process is still given no address (`ApiContext.clientAddress` is `null`).
- **The clients.** Both bridges:
  - reload on a `4001` only when it comes from the current socket;
  - check their connection only when the page is shown again (`visibilitychange`), not on `focus`;
  - discard a message that is none of the protocol's, as the host discards one: text that is no JSON, with a warning in the console, and JSON that is no object;
  - take the attempt off the browser view on a `reset` or a `pause` by removing `error`, and draw the view again only when an attempt was shown; a `pause` also zeroes the countdown;
  - refuse, with a warning, an application's `set` or `remove` of the bridge's own keys in the session scope, as the host's changes already were.
- **Conformance with both cryptographies.** The TypeScript `ScopeCoordinator` takes the channel's cryptography as an option (`new ScopeCoordinator(namespace, { channelCrypto })`, Java's shape). Its default is still Web Crypto where the page has it, else the pure JavaScript one. The client conformance runs every fixture with `NobleChannelCrypto`, and each fixture of a page with Web Crypto also with `WebChannelCrypto`, as Java does; a fixture of a page without it (`noWebCrypto`) has only the pure JavaScript one.
- **The Java framework's unit tests of its TypeScript bridge, ported.** `reconnectController`, `dataSecurity`, `encryptedLocalStorage` (with `fake-indexeddb`, pinned as Java pins it) and `bridgeSession`, with a fake host (`test/remoteHost.ts`). They are adapted to this bridge's names. Where a case's subject differs by design, the case checks this bridge's equivalent, and says so: the page that stops checks that the history is never listened to, since `history` 5 adds its `popstate` listener when it is made. Java's case of two tabs that start at once is left out, because the conformance test already has it.
- **The conformance README** says that `ping` goes in the handshake, and that alert `-1` has two makers.

## Consequences

- A host on this version does not accept the session ids and addresses that a host on the previous one signed. On the first deployment, a page open across it gets a `4001` and reloads once. Instances of the two versions behind one address would refuse each other's ids, and a page sent from one to the other twice stops as out of date: the instances are deployed together. An address saved with an old `sign=` is not followed, and the client is corrected to the current address, as for any wrong signature.
- Hosts of the two frameworks with the same key sign alike. `RemoteAppSecurityTest` pins the signature to the bytes of an HMAC of `address\n` and the address, cut to 16 bytes.
- A user of the remote view sees an unexpected error in their language, with the cause's message, which is the server's text: a driver's or a runtime's message may reach the user, as in Java and in the Store's own toast (`error.unexpectedWithCause`). Before, the framework's own calls showed a fixed text of what failed ("Could not process the request"). An application that wants its own text uses the alert's other codes, or its own scopes.
- The client's address is known per session but used by nothing yet. `X-Real-IP` is believed as it comes: it is only the client's address behind a proxy that overwrites it, as the Store's does; a backend reached directly lets the client choose it. The REST actions take the socket's address (`ctx.ip()`). Passing it to the actions run in the process, so that the sign-in's limit per address also holds for the remote view, would be a change to both frameworks, and is not made here.
- A message that is no JSON object no longer stops a client from reading the next one.
