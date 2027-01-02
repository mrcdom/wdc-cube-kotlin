# 0185. The backend starts with one clean-up

- **Date:** 2026-12-31
- **Status:** Accepted. Amends [0140](0140-the-background-work-gets-its-scheduler.md) (the registry starts with `init(scheduler, cleanUp)`), [0094](0094-the-stores-rest-takes-the-better-form.md) (the server's registry is started into `StoreApiImpls.REGISTRY`), [0036](0036-a-remote-view-follows-its-user.md), [0069](0069-a-remote-host-signs-with-the-key-it-is-given.md), [0168](0168-a-hosting-hands-itself-to-the-applications-it-makes.md) (the remote host is `RemoteHostBootstrap`), [0112](0112-the-stores-reset-tells-every-instance-it-can.md) and [0176](0176-what-the-platform-shapes-after-the-review-of-the-deviations.md) (the server is `BackendServer`, the context's start is `configure`). Amended by [0186](0186-the-registry-owns-the-invoker.md): `StoreApiImpls.invoker` is gone; the presentations in the process run `StoreApiImpls.actions(...)`. Amended by [0187](0187-the-remote-host-is-a-module-and-finds-its-contexts.md): `RemoteHostBootstrap` registers its routes through `RemoteHostModule`. the registry's `expiryInterval` is gone, by [ADR 0194](0194-the-registry-checks-the-expired-sessions-every-30-seconds.md); the session-end notices without a mesh go to no one, by [ADR 0195](0195-without-the-mesh-the-instances-tell-each-other-nothing.md)

## Context

The Store's backend started in a shape of its own. `JavalinApplication` made a `BusinessContext` from the configuration it was given, which kept a `Defer` of its own, started everything in `start()` and stopped it in `stop()`; the server stopped its parts one by one (`stopEach`); a start that failed undid nothing. The remote host was spread over the server (its routes, its limits, `server.requireTls`), the context (its hosting, its key) and `RemoteUserSessions`. The registry's background work was an `AutoCloseable` (`RemoteApplicationRegistry.start(scheduler)`), and the store's actions an invoker made lazily (`StoreApiImpls.invoker`). The log was set up by `LoggingSupport`, which handed the log folder over in a system property.

## Decision

The backend starts its parts in one order, and each pushes its undoing on one clean-up for the whole server.

- **The server is `BackendServer`.** It owns one clean-up (`Defer`), and every part it starts pushes its undoing there: the context's, the HTTP server's (`app.stop()`, pushed once the server is made) and the remote host's. `stop()` runs it, the last pushed first: the remote sessions' work and the HTTP server stop before the context. The shutdown hook is registered before `start()`, so a start that fails ends the process (exit 1) and the hook undoes what was started. `main` sets `java.awt.headless` when it is not set.
- **The context is `BusinessContext(remoteHost)`.** `configure(cleanUp)` reads `StoreConfig.config`, checks the JWT secret before anything opens (`jwtSecretOf`, as before), sets `CryptoProvider` and the scheduler (each cleared by a push), opens the data source, initializes the repositories (`StoreRepositoryBootstrap.initialize`) before `DBCreate` (the seed writes through repositories of its own, over the same connection), starts the store's actions (`StoreApiImpls.start`), the mesh and the authentication, makes the remote views follow their user, and keeps the dispatcher the API is served by (`ApiDispatcher`). `configureApi(config, prefix)` publishes the API at the root and under each deployed context; `configureCluster(config, cleanUp)` adds the mesh's route and has it tell the remote sessions; `start(cleanUp)` starts the remote host; `startCluster()` connects to the other instances once the server answers. `cluster` and `dataSource` are read from it. The line saying the context was initialized is gone.
- **The remote host is `RemoteHostBootstrap`,** in the remote host module: its hosting, with the limits of `[server]` and the key derived from the JWT secret (`RemoteSigningKey`, moved there), its routes (`configure(config, proxies, allowedOrigins)`: the session id, the socket, the downloads and the client's page, with `server.requireTls`), its start (`start(scheduler, cleanUp)`), its `registry()` and the sign-out of a user's remote views (`signOutUser`, `signOutChangedUsers`).
- **The framework's registry starts with its clean-up:** `RemoteApplicationRegistry.init(scheduler, cleanUp)` in place of `start(scheduler): AutoCloseable`. It keeps its `expiryInterval` parameter (30 seconds by default).
- **The store's actions start into a registry:** `StoreApiImpls.start(cleanUp)` makes the server's registry, keeps it in `REGISTRY` and pushes its clearing; `registry(authenticator)` makes one started registry; `invoker` is made from `REGISTRY`'s registry on each read.
- **The log is set up by `LogBootstrap.initialize(workDir)`,** from `config/logback.xml` (`CONFIG_FILE`) or a built-in console configuration, and the log folder is the Logback context's `LOG_DIR`.

Three things stay as they were:

- **The tasks of the actions are made last, so they close first,** while the data source, the repositories, the authentication and the scheduler they run on are still there.
- **The metrics and health checks (`Observability`) are made and started in the context's `configure`, before the mesh,** so what the rest counts from its start reaches `/metrics`. They follow the remote view sessions, so the remote host makes its hosting first (`configureHosting()`), and `configure` of its routes uses it.
- **Without a mesh, the session-end notices go through PostgreSQL (`PostgresSessionEvents`)** only on a PostgreSQL database: several instances without a mesh still see a session end. On any other database they stay local (`SessionEvents.LOCAL`).

## Consequences

- A start that fails part way leaves nothing running: the data source, the scheduler, the mesh and the HTTP server are closed by the same clean-up a normal stop runs.
- `RemoteApplicationRegistry.start(scheduler)` is removed from the framework (a breaking change of 0.6.0, in its notes and the changelog).
- The store's invoker is refused (`IllegalStateException`) before `StoreApiImpls.start`: a host, or a test environment, starts the actions first. A remote application makes its runner at its first action.
- Only the Gradle build names the main class, `br.com.wdc.store.backend.BackendServer` (`application.mainClass` in `:backend`).
