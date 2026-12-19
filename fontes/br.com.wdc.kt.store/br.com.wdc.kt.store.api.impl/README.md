# store-api-impl

What the server does for each of the WDC Store's actions ([`:store-api`](../br.com.wdc.kt.store.api/README.md)), on [`framework-api-server`](../../br.com.wdc.kt.framework/br.com.wdc.kt.framework.api.server/README.md) (JVM). It is the only code through which the presenters reach the data: it picks what each answer reads, keeps each read to the caller's rows, and caps what a request may ask for ([ADR 0044](../../../docs/adr/0044-the-store-calls-actions.md), [ADR 0045](../../../docs/adr/0045-an-action-is-a-rest-route-declared-in-a-contract-module.md)).

- `StoreApiImpls` — `registry()`, the implementations checked against `StoreApi.ALL` (none missing, none more), for a caller that is the signed-in user's id; `newInvoker()`, an `ApiInvoker` of its own registry, whose writes run in one transaction of `StoreTransactions` — the same service the REST API's writes use; `invoker`, the process's one. The REST API serves one of its own (`StoreApiRoutes`, in [`:store-api-rest`](../br.com.wdc.kt.store.api.rest/README.md): each REST API counts the sign-ins per address on its own), and the remote views run `invoker` in process (`RemoteRootPresenter.actions`, a `LocalActionRunner`, for the user its session's access token names).
- `ProductApiImpls` — the products: the list (a `limit` from 1 to 1000), one product with its description, and the prices of up to 1000 products (the image is not an action: `:store-api-rest` serves it). The catalog is the same for every signed-in user; each reads only the fields its answer has.
- `PurchaseApiImpls` — the purchases, each for the caller only (`requireCaller()`): the page of purchases (`RowCap.checkPage`), the receipt (looked up by id **and** by the caller, so someone else's is `purchase.NOT_FOUND`), and the checkout. The checkout checks its id and its lines (`purchase.INVALID_ITEM`) and that every product exists (`purchase.PRODUCT_NOT_FOUND`), answers the purchase an id already bought with, and records the purchase without a date or prices: the repository dates it and prices each item.
- `session/SessionApiImpls` — the session's actions, over the `AuthenticationService` ([ADR 0046](../../../docs/adr/0046-the-sign-in-is-an-action-and-every-app-holds-an-api-session.md)): the challenge, the sign-in (with a persistent token, `AuthenticationService.createPersistentToken`), the resume with that token, the renewal, the sign-out, and `SessionQuery` (who the caller is, read from the repository). A wrong proof, an unknown user, a spent nonce or a refused token are all `session.INVALID_CREDENTIALS`. The writes open their own transactions (`ApiRegistry.on(contract, ownTransactions = true)`): a refused sign-in must still count the failure and spend the nonce. A session whose user is gone by the time it is answered is ended at once.
- `session/AddressRateLimit` — the challenge, the sign-in, the resume and the renewal per client address and minute (`StoreConfig.authRequestsPerMinute`, `security.auth.requestsPerMinute`, 60 by default; `0` turns it off), `api.TOO_MANY_REQUESTS` with the seconds to wait above it. Over REST only: a call inside the server has no address. In memory, per registry.

Depends on `:store-api`, `framework-api-server` and `:store-persistence` (the repositories).

## Files

```
src/main/kotlin/br/com/wdc/store/api/impl/
├── StoreApiImpls.kt            # The registry and the invoker
├── product/
│   └── ProductApiImpls.kt
├── purchase/
│   └── PurchaseApiImpls.kt
└── session/
    ├── SessionApiImpls.kt
    └── AddressRateLimit.kt
```

The tests are in `:store-tests`: `StoreActionsTest` (in process, through the codecs) and `StoreActionsRestTest` (over HTTP).
