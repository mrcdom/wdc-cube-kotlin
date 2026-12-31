# 0169. Small forms settled by the review of the deviations

- **Date:** 2026-12-30
- **Status:** Accepted. Amends [0003](0003-places-declared-by-keys-classes.md), [0072](0072-the-root-of-the-place-tree-is-a-presenter.md) and [0090](0090-a-places-name-is-name.md) (a place is one class, `CubePlace`, and `CubeTreePlace` is gone), [0098](0098-what-the-platform-shapes-and-what-is-kept-on-purpose.md) (a place is no longer an interface), [0043](0043-the-presentation-calls-actions-the-repositories-stay-in-the-server.md), [0065](0065-the-actions-answer-and-record-alike-in-process-and-over-rest.md), [0095](0095-the-store-takes-the-better-form.md) and [0099](0099-a-presenter-reads-an-actions-failure-by-its-code.md) (`UnauthenticatedException` is gone), [0132](0132-an-address-may-take-the-place-of-the-current-history-entry.md) and [0144](0144-an-address-may-take-the-place-of-the-entries-back-to-where-a-place-began.md) (every bridge hears Back and Forward through `popstate`), and [0133](0133-the-client-tells-its-language-and-time-zone.md) and [0154](0154-an-action-run-in-the-process-reads-the-applications-clock.md) (`setClock(clock)` fixes only the instant). [0176](0176-what-the-platform-shapes-after-the-review-of-the-deviations.md) holds the lists of 0098 with its change. Amended by [0186](0186-the-registry-owns-the-invoker.md): there is no invoker before the registry starts (`registry.invoker()`).

## Context

A review compared each solution of the framework with the other form it could take, and kept a difference only when the platform forces it, when it is the same design in the language's idiom with no new concept for the reader, or when one form has a real problem. These forms did not pass:

- `SortTerm.ofWire` trimmed what came from the wire, so the action's codec re-checked the spaces on its own.
- A form field's value was taken even when the presenter that held the scope was released; only its reaction was guarded. A scope of no application ran the input off the turn.
- `setClock(clock, timeZone)` could also fix the zone. A test that fixed it saw a zone the client never sent, unlike production.
- A place was an interface, `CubePlace`, with a class for the tree, `CubeTreePlace`, and a private `GenericPlace` for an address that names no declared place: three types for one concept.
- The invoker served before the registry was started (`requireExactly`), so a call could reach a registry whose set of implementations was not checked.
- `UnauthenticatedException` was a domain failure that only tests threw; the API already says the same with `SESSION_EXPIRED`.
- The test contract of the actions, `Orders`, was written twice, six actions in each file.
- The Kotlin/JS bridge heard Back and Forward through `hashchange`, the TypeScript bridge through `popstate`.

## Decision

- **`SortTerm.ofWire` refuses a term with spaces around it.** The address still trims (`ofCode`), since a person types it, and `FormParam.asSort` trims each term before reading it.
- **A field's input runs under the guard of the presenter that holds the scope.** A scope knows its holder (`attachTo(app, owner)`); a segment or a row takes its parent's, and a scope held by a presenter not released keeps it. A released presenter takes nothing, a scope of no application refuses with `IllegalStateException`, and the address is published after every input. An event still runs under the guard of the presenter that bound it: a field's value has no binder, so it is the holder's.
- **`setClock(clock)` fixes only the instant.** The zone always comes from the client (`clientLocale`), in a test as in production.
- **A place is one class, `CubePlace`**: `CubePlace.root(...)`, `child`, `path`, `contains`, and `isUnresolved` for an address that names no declared place. `CubeTreePlace` is gone, and the presenter's factory is internal.
- **The invoker refuses a call before its registry has started**, with an `IllegalStateException` that says so.
- **`UnauthenticatedException` is removed.** A session no longer valid is the API's `SESSION_EXPIRED`.
- **One test contract of the actions, one action per file**, in `framework-api-sample`, an unpublished module ([ADR 0175](0175-the-structures-of-the-actions-get-their-codecs-generated.md)), shared by the tests of `framework-api` and the test fixtures of `framework-api-server`.
- **Every bridge hears Back and Forward through `popstate`.**

## Consequences

- An application that implemented `CubePlace` or used `CubeTreePlace` declares its places with `CubePlace.root(...)` and `child(...)`. The starter keeps `CubeTreePlace` until it moves to 0.6.0.
- A test that fixed the zone sets it as the client's (`setClientLocale`).
- `FormFieldTest` covers a released presenter, a scope of no application, the address after every input and a segment held by its parent's presenter; `ApiInvokerTest.anInvoker_doesNothingBeforeItsRegistryStarted` covers the invoker.
