# framework-domain

Data access contracts, independent of database and transport (KMP).

- `entity` — `KeyedEntity`, the base class of an entity, equal by its `key` ([ADR 0210](../../../docs/adr/0210-an-entity-is-equal-by-its-key.md)).
- `repository` / `pagination` — `ReadOnlyRepository<E, C, K>` (queries; `fetch` and `fetchAndCount` take the criteria alone or with both `offset` and `limit`, never one of them), `Repository<E, C, K>` (queries and writes) and `Page`; `RowCap`, the row cap that is part of the contract: at most 1000 rows, a negative slice or a `limit` above the cap refused, and a `fetch` without a limit that would bring more refused rather than cut short. An implementation queries with `RowCap.queryLimit(offset, limit)` and returns through `RowCap.fetched(limit, rows)`; the default `fetchPage` checks the page with `RowCap.checkPage`. `fetchAndCount` answers a slice with its total (`Counted`), and `fetchPage` is made of it: an implementation that asks both in one statement overrides it. `fetchPage` answers a page past the last as the last one, and with no row at all the first, empty: `Page.page` is the page answered ([ADR 0159](../../../docs/adr/0159-a-page-past-the-last-is-the-last.md)). `QueryAmbient` marks what a query reads besides its criteria (the language, the reference day). `DistinctValuesRepository.distinctValues` answers a field's values with their counts (`DistinctValues`, with `Options`: a limit, a text, the blank, a label).
- `criteria` — `Criterion`, `ComparableCriterion`, `TextCriterion`, `Operator`. Each field of a criteria is set by its `withXxx`: `withXxx(value)` for equality, `withXxx { it.ge(start) }` for any other condition, two calls on one field joined with `AND` (`OR` after `or()`) ([ADR 0162](../../../docs/adr/0162-every-field-of-a-criteria-is-set-by-its-with.md)); `Criteria.anyOf`, alternative groups built by code on the server; `Criteria.without`, a copy without the named predicates (a filter panel's counts for one field ignore that field's own filter). Folded text: `TextCriterion.flike`, `containingFolded`, `startingWithFolded` (`Operator.FLIKE`) and `matchingWords` (`Operator.WORDS`, every word asked as a prefix of some word of the field; a word of `Words.MAX_WORD` characters or more is left out) compare after `Words.fold`: the canonical decomposition, the combining marks removed, the letters of `Words.FOLDS` spelled out (ß → ss, æ → ae, ø → o, ł → l, þ → th…), lower case — nothing else (ﬁ, ĳ stay). The database repeats the rule ([ADR 0141](../../../docs/adr/0141-queries-get-an-ambient-folded-text-counts-aggregates-and-joins.md)).
- `projection` — `ProjectionValues`, also by its short name `PV` (a type alias, [ADR 0161](../../../docs/adr/0161-a-projection-reads-its-values-by-a-short-name.md)) (sentinels, `localDate`, `localDateTime` and `localTime` among them) and `ProjectionList`, a projected collection (its `limit` follows the row cap too).
- `transaction` — `TransactionService` (the six propagations and `afterCommit`), `TransactionContext`, and `AfterCommitTasks`, the queue of after-commit tasks an implementation of the service uses.
- `security` — `AuthenticationService`, the server's sign-in and its sessions (a SCRAM-SHA-256 `challenge` and `login`, `refresh`, `logout`, `loginWithPersistentToken`, `resolveToken`, `endSessionsOf`), with `AuthResult`, `ChallengeResult` and `SecurityContext`, the user and the roles a token stands for. An application implements it, or takes `framework-auth`'s; its session actions are the only way clients reach it ([ADR 0080](../../../docs/adr/0080-the-sign-in-service-is-the-frameworks.md)); `framework-auth` is the framework's implementation ([ADR 0138](../../../docs/adr/0138-sign-in-and-sessions-are-modules-of-the-framework.md)). `LoginKey` is a login as a sign-in compares it: without the white space around it, in lower case.
- `resource` — `ResourceCall` and its verbs, the presentation's operations on the data ([below](#resource-calls)).
- `config` (JVM) — a host's work directory and configuration ([ADR 0180](../../../docs/adr/0180-the-work-directory-is-the-frameworks.md)). `WorkDir.of(args, env, envName)` reads `--workdir=<folder>`, or the variable the application names, and refuses none and a folder that does not exist; `withoutArg(args)` gives back what the host reads itself; `at(dir)` for a test. Its folders are fixed: `configDir`, `dataDir`, `logDir`, `tmpDir` and `deploymentDir` (`config/`, `data/`, `log/`, `tmp/`, `deployment/`). `load()` reads `config/application.toml` as an `AppConfig`, the keys of a TOML file under their sections, with an `application.local.toml` beside it read over it when there is one (`configFilePath` is the file it came from), and makes `data/`, `log/` and `tmp/` when they are missing.
- `exception` — `BusinessException`, `InvalidRequestException`, `NotFoundException`, `AccessDeniedException`, `TooManyRequestsException` (429, with `retryAfterSeconds` when the wait is known), `ConstraintViolationException` (an `InvalidRequestException`: the data refuses the change) and the transaction ones (`TransactionConflictException`, `TransactionRequiredException`, `TransactionNotAllowedException`, `TransactionSystemException`).

