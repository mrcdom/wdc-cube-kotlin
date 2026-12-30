# framework-domain

Data access contracts, independent of database and transport (KMP).

- `repository` / `pagination` — `ReadOnlyRepository<E, C, K>` (queries), `Repository<E, C, K>` (queries and writes) and `Page`; `RowCap`, the row cap that is part of the contract: at most 1000 rows, a negative slice or a `limit` above the cap refused, and a `fetch` without a limit that would bring more refused rather than cut short. An implementation queries with `RowCap.queryLimit(offset, limit)` and returns through `RowCap.fetched(limit, rows)`; the default `fetchPage` checks the page with `RowCap.checkPage`.
- `criteria` — `Criterion`, `ComparableCriterion`, `TextCriterion`, `Operator`; `Criteria.anyOf`, alternative groups built by code on the server.
- `projection` — `ProjectionValues` and `ProjectionList`, a projected collection (its `limit` follows the row cap too).
- `transaction` — `TransactionService` (the six propagations and `afterCommit`), `TransactionContext`, and `AfterCommitTasks`, the queue of after-commit tasks an implementation of the service uses.
- `security` — `AuthenticationService`, the server's sign-in and its sessions (a SCRAM-SHA-256 `challenge` and `login`, `refresh`, `logout`, `loginWithPersistentToken`, `resolveToken`, `endSessionsOf`), with `AuthResult`, `ChallengeResult` and `SecurityContext`, the user and the roles a token stands for. An application implements it, or takes `framework-auth`'s; its session actions are the only way clients reach it ([ADR 0080](../../../docs/adr/0080-the-sign-in-service-is-the-frameworks.md)); `framework-auth` is the framework's implementation ([ADR 0138](../../../docs/adr/0138-sign-in-and-sessions-are-modules-of-the-framework.md)). `LoginKey` is a login as a sign-in compares it: without the white space around it, in lower case.
- `resource` — `ResourceCall` and its verbs, the presentation's operations on the data ([below](#resource-calls)).
- `exception` — `BusinessException`, `InvalidRequestException`, `NotFoundException`, `AccessDeniedException`, `TooManyRequestsException` (429, with `retryAfterSeconds` when the wait is known), `UnauthenticatedException`, `ConstraintViolationException` (an `InvalidRequestException`: the data refuses the change) and the transaction ones (`TransactionConflictException`, `TransactionRequiredException`, `TransactionNotAllowedException`, `TransactionSystemException`).

**Platforms:** JVM, Android, iOS, JS, wasmJs. Published on Maven Central as `io.github.mrcdom.wdc.kt:framework-domain`. Brings along `framework-commons`.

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
