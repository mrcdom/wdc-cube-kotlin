# backend

The application server, on **Javalin** (port 8080 by default; `server.port` in the configuration, a port argument after `--workdir`, or the `SERVER_PORT` environment variable, which wins).

It has five responsibilities:
- **HTTP API** (`StoreApiRoutes`, of [`:store-api-rest`](../br.com.wdc.kt.store.api.rest/README.md): the actions under `/api/products`, `/api/purchases`, `/api/auth` and `/api/session`, the tasks of the actions that report how far they got under `/api/tasks` (`ApiTasks`, dropped on the background scheduler), `/openapi.json`), and the products' images at `/image/product/{productId}.png` (`ImageController`, see [Product images](#product-images)) — for the Compose and native clients, whose presenters run the actions, and for every view that shows a product's image — [architecture](../../../docs/architecture-persistence.md#http-api)
- **WebSocket** (`/dispatcher/{route}`) — for the React client (remote view) — [architecture](../../../docs/architecture-react.md)
- **Static files** — serves the web clients: each subfolder of the work directory's `deployment/` at its own context (`/compose/`, `/native/`, `/remote.react.kotlin/`, `/remote.react.typescript/`), by Javalin's static files (`/<context>` answers its `index.html`, and `/<context>/` is redirected to it, 302); `.wasm` is `application/wasm` and `.mjs` `application/javascript`, with no charset (`BinaryContentTypeFilter`); a file a deploy gzipped beside itself (`<file>.gz`) goes as it is to a client that takes gzip, with `Content-Encoding: gzip` and `Vary: Accept-Encoding`; a path inside a context that no route has, that is no file of it (a hidden file counts as none, whatever its extension; [ADR 0204](../../../docs/adr/0204-a-deployed-file-is-served-whatever-its-extension.md)) and whose extension is not one of a page's bundle (a missing script is a 404), is redirected to the context's `index.html`, but for a path under `/dispatcher/`, the remote host's (a remote page's download included) ([ADR 0189](../../../docs/adr/0189-an-unknown-path-inside-a-context-goes-to-its-page.md), [ADR 0192](../../../docs/adr/0192-a-download-under-a-context-is-served-and-an-image-has-no-charset.md), [ADR 0196](../../../docs/adr/0196-each-deployed-context-is-served-by-the-static-files-and-the-root-lists-them.md))
- **Landing page** (`/` and `/index.html`) — a card per deployed context, in order, each linking its `index.html` and showing the description the context gives in its `context.html`; its texts are the catalog's (`landing.*` of `:store-i18n`), in the language the request's `Accept-Language` names first (`LandingPageController`, with the design tokens of `resources/landing/tokens.css`)
- **Instance mesh** (`/cluster`, WebSocket) — only with `cluster.peers`: tells the other instances of a session that ended, a user whose sessions were ended (their remote views are signed out everywhere), a product image that changed, a remote view session that moved (`ClusterMesh`) — [several instances](../../../docs/running-several-instances.md)

