# 0126. The TypeScript bridge's packages are named for this project

- **Date:** 2026-12-25
- **Status:** Accepted; replaces the npm names that the 0.5.0 release gave the bridge, cited in [0010](0010-server-driven-remote-views.md) and [0097](0097-the-typescript-bridges-names-are-the-clearest.md)

## Context

The remote view's TypeScript client went to npm in 0.5.0 as `wdc-cube-remote-bridge` (the protocol's client) and `wdc-cube-remote-bridge-react` (its React bindings).

The `wdc-cube-*` names on npm belong to the Cube framework written in TypeScript (`wdc-cube`, `wdc-cube-react`, `wdc-cube-solid`, `wdc-cube-angular`, `wdc-cube-webc`, `wdc-cube-test`, from the repository `wdc-cube-typescript`). Those packages run the presenters in the page. The bridge runs no presenter: it draws scopes whose presenters run on this framework's server. Under the same prefix, and with `wdc-cube-remote-bridge-react` next to `wdc-cube-react`, the bridge reads as one more package of that framework.

The bridge's source is kept and versioned in this repository, and it evolves with this framework's remote host.

## Decision

- **The packages are named for this project:** `wdc-cube-kotlin-remote-bridge` and `wdc-cube-kotlin-remote-bridge-react`. They replace the names of 0.5.0 from 0.6.0 on.
- **The old names are deprecated, not removed.** When 0.6.0 is published, both old names get an npm deprecation that points to the new ones. Whoever installs 0.5.0 keeps it and sees the notice.
- **The source keeps its folders** (`remote.bridge.typescript`, `remote.bridge.typescript.react`); only the package names change, with every import, alias and lockfile that uses them. The view contract's generator writes the new name in the files it generates.

## Consequences

- A page that used 0.5.0 changes its dependency and its imports to the new names when it moves to 0.6.0. The API is that of 0.6.0, with no other change because of the names.
- npm's trusted publishing is set per package, so the two new names have to be set up on npmjs.com before the workflow can publish them. The framework README's "Publishing" section says how, and gives the deprecation of the old names.
- The 0.5.0 release notes, and the records written before this one, keep the names that were published then.
