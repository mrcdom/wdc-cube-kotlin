# framework-api-server

The server side of the actions declared with [`framework-api`](../br.com.wdc.kt.framework.api/README.md) (JVM): what each one does, for whom, and the one path every call takes, from the server's own process or over REST ([ADR 0045](../../../docs/adr/0045-an-action-is-a-rest-route-declared-in-a-contract-module.md)).

Published on Maven Central as `io.github.mrcdom.wdc.kt:framework-api-server` (from 0.6.0). Brings along `framework-api` and `framework-domain` (for the transaction service and the domain's exceptions).

| Type | What it is |
|---|---|
| `ApiCall<A, B>` | The server's side of an action, for one call: `suspend fun run(action: A): B`. **Every implementation is a class made for each call** ([ADR 0163](../../../docs/adr/0163-every-implementation-is-an-object-made-for-each-call.md)): its constructor takes the call's `ApiContext` and keeps what it makes of it in final fields (the caller, the repositories it reaches, read from their holders on first use), and its steps are its own functions over those fields. The object is made before the call's transaction and `run` runs in it; the constructor reads nothing (it cannot suspend), and one that refuses the call (no caller, a role it lacks) refuses it before any transaction opens. Nothing of the registry or the invoker keeps it after the call. |
| `ApiRegistry` | One implementation per contract, registered by its factory, `ApiCallFactory<A, B>` = `(ApiContext) -> ApiCall<A, B>`: the constructor, `register(ReceiptQuery, ::ReceiptQueryImpl)`, or a lambda that hands it what the registration holds, `register(SignIn, { SignInImpl(it, addressLimit) }, ownTransactions = true)`. `ownTransactions = true` marks an implementation of a write that opens its own transactions, because some of its work must stay even when it fails (a refused sign-in still counts the failure). It is made with the application's `ApiAuthenticator`, the one place a token becomes a caller. `requireExactly(declared)` fails at start if a declared contract has no implementation, an implementation is for one not declared, a contract is not sound, two take the same method and route, an `ApiAction.Reporting` and its contract's `reports` disagree, or a route is under `/tasks`, where the tasks are followed. |
| `ApiAuthenticator` | `resolve(accessToken): SecurityContext?`: the user an access token is for (`framework-domain`'s `SecurityContext`: id, name, roles), or `null` for a token of no session. The invoker asks it for every call, from the process and over REST alike (`ApiInvoker.callerOf`); a failure to resolve leaves as an `ApiException`, `api.UNAVAILABLE` when the sessions are out of reach. |
| `ApiContext` | What an implementation gets besides the action: the `user` (a `SecurityContext`, from the session, never from the request; `null` for a public action), `requireUser()`, `requireRole(roles)`, the client's address (`null` in process), `header(name, value)` for the answer, and `progress(action)`, the `ProgressSink` an action that reports reports to (its `wanted` turns `false` once the caller no longer wants the answer; with nobody listening it drops every report; [ADR 0146](../../../docs/adr/0146-a-long-action-reports-how-far-it-got-to-its-caller.md)). An application that needs its own shape of the caller makes it from `user` (the Store's `requireUserId()`). |
| `ApiContext.requireRole(roles)` | Answers the user if they hold any of `roles`: none is `api.SESSION_EXPIRED` (401), one holding none of them is `api.FORBIDDEN` (403); an empty set is held by no one. A role is only a name: what it allows is what the actions that name it do ([ADR 0048](../../../docs/adr/0048-an-action-for-some-roles-declares-and-checks-them.md)). |
| `ApiInvoker` | Does an action: the caller is whom the registry's `ApiAuthenticator` tells for the call's access token (`callerOf`; none, or a blank token, is no caller; any user it tells is one, one without an id included); one that is not public without a caller is `api.SESSION_EXPIRED`; a write (`POST`, `PUT`, `PATCH`, `DELETE`) runs in a `required` transaction of the service it is given, unless its implementation owns its transactions; a `GET` without one of its own; every failure leaves as an `ApiException`. The domain's exceptions become the `Api.Error` they mean, with the error's own text, never the exception's (`AccessDeniedException` `FORBIDDEN`, `UnauthenticatedException` `SESSION_EXPIRED`, `TooManyRequestsException` `TOO_MANY_REQUESTS` with `seconds`, `NotFoundException` `NOT_FOUND`); `InvalidRequestException` is `INVALID_INPUT` and keeps its detail, which says what to change. The data out of reach (`DatabaseOutage`) is `api.UNAVAILABLE`, logged as a warning; anything else is `api.INTERNAL`, logged, with no message for the client. So is an `ApiException` of an error the action does not declare, logged as the server's mistake ([ADR 0054](../../../docs/adr/0054-a-failure-the-action-does-not-declare-is-api-internal.md)) — `FORBIDDEN`, `NOT_FOUND` and `TOO_MANY_REQUESTS` included, which the action declares when its implementation answers them ([ADR 0065](../../../docs/adr/0065-the-actions-answer-and-record-alike-in-process-and-over-rest.md)). The invoker opens the only transaction of a write, and its service is required: no write runs outside a transaction because none was given. It answers the body, the headers the implementation added and the time it took. |
| `DatabaseOutage` | `isOutage(e)`: whether a failure is the data out of reach — an `OfflineException`, or, among the causes and in an `SQLException`'s chain, a JDBC connection failure, SQL state class `08` (not PostgreSQL's `08P01`), a pool that timed out, or a server shutting down under the query (`57P01`–`57P03`). A socket refused outside a driver is not one. |
| `LocalActionRunner` | An `ActionRunner` in the server's process, over the application's `ApiSession`, for the caller the invoker resolves from the session's access token at each call (a remote view's presenters hold one). An action that is not public refused as `api.SESSION_EXPIRED` asks the session to renew, once, and runs again for the caller of the new token, as `SessionTransport` does over REST ([ADR 0066](../../../docs/adr/0066-the-runner-renews-the-session.md)). The outcome is made by the contract, as over REST, with both times measured here. `throughCodecs = true` sends the action and the answer through the contract's codecs, so a test in process proves them too. `run(action, progress)` hands the implementation the caller's sink, each report through its codec with `throughCodecs`. `locale` and `clock`, asked at each call, are the application's: its client's language and zone, and its "now" (`ApiContext.clock`; the server's when it gives none), so a test that fixes the application's day fixes its actions' ([ADR 0154](../../../docs/adr/0154-an-action-run-in-the-process-reads-the-applications-clock.md)). |

**The access rule lives in the implementation**: what it reads and writes is the caller's, never an id the request names; an action for some roles names them in its contract and checks them as its implementation is made, before it reads anything, so a caller who may not run it learns nothing about the data. The repositories under it answer whatever they are asked.

## Example

```kotlin
// the server: what each action does, for whom, an object for each call
class OrderQueryImpl(context: ApiContext, private val orders: Orders) : ApiCall<OrderQuery, Order> {
    private val customer = context.requireUser().userId

    override suspend fun run(action: OrderQuery): Order =
        orders.find(action.orderId)?.takeIf { it.customer == customer }
            ?: throw ApiException(OrderStructs.Error.NOT_FOUND)    // someone else's is one that does not exist
}

class PlaceOrderImpl(context: ApiContext, private val orders: Orders) : ApiCall<PlaceOrder, Long> {
    private val customer = context.requireUser().userId

    override suspend fun run(action: PlaceOrder): Long = orders.place(action.order, owner = customer)
}

// an action for some roles: the implementation checks them as it is made
class OrderCancelImpl(context: ApiContext, private val orders: Orders) : ApiCall<OrderCancel, Order> {
    init {
        context.requireRole(OrderCancel.ROLES)                   // api.FORBIDDEN before any lookup
    }

    override suspend fun run(action: OrderCancel): Order =
        orders.cancel(action.orderId) ?: throw ApiException(OrderStructs.Error.NOT_FOUND)
}

// the one place a token becomes a caller
val registry = ApiRegistry { token -> sessions.userOf(token) }.apply {
    register(OrderQuery, { OrderQueryImpl(it, orders) })
    register(PlaceOrder, { PlaceOrderImpl(it, orders) })
    register(OrderCancel, { OrderCancelImpl(it, orders) })
    requireExactly(ORDER_CONTRACTS)
}
val invoker = ApiInvoker(registry) { transactions }   // a write runs in one transaction of this service

// inside the server: the same actions, in process, for the session's user
val actions: ActionRunner = LocalActionRunner(invoker, session = { session })

// over REST, with framework-rest: each contract at its route under /api, the bearer token resolved by the same invoker
RestApi {
    security { authenticator = ApiBearerAuthenticator(invoker) }
    actions(invoker, ORDER_CONTRACTS)
}
```

## Files

```
src/main/kotlin/br/com/wdc/framework/api/server/
├── ApiAuthenticator.kt   # ApiAuthenticator: the user an access token is for
├── ApiRegistry.kt        # ApiContext, ApiCall, ApiCallFactory, ApiRegistry
├── ApiInvoker.kt         # ApiInvoker: the caller, the transaction, the failures
├── ApiLocales.kt         # The language, the time zone and the clock of each call
├── DatabaseOutage.kt     # The data out of reach, among the causes
└── LocalActionRunner.kt  # LocalActionRunner
src/testFixtures/kotlin/br/com/wdc/framework/api/server/
├── Customers.kt          # The tests' customers and their tokens: an ApiAuthenticator, and runnerFor
├── OrderStore.kt         # The orders, in memory: the tests' repository
├── PlaceOrderImpl.kt     # An implementation for each action of the contract,
├── OrderQueryImpl.kt     #   each a class made per call
├── OrdersQueryImpl.kt
├── OrderForgetImpl.kt
├── CatalogQueryImpl.kt
├── LogoQueryImpl.kt
├── StubImpls.kt          # Answering and Failing, registered in place of a real implementation
└── DirectTransactions.kt # A transaction service with no store behind it
src/test/kotlin/br/com/wdc/framework/api/server/
├── Shop.kt               # The orders, the registry and the invoker, put together
├── ItemImport.kt         # An action that reports, for the tests
├── ApiInvokerTest.kt
├── ActionProgressTest.kt # The reports in process, and the registry's checks of them
├── RequireRoleTest.kt    # requireRole: no user, none of the roles, any of them
├── ApiLocalesTest.kt
├── DatabaseOutageTest.kt
└── PerCallImplementationTest.kt  # An object per call: its context, made before its transaction, kept by nothing
```
