# Contributing

Thanks for taking the time. This repository is a reference architecture: the framework (`fontes/br.com.wdc.kt.framework`, published on Maven Central as `io.github.mrcdom.wdc.kt:*`), the WDC Store demo that exercises it, and a starter project. Changes are judged by whether they keep it a good example to copy.

## Before you start

- **Read the documentation of the area you will touch** ([docs/](docs/README.md)): architecture, Cube framework, persistence, security. Where a document and the code disagree, the code is right — fix the document in the same change.
- **Read the [decision records](docs/adr/README.md).** Several choices depart on purpose from common practice (no secured repositories, the repositories not served over HTTP and access control only in the actions' implementations, actions run one at a time…). A change that goes against a record supersedes it with a new one, saying why.
- **For anything bigger than a fix, open an issue first** to agree on the approach.

## Build and test

JDK 21; Gradle comes with the wrapper. Everything runs from `fontes/`.

```bash
cd fontes
./gradlew test                 # the JVM tests (needs network; not --offline)
./gradlew build                # what CI checks: every target's tests (JS and Wasm in a headless Chrome, iOS on the
                               # simulator on macOS), the suite again on an embedded PostgreSQL, the Android lint, the public API
```

- **Browser tests** of the web clients against a real backend: see [the e2e README](fontes/br.com.wdc.kt.store/br.com.wdc.kt.store.e2e/README.md).
- **Going deeper than the build does** ([the tests' README](fontes/br.com.wdc.kt.store/br.com.wdc.kt.store.tests/README.md)): the generated tests (contract, hostile input, injected faults) take `-PpropertyTries=2000` to try more cases, and `mutation.sh` runs mutation testing (PIT) over the framework's and the Store's classes. Neither is part of the build.
- **Two instances behind nginx**, with PostgreSQL and Prometheus, checked end to end: see [the Docker README](fontes/br.com.wdc.kt.store/br.com.wdc.kt.store.docker/README.md).
- **The TypeScript projects** (the client, the three bridge packages and the browser checks) are one pnpm workspace: in `fontes/`, `pnpm install`, then `pnpm -r run typecheck`, `pnpm -r run format:check` and `pnpm -r run lint` (Oxlint), as the CI does.
- **The starter:** `./gradlew build` in [starter/](starter/README.md).

`./gradlew test` does not compile the targets outside the JVM; before calling a change done, run `./gradlew build`.

## What a change should carry

- **Tests** that would fail without it. A new test that suspends runs under `runTest` (`fun x() = runTest { … }`), which also fails it for a failure nobody caught, such as the late one of a load: one under a `TestHost` needs it. A property test, whose number of cases may go past the limit of `runTest` (60 s), runs under `runBlocking`. What it waits for off its own coroutine, it waits for in real time (the Store's `inRealTime`): a `delay` under `runTest` is virtual. A JUnit test method returns nothing (not `fun x() = runBlocking { … }`, which returns what its block does): JUnit leaves out a method that returns a value, and the build fails on the warning it gives.
- **The documentation** it changes, in the same pull request: the architecture documents, the module's README, and — for the framework — a row in the release notes of the next version ([fontes/br.com.wdc.kt.framework/README.md](fontes/br.com.wdc.kt.framework/README.md)), saying whether it breaks anything and what to do, and the version's summary in [CHANGELOG.md](CHANGELOG.md). A decision that shapes the architecture gets a [record](docs/adr/README.md).
- **The generated files**, when their source changes: a UI text goes into the same file of every language (`catalog/<language>/common.json` or `kotlin.json`, in `:store-i18n`), then `./gradlew :store-scripts:generateMessages`; a design token into `tokens.json`, then `:store-scripts:generateDesignTokens`; a schema change into `DBCreate` and a numbered migration, then `:store-scripts:generateJooqSchema`. Commit what they write: tests fail while a generated file is out of date.
- **The public API dump**, when the framework's API changes: `./gradlew updateKotlinAbi`, and commit the `api/` files. `checkKotlinAbi` (in `check`) fails on an unrecorded change.
- **US English** in everything versioned: code, comments, KDoc, messages, tests, documentation, screen texts. Currency `$`, decimal point, dates MM/DD/YYYY in the views.

## Conventions worth knowing

- Scopes declare their events (`val onBuy = event(1)`); presenters only make scopes and bind the events in the constructor, and the method an event runs carries its name (`scope.onBuy.bind { onBuy() }`).
- The presentation reaches data only through the server's actions (the contracts in `:store-api`, run on `StoreApplication.actions` through the helpers in `StoreActionCalls.kt`); the repositories stay in the server ([ADR 0043](docs/adr/0043-the-presentation-calls-actions-the-repositories-stay-in-the-server.md), [ADR 0045](docs/adr/0045-an-action-is-a-rest-route-declared-in-a-contract-module.md)). A new action is a class with its contract in the package of its subject, listed in `StoreApi.ALL`, with its implementation in `:store-api-impl`.
- Calls with two or more arguments pass them by name, one per line.
- Scopes that make up the same screen live in the same file.

The decision records and [architecture-cube.md](docs/architecture-cube.md) give the reasons.

## Pull requests

One topic per pull request, against `main`, with the CI green: `main` takes changes only through a pull request whose checks passed, and a branch is built by its pull request, not by its pushes. Describe what changed and how it was verified. Security problems are not reported in pull requests or issues: see [SECURITY.md](SECURITY.md).
