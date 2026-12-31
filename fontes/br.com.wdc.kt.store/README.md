# WDC Store

Modules of the WDC Store application, organized in layers: domain, persistence, presentation and views.

## Modules

### Domain and Data

- [br.com.wdc.kt.store.domain/](br.com.wdc.kt.store.domain/) — Entities and repository interfaces (KMP)
- [br.com.wdc.kt.store.api/](br.com.wdc.kt.store.api/) — The contracts of the presentation's actions, with the structures they answer (KMP)
- [br.com.wdc.kt.store.api.impl/](br.com.wdc.kt.store.api.impl/) — What the server does for each action, over the repositories (JVM)
- [br.com.wdc.kt.store.api.rest/](br.com.wdc.kt.store.api.rest/) — The HTTP API: each action at its own route, and its document (JVM)
- [br.com.wdc.kt.store.api.client/](br.com.wdc.kt.store.api.client/) — HTTP client of the actions, with one transport per platform (KMP)
- [br.com.wdc.kt.store.persistence/](br.com.wdc.kt.store.persistence/) — Persistence layer:
  - [persistence.impl/](br.com.wdc.kt.store.persistence/persistence.impl/) — Repositories on jOOQ, for H2 and PostgreSQL (JVM)
- [br.com.wdc.kt.store.scripts/](br.com.wdc.kt.store.scripts/) — Database creation and migration scripts, and the generators of jOOQ classes, design tokens and UI texts (JVM)

### Design and Texts

- [br.com.wdc.kt.store.design/](br.com.wdc.kt.store.design/) — Design tokens (colors, spacing, radii, type) for every view technology, generated from `tokens.json` (KMP)
- [br.com.wdc.kt.store.i18n/](br.com.wdc.kt.store.i18n/) — UI texts in en-US and pt-BR for every view technology, generated from `catalog/<language>/` (KMP)

### Presentation

- [br.com.wdc.kt.store.presentation/](br.com.wdc.kt.store.presentation/) — Shared presenters, their scopes, keys and calls (KMP)

### Views

- [br.com.wdc.kt.store.view.compose/](br.com.wdc.kt.store.view.compose/) — Compose Multiplatform views, with the web, desktop, Android and iOS apps — [architecture](../../docs/architecture-cube-compose.md)
- [br.com.wdc.kt.store.view.remote/](br.com.wdc.kt.store.view.remote/) — Remote view: the presenters run on the server (the host), and a client paints their scopes over a WebSocket — React in TypeScript and React in Kotlin, and a load test — [architecture](../../docs/architecture-react.md)
- [br.com.wdc.kt.store.view.native/](br.com.wdc.kt.store.view.native/) — Native views per platform (React/MUI in Kotlin/JS, Android Views, UIKit)

### Server and Tests

- [br.com.wdc.kt.store.backend/](br.com.wdc.kt.store.backend/) — Javalin server: the HTTP API, the products' images, the remote view's host, the published web clients and the landing page
- [br.com.wdc.kt.store.tests/](br.com.wdc.kt.store.tests/) — Integration tests (on H2 and PostgreSQL), the hostile-input and fault-injection properties, and the mutation-testing script
- [br.com.wdc.kt.store.e2e/](br.com.wdc.kt.store.e2e/) — Browser tests of the web clients against a real backend (Playwright)
- [br.com.wdc.kt.store.docker/](br.com.wdc.kt.store.docker/) — Two instances on the mesh behind nginx, with PostgreSQL and Prometheus (Docker compose)
