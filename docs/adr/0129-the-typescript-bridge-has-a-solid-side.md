# 0129. The TypeScript bridge has a Solid side

- **Date:** 2026-12-25
- **Status:** Accepted

## Context

The remote view's TypeScript client is split in two packages: the protocol's client, with no UI technology (`wdc-cube-kotlin-remote-bridge`), and its React bindings (`wdc-cube-kotlin-remote-bridge-react`). A page written in Solid had to bind each view to its scope by hand, with nothing that told the client's collector when a view enters and leaves the screen.

Solid draws again only what reads a value that changed, while the client changes each scope in place and calls one `forceUpdate` for the whole view. The React bindings answer that call by drawing the view again; Solid needs to know which fields changed.

## Decision

- **A third package, `wdc-cube-kotlin-remote-bridge-solid`** (`remote.bridge.typescript.solid`), for Solid 2. Both `solid-js` (^2.0.5) and the protocol's client are its peer dependencies. It holds no JSX and uses nothing of `@solidjs/web`: the shell compiles its own views.
- **The React side's method names.** `register(Emitter, View)`, `bindView(props, Emitter)` and `bindView<T>(vsid)`, `createView`, `createBrowserView`, `configure`, `submit`, `setFormField`, `BrowserEmitter` ([0127](0127-a-view-is-registered-and-bound-by-its-scopes-emitter.md)). A view contract generated for one side works with the other. Solid has no view classes, so `register` takes a function component, and `bindView` is called from one.
- **Each scope is a store.** The first component that binds a view makes a Solid store from a copy of its scope, and the binding's `forceUpdate` reconciles the store with a new copy. A patch that changes one field draws again only what reads that field. Every component bound to the same vsid reads the same store. The store is a copy, so what a view writes into it never reaches the scope the client keeps.
- **The view is on screen while a component draws it**, counted per vsid: from `bindView` until the component is disposed (`onCleanup`), and the client's collector is told when the first one comes and the last one goes. Binding a view the host released throws: its parent drew a view its own scope no longer names.
- **The conformance runner is shared.** The client runner of the conformance fixtures moves from the protocol client's conformance test to a module of its own (`test/ClientRunner.ts`). The Solid side's test runs one fixture (`client/13-scope-patch.json`) with views on screen, and checks that the content view's store follows its scope, field by field, and that a patch draws again only what reads a field it changed.
- **It is published with the other two**, at the framework's version, from 0.6.0: the CI lints, tests and packs it on every pull request, and `publish-npm.yml` publishes it after the protocol's client.

## Consequences

- A Solid page draws remote views with the same contract as a React page, and draws again only what changed.
- The WDC Store's clients do not use it; its tests, and the packed package installed into another project (`scripts/verify-npm.mjs`), are what exercise it here.
- The new name is a new package on npm: its first version goes out by hand and its trusted publisher is then set up, as for the renamed ones ([0126](0126-the-typescript-bridges-packages-are-named-for-this-project.md)).
