# store-api-impl

What the server does for each of the WDC Store's actions ([`:store-api`](../br.com.wdc.kt.store.api/README.md)), on [`framework-api-server`](../../br.com.wdc.kt.framework/br.com.wdc.kt.framework.api.server/README.md) (JVM). It is the only code through which the presenters reach the data: it picks what each answer reads, keeps each read to the caller's rows, and caps what a request may ask for ([ADR 0044](../../../docs/adr/0044-the-store-calls-actions.md), [ADR 0045](../../../docs/adr/0045-an-action-is-a-rest-route-declared-in-a-contract-module.md)).

Every implementation is a private class of its subject's object, made for each call by its constructor (`register(ReceiptQuery, ::ReceiptQueryImpl)`), which keeps the caller and the repositories it reaches in final fields and splits its work into steps over them ([ADR 0163](../../../docs/adr/0163-every-implementation-is-an-object-made-for-each-call.md)).

- `StoreApiImpls` — `registry()`, the implementations checked against `StoreApi.ALL` (none missing, none more), for a caller that is a `StoreCaller`; `newInvoker()`, an `ApiInvoker` of its own registry, whose writes run in one transaction of `StoreTransactions`; `invoker`, the process's one. The REST API serves it (`StoreApiRoutes`, in [`:store-api-rest`](../br.com.wdc.kt.store.api.rest/README.md)) and the remote views run it in process, so a client address has one count of sign-ins either way (a test server may serve one of its own, to count from zero) (`RemoteStoreApplication.actions`, a `LocalActionRunner`, for the user its session's access token names).
- `StoreCaller` — whom an action runs for: the signed-in user's id and the names of their roles (`userId`, `roles`), an `ApiCaller` of `framework-api-server`. `StoreCaller.of(context)` makes it from a session's `SecurityContext`, on both paths: over REST from the principal the token resolves to (`StoreApiRoutes`), in process from the access token of the app's session (`RemoteStoreApplication.actions`); never from the request. The roles are the session's, read with no query: a change of a user's roles ends their sessions ([ADR 0048](../../../docs/adr/0048-an-action-for-some-roles-declares-and-checks-them.md)).
- `ProductApiImpls` — the products: the list (a `limit` from 1 to 1000), one product with its description, the prices of up to 1000 products, the change of a product's price, and the replacement of its image (`:store-api-rest` serves the image itself). The image replacement, for `ProductImageUpdate.ROLES` only, checks the role as it is made, then the bytes (a PNG or JPEG of at most 2 MB, `product.INVALID_IMAGE`), and the product (`product.NOT_FOUND`), reporting `CHECKING` before the bytes and `SAVING` before the write. The catalog is the same for every signed-in user; each reads only the fields its answer has. The price change is for `ProductPriceUpdate.ROLES` only: its implementation checks them as it is made (`requireRole(...)` in its `init`), before the price is checked or the product looked up, so to a customer a product that does not exist, or a bad price, is `api.FORBIDDEN` too; then `product.INVALID_PRICE` (`ProductPriceUpdate.isValid`), and `product.NOT_FOUND` when the update changed no row. It answers the product as `ProductQuery` does.
- `PurchaseApiImpls` — the purchases, each for the caller only (`requireCaller().userId`) (`PurchasesPageQueryImpl`, `ReceiptQueryImpl`, `PurchaseCreateImpl`): the page of purchases (a `page` from 1, turned into the repository's offset from 0, and a `pageSize` from 1 to 1000, `api.INVALID_INPUT` otherwise), the receipt (looked up by id **and** by the caller, so someone else's is `purchase.NOT_FOUND`), and the checkout. The checkout checks its id and its lines (`purchase.INVALID_ITEM`) and that every product exists (`purchase.PRODUCT_NOT_FOUND`), answers the purchase an id already bought with, and records the purchase without a date or prices: the repository dates it and prices each item.
- `session/IntentKeyApiImpls` — the Store's own action of the session: the caller's key for signing the addresses of their web client (`IntentKeyQuery`, `GET /session/intent-key`), from `IntentSignKeys.BEAN`, for a signed-in caller only. The session's actions themselves (the challenge, the sign-in, the resume, the renewal, the sign-out and `SessionQuery`) and their limit per client address (`StoreConfig.authRequestsPerMinute`, `security.auth.requestsPerMinute`, 60 by default; `0` turns it off) are the framework's (`SessionApiImpls`, in `framework-auth`, [ADR 0138](../../../docs/adr/0138-sign-in-and-sessions-are-modules-of-the-framework.md)), registered here.

Depends on `:store-api`, `framework-api-server` and `:store-persistence` (the repositories, and through it `framework-auth`).

## Files

```
src/main/kotlin/br/com/wdc/store/api/impl/
├── StoreApiImpls.kt            # The registry and the invoker
├── StoreCaller.kt              # The caller: user id and roles, from the session
├── product/
│   └── ProductApiImpls.kt
├── purchase/
│   └── PurchaseApiImpls.kt
└── session/
    └── IntentKeyApiImpls.kt
```

The tests are in `:store-tests`: `StoreActionsTest` (in process, through the codecs), `ProductPriceUpdateTest` (the price change, by role, in process), `ProductImageUpdateTest` (the image replacement, by role and by bytes, and the steps it reports), `StoreActionsRestTest` (over HTTP) and `ProductImageTaskRestTest` (the image replacement followed as a task).
