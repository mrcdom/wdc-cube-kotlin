# 0127. A view is registered and bound by its scope's emitter

- **Date:** 2026-12-25
- **Status:** Accepted; amends [0086](0086-the-remote-views-contract-is-generated-from-the-scopes.md) (what the generated emitter declares) and [0097](0097-the-typescript-bridges-names-are-the-clearest.md) (the React bindings' registration)

## Context

The view contract generated from the scopes ([0086](0086-the-remote-views-contract-is-generated-from-the-scopes.md)) gives each scope a state type (`XState`) and an emitter (`XEmitter`, with the scope's `CLASS_ID` and one method per event). The React bindings did not use the pair to tie a view to its scope:

- a view class named its state type and made its own emitter (`readonly send = new LoginEmitter(this)`), and was turned into a component by `BaseViewClass.FC(LoginViewClass, LoginEmitter.CLASS_ID)`, which put a `VIEW_ID` on it;
- the shell registered the components by that `VIEW_ID` (`bridge.registerComponents(...)`).

Nothing checked that the three agreed. A view could name one scope's state, make another scope's emitter and be registered under a third scope's id, and it compiled. Every view also repeated the same two lines.

## Decision

- **The emitter declares its scope's state.** The generator writes `declare readonly state: XState` in each emitter: a type the bridge reads, with no value at run time. The client's `EmitterClass<E>` and `StateOf<E>` name an emitter's class and the state it declares.
- **A view is registered by its emitter.** `bridge.register(LoginEmitter, LoginView)` registers a view class or a function component under the emitter's `CLASS_ID`. A view class typed by another scope's emitter does not compile: TypeScript compares the two by shape, and two scopes' emitters differ in their events and their state. `register(viewId, View)` stays for a view id with no emitter. `registerComponents`, `registerComponent`, the `ViewComponent` type and its `VIEW_ID` are removed.
- **A view class is typed by its emitter.** `BaseViewClass<E, S = StateOf<E>, P = ViewProps>`: its `scope` is the emitter's state, and `this.send` is the emitter bound to the view, made by the bridge once per mounted view. `BaseViewClass.FC` is removed: the bridge makes the component when the class is registered.
- **A function component binds itself by its emitter.** `bridge.bindView(props, LoginEmitter)` returns `{ scope, viewBinding, send }`, with `scope` typed by the state; `bindView<T>(vsid)` stays.
- **The browser view has an emitter of its own.** `BrowserEmitter` (exported by the React bindings) carries `BROWSER_VID` and `onAlertOk()`, since the browser's scope is the remote layer's and is not in a generated contract.
- **Panels do not change.** A panel (`BasePanelClass`) draws a piece of its parent's scope, is not registered, and still makes its own emitter.

## Consequences

- A view tied to the wrong scope is a compile error in the shell (unless the two scopes had the same events and the same state), not a screen that never draws or an event that reaches another scope.
- The Store's views lose the `send` line and the `FC` export; `index.tsx` registers each view with its emitter (the Home's with `HomeEmitter`).
- A page that wrote views for 0.5.0 changes its registration and its view classes when it moves to 0.6.0. The framework README's 0.6.0 notes say how.
