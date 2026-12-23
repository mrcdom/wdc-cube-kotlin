# 0075. A page on plain HTTP ciphers with pure JavaScript

- **Date:** 2026-12-22
- **Status:** Accepted. Amended by [0096](0096-the-core-and-the-remote-view-follow-javas-on-what-is-not-platform.md): a browser that cannot make the key pair at all stops the page, and does not connect again.

## Context

The remote view's bridges agree on a key with the host on every connection (ECDH P-256, HKDF-SHA256, AES-256-GCM) and cipher with it the sensitive values (the password at sign-in) and what the page keeps for the application. They did it with the browser's Web Crypto, which browsers give only to secure contexts: HTTPS, or `localhost`. A page served on plain HTTP — the backend reached by the address of a machine on the local network, in development or in a demonstration — had no Web Crypto, so the bridges refused to start: they sent nothing, did not reconnect, and showed "This page needs a secure connection (HTTPS) to work."

The Java framework's bridge does not refuse: without Web Crypto, it makes the same key with a pure JavaScript cryptography (`@noble/curves`, `@noble/hashes`, `@noble/ciphers`), with the same parameters. The two frameworks are to be the same architecture, and the user chose the Java behavior.

## Decision

**Both bridges have two implementations of the channel's cryptography, with the same parameters**: Web Crypto when the page has it, and otherwise the `@noble` packages, the same versions as Java's (`@noble/curves` 1.9.7, `@noble/hashes` ^1.7.0, `@noble/ciphers` ^1.2.0).

- The TypeScript bridge has `ChannelCrypto.ts`: `WebChannelCrypto`, `NobleChannelCrypto`, and `defaultChannelCrypto()`, which picks the first when `crypto.subtle` exists. `DataSecurity` takes one, the default unless given.
- The Kotlin bridge has the same in `ChannelCrypto.kt`, over `@JsModule` declarations of the `@noble` packages (`Noble.kt`), which it takes as `npm` dependencies.
- The public key goes as the same SubjectPublicKeyInfo either way, so the host cannot tell the two apart, and the wire does not change.

**Nothing refuses a page on plain HTTP any more.** The "needs a secure connection" path is gone: `insecureMessage` and `INSECURE_MESSAGE` of both bridges, `setInsecureMessage` of the React package, and the Store's `browser.insecure` text. A key pair that could not be made at all — no randomness in the browser — is a failed attempt, as a dropped connection: the bridge connects again.

**What it protects, written where it is used** (the bridges' KDoc and READMEs, the conformance specification, [security-architecture.md](../security-architecture.md)): over plain HTTP the cipher keeps the values from whoever only listens on the network. It does not keep them from whoever can change the traffic, who can change the page's script itself, and nothing authenticates the host's key. TLS does both.

## Consequences

- The remote view works on plain HTTP, as in Java: a page opened by a machine's address on the local network signs in, and keeps what it keeps.
- The secure persistent storage (`persistent().secure()`, [0056](0056-what-the-application-keeps-on-the-client.md)) still needs Web Crypto and IndexedDB to cipher at rest: on plain HTTP it lives in memory only, as before. The channel's cipher does not need a key kept at rest.
- The bridges now have runtime dependencies: the TypeScript one declares the `@noble` packages, and the Kotlin one takes them through Gradle's `npm`. One copy of `@noble/hashes` goes in a bundle, the 1.8.0 that `@noble/curves` 1.9.7 pins and that Java resolves too (the TypeScript lock is deduplicated, the Kotlin bridge asks for 1.8.0). Dependabot leaves the major versions of `@noble` alone: 2.x is ESM-only, with other import paths, and the two bridges and Java move to it together.
- The Store's React app bundles the bridge from its sources, so `@noble` is resolved from the bridge's folder: its `npm ci` installs the bridge's (`postinstall`) when the bridge has none, as the Java Store's build does.
- The conformance fixture `client/05-no-web-crypto.json` became `client/05-plain-http.json`: without Web Crypto, the handshake carries the client's key and what the page keeps goes and comes ciphered. Each bridge also tests the two implementations against each other, both ways, and that the pure JavaScript public key is the SubjectPublicKeyInfo Web Crypto reads. That it agrees with the host's JCE follows from Web Crypto agreeing with it (the host's own test), not from a test of its own; and the browser tests run on `localhost`, where Web Crypto exists, so the pure JavaScript path runs in the bridges' tests only.
- A deployment that serves the page on plain HTTP is not protected against an active attacker; [security-architecture.md](../security-architecture.md) lists it among the known limitations.

## Alternatives considered

- **Keep refusing** (the Kotlin behavior before): there is no false sense of security and no dependency, but the remote view does not work by a machine's address on plain HTTP, and the two frameworks behave differently.
- **Send the values in clear on plain HTTP**: simpler than a second cryptography, but anyone listening on the network reads the password.