**Platforms:** JVM, Android, iOS, JS, wasmJs (`config`: JVM). Published on Maven Central as `io.github.mrcdom.wdc.kt:framework-domain`. Brings along `framework-commons`.

The actions the presentation runs on the server are not here: their contract is [`framework-api`](../br.com.wdc.kt.framework.api/README.md), and their server side [`framework-api-server`](../br.com.wdc.kt.framework.api.server/README.md) ([ADR 0045](../../../docs/adr/0045-an-action-is-a-rest-route-declared-in-a-contract-module.md)). `@ApiDoc` moved there too: `br.com.wdc.framework.api.doc.ApiDoc`.

## Resource calls

One operation of the presentation on the data is a class named by what it does with the resource, in the spirit of the HTTP methods. A new instance per use: the request is the constructor's (named) parameters, the response comes from `run()`.

| Suffix | HTTP | Base | Transaction |
|---|---|---|---|
| `Query` | GET (safe, idempotent) | `ResourceQuery` | none of its own; reads in the caller's, if any |
| `Create` | POST | `ResourceCreate` | `run()` opens one around `create()` |
| `Save` | PUT (idempotent) | `ResourceSave` | `run()` opens one around `save()` |
| `Update` | PATCH | `ResourceUpdate` | `run()` opens one around `update()` |
| `Delete` | DELETE (idempotent) | `ResourceDelete` | `run()` opens one around `delete()` |

The four write verbs are closed (their base, `ResourceWrite`, can't be extended outside the module), so every write runs in a transaction: their final `run()` opens `required` on the `TransactionService` the constructor's function gives, read when the call runs; without one (a test without persistence), the write runs directly. What fits no verb (a credentials check, say) extends `ResourceCall` directly.

```kotlin
class ProductQuery(private val productId: Long) : ResourceQuery<ProductInfo>() {

    private val productRepo: ProductRepository get() = ProductRepository.BEAN.get()

    override suspend fun run(): ProductInfo =
        ProductInfo.create(productRepo.fetchById(productId, ProductInfo.projection())
            ?: throw ProductNotFoundException())!!
}

class PurchaseCreate(private val userId: Long, private val cartItems: List<CartItem>) :
    ResourceCreate<Long>({ StoreTransactions.BEAN.getOrNull() }) {
    override suspend fun create(): Long { /* inserts the purchase and its items */ }
}

val product = ProductQuery(productId = id).run()
```

See the [persistence architecture](../../../docs/architecture-persistence.md).
