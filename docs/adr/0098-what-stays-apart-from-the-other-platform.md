# 0098. What stays apart from the other platform

- **Date:** 2026-12-23
- **Status:** Accepted

## Context

The same framework runs on the JVM in Java, and the two keep one architecture: where they differ by a choice of solution, both take the better one ([ADR 0085](0085-one-name-for-each-public-concept-in-both-frameworks.md) did it for the names). Some differences come from the platform or from the form of the language, and a few were weighed and kept on purpose. The Java framework writes its side down in its ADR 0069. This record writes down Kotlin's, so that a later comparison does not take them for choices still open.

The comparison of 2026-12-23 also found differences that are neither: there, both sides take one form, and they are not listed here. A presenter checks the API's error code of an expired session, as in Java; a released presenter's dialogs leave at once, as in Kotlin; and the owner key of the idempotent writes, the body's hash and a few internal names of the remote host are aligned.

## Decision

### Forced by the platform or by the form of the language

- **The turn of the actions.** An application's turn is a coroutine `Mutex` (`CubeApplication.runAction`), and an action is a `suspend` function; Java's is a monitor on virtual threads. `runAction` is reentrant through a mark in the coroutine's context; `tryRunAction`, which does not suspend, cannot read that mark, so it refuses a call made inside the turn, where Java's lets the same thread in.
- **A field changed off the navigation's thread.** Common code has no thread identity: the scope's journal records such a change with a compare-and-set (`ScopeJournal`); Java refuses it (`IllegalStateException`).
- **Events.** An event is bound by an extension of the presenter, `scope.onX.bind { … }`, with a lambda that already knows its presenter; Java's `Event.bind(this::onX)` finds the presenter through the scope. An event's `silent` is given when it is declared.
- **Serialization.** A structure a scope carries writes its own JSON (`ScopeValue.writeJson`), because common code has no reflection outside the JVM. A test checks that it writes exactly the fields the generated contract lists ([ADR 0086](0086-the-remote-views-contract-is-generated-from-the-scopes.md)); Java writes it by reflection (`ScopeSerializer`).
- **A scope's error** is a `ScopeError<M>` value in a `prop`; Java's is an `ErrorProp`. A place is an interface, `CubePlace`; Java's is a class.
- **Codecs.** A structure's codec is its companion object, `Codec`, and a caller writes only the class's name; Java's is a `static final CODEC` ([ADR 0085](0085-one-name-for-each-public-concept-in-both-frameworks.md)).
- **The API.** An implementation is a `suspend` lambda; Java's blocks its virtual thread. Being a lambda, it cannot carry a marker, so `ApiRegistry.register` takes `ownTransactions` as a parameter, where Java marks the implementation; a contract's `public` is a constructor parameter, where Java calls `markPublic()`.
- **What the Store keeps between runs.** `Subject` is `Externalizable`, Java's `Serializable`; a price is formatted by hand, as common code has no `java.text`.
- **Clients that sign their own intents.** The two browser clients that run the presenters themselves (Compose web and the native web view) sign and check their addresses, with the user's `intentSignKey` (`EN_USER_INTENT_SECRET`). Java has no such client: on both sides the remote host signs the remote view's addresses.
- **Technologies.** The views are per technology: Compose (web, desktop, Android, iOS), the native views (web, iOS, Android) and the two React views (TypeScript, Kotlin/JS) here.

### Kept on purpose

- **A message that cannot go** puts back only the views it took (`putBack`); Java resends them all, as on a reconnection (`resetForReconnect`). In both, the views arrive whole in the next message. Settled in the fourth round of the 8.39 report.
- **The handshake takes no write lock.** The Kotlin flush, while a message's events run, writes under the write lock alone, and outside them takes the message lock; Java's flush never takes the message lock, so its handshake needs the write lock too. Each side's handshake is safe for its own flush; settled in the same round.
- **History of the schema.** The Store's migrations are the 20 numbered ones it went through; Java's are fewer, over a baseline. Both reach the same schema.
- **The texts.** The catalog is `common.json`, equal on both sides, plus `kotlin.json` for what only the Kotlin views show; Java has its own files beside its `common.json`.

## Consequences

- A comparison of the two platforms leaves these out; any other difference is a choice to settle on both.
- A difference that moves from this list to a choice (a platform that gains what it lacked) gets its own record, and this one a status note.
