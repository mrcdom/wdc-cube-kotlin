# The WDC Store in Docker

Two backend instances behind nginx, as [running-several-instances.md](../../../docs/running-several-instances.md) describes:

| Service | What | Port |
|---|---|---|
| `postgres` | PostgreSQL 17, the shared database | — |
| `store-a`, `store-b` | the backend, on its mesh (`cluster.peers`) | 8081, 8082 (direct, for checks) |
| `nginx` | the one address: affinity (a tab's socket by session id, an API client by `X-Client-Id`), the limit per address of `/api/auth`, at the root and under each deployed context, and no way in to the instances' mesh (`/cluster` is a 404) | **8080** |
| `prometheus` | scrapes both instances' `/metrics` with the management token | 9090 |

## Running it

```bash
cp .env.example .env    # fill in three secrets: openssl rand -hex 32 (a JWT secret under 32 bytes is refused)
./prepare.sh            # builds the backend and the web clients with Gradle, and stages them in build/context
docker compose up -d --build --wait
python3 check.py        # checks it end to end
```

Then open http://localhost:8080: the landing page, with every web client. Sign in as one of the demo users (`admin`/`admin`, `jdoe`/`jdoe`).

`docker compose down` stops it; add `-v` to drop the database as well.

## How it is built

- **The image takes what Gradle built.** It contains the backend's distribution (with the TypeScript remote client inside) and the deployed web clients, copied by the [`Dockerfile`](Dockerfile) onto a Temurin 21 JRE. It has no JDK, Node or Android SDK.
- **Configuration comes from the environment.** [`entrypoint.sh`](entrypoint.sh) writes `config/application.toml` from the environment at start, so no secret goes into the image.
- **The secrets live in `.env`,** which git ignores and `.dockerignore` keeps out of the build context. Prometheus reads the token as a compose secret.
- **Startup order:** the first instance creates the tables and loads the demo data on an empty database, and the second waits for it to be healthy.
- **The backends believe nginx's `X-Real-IP`, and only nginx's** (`STORE_TRUSTED_PROXIES`, written to `server.trustedProxies`; ADR 0091). nginx has a fixed address, `172.30.0.10`, on a network with a fixed range, `172.30.0.0/24`. Trusting the whole range would trust its gateway too, and the direct ports (8081, 8082) come in through it, so a client there could tell any address it likes. If that range collides with a network of your machine, change the subnet, nginx's address and `STORE_TRUSTED_PROXIES` together.
- **The backends' own `/api/auth` limit is off** (at the root and under each context) (`auth.requestsPerMinute = 0`). Each backend would count only what reaches it, so nginx limits per client address for both together.
- **The remote view's limits per client address** are each backend's: `STORE_SESSIONS_PER_ADDRESS` (default 50) and `STORE_SESSION_INITS_PER_MINUTE` (default 60), written to `server.sessionsPerAddress` and `server.sessionInitsPerMinute`; `0` turns one off. `STORE_REQUIRE_TLS` (default `false`, since the setup is plain HTTP) writes `server.requireTls`: behind a TLS proxy, turn it on.
- **nginx passes the `Host` the browser sent, port included** (`$http_host`), and the scheme in `X-Forwarded-Proto`: the backend refuses a socket whose `Origin` is not its own host and port, and, with `requireTls`, one that did not come over TLS.

## What `check.py` checks

It needs only Python.
1. nginx answers, and both instances are ready.
2. Each instance sees the other on the mesh.
3. A sign-in through nginx works, and its token works on both instances.
4. A customer (`jdoe`) is refused a price change (403), and the admin's change of a price, made on one instance, is read on the other (the price is then put back).
5. After a sign-out on one instance, the other refuses the token.
6. The instances' mesh (`/cluster`, with or without a slash at the end) is not reachable through nginx.
7. nginx answers 429 to a burst on `/api/auth`.
8. Prometheus scrapes both instances.

The CI's `docker` job runs it on every pull request and on `main`, then runs the browser tests through nginx: `E2E_PORT=8080 E2E_REUSE=1 pnpm exec playwright test` in `br.com.wdc.kt.store.e2e`.

The images are pinned:
- `eclipse-temurin:21.0.13_9-jre-noble` (arm64 and amd64);
- `postgres:17.12`;
- `nginx:1.30.6`;
- `prom/prometheus:v3.16.0`.
