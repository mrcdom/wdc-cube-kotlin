# 0069. A remote host signs with the key it is given

- **Date:** 2026-12-22
- **Status:** Accepted. `SessionInitController.configure` takes the registry, and signs with its key, since [0070](0070-the-live-views-after-a-reconnection-and-a-limit-to-the-sessions.md). Amended by [0136](0136-the-client-is-one-host-and-the-framework-makes-the-remote-sessions.md): the registry's factory makes and starts a session from the client's first message (`(id, request)`), and `RemoteHosting` makes the registry and checks each session's key. Amended by [0185](0185-the-backend-starts-in-the-reference-shape.md): the remote host (`RemoteHostBootstrap`) makes the registry, with the key `RemoteSigningKey` derives, now in the remote host module.

## Context

`RemoteAppSecurity` signs what a remote host hands its clients and must not have forged: the session ids and the navigation addresses. It was a global `object`:

- its key was random, made when the process started, unless something called `useKey`;
- every remote host in the process signed with that one key;
- a test that needed another key had to change it for the whole process, and put a random one back afterwards.

The WDC Store's backend gave it a key derived from the JWT secret (`RemoteSigningKey`), so that the instances of one configuration accept each other's ids. Its registry of remote sessions was a global too (`RemoteRootPresenter.REGISTRY`).

Nothing forced a global: a key that changes for the whole process is the same design as an instance, only with the state shared by everything in it.

## Decision

- **`RemoteAppSecurity(secret)` is a class.** The key is required and has at least 32 bytes (`KEY_BYTES`); a shorter one is refused. The key is copied, so changing the array afterwards changes nothing.
- **`RemoteAppSecurity.newKey()`** makes a random key, for a host that alone serves its clients: its sessions end with the process.
- **`logName(id)` stays on the companion.** How an id goes to a log needs no key.
- **The registry holds the security** (`RemoteApplicationRegistry(security, factory)`, `registry.security`), and refuses a session that signs with another one (`RemoteApplicationSupport.security`): the id is checked with the registry's key, the session's addresses with its own, and the two must be one:
  - each session is given it (`RemoteApplicationSupport(…, security = …)`) to sign and check its addresses;
  - `DispatcherController` checks the session ids on connect with the registry's;
  - `SessionInitController.configure(config, security)` signs the ids it hands out with the one it is given.
- **`useKey` is removed**, and with it the random key per process. Two hosts in one process sign each with its own key.
- **The Store makes its registry where it knows its key.** `RemoteRootPresenter.registry(security)` replaces `RemoteRootPresenter.REGISTRY`. `BusinessContext` makes it once the JWT secret is known, with a `RemoteAppSecurity` of the key `RemoteSigningKey` derives, and holds it as `remoteApps`. The routes, the observability, the cluster and `RemoteUserSessions` are given that one registry.

## Consequences

- An application that used the framework's remote host makes its `RemoteAppSecurity` and gives it to its registry, its sessions and `SessionInitController`. A call to `useKey` becomes the key given to the constructor. The 0.6.0 release notes list this as a breaking change.
- The tests make the key they need. Each test module has one random key for its run (`TEST_SECURITY`), and the tests of the key itself make their own instances. No test changes a key for the others.
- `RemoteUserSessions` has no default registry: it is given the one it follows.
