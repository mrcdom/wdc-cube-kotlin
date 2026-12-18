# framework-domain

Data access contracts, independent of database and transport (KMP).

- `repository` / `pagination` — `ReadOnlyRepository<E, C, K>` (queries), `Repository<E, C, K>` (queries and writes) and `Page`; `RowCap`, the row cap that is part of the contract: at most 1000 rows, a negative slice or a `limit` above the cap refused, and a `fetch` without a limit that would bring more refused rather than cut short. An implementation queries with `RowCap.queryLimit(offset, limit)` and returns through `RowCap.fetched(limit, rows)`; the default `fetchPage` checks the page with `RowCap.checkPage`.
- `criteria` — `Criterion`, `ComparableCriterion`, `TextCriterion`, `Operator` and the `CriterionCodec`, which carries them to and from JSON (and refuses a malformed criterion with `InvalidRequestException`); `Criteria.anyOf`, alternative groups that stay on the server.
- `projection` — `ProjectionValues`, `ProjectionList` and the projected collection envelope (a collection's `limit` follows the row cap too).
- `codec` — `ModelCodec`, the contract for reading and writing an entity and its criteria.
- `transaction` — `TransactionService` (the six propagations and `afterCommit`), `TransactionContext`, and `AfterCommitTasks`, the queue of after-commit tasks an implementation of the service uses.
- `action` — `Action`, a use case the server offers its clients, declared once for both sides, and the runners that call it in process or over HTTP ([below](#actions)).
- `resource` — `ResourceCall` and its verbs, the presentation's operations on the data ([below](#resource-calls)).
- `exception` — `BusinessException`, `InvalidRequestException`, `NotFoundException`, `AccessDeniedException`, `TooManyRequestsException` (429, with `retryAfterSeconds` when the wait is known), `UnauthenticatedException`, `ConstraintViolationException` (an `InvalidRequestException`: the data refuses the change) and the transaction ones (`TransactionConflictException`, `TransactionLimitExceededException`, `RemoteTransactionNotFoundException`, `TransactionSystemException`).

**Platforms:** JVM, Android, iOS, JS, wasmJs. Published on Maven Central as `io.github.mrcdom.wdc.kt:framework-domain`.

## Actions

An action is one use case the server offers its clients — place an order, list my orders, sign in —, declared once, in common code, and shared by both sides: its address, what it takes and gives back (each with an `ActionCodec`, the same streaming JSON on every platform, without reflection) and the failures it declares. The presentation reaches the data only through actions; the repositories stay inside the server ([ADR 0043](../../../docs/adr/0043-the-presentation-calls-actions-the-repositories-stay-in-the-server.md)).

```kotlin
// common code, seen by the server and its clients
object OrderActions {
    val EMPTY_ORDER = ActionError("emptyOrder")              // 400 unless a status is given

    val place = Action.command<NewOrder, Long>(
        path = "/order/place",
        summary = "Places an order for the caller",
        request = NewOrder.CODEC,
        response = ActionCodec.long,
        errors = listOf(EMPTY_ORDER),
    )
    val mine = Action.query<Unit, List<OrderInfo>>(path = "/order/mine", summary = "The caller's orders", request = ActionCodec.unit, response = ActionCodec.list(OrderInfo.CODEC))
    val all = listOf(place, mine)
}

// the server: what each action does, for whom
val registry = ActionRegistry<User>().apply {
    on(OrderActions.place) { order ->
        if (order.items.isEmpty()) throw ActionException(OrderActions.EMPTY_ORDER)
        orders.place(order.items, owner = requireCaller().id)  // the caller's, never an id the request names; gives the id
    }
    on(OrderActions.mine) { orderRepo.fetch(ordersOf(requireCaller().id)).map(OrderInfo::of) }
    requireExactly(OrderActions.all)
}
val invoker = ActionInvoker(registry) { transactions }

// the presentation holds one runner per application, and does not know where the action runs
val actions: ActionRunner = LocalActionRunner(invoker) { app.user }     // inside the server
val actions: ActionRunner = HttpActionRunner(transport)                  // in a client: POST /api/action/order/place
val id = actions.run(OrderActions.place, NewOrder(items))
```

| Piece | What it does |
|---|---|
| `Action.query` / `Action.command` | A query reads, with no transaction of its own. A command changes data: one transaction (`required`), all of it or nothing, and over HTTP carried out once per call (unless public). The path is `/segment[/segment…]`, of letters, digits, `-` and `_`. |
| `ActionError` | A declared failure: a one-word code and a 4xx status, never 401 or 429 (a client renews its session on the one and waits on the other). Thrown as `ActionException`. |
| `ActionRegistry<P>` | One handler per action, for a caller of type `P` (the application's user). `requireExactly(declared)` checks at startup that the server does every declared action, no other, and each by the same declaration. |
| `ActionInvoker<P>` | The one path every call takes: an action that is not `public` without a caller is refused (`UnauthenticatedException`), and a `public` one runs for nobody (no caller, whoever calls); a command runs in a transaction of the service it is given (directly, without one); the handler's exception goes to the caller as it is (over HTTP, as the exception for its status). |
| `LocalActionRunner<P>` | Runs in process, for the caller its function gives at each call. The request and the response pass with no copy; `throughCodecs = true` writes and reads them through the codecs, as over HTTP, so a test in process proves the codecs too. |
| `HttpActionRunner` | Runs on a server: `POST <basePath><path>` (default base `/api/action`), through an `ActionTransport` the application implements over its HTTP client (the session's token, its renewal, the id of each call). A declared failure comes back as the same `ActionException`; the others by status (400 `InvalidRequestException`, 401 `UnauthenticatedException`, 403 `AccessDeniedException`, 404 `NotFoundException`, 409 `TransactionConflictException`, 429 `TooManyRequestsException`, any other `BusinessException`). |

**The access rule lives in the handler**: what it reads and writes is for `ActionCall.caller` — the user signed in —, never for an id the request names. The repositories under it answer whatever they are asked. `framework-rest` serves the same registry over HTTP (`actions(invoker, …)`), with the OpenAPI description taken from the declarations.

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
