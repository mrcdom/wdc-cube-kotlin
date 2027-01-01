# 0187. The remote host is a module, and finds its contexts

- **Date:** 2026-12-31
- **Status:** Accepted. Amends [0136](0136-the-client-is-one-host-and-the-framework-makes-the-remote-sessions.md) (the remote contexts are the folders of `deployment/` named `remote.*`) and [0185](0185-the-backend-starts-in-the-reference-shape.md) (`RemoteHostBootstrap` registers its routes through `RemoteHostModule`). The fallback to the landing page is gone: [0189](0189-an-unknown-path-inside-a-context-goes-to-its-page.md). Corrected: the module's origin and TLS policy is live, `withAllowedOrigins` and `withTlsRequired` count after `configure` too. The TypeScript client is a remote context too, `remote.react.typescript`, and the landing page lists the deployed contexts: [0196](0196-each-deployed-context-is-served-by-the-static-files-and-the-root-lists-them.md).

## Context

The Store's remote host registered the framework's four controllers itself (`SessionInitController`, `DispatcherController`, `DownloadController`, `IndexHtmlController`), each with its own arguments, at the root and under one fixed context, `remote-kotlin`, named in code (`REMOTE_KOTLIN_CONTEXT`) and again in the server's fallback, the Kotlin client's deploy script, the landing page, Docker and the tests. The reference implementation of this design has a module of the framework that puts the routes of one remote application together, and finds the remote contexts in the deployment folder.

## Decision

- **`RemoteHostModule` (new, in `framework-cube-remote-backend-javalin`)** is the module of one remote application: `RemoteHostModule(registry, proxies, vararg contextPaths)`, and without the proxies (`TrustedProxies.NONE`); `withAllowedOrigins(allowed)` and `withTlsRequired(required)`, both off by default, which change the module's `UpgradePolicy` (internal), made with the module and held by the dispatcher's route, which reads it at each upgrade: either counts whether it is called before `configure` or after; `configure(config)`, which registers the socket, the page's headers, the session id and the downloads, at the root and under each context path; `start(scheduler, cleanUp)`, the registry's background work until the clean-up runs; and `security` and `registry` (properties: Kotlin's form of the getters). The registry is not generic, as `RemoteApplicationRegistry` is not.
- **`RemoteHostModule.contextPathsUnder(deploymentDir, prefix)`** gives the names of the folders of `deploymentDir` that start with `prefix`, in no given order; none when the folder is missing ("Deployment directory not found: … — no context paths registered") or cannot be read ("Failed to scan deployment directory: …"), both warnings; the folders found are logged ("Discovered frontend context paths: […]").
- **The Store's `RemoteHostBootstrap.configure`** finds its contexts with `contextPathsUnder(deploymentDir, "remote.")` and registers them through the module, with `server.requireTls`; `start` starts the module. `configureHosting()` stays, so the metrics follow the sessions before the routes are made (0185).
- **The Kotlin client's context is `remote.react.kotlin`,** the name of its module's folder: its `deploy.sh` publishes to `deployment/remote.react.kotlin/`, and the landing page, Docker's context, the end-to-end tests and `RouteOrderTest` name it so. `REMOTE_KOTLIN_CONTEXT` is gone, and so is the server's own exception for it in the fallback to the landing page: it is a deployed context like the others.

## Consequences

- A new remote shell needs no code in the server: a folder of `deployment/` named `remote.<something>` is served at the root's routes and under its own.
- A work directory deployed before this change has its Kotlin client in `deployment/remote-kotlin/`: `deploy.sh` publishes it again under the new name.
- `RemoteHostModule` is new public API of `framework-cube-remote-backend-javalin` in 0.6.0, in its notes and the changelog.
