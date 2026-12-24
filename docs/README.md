# Documentation

- [architecture.md](architecture.md) — Overview of the project architecture (layers, modules, multiplatform, patterns)
- [architecture-cube.md](architecture-cube.md) — Cube framework — transactional navigation mechanism and presenter lifecycle
- [architecture-cube-compose.md](architecture-cube-compose.md) — Cube + Compose Multiplatform integration (bridge, revision counter, safeCall, slots, the view catalog)
- [architecture-react.md](architecture-react.md) — React architecture with a remote view (presenters on the server)
- [remote-protocol.md](remote-protocol.md) — The remote view's protocol between host and client over WebSocket: identifiers, handshake and cipher, messages, codes, storage, reconnection, constants
- [architecture-persistence.md](architecture-persistence.md) — Persistence architecture: repositories, criteria, projection, transactions, and the HTTP API of the presentation's actions
- [security-architecture.md](security-architecture.md) — Security architecture: trust boundaries, authentication (challenge, JWT, sessions), authorization of the actions, limitations
- [running-several-instances.md](running-several-instances.md) — Several backend instances behind one address: what they share, what each keeps in memory, how to route
- [adr/](adr/README.md) — Architecture decision records: why the architecture is the way it is, and what was weighed

## Beside the code

What a module is and how to run it is in its own README. The ones a reader of these documents is most likely to want:

- [The framework](../fontes/br.com.wdc.kt.framework/README.md) — its modules, their coordinates, and the release notes of each version (what changed, whether it breaks anything, what to do).
- [The remote view protocol's specification](../fontes/br.com.wdc.kt.framework/br.com.wdc.kt.framework.cube.remote/conformance/README.md) — the rules a host and a client follow, with the shared fixtures that check them.
- [The native views](../fontes/br.com.wdc.kt.store/br.com.wdc.kt.store.view.native/README.md) — web (React in Kotlin/JS), iOS (UIKit) and Android (Views), written by hand over the same presenters.
- [The tests](../fontes/br.com.wdc.kt.store/br.com.wdc.kt.store.tests/README.md) — the suite on H2 and PostgreSQL, the generated cases (hostile input, fault injection) and mutation testing.
- [The browser tests](../fontes/br.com.wdc.kt.store/br.com.wdc.kt.store.e2e/README.md) and [the Docker setup](../fontes/br.com.wdc.kt.store/br.com.wdc.kt.store.docker/README.md) — the web clients against a real backend, and two instances behind nginx.
- [Design tokens](../fontes/br.com.wdc.kt.store/br.com.wdc.kt.store.design/README.md) and [the texts of the screens](../fontes/br.com.wdc.kt.store/br.com.wdc.kt.store.i18n/README.md) — one source each, for every view technology.
- [The starter](../starter/README.md) — a small project to copy, with the same architecture.
