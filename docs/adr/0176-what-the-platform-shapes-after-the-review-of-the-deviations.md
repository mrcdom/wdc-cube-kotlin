# 0176. What the platform shapes, after the review of the deviations

- **Date:** 2026-12-30
- **Status:** Accepted. Supersedes [0098](0098-what-the-platform-shapes-and-what-is-kept-on-purpose.md), whose lists it replaces, with what [0169](0169-small-forms-settled-by-the-review-of-the-deviations.md) and [0175](0175-the-structures-of-the-actions-get-their-codecs-generated.md) changed in them; [ADR 0113](0113-small-choices-settled-by-the-better-form.md) still adds its forms. Amended by [0184](0184-the-configuration-is-versioned-and-the-secrets-are-local.md): `application.toml` is versioned, and the secrets go in `application.local.toml`. Amended by [0185](0185-the-backend-starts-with-one-clean-up.md): the server is `BackendServer`. Amended by [0209](0209-the-json-of-a-scopes-structure-is-generated-from-its-constructor.md): the JSON of a scope's structure is generated at compile time, as the codecs are.

## Context

[0098](0098-what-the-platform-shapes-and-what-is-kept-on-purpose.md) listed the forms that come from the platform or from the form of the language, and those weighed and kept on purpose, so that a later review does not take them for choices still open. The review of 2026-12-30, whose changes are [0169](0169-small-forms-settled-by-the-review-of-the-deviations.md) to [0175](0175-the-structures-of-the-actions-get-their-codecs-generated.md), found that both lists had gone wrong:

- **Out of the first list** went what the platform does not force: the place as an interface (a place is one class, [0169](0169-small-forms-settled-by-the-review-of-the-deviations.md)); `ownTransactions`, a choice, which moves to the second list; and the `Subject`, which nothing keeps between runs.
- **The codecs** are still the class's companion, but they are generated at compile time, not written by hand ([0175](0175-the-structures-of-the-actions-get-their-codecs-generated.md)).
- **Into the lists** went the forms the review found unrecorded: the transactions, the copy of a criteria, the moments, the views of a test, the configuration, the history of the schema as a published one, and the public API that stays.

This record holds both lists as they stand now.

## Decision

### Forced by the platform or by the form of the language

- **The turn of the actions.** An application's turn is a coroutine `Mutex` (`CubeApplication.runAction`), and an action is a `suspend` function. `runAction` is reentrant through a mark in the coroutine's context; `tryRunAction`, which does not suspend, cannot read that mark, so it refuses a call made inside the turn.
- **A field changed off the navigation's thread.** Common code has no thread identity, so the scope's journal records such a change with a compare-and-set (`ScopeJournal`) instead of refusing it.
- **Events.** An event is bound by an extension of the presenter, `scope.onX.bind { … }`, with a lambda that already knows its presenter. An event's `silent` is given when it is declared.
- **Serialization.** A structure a scope carries writes its own JSON (`ScopeValue.writeJson`), because common code has no reflection outside the JVM. A test checks that it writes exactly the fields the generated contract lists ([ADR 0086](0086-the-remote-views-contract-is-generated-from-the-scopes.md)).
- **A scope's error** is a `ScopeError<M>` value in a `prop`.
- **Codecs.** A structure's codec is its companion object, `Codec`, so a caller writes only the class's name ([ADR 0085](0085-one-name-for-each-public-concept.md)): the companion is where Kotlin puts what belongs to a class. What the platform shapes is when the codec is made: common code cannot read a class at run time, so the codec is generated from the primary constructor at compile time ([ADR 0175](0175-the-structures-of-the-actions-get-their-codecs-generated.md)), and the companion hands it out. It is not written by hand.
- **The API.** An implementation is an object made for each call (`ApiCall`, [ADR 0163](0163-every-implementation-is-an-object-made-for-each-call.md)). A contract's `public` is a parameter of its constructor, `false` by default (`ActionContract(…, public = true)`): the form Kotlin gives an option, as for the optional arguments of [ADR 0117](0117-the-stores-small-forms-and-what-stays-as-it-is.md).
- **Transactions are JDBC's, with no JTA.** A transaction is a frame bound to the thread (`TransactionScope`) that goes along with the coroutine and is set again on every resumption, on whatever thread (`asContextElement`). A block in a transaction is a `suspend` function and may resume on another thread, which a JTA transaction, bound to its thread, does not allow. The propagations are `TransactionService`'s: `required`, `requiresNew`, `mandatory`, `supports`, `notSupported` and `never`.
- **The copy of a criteria without some fields.** `Criteria.without(criteria, names…) { copy }` takes a function that makes the new criteria, of the same type and with no request, since common code cannot make an object of a class it is handed. It refuses a copy that is the criteria itself or that already has a request.
- **A moment is a `kotlin.time.Instant`.** Kotlin's common libraries (the standard library and `kotlinx-datetime`) have no type for a date and time with its offset, so the domain keeps the instant (the Store's `PlatformDateTime`). The mapping writes it at UTC, to a `TIMESTAMP WITH TIME ZONE` (`addIzt`) or to a `TIMESTAMP` read as UTC (`addIlt`). A day is made where the zone is known: the presenter turns a purchase's instant into the day of the client's zone (`PurchaseInfo`, with `app.timeZone`), and does it again when the client tells another zone.
- **The views of a test.** `TestViews` holds the view of each scope strongly, in a map, for as long as the registry, a field of the test's application, lives: common code has no weak map.
- **A price is formatted by hand** (`formatPrice`), as common code has no `java.text`.
- **Clients that sign their own intents.** The two browser clients that run the presenters themselves (Compose web and the native web view) sign and check their addresses, with the user's `intentSignKey` (`EN_USER_INTENT_SECRET`). For the remote view, the remote host signs the addresses.
- **Technologies.** The views are per technology: Compose (web, desktop, Android, iOS), the native views (web, iOS, Android) and the two React views (TypeScript, Kotlin/JS).

