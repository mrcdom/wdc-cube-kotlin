# 0098. What the platform shapes, and what is kept on purpose

- **Date:** 2026-12-23
- **Status:** Accepted; [ADR 0113](0113-small-choices-settled-by-the-better-form.md) adds the forms of the address, a navigation asked after a commit, the work off the turn, the fields not sent and how a scope writes itself; amended by [0163](0163-every-implementation-is-an-object-made-for-each-call.md) (what an implementation is), [0169](0169-small-forms-settled-by-the-review-of-the-deviations.md) (a place is no longer an interface) and [0175](0175-the-structures-of-the-actions-get-their-codecs-generated.md) (a codec is generated at compile time, not written by hand). Superseded by [ADR 0176](0176-what-the-platform-shapes-after-the-review-of-the-deviations.md), which holds both lists as the review of 2026-12-30 corrected them.

## Context

Where a choice of solution is open, the framework takes the better one ([ADR 0085](0085-one-name-for-each-public-concept.md) did it for the names). Some of its forms come from the platform or from the form of the language, and a few were weighed and kept on purpose. This record writes them down, so that a later review does not take them for choices still open.

The review of 2026-12-23 also settled points that are neither, and they are not listed here: a presenter checks the API's error code of an expired session; a released presenter's dialogs leave at once; and the owner key of the idempotent writes, the body's hash and a few internal names of the remote host have one form.

## Decision

### Forced by the platform or by the form of the language

- **The turn of the actions.** An application's turn is a coroutine `Mutex` (`CubeApplication.runAction`), and an action is a `suspend` function. `runAction` is reentrant through a mark in the coroutine's context; `tryRunAction`, which does not suspend, cannot read that mark, so it refuses a call made inside the turn.
- **A field changed off the navigation's thread.** Common code has no thread identity, so the scope's journal records such a change with a compare-and-set (`ScopeJournal`) instead of refusing it.
- **Events.** An event is bound by an extension of the presenter, `scope.onX.bind { … }`, with a lambda that already knows its presenter. An event's `silent` is given when it is declared.
- **Serialization.** A structure a scope carries writes its own JSON (`ScopeValue.writeJson`), because common code has no reflection outside the JVM. A test checks that it writes exactly the fields the generated contract lists ([ADR 0086](0086-the-remote-views-contract-is-generated-from-the-scopes.md)).
- **A scope's error** is a `ScopeError<M>` value in a `prop`. A place is an interface, `CubePlace`.
- **Codecs.** A structure's codec is its companion object, `Codec`, and a caller writes only the class's name ([ADR 0085](0085-one-name-for-each-public-concept.md)).
- **The API.** An implementation is a `suspend` lambda. Being a lambda, it cannot carry a marker, so `ApiRegistry.register` takes `ownTransactions` as a parameter, and a contract's `public` is a constructor parameter.
- **What the Store keeps between runs.** `Subject` is `Externalizable`; a price is formatted by hand, as common code has no `java.text`.
- **Clients that sign their own intents.** The two browser clients that run the presenters themselves (Compose web and the native web view) sign and check their addresses, with the user's `intentSignKey` (`EN_USER_INTENT_SECRET`). For the remote view, the remote host signs the addresses.
- **Technologies.** The views are per technology: Compose (web, desktop, Android, iOS), the native views (web, iOS, Android) and the two React views (TypeScript, Kotlin/JS).

### Kept on purpose

- **A message that cannot go** puts back only the views it took (`putBack`), rather than resending them all as on a reconnection. The views arrive whole in the next message.
- **The handshake takes no write lock.** The flush, while a message's events run, writes under the write lock alone, and outside them takes the message lock. The handshake holds the message lock, so it is safe for the flush without the write lock.
- **History of the schema.** The Store's migrations are the 20 numbered ones it went through, not a baseline.
- **The texts.** The catalog is `common.json`, plus `kotlin.json` for the texts that are not common to every technology.
- **The work directory.** Its folders are `config`, `data`, `log`, `tmp` and `deployment` (each subfolder of it a published context of static resources), named so for this backend.

## Consequences

- A later review leaves these out; any other difference between two ways of doing a thing is a choice to settle.
- An item that moves from this list to a choice (a platform that gains what it lacked) gets its own record, and this one a status note.
