# 0056. What the application keeps on the client

- **Date:** 2026-12-21
- **Status:** Accepted. Amends [0055](0055-a-load-the-screen-does-not-need-is-complementary.md) (what the answer to a session's first handshake carries); amended by [0057](0057-a-released-application-ends-its-session.md) (the sign-out of a released application moves to `RootPresenter.release`) and [0060](0060-a-session-that-could-not-be-made-closes-with-1011.md) (a session whose first navigation fails closes with `1011`, and the client reconnects); follows the Java framework's client storage (its `ClientStorage`, its `EncryptedLocalStorage` and the protocol's `storage` field). Amended by [0063](0063-one-wire-with-the-java-framework.md) (the host refuses the `sec.` keys in the plain scopes). Amended by [0082](0082-the-hosts-protocol-is-in-its-core-and-a-session-is-made-from-the-first-message.md): the session is made from the first message after the handshake, not at it.

## Context

An application keeps a few things on the client's side: the Store keeps the cart, so that a reload keeps it, and the token of a sign-in kept between visits ("keep me signed in"). `framework-commons` had one `SessionStorage`, with one implementation per platform, and the Store's `RootPresenter` made one per application (`createSessionStorage()`, given by each platform's entry point). Both values went to the same storage, though they do not live as long: the cart lives as long as the tab, the token across visits.

Where it was kept depended on the platform, and did not always fit what it held. The native web view and Compose web used the browser's `sessionStorage`, gone when the tab closes, so the persistent sign-in did not outlive the tab. The desktop kept it in memory. Android and iOS kept it in their persistent storage, so the cart outlived the process too. The remote view kept it in the server's memory, in the session's application: nothing reached the browser. When the host released the session, its `release()` signed out the persistent token too, so a user who had asked to be kept signed in had to sign in again on the next visit.

The Java framework keeps these values in the client, in two scopes — the tab's and the site's —, with a secure view for what must be ciphered at rest. Its remote client sends what it keeps to the host in the first message after its handshake, ciphered with the connection's key, and the host sends back what it changes.

## Decision

**`ClientStorage` replaces `SessionStorage`.** In `framework-commons`: `get(key)`, `set(key, value)` (`null` removes), `remove(key)`, `all()` (what a remote host is given; nothing, by default) and `secure()`, the view for what must be ciphered at rest (the storage itself when it already is, or need not be). `InMemoryClientStorage` keeps its values in memory and is its own secure view. The typed getters and `clear()` of `SessionStorage` are gone.

**An application has two of them.** `CubeApplication.clientSessionStore()`, gone when the client closes (the browser's tab, the app's process), and `clientPersistentStore()`, kept across runs. Both are open and keep their values in memory until the application gives others; the Java framework's application must give them. Each platform's entry point gives what fits it:

| Platform | Session | Persistent | Persistent, secure view |
|---|---|---|---|
| Browser, Kotlin/JS and Kotlin/Wasm (`BrowserClientStorage`) | `sessionStorage` | `localStorage` | AES-256-GCM, with a key made once per site and kept in IndexedDB as a key the page cannot export; in memory without Web Crypto or IndexedDB |
| Desktop JVM (`PreferencesClientStorage`) | memory | the user's `Preferences` node | AES-256-GCM, with a key kept in the same node |
| Android (`AndroidKeystoreClientStorage`) | memory | `SharedPreferences`, ciphered with a key of the Android Keystore | the same storage |
| iOS (`IosKeychainClientStorage`) | memory | the Keychain | the same storage |
| Remote view (`RemoteClientStorage`) | the browser's `sessionStorage` | the browser's `localStorage` | the browser's, as above |

A browser storage keeps its keys under a namespace, one per page (`store.native-web:`, `store.compose-web:`, `store.react:`, `store.react-kt:`), so that pages of the same origin keep apart; the secure view keeps its entries under `<namespace>sec.`, each value `Base64(IV ‖ ciphertext and tag)`, with a new IV per write. The Kotlin browser storages and the TypeScript bridge write the same format, with the same site key (IndexedDB `_sec`, store `k`, key `0`), and the secure view of both the session and the persistent storage ciphers its values. Two pages making the key at once keep the first one kept: the other reads it back. A database that does not answer in 3 s leaves the secure values in memory for that page, so that a stalled IndexedDB does not hold the page.

**The Store keeps each value where it belongs.** The persistent sign-in's token goes in `clientPersistentStore().secure()`; the cart in `clientSessionStore()`. The user's own sign-out removes both; a sign-in undone, lost or expired removes only the token. The cart is kept with its user's id, and is not given to another user.

**A remote view keeps them in the user's browser.** The host's `RemoteClientStorage` holds the session's copy, in three scopes: `session`, `persistent` and `persistent-secure` (the persistent storage's secure view, which shares its values with it but travels apart). The protocol's `storage` field carries them, each value ciphered with the connection's key:

- The client sends what it keeps in the first message after each handshake. A session being made takes it, leaving out a value that does not decipher. A session the host still has keeps its own copy and sends the client what differs from it: a value the client lacks or has otherwise, and the removal of one the session does not have. A change written to a socket that was going away (a write to a dying socket fails without a word) thus reaches the client after it reconnects. Nothing limits how many entries or how long they are, beyond the size of a WebSocket message, as in the Java framework.
- The host sends what changed in the next message it writes after a handshake's answer, with `null` for a removal; a value moving between the persistent storage's plain and secure views is removed from the one it leaves. If building or writing the message fails, the changes go back, and a change made since wins.
- The client keeps what it gets in the order the messages come: a value is kept, `null` removes the key, a value that does not decipher is refused, and a key of the secure view's own (`sec.`) in a plain scope is refused. A message the client holds (`pending`, ADR [0055](0055-a-load-the-screen-does-not-need-is-complementary.md)) has its storage kept before its scopes are drawn.

**A session starts with the first message after its handshake.** The registry still makes the session at the handshake, but its first navigation waits for the next message, which brings what the client kept: the Store reads the persistent token there and takes the user to the Home instead of the login. Until then the answer to a handshake carries only its `requestId` and the host's key and version, and no flush writes to the client; the first message's answer brings the address and the screen, even when that message changed nothing. A session whose first navigation fails is released, and the transport closes its socket as one of a session the host does not know (4001): the page starts again, instead of having its next message refused as an outdated client's. A handshake on a session that already started is answered as before, with the address and every view. The bridges send their queued requests after the handshake's answer — the browser's start, with the page's address, on a new page —, or a keep-alive when none waits (as after a reconnect), so that the storage always goes; the host requires a `requestId` in every message.

**Releasing a remote session keeps the persistent sign-in.** `RemoteRootPresenter.release()` signs out the session's own sign-in on the server; the persistent token stays in the browser, which opens a new session with it on the next visit.

## Consequences

- "Keep me signed in" works on every view: the browser views keep the token across visits, the desktop across runs, the remote view in the user's browser, as the native mobile views already did.
- A reload keeps the cart in every browser view. The remote view's cart is kept in the tab, and the host keeps a copy for as long as the session lives; a reload while it lives gets the host's copy.
- On Android and iOS the cart now lives as long as the process, like a tab: one the system ends in the background loses it. The cart the old storage kept there stays, unread, in the platform's storage.
- On the desktop, the secure view's key is kept next to the values it ciphers: it keeps a value from being read where it is kept by someone who does not know where to look, not from someone who can read the user's preferences.
- In the browser, a script that runs in the page can still read the secure values through the page, but cannot take the key nor read them where they are kept.
- The host reads what the client sends before it navigates, and the client's values are in the host's memory for as long as the session lives; a hostile client can send many or large values, up to the size of a WebSocket message.
- The protocol's version does not change: a client that sends no `storage` starts its session with nothing kept, and every client sends a message after its handshake — the browser's start it queued, or the keep-alive it sends when the socket opens. A session made on a reconnect (moved to another instance, or released) used to navigate at the handshake; it now waits for that message too. The host conformance fixtures now send that first message before they expect the screen; `client/11-storage.json` checks, on both bridges, what goes in the first message after each handshake and what is kept of what the host sends.
- The difference from the Java framework that [0055](0055-a-load-the-screen-does-not-need-is-complementary.md) recorded is gone for a session's first handshake: its answer carries only the key and the version, as the Java one does. The Java host makes the session at the first message after the handshake; the Kotlin one makes it at the handshake, because the key the handshake agrees on lives in the session and the transport makes a session only on a handshake, and starts it at the next message.
- `SessionStorage` and its platform storages are gone from `framework-commons`, and the Store's `createSessionStorage()` with them: an application gives its two storages by overriding `CubeApplication.clientSessionStore()` and `clientPersistentStore()`, new in `framework-cube`.
- A secure value is not bound to its key nor to its page: a script of the origin can move one between keys or pages, and it still deciphers. The secure view keeps values from being read where they are kept, not from the page itself.
- The Java host reads the client's storage only when it makes the session: a change written to a dying socket is lost there for the session's life. This is reported to the Java framework.

## Alternatives considered

- **Keep one storage per application**: the cart and the token would still live as long as each other, and the remote view's would still live in the server.
- **Navigate at the handshake and take the storage afterwards**: the Store would show the login and then, once the token came, sign in and go to the Home; the login would flash on every visit.
- **Announce in the handshake whether the client keeps anything**: the host would wait only then, but the protocol would gain a path, and the Java one has none.
- **Limit what the host takes from the client**: refused for now, as in the Java framework; the size of a WebSocket message bounds it.
- **Revoke the persistent token when the remote session is released**: the token lives in the browser now; revoking it would undo "keep me signed in" whenever a session expires.