### Kept on purpose

- **A message that cannot go** puts back only the views it took (`putBack`), rather than resending them all as on a reconnection. The views arrive whole in the next message.
- **The handshake takes no write lock.** The flush, while a message's events run, writes under the write lock alone, and outside them takes the message lock. The handshake holds the message lock, so it is safe for the flush without the write lock.
- **History of the schema.** The Store's migrations are the 20 numbered ones it went through, not a baseline: they are a published history. The runner records each step by its migration's name and its own, and never runs a recorded step again (`MigrationRunner`), so a database keeps what each step it ran did. A step is never rewritten once it is out; a change is a new migration.
- **The texts.** The catalog is `common.json`, plus `kotlin.json` for the texts that are not common to every technology.
- **The work directory.** Its folders are `config`, `data`, `log`, `tmp` and `deployment` (each subfolder of it a published context of static resources), named so for this backend.
- **The configuration.** One file, `config/application.toml` in the work directory, local and not versioned. Its model, `application.example.toml`, is versioned, holds no secret, and leaves every key commented out ([ADR 0117](0117-the-stores-small-forms-and-what-stays-as-it-is.md)). Beside the file, the backend reads only these overrides (`JavalinApplication`): the port, as a positional argument over `server.port` and as `SERVER_PORT` over both, and the folder of the static files, `-Dstore.staticFilesDir` or else `STORE_STATIC_FILES_DIR`.
- **A write that opens its own transactions says so at its registration** (`ApiRegistry.register(…, ownTransactions = true)`), not on its class: it is a fact of the action, the same for every call, which the invoker reads from the registry without making an object ([ADR 0163](0163-every-implementation-is-an-object-made-for-each-call.md), [ADR 0175](0175-the-structures-of-the-actions-get-their-codecs-generated.md)). It is a choice, not a form of the platform.
- **The public API stays.** A public member of a published version is kept, and goes only when it is wrong, by a record that says why; its removal is then a breaking row of the release notes, with what to do instead. What 0.6.0 removed before it was published does not come back. The ABI dump of each published module (its `api/` folder, which `./gradlew check` compares with the code) keeps a removal from being an accident.


## Consequences

- A review of the deviations starts from these two lists: an item in the first is not a choice, and one in the second was weighed and is not reopened without a new reason.
- An item that stops being true is taken out by a new record, as this one took out the place as an interface and the `Subject`.
