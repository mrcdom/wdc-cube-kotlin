# 0130. The TypeScript projects are one pnpm workspace

- **Date:** 2026-12-26
- **Status:** Accepted

## Context

The repository has five TypeScript projects: the remote bridge's protocol client (`remote.bridge.typescript`), its React and Solid sides, the WDC Store's React client (`remote.react.typescript`) and the browser checks (`br.com.wdc.kt.store.e2e`). Each had its own `package-lock.json`, installed by `npm ci` in its own folder.

The projects depend on each other, and npm alone did not say so:

- the React and Solid sides linked the protocol client with `file:../remote.bridge.typescript`, and their `build` and `test` scripts built it first with `npm --prefix ../remote.bridge.typescript run build`;
- the client imports the bridges from their sources. Those sources need the bridge's own `node_modules` (the `@noble` packages), which the client's `postinstall` made with `npm ci --prefix ../../../../…/remote.bridge.typescript`;
- Dependabot listed four of the five folders (the Solid side was missing), and the CI installed each folder on its own.

## Decision

- **One pnpm workspace in `fontes/`.** `fontes/pnpm-workspace.yaml` lists the five projects. `fontes/package.json` names pnpm's version (`packageManager`), which the CI installs (`pnpm/action-setup`), and one lockfile, `fontes/pnpm-lock.yaml`, replaces the five `package-lock.json`. `pnpm install` in `fontes/` installs every project.
- **The links are declared.** The React and Solid sides take the protocol client as `workspace:*`, and the client takes both the protocol client and the React side the same way. Their scripts build the core with `pnpm --filter wdc-cube-kotlin-remote-bridge run build`. The client's `postinstall` is gone.
- **The workspace says what may run at install.** pnpm runs no install script that the workspace does not allow, and none of the projects needs one since the client bundles with Vite. `permissions` denies `solid-js` its agent skills, which nothing here installs.
- **The published packages are what they were.** `pnpm pack` writes the core's version in place of a `workspace:*` link. `publish-npm.yml` installs the workspace, packs each package with pnpm and publishes the tarball with npm, so trusted publishing and provenance stay npm's. `scripts/verify-npm.mjs` packs with pnpm too, and installs the tarballs with npm into a project outside the repository, as a consumer would.
- **The CI and Dependabot follow.** The `typescript` job installs the workspace once and runs every project's `typecheck`, `format:check` and `lint` with `pnpm -r`, each project with the Prettier it declares, resolved by the lockfile. The browser and Docker jobs run Playwright through the workspace. Dependabot watches `/fontes`, so all five projects get updates, the Solid side included.

## Consequences

- A clone installs every TypeScript project with one command, and a dependency is resolved once for all of them.
- The CI checks formatting with the same Prettier the projects use, so Prettier's version in `build.yml` no longer has to follow Dependabot by hand.
- Whoever works on the TypeScript projects needs pnpm, at the version `fontes/package.json` names. Whoever installs the bridge from npm does not.
- The Kotlin/JS and Kotlin/Wasm modules keep their own installs, made by Gradle (`kotlin-js-store`).
