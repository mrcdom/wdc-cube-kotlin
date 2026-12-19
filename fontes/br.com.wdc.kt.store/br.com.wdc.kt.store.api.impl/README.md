# store-api-impl

What the server does for each of the WDC Store's actions ([`:store-api`](../br.com.wdc.kt.store.api/README.md)), on [`framework-api-server`](../../br.com.wdc.kt.framework/br.com.wdc.kt.framework.api.server/README.md) (JVM). It is the only code through which the presenters reach the data: it picks what each answer reads, keeps each read to the caller's rows, and caps what a request may ask for ([ADR 0044](../../../docs/adr/0044-the-store-calls-actions.md), [ADR 0045](../../../docs/adr/0045-an-action-is-a-rest-route-declared-in-a-contract-module.md)).

- `StoreApiImpls` — `registry()`, the implementations checked against `StoreApi.ALL` (none missing, none more), for a caller that is the signed-in user's id; `invoker`, one `ApiInvoker` for the process, whose writes run in one transaction of `StoreTransactions` — the same service the REST API's writes use. The REST API serves it (`RepositoryApiRoutes`, in `:persistence-rest`), and the remote views run it in process (`RemoteRootPresenter.actions`, a `LocalActionRunner`).
- `ProductApiImpls` — the products: the list (a `limit` from 1 to 1000), one product with its description, the prices of up to 1000 products, and the image (`product.NOT_FOUND` when there is none). The catalog is the same for every signed-in user; each reads only the fields its answer has.
- `PurchaseApiImpls` — the purchases, each for the caller only (`requireCaller()`): the page of purchases (`RowCap.checkPage`), the receipt (looked up by id **and** by the caller, so someone else's is `purchase.NOT_FOUND`), and the checkout. The checkout checks its id and its lines (`purchase.INVALID_ITEM`) and that every product exists (`purchase.PRODUCT_NOT_FOUND`), answers the purchase an id already bought with, and records the purchase without a date or prices: the repository dates it and prices each item.

Depends on `:store-api`, `framework-api-server` and `:store-persistence` (the repositories).

## Files

```
src/main/kotlin/br/com/wdc/store/api/impl/
├── StoreApiImpls.kt            # The registry and the invoker
├── product/
│   └── ProductApiImpls.kt
└── purchase/
    └── PurchaseApiImpls.kt
```

The tests are in `:store-tests`: `StoreActionsTest` (in process, through the codecs) and `StoreActionsRestTest` (over HTTP).