On startup (`BackendServer`, with its `BusinessContext` and the remote host's `RemoteHostBootstrap`), it builds the connection pool, creates the missing tables and runs the migrations. Everything it starts is pushed on one clean-up, which the shutdown hook runs, also after a start that failed ([ADR 0185](../../../docs/adr/0185-the-backend-starts-with-one-clean-up.md)). It does not start with a `security.jwt.secret` that is too short (see Configuration).

```bash
cd fontes && ./gradlew :backend:run
```

## Product images

`ImageController` (`controller/`) serves `GET /image/product/{productId}.png` (`StoreApiDocs.IMAGE_PATH`, the path the API's document names), and the same under any context, `/<context>/image/product/{productId}.png`: public, for a page's `<img>`, registered once, before the deployed contexts' files. The image is `image/png`, with no charset ([ADR 0192](../../../docs/adr/0192-a-download-under-a-context-is-served-and-an-image-has-no-charset.md)). `?size=` scales it to `MIN_SIZE`..`MAX_SIZE` (16..1024) pixels on its longer side, keeping the proportion (a number outside is brought to the nearest end), given once (`size is given more than once` otherwise); revalidated by `ETag` (`If-None-Match` with the current one answers 304, `Cache-Control: no-cache`); 204 when the product has no image, 404 when there is no such product, 400 when the id or the size is not a number, 503 when the database is out of reach (logged: "Reading the image of product N: the data is out of reach"), 500 otherwise ("Reading the image of product N"). The image comes from the product repository (`ProductRepository.fetchImage(productId, size)`), which scales it and keeps what it read, original and scaled, until the image changes. It is not an action, but it is served beside the API (`JavalinApiRoutes.beside`), with the API's security headers, `Server-Timing` total and failure body. `ImageControllerTest` tests it with an image source of its own; `ProductImageEndpointTest`, from the whole backend over its repository.

## Work directory

The backend **requires** a work directory: the configuration and the log come from it, and the database, the temporary files and the published frontends live in it. Pass it with the `--workdir=<folder>` argument or the `STORE_WORKDIR` environment variable; without it the service does not start.

- `./gradlew :backend:run` uses [`fontes/work`](../../work/) (another one: `-Pworkdir=/path`).
- From the IDE: add `--workdir=$PROJECT_DIR$/work` to the run configuration's *Program arguments*.
- From the distribution (`installDist`): `bin/backend --workdir=/path/work`.

The folder layout is described in [`fontes/work/README.md`](../../work/README.md).

## Configuration

The backend reads `config/application.toml` in the work directory, and does not start without it; it is versioned and holds no secret, nothing of one machine and no development setting. An `application.local.toml` beside it, when there is one, is read over it: the secrets, what belongs to one machine and the development settings (`server.devMode`, `server.cors.allowAll`, `server.sessionTtlSeconds = 0`) go there, and git ignores it. Every key has a default — `security.jwt.secret` too: without it, the key is the work directory's own, `config/jwt.secret` (H2 in `data/`, …). [`work/config/application.example.toml`](../../work/config/application.example.toml) is the reference, with every key and its default:

- **Database** — H2 (default) or PostgreSQL, chosen by the `url`; connection pool.
- **Security** — with `security.jwt.secret`, the API requires authentication. The secret must be a random value of at least 32 bytes (`openssl rand -hex 32`): the backend refuses to start with a shorter one, or with the text the example shows (`JwtSecretRule`, the framework sign-in's rule, checked before the database is opened; the error names the key and the rule, not the value, under `Failed to configure store backend context`). Without it, the backend uses the key of its work directory, `config/jwt.secret` (`JwtSecretFile.ensure`): made at random on the first start without one (with a warning in the log), written readable by its owner only, and read on every start after, so the sessions outlive a restart; a file whose key breaks the rule is refused the same way. That key is no other instance's, so `cluster.peers` needs the secret ([ADR 0067](../../../docs/adr/0067-a-work-directory-keeps-its-own-key.md)). Security is always on.
- **Server** — port, and CORS: the backend's own pages pass on any host and port; `server.cors.allowedHosts` lists the other origins that get the CORS headers (by default a desktop shell's three, `http://localhost:8080` and `http://store-wdc.localhost:8080`), `server.cors.allowCredentials` (default `true`) whether they go with credentials, and `server.cors.allowAll` lets any origin in (development), without credentials: the two together stop the start. A preflight is kept for 600 seconds.
- **Development mode** — with `server.devMode = true`, the server registers the development endpoints: live reload (`/__dev/ws`, `/__dev/notify`), database reset (`POST /__dev/db-reset`, which empties and seeds the database), heap (`GET /__dev/heap`) and GC (`POST /__dev/gc`). It is off unless set: the versioned `work/config/application.toml` turns no development setting on; turn it on in `work/config/application.local.toml`, which git ignores.
- **Web cache** — `/web-cache/<host>/<path>` serves the scripts, styles and fonts the pages load from a CDN, kept under `data/web-cache` after the first fetch (`WebCacheController`). It fetches only from `server.webCache.hosts` (by default `cdn.jsdelivr.net`, `fonts.googleapis.com`, `fonts.gstatic.com` and `jspm.dev`); any other host, and a path with a `.` or `..` segment, is `404`, and a redirect is followed only to a listed host, over https, at most 5 times.
- **Management** — with `management.token`, the metrics at `/metrics` (see below).
- **Cluster** — with `cluster.peers`, the other instances of this backend, to tell them of the sessions that end, the users whose sessions were ended, the images that change and the remote view sessions that move ([running-several-instances.md](../../../docs/running-several-instances.md)). Needs `security.jwt.secret`.

The log is configured by `config/logback.xml` and written to `log/`, with rotation (`LogBootstrap`; the repository's `work/` has one); without it, a built-in configuration logs to the console only, at the same levels, and nothing is written to the work directory. The first line of the log says which (`Logging configured from …`). A start that fails prints why and ends the process with 1; a work directory that is missing ends it with 2.

`H2ServerMain` (same module; run it from the IDE with the same `--workdir`) serves the work directory's H2 files over TCP (port 9092) with H2's web console (port 9093), to look at the data with another tool. An embedded H2 file is opened by one process at a time: stop the backend first, or point its `database.url` at the server (the JDBC URL it prints). The user and password are the backend's (`database.username`/`database.password`, `sa`/`sa` by default).

## Metrics and health

- **`GET /health/live`** (also `/health`): the process answers. **`GET /health/ready`**: the database answers (503 when it does not); with `cluster.peers`, also the mesh's connections — `peers`, the other instances connected to this one, and `links`, this one's connections to them that are ready — reported, not required. Both are open, for load balancers.
- **`GET /metrics`**, in Prometheus format, only when `management.token` is set, and only with `Authorization: Bearer <token>` (the scheme in any case; 401 otherwise; 404 without the token in the configuration). Micrometer meters:
  - the JVM: memory, GC, threads, CPU, uptime, classes;
  - `http_server_requests_seconds` by method, route (as declared, `/image/product/{productId}.png`) and status;
  - `store_signins_total` by outcome (`ok`, `refused`, `throttled`), `store_sessions_live`, `store_sessions_renewed_total`, `store_sessions_ended_elsewhere_total`;
  - `store_remote_sessions` (the sessions alive, those whose page left less than about a minute before among them), `store_remote_messages_seconds` by outcome (the remote views' WebSocket messages);
  - `store_cluster_peers`, `store_cluster_links_ready`, `store_cluster_messages_sent_total` and `…_received_total` by type, `store_cluster_connections_total`.

A Prometheus job for it:

```yaml
scrape_configs:
  - job_name: wdc-store
    authorization: { type: Bearer, credentials: "<management.token>" }
    static_configs: [{ targets: ["store-a:8080", "store-b:8080"] }]
```

What the meters count, where it is not obvious:

- **Sign-ins** are counted on every run: the remote view signs in through the same actions, in process. `ok` counts the sessions opened with a persistent token too (`SessionResume`). `refused`: wrong password, unknown user, or a bad, expired or foreign nonce; `throttled`: the per-user wait only (the per-address 429 of the session's actions, `AddressRateLimit`, never reaches the sign-in). A refused renewal is not counted.
- `store_sessions_ended_elsewhere_total` counts the notices from other instances (renewals there included), whether or not this one held the session. On PostgreSQL without the mesh, an instance hears its own notices too, and counts them.
- `store_remote_messages_seconds{outcome="failed"}`: a message that was not carried out — one that could not be read, one refused (before the handshake, or a handshake of a protocol or key the host does not take), one that found no room for its session (`server.maxSessions`), or an error escaping the answer; an action that fails inside the presenter's guard is `ok` (the user sees the alert).
- `store_cluster_messages_sent_total` counts each publish once, whatever the number of peers, even with none connected; `store_cluster_connections_total`, this instance's connections to others becoming ready, reconnections included.
- `store_cluster_peers` and `store_cluster_links_ready` split like the readiness check: connections from others, and to others.

Each instance reports its own; Prometheus adds them up. The decision is in [ADR 0019](../../../docs/adr/0019-metrics-and-health.md).

