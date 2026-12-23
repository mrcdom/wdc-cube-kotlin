# 0089. The host says which views exist

- **Date:** 2026-12-23
- **Status:** Accepted; amended by [0097](0097-the-typescript-bridges-names-are-javas-and-kotlins-best.md): the TypeScript collector hears `unmount(vsid)`, and neither collector drops the browser's view

## Context

The client keeps a binding (scope and listeners) for each view the host sends. Two things removed bindings:

- **What the host said.** A view the host lists in `releasedViews`, or leaves out of the `activeViews` it sends after a reconnection (ADR 0070), goes at once, or as soon as it leaves the screen.
- **A collection of the client's own.** A view that left the screen went to a waiting list, and a timer dropped it a few seconds later, unless something held it. A technology binding held a view it kept alive without drawing it (`holdView` in TypeScript, `useHold` in Kotlin). A scope that named another view's id in its state held that view automatically (`ViewBinding.getReferencedViewIds`). A view the host sent again while it waited came back from the list (`recover`).

These are two criteria for the same question. The collection by time could drop a view the host still had and could send again, with only a patch (ADR 0083). The client then had no base to apply it to. The holds existed only to stop that, and each technology had to remember to call them.

In the 8.39 round, Java ported the client collector without the timed collection (its item 4.1). The server is the authority on which views exist, and the client drops only what the server told it to drop. Kotlin agrees.

## Decision

**The client drops a view's binding only when the host releases it.** A released view goes at once, or, if it is on screen, as soon as it leaves the screen. A view that leaves the screen without being released stays: the host may still send it, and show it again. This is the same in the TypeScript bridge and the Kotlin bridge, and the same as in Java's clients.

What goes away:

- the timed collection, its waiting list and `recover`;
- the holds: TypeScript `Bridge.holdView`, `ReactViews.useHold`, `ViewGarbageCollector.hold`/`release`/`updateAutoHolds`; Kotlin `RemoteBridge.hold`/`release` and `useHold`;
- the automatic hold through view ids in a scope: TypeScript `ViewBinding.getReferencedViewIds` and the Kotlin equivalent.

`ScopeCoordinator.findView` keeps its name and only finds a view in the map: it no longer brings one back from the waiting list.

What stays: `mount` and `mark` (the view enters and leaves the screen), `released` (`releasedViews`), `active` (`activeViews`, which now looks only at the views in the map) and `sent` (a view the host sends again loses its released mark).

The conformance fixtures cover both halves of the rule. `client/16` and `client/18` cover views released off the screen, and `client/22` covers a view released while on screen, dropped when it leaves. `client/23` states the new half: a view that leaves the screen without being released stays, and a later change to it (a patch) finds it. No fixture step lets time pass, so a client with a timed collection passes it too; the collector's unit tests (`ViewGarbageCollectorTest`, `viewGarbageCollector.test.ts`) are what fail on one.

## Consequences

- One criterion, the host's. A patch always finds the view it changes, because the client never drops a view the host still has.
- A technology binding has nothing to hold or release. A view drawn inside another one, or one kept off the screen, needs no call.
- The client keeps every view the host keeps. Its memory follows the host's: a presenter that lives keeps its view on both sides, and one that is released frees it on both sides. A client that missed a release (on a socket that went away) is covered by `activeViews` after the reconnection (ADR 0070).
- A binding a technology makes for an id the host never sends, or already released, is no longer dropped by a timer: it stays until the next `activeViews`. The bindings come from the ids the host sends, so this needs a technology that makes up an id.
- The views on screen are a set, not a count: a view drawn twice in one page leaves the set at the first unmount. A view the host released then goes at the first unmount; one it did not release stays anyway.
- The public API of both bridges loses the hold calls listed above. This is a breaking change for a technology binding that called them. It lands in 0.6.0, which is not out yet. The Store's views called none of them.

## Status notes

- ADR 0070 described the client's own collection as covering the views it stopped showing. That collection is gone: only `releasedViews` and `activeViews` drop a view.
