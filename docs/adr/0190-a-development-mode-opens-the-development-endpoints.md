# 0190. A development mode opens the development endpoints

- **Date:** 2026-12-31
- **Status:** Accepted.

## Context

The web clients' watch scripts rebuild a client and the open page has to reload; load tests need a known database at the start and the server's heap before and after each round. The reference implementation of this design has endpoints for these, registered only in a development mode; the backend had none.

## Decision

- **`server.devMode`** (default `false`) turns the development mode on. `BackendServer` reads it at the start (`BackendServer(port, devMode, cors)`) and, after the mesh's route, registers four controllers of the package `br.com.wdc.store.backend.controller`:
  - `DevReloadController`: the socket `/__dev/ws` (on connect it sends `{"type":"version","context":…,"version":…}` for the `context` the query names, `*` without one) and `POST /__dev/notify?context=<name>`, which raises that context's version, sends `{"type":"reload",…}` to every open socket and answers `{"status":"ok","context":…,"version":…}`. The sockets are dropped on the server's clean-up.
  - `DevDbResetController`: `POST /__dev/db-reset` runs `DBCreate().withReset()` over the store's `DSLContext` and answers `{"status":"ok"}`.
  - `DevHeapController`: `GET /__dev/heap` answers `usedBytes`, `maxBytes` and `committedBytes` of the heap.
  - `DevGcController`: `POST /__dev/gc` asks for a collection twice (waiting 4 s, then 1 s) and answers `gcRequested`, `usedBytes` and `maxBytes`.
- **None asks for authentication.** The key belongs in `application.local.toml`; the versioned `application.toml` never turns it on, and `application.example.toml` documents it.
- The single-page fallback leaves `/__dev/` alone: without the mode, those paths are 404.

## Consequences

- A developer's watch script can reload the open pages, and a load test can reset the data and read the heap.
- With the mode on, anyone who reaches the port can wipe the data: the security document lists it among the known limitations.
