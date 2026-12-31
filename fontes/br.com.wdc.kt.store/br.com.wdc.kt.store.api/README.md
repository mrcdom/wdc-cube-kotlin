# store-api

The WDC Store's actions: what its presenters ask of the server, and nothing else ([ADR 0045](../../../docs/adr/0045-an-action-is-a-rest-route-declared-in-a-contract-module.md)). Each action is a class with its contract as companion ([`framework-api`](../../br.com.wdc.kt.framework/br.com.wdc.kt.framework.api/README.md)), with the structures it answers. No entity, repository or persistence is here: the presentation depends on this module without seeing the server.

**Platforms:** JVM, Android, iOS, JS, wasmJs

A package per subject holds its actions and its `XxxStructs` (the error enum and what more than one action uses); a structure only one action uses is nested in it. Every action is for the user who calls it, the one the session says: none takes a user id. An action that only some roles may run names them in its contract (`ProductPriceUpdate.ROLES`), and lists `api.FORBIDDEN` among its errors ([ADR 0048](../../../docs/adr/0048-an-action-for-some-roles-declares-and-checks-them.md)); a screen reads the same set to know what to offer. The session itself is made of actions too (package `session`, [ADR 0046](../../../docs/adr/0046-the-sign-in-is-an-action-and-every-app-holds-an-api-session.md)): all public but `SessionQuery`.

| Action | Route (under `/api`) | Answers | Errors |
|---|---|---|---|
| `ProductListQuery(limit)` | `GET /products?limit` | The products by name, without descriptions (`ProductItem`) | — |
| `ProductQuery(productId)` | `GET /products/{productId}` | One product, with its description | `product.NOT_FOUND` |
| `ProductPricesQuery(productIds)` | `GET /products/prices?productId=…` | What the products cost now (`ProductPrice`); a product that is not there is left out | — |
| `ProductPriceUpdate(productId, price)` | `PUT /products/{productId}/price` (body `{"price"}`) | The product with its new price; **roles `ADMIN` or `MANAGER`** (`ROLES`). The price is more than zero, at most `MAX_PRICE` (1,000,000), in whole cents (the server's rule, `ProductPriceUpdateImpl.isValid` in `:store-api-impl`) | `api.FORBIDDEN`, `product.NOT_FOUND`, `product.INVALID_PRICE` |
| `ProductImageUpdate(productId, image)` | `PUT /products/{productId}/image` (body `{"image"}`, Base64) | Nothing; **roles `ADMIN` or `MANAGER`** (`ROLES`). The image is a PNG or a JPEG, by its first bytes, of at most `MAX_IMAGE` (2 MB) (the server's rule, `ProductImageUpdateImpl.isValid` in `:store-api-impl`). It reports the `Step` it reached (`CHECKING`, `SAVING`; an `ApiAction.Reporting`, [ADR 0146](../../../docs/adr/0146-a-long-action-reports-how-far-it-got-to-its-caller.md)) | `api.FORBIDDEN`, `product.NOT_FOUND`, `product.INVALID_IMAGE` |
| `PurchasesPageQuery(page, pageSize)` | `GET /purchases?page&pageSize` | One page of the caller's purchases, the most recent first (`PurchasePage`) | — |
| `ReceiptQuery(purchaseId)` | `GET /purchases/{purchaseId}/receipt` | The receipt of one of the caller's purchases (`Receipt`) | `purchase.NOT_FOUND` |
| `PurchaseCreate(checkout)` | `POST /purchases` | The purchase id; the same `checkoutId` again answers the purchase it made | `purchase.INVALID_ITEM`, `purchase.PRODUCT_NOT_FOUND` |
| `SignInChallenge(userName)` | `POST /auth/challenge` (body `{"userName"}`) | The nonce, salt and iterations of a SCRAM-SHA-256 sign-in (`Challenge`); **public** | — |
| `SignIn(credentials)` | `POST /auth/login` (body `{"userName", "proof", "nonce"}`) | `SignedIn`: the user (`SessionUser`: id, name, roles), the access and refresh tokens, when the access token expires, the intent signing key, the server's signature and a persistent token; **public** | `session.INVALID_CREDENTIALS` |
| `SessionResume(token)` | `POST /auth/resume` (body `{"token"}`, the persistent token) | `SignedIn`, a new session; **public** | `session.INVALID_CREDENTIALS` |
| `SessionRenew(token)` | `POST /auth/refresh` (body `{"token"}`, the refresh token) | `SignedIn`, the refresh token replaced; **public** | `session.INVALID_CREDENTIALS` |
| `SignOut(refreshToken)` | `POST /auth/logout` (body `{"refreshToken", "persistentToken"}`) | Nothing; **public** | — |
| `SessionQuery()` | `GET /session` | Who the caller's session is for, as the server knows the user now (`SessionUser`) | — |

A product's image is read by no action: a page points an `<img>` at `GET /image/product/{productId}.png`, served by the backend's `ImageController` ([`:backend`](../br.com.wdc.kt.store.backend/README.md#product-images)).

`StoreApi.ALL` lists them, for the server to serve and to check it does each. Each structure an action sends or answers is a `@JsonRecord`: its codec is generated from its constructor by [`framework-api-processor`](../../br.com.wdc.kt.framework/br.com.wdc.kt.framework.api.processor/README.md) (KSP, run once on the common code), and its companion hands it out. A field missing or of another kind is `api.INVALID_INPUT`, named by the structure (`@JsonRecord(what = "a line of the checkout")`).

```kotlin
// in a presenter of :store-presentation
val product = app.actions.run(ProductQuery(productId)).product
```

Depends on `framework-api` only. The implementations are the server's: [`:store-api-impl`](../br.com.wdc.kt.store.api.impl/README.md).

## Files

```
src/commonMain/kotlin/br/com/wdc/store/api/
├── StoreApi.kt                # StoreApi.ALL: every contract; MAX_ROWS, the most rows a list action answers
├── product/
│   ├── ProductStructs.kt      # product.NOT_FOUND, INVALID_PRICE, INVALID_IMAGE, ProductItem
│   ├── ProductListQuery.kt
│   ├── ProductQuery.kt
│   ├── ProductPricesQuery.kt  # with ProductPrice
│   ├── ProductImageUpdate.kt  # with NewImage and Step; ROLES, MAX_IMAGE
│   └── ProductPriceUpdate.kt  # with NewPrice; ROLES, MAX_PRICE
└── purchase/
    ├── PurchaseStructs.kt     # purchase.INVALID_ITEM, PRODUCT_NOT_FOUND, NOT_FOUND
    ├── PurchasesPageQuery.kt  # with PurchasePage, PurchaseSummary
    ├── ReceiptQuery.kt        # with Receipt, ReceiptLine
    └── PurchaseCreate.kt      # with Checkout, PurchaseLine
└── session/
    ├── SessionStructs.kt      # session.INVALID_CREDENTIALS, SessionToken, SessionUser, SignedIn
    ├── SignInChallenge.kt     # with UserName, Challenge
    ├── SignIn.kt              # with Credentials
    ├── SessionResume.kt
    ├── SessionRenew.kt
    ├── SignOut.kt
    └── SessionQuery.kt
```
