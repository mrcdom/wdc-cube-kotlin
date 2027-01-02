# 0205. The TypeScript contract gives each scope's id apart from its emitter

- **Date:** 2027-01-02
- **Status:** Accepted; amends [0086](0086-the-remote-views-contract-is-generated-from-the-scopes.md)

## Context

A page registers every view at its start, each under its scope's `CLASS_ID`. In the TypeScript contract the id was only a static field of the emitter, so naming a scope brought its whole emitter, with every event it sends: a bundler does not take a static field without its class.

For a page whose views come with it that costs nothing, since each view brings its emitter anyway. An application that loads its modules' views on demand still carried every emitter in its first script. One with 76 scopes measured 36.5 kB, about 0.5 kB each, growing with every screen.

## Decision

**Beside each unit's file, the TypeScript contract has one with the ids alone.** `CartScope.ts` has `CartScope.id.ts` beside it, with one constant per scope of the unit: `CartId`, `CartItemId`. The unit is the source file, as for the emitters, so `Dialogs.id.ts` has the ids of the two dialogs. It imports nothing.

A page registers a view that comes on demand under it: `bridge.register(CartId, View)`. The bridges already took an id.

`CartEmitter.CLASS_ID` stays, with the id written in it. A view that comes with the page is still registered under its emitter, which in React also checks a view class against its scope.

## Consequences

- A page's first script grows by an id per screen, not by an emitter. The emitter comes with the view that sends its events.
- The id is declared once, in the Kotlin scope: both files are generated from it, and the guard test fails while one is stale.
- Two scopes of one simple name in different packages keep their ids apart, each at its package's path.
- In React, a view class (`BaseViewClass`) is bound by its registration, under its emitter. One that comes on demand is exported as a function component.
- The Kotlin/JS contract has no such file. Its `CLASS_ID` is a `const val`, which the compiler writes where it is read, so naming a scope there brings no emitter.
- The WDC Store's client registers its views under their emitters: they come with the page.

## Alternatives considered

- **One file with every id.** It would have to tell scopes of one name apart, and every new screen would change it.
- **One object that holds the ids.** Whether a page carries only those it names would depend on its bundler and on minification.
- **The emitter reading the constant.** One more import in each unit, for a value that is generated in both places.
