# 0186. The registry owns the invoker

- **Date:** 2026-12-31
- **Status:** Accepted. Amends [0173](0173-one-authenticator-in-the-registry-and-the-session-in-the-transport.md) (the registry takes the transactions too), [0174](0174-the-framework-serves-the-actions-and-no-rest-toolkit.md) (`ApiDispatcher(registry, tasks)` and `JavalinApiRoutes.configure(config, prefix, registry, dispatcher)`), [0169](0169-small-forms-settled-by-the-review-of-the-deviations.md) (there is no invoker before the registry starts) and [0185](0185-the-backend-starts-in-the-reference-shape.md) (`StoreApiImpls.invoker` and `invokerOf` are gone). Corrected to the reference's form: a write that keeps its own transactions is registered with `registerOwnTransactions`, `requireExactly` names the action in each entry of its failure, and `LocalActionRunner` takes the session before `throughCodecs`.

## Context

An action was done in two objects made apart: the registry (`ApiRegistry(authenticator)`), which held the implementations and the authenticator, and the invoker (`ApiInvoker(registry) { transactions }`), made by anyone, as many times as wanted, with the transactions it was given. The dispatcher took an invoker and a list of contracts (`ApiDispatcher(invoker, contracts, tasks)`), started the registry with that list, and the web server's routes took the dispatcher and a base (`JavalinApiRoutes.configure(config, dispatcher, base)`). The Store made an invoker of the server's registry on every read (`StoreApiImpls.invoker`, `invokerOf`) and set the languages on each, and its authenticator was a public value (`StoreApiImpls.AUTHENTICATOR`). The reference implementation of this design has the registry make its one invoker.

## Decision

The registry owns the invoker.

- **`ApiRegistry(transactions, authenticator)`** takes the transactions of the module the implementations write to, and the authenticator. `register`, `registerOwnTransactions` and `requireExactly` answer the registry, so the calls chain. **`register(contract, factory)`** registers an implementation; **`registerOwnTransactions(contract, factory)`** registers that of a write that keeps its own transactions and runs inside none of the invoker's (the sign-in's, whose refusal must still count the failure and spend the nonce). It is a method of its own, not a flag of `register`: every action that keeps its own is listed where it is registered under that name.
- **`requireExactly(declared)` names what does not match** by contract and action: each entry without an implementation, not declared, or whose reports disagree with its action is `GET /orders/{orderId} (OrderQuery)`, and each pair at one method and route is `POST /orders (PlaceOrder, OtherOrder)`, sorted. The same contract listed twice in `declared` is one action, not two at one route.
- **`requireExactly(declared)` makes the invoker,** once, and `invoker()` hands it out; before the start it is refused (`IllegalStateException`, "requireExactly was not called"). The constructor of `ApiInvoker` is internal: no one else makes one.
- **The languages are set on the invoker,** `invoker().locales = ApiLocales.of(…)` (a property: Kotlin's form of a getter and setter pair).
- **`ApiDispatcher(registry, tasks = null)`** answers the contracts of a registry that has started, through its invoker. It no longer takes a list of contracts, nor starts the registry.
- **`JavalinApiRoutes.configure(config, prefix, registry, dispatcher)`** publishes the registry's actions at `<prefix>/api`; `prefix` is `""` or a frontend context. `RestTestServer(registry, dispatcher, prefix)` does the same for a test.
- **The Store's actions:** `StoreApiImpls.registry(authenticator)` makes a started registry over `StoreTransactions` and sets its invoker's languages; `start(cleanUp)` gives it the `AuthenticationService`'s authenticator, written in place; `actions(session, clientAddress, locale, clock)` is the runner of a presentation in the process (the remote views, the tests' application), which looks up `REGISTRY` at each call.
- **`LocalActionRunner(invoker, session, throughCodecs, clientAddress, locale, clock)`,** in that order. The session is a function asked at each call (`() -> ApiSession`), so its holder may make it after the runner; the parameters after the invoker have defaults, in place of the reference's overloads. A missing answer, where the action promises one and it is not bytes, fails as "`POST /orders (PlaceOrder)` answered no body, and its answer is not optional"; the call's time starts once the contract is checked. The action's name is read by one internal helper of `framework-api-server` (`ActionContract.actionName`), since the contract, in common code, cannot ask for its enclosing class. `invoker`, `invokerOf` and `AUTHENTICATOR` are gone.

## Consequences

- There is one invoker per registry, and one place sets its languages: a test that wants other transactions or another authenticator makes a registry of its own.
- A dispatcher of a registry that has not started fails when it is made; a test that registered without starting now calls `requireExactly`.
- A breaking change of 0.6.0 of `framework-api-server` and `framework-rest`, in its notes and the changelog.
