# WDC Cube Kotlin — WDC Store Demo

[![Build](https://github.com/mrcdom/wdc-cube-kotlin/actions/workflows/build.yml/badge.svg)](https://github.com/mrcdom/wdc-cube-kotlin/actions/workflows/build.yml)

Demo application for the **Cube MVP** framework in Kotlin Multiplatform, with three view modalities:

- **Compose Multiplatform** — presenters on the client (Desktop, Android, iOS, Web/WASM)
- **Native** — presenters on the client with native UI per platform (Android Views, UIKit, React/MUI)
- **React (Remote View)** — presenters on the server over WebSocket, with two clients that only draw: one in TypeScript, one in Kotlin/JS

The demo is the **WDC Store**; its code follows the name — packages `br.com.wdc.store`, Gradle modules `:store-*`, classes `Store*`, the `STORE_WORKDIR` variable and the `wedocode-store` database. Until 0.5.0 it was the Storefront, with identifiers in `shopping`: a database from then (`wedocode-shopping.mv.db`) is used again by renaming the file, and the mobile apps install as new apps (their ids changed).

**Documentation:** [Overview](docs/architecture.md) · [Cube Framework](docs/architecture-cube.md) · [Cube + Compose](docs/architecture-cube-compose.md) · [React View](docs/architecture-react.md) · [Persistence](docs/architecture-persistence.md) · [Security](docs/security-architecture.md) · [Several instances](docs/running-several-instances.md) · [Decision records](docs/adr/README.md)

**Contributing:** [CONTRIBUTING.md](CONTRIBUTING.md) · **Security:** [SECURITY.md](SECURITY.md) · **Changes:** [CHANGELOG.md](CHANGELOG.md) · **License:** [MIT](LICENSE)

**Starting your own application?** Copy [starter/](starter/README.md): the smallest Cube application (a task list with a detail, in the browser, and a small backend), with its tests.

## Structure

```
wdc-cube-kotlin/
├── docs/                  ← Architecture documentation
├── fontes/                ← Source code (Gradle project)
├── iosApp/                ← Xcode project (host of the Compose iOS app)
└── starter/               ← The smallest Cube application, to copy (Gradle project of its own)
```

- [fontes/](fontes/) — Gradle project with all modules
- [docs/](docs/) — Architecture documentation
- [iosApp/](iosApp/) — Xcode project that runs the Compose app on iOS (the native UIKit app has its own, in `view.native/native.ios`)
- [starter/](starter/) — A starting point for a new application

## Prerequisites

- JDK 21
- Gradle 9.9.1 (via wrapper)
- Android SDK, platform 37 (Android Studio installs it): Gradle needs it to configure the build, whatever is run
- Xcode 16+ (for iOS)
- Node.js (for the React client and the browser tests)

## How to run

```bash
cd fontes

# React client bundle, into work/deployment/remote.react.typescript, served by the backend (not versioned: build it
# once, and again after changing the client)
pnpm install && pnpm --filter wdc-store-react run build

# Configuration: work/config/application.toml is versioned, with no secret and no development setting; those go in
# work/config/application.local.toml (ignored by git). Without security.jwt.secret, the first
# start makes a key and keeps it in work/config/jwt.secret. For several instances, set [security] jwt.secret in
# work/config/application.local.toml (ignored by git): 32 bytes or more (openssl rand -hex 32)

# Backend (port 8080): http://localhost:8080/ is a landing page that lists the deployed clients and links to them
# Demo users, each with the login as password: admin (administrator), jdoe and jroe (customers)
./gradlew :backend:run

# Desktop
./gradlew :view-compose-desktop:run

# Web (port 8082)
./gradlew :view-compose-web:wasmJsBrowserDevelopmentRun

# Android
./gradlew :view-compose-android:assembleDebug

# Tests (the whole check: ./gradlew build; going deeper — more generated cases, mutation testing — in
# br.com.wdc.kt.store.tests/README.md)
./gradlew test

# Browser tests of the web clients against a real backend (see br.com.wdc.kt.store.e2e/README.md)
(cd br.com.wdc.kt.store/br.com.wdc.kt.store.e2e && ./prepare.sh && pnpm exec playwright install chromium && pnpm exec playwright test)

# Two instances behind nginx, with PostgreSQL and Prometheus: prepare.sh, a .env with three secrets,
# docker compose up (the steps are in br.com.wdc.kt.store.docker/README.md)
```

The CI ([`.github/workflows/build.yml`](.github/workflows/build.yml)) runs `./gradlew build`, the TypeScript checks, the browser tests, the starter's build and the Docker compose setup (two instances behind nginx, checked by `check.py` and the browser tests) on every pull request and on what reaches `main`, and the iOS simulator tests on the main branch, weekly and on demand.

For **iOS**, open `iosApp/StoreiOS.xcodeproj` in Xcode and run it on the simulator (the Compose app; see [iosApp/README.md](iosApp/README.md)).
