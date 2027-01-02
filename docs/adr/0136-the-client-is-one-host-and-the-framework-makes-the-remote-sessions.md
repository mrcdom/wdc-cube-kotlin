# 0136. The client is one host, and the framework makes the remote sessions

- **Date:** 2026-12-29
- **Status:** Accepted. Amends [0051](0051-a-remote-client-holds-a-navigation-until-its-loads-come.md), [0069](0069-a-remote-host-signs-with-the-key-it-is-given.md) and [0135](0135-files-go-over-the-remote-channel.md). Amended by [0168](0168-a-hosting-hands-itself-to-the-applications-it-makes.md): the factory gets the hosting and the id, and the session's support releases (`remote.release { … }`). Amended by [0187](0187-the-remote-host-is-a-module-and-finds-its-contexts.md): the Store's remote contexts are the folders of `deployment/` named `remote.*` (`RemoteHostModule.contextPathsUnder`); the Kotlin client's is `remote.react.kotlin`. Amended by [0199](0199-an-answer-that-fails-fails-the-action-it-waited-for.md): a ninth hook, `turnGivenBack`. Amended by [0200](0200-a-failure-no-action-can-throw-fails-the-test.md): a tenth, `turnTaken`. Amended by [0206](0206-an-action-is-asked-for-from-outside-a-coroutine-through-the-application.md): the host also says where a launched action runs.

## Context

An application whose client is elsewhere had to override one hook of `CubeApplication` per thing only its host knows:

- `startOffTurn`, where a load runs;
- `requestClientFile`, how a file the user chose is read;
- `deliveriesSettled`, telling the client that nothing more is coming;
- `decipherClientValue`, how a ciphered value is read;
- `clientSessionStore` and `clientPersistentStore`, what the client keeps;
- `updateHistory`, publishing the address.

The WDC Store's remote application overrode seven of them, each forwarding to its `RemoteApplicationSupport`, and kept an I/O scope of its own for the loads. The client's network address came from another path, `remote.clientAddress`, which the Store handed its action runner. A remote application that forgot one override still compiled. For example, without `deliveriesSettled`, its client was never told that the loads had come.

The remote sessions had the same problem. Every application repeated the same steps:

- making its support with the registry's key;
- releasing the support before itself;
- reading the limits from its configuration and setting them on the registry;
- walking `registry.applications()` with a cast to tell each session something.

Nothing released a session only once. A making that failed after the application existed released nothing.

## Decision

**The client is one object, installed once.**

- `ClientHost` (in `framework-cube`) holds the eight hooks: `startOffTurn`, `requestClientFile`, `deliveriesSettled`, `decipherClientValue`, `sessionStore`, `persistentStore`, `updateHistory` and `clientAddress`.
- `CubeApplication.useHost(host)` installs it, once, in the constructor of the host's application. A second host is refused (`IllegalStateException`).
- With a host, each hook goes to it. Without one, each hook keeps its default. An application may still override a hook itself.
- A file a local view kept (`keepClientFile`) is read by the application, with a host or without one.
- `CubeApplication.clientAddress` is the host's client address, `null` without a host. The Store gives it to its `LocalActionRunner` (`clientAddress = { clientAddress }`).
- **An override beats the host.** A subclass that overrides a hook for its own platforms defers to the host it finds in `clientHost`, as the WDC Store's `StoreApplication.startOffTurn` does: on a remote session the loads go to the host's I/O threads, and on a local platform to the presenters' scope.

**A remote session's host is its support's.**

- `RemoteApplicationSupport.clientHost()` returns a `ClientHost` that does the following:
  - runs a load on the session's own I/O scope, which the session cancels when it is released;
  - takes files and ciphered values from the session's connection;
  - keeps what the browser keeps;
  - publishes the session's address and gives its client's network address.
- `RemoteApplicationSupport.release()` runs once. It answers `true` the first time and `false` after.

**`RemoteHosting<A>`** (in `framework-cube-remote-backend`) holds what every remote application shares. `A` is a `CubeApplication` that is a `RemoteApplication`.

- `RemoteHosting(security, make)` makes the registry. `make(id)` makes the application of a new session id, and the application's constructor calls `attach`.
- `attach(app, id, content)` makes the application's support. The support draws `content` (the application's root scope) and signs with the registry's key.
- The hosting makes each session the registry asks for, in this order:
  1. it checks that the session's id and key are the registry's;
  2. it gives the session its life span;
  3. it starts the session where the client is;
  4. it runs `whenMade(app)`.
- If any step fails, the application is released and the failure goes on to the connection.
- `release(app) { super.release() }` lets go of `app` once, whatever comes first: a close, the expiry, or its client gone elsewhere. The session goes first, and leaves the registry with it; then the application. A session whose release fails still has its application released.
- `withLimits(maxSessions, sessionTtlSeconds)` sets the limits from the configuration:
  - a `maxSessions` above 0 is the most sessions at once;
  - a `sessionTtlSeconds` of 0 releases a session when its connection closes, and one above 0 is its life span;
  - a value outside those ranges changes nothing: no limit, and `DEFAULT_LIFE_SPAN`, unless set before.
- `whenMade(app)` runs while the registry makes the session, so it must not ask the registry for the same id.
- `forEachApplication(action)` runs `action` for each live application. A failure is logged, and the others still run.

**The registry only holds sessions.**

- `RemoteApplicationRegistry(security, make)` takes `make(id, request)`, which makes and starts a session from the client's first message. A hosting gives it.
- `maxSessions` is a property, set before the host takes sessions.

**The signing key is the framework's.** `RemoteSigningKey.from(secret, label)` is HMAC-SHA256 of an application's own label under a secret it already keeps. It needs a secret: a blank or missing one is refused. The WDC Store derives its key from the JWT secret, under the label it had (`wdc-store/remote-session-ids/v1`), so the session ids it signs do not change.

**An application gets its hosting in its constructor.** A remote application takes its hosting as an argument, and a factory in its companion makes the two together (a `lateinit` local that the `make` lambda captures). Nothing global holds the hosting, so two tests, or two hosts in one process, each have their own. The WDC Store's `RemoteStoreApplication.hosting(security)` and the conformance application follow this shape. `RemoteUserSessions` signs the users out through `forEachApplication`.

## Where it differs by platform

- **`forEachApplication` runs on the caller's thread.** What the host asks of a session is a coroutine of the session's own: the Store's `signOutUser` is a `launchNavigation`. Asking takes no turn and does not block. The action must start its work that way and return.
- **The hosting does not scan the deployed folders.** The WDC Store's remote contexts are fixed: the root, and `remote-kotlin`, which the host serves from its resources. No folder lists them, so there is nothing to scan.
- **`attach` takes the scope it draws.** The support is made with the application itself and the root scope it shows. It needs no callback object to reach the application.

## Consequences

- A remote application is its own work, plus three lines: `attach`, `useHost(remote.clientHost())` and `release`. It can no longer forget a hook, unless a superclass overrides one without deferring to the host. The Store's remote application lost its seven overrides and its I/O scope; its loads run on the support's.
- A session is released once. A second close, the expiry or a session taken over elsewhere does nothing after the first. A failed making leaves nothing behind.
- A registry made without a hosting must give a `make` that starts its sessions itself. The framework's tests that make sessions make them through a hosting.
- Breaking, in 0.6.0:
  - `RemoteApplicationRegistry` takes `make(id, request)` instead of a factory of ids, and `maxSessions` moved from the constructor to a property;
  - `RemoteApplicationSupport.release()` answers a `Boolean`;
  - `CubeApplication` has a public `clientAddress` and a protected `clientHost`: a subclass with a member of either name renames it.
