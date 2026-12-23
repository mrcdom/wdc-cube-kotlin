# store-api-rest

The WDC Store's HTTP API, on top of [`framework-rest`](../../br.com.wdc.kt.framework/br.com.wdc.kt.framework.rest/README.md) (Javalin, JVM): the presentation's actions, each at its own route, and the products' images.

| Path | What it is |
|---|---|
| `/api/products…`, `/api/purchases…`, `/api/auth/…`, `/api/session` | The presentation's actions (`StoreApi.ALL`, of [`:store-api`](../br.com.wdc.kt.store.api/README.md)), each at its own method and route: `GET /api/products`, `GET /api/products/{productId}`, `GET /api/products/prices`, `PUT /api/products/{productId}/price` (roles `ADMIN` or `MANAGER`: 403, `api.FORBIDDEN`, for anyone else), `GET /api/purchases`, `GET /api/purchases/{purchaseId}/receipt`, `POST /api/purchases`, and the session's: `POST /api/auth/challenge`, `login`, `resume`, `refresh` and `logout` (public; SCRAM-SHA-256), `GET /api/session`. Run by the server's invoker (`StoreApiImpls.invoker`, the one the remote views run too) for the user the token names, with the session's roles (`StoreCaller.of`; 401, `api.SESSION_EXPIRED`, without one); the checkout in one transaction, carried out once per `X-Request-Id`; a failure is `{code, message, params}`. The sign-in's are limited per client address (`AddressRateLimit`, `security.auth.requestsPerMinute`, one count per client address for the server, over REST or a remote view) and, on failed sign-ins, per user (`LoginThrottle`, counted in the database); 429 with `Retry-After` above either ([ADR 0046](../../../docs/adr/0046-the-sign-in-is-an-action-and-every-app-holds-an-api-session.md)) |
| `GET /image/product/{productId}.png` | A product's image, public (`ProductImageRoute`): `?size=` scales it to 16..1024 pixels on its longer side; revalidated by `ETag` (`If-None-Match` with the current one answers 304); 204 when the product has no image, 404 when there is no such product, 400 when the id is not a number. What was read, original and scaled, is kept in memory (`ProductImageCache`, in `:store-persistence`), which the product repository clears after the commit of an image written or a product deleted. It is not an action: a page points an `<img>` at it |
| `/openapi.json` | The API's OpenAPI description: each action from its contract, the image route from its own description, the intro, tags and security from `doc/StoreApiDocs` |

The repositories are not served: what a client may do with the data is what an action does, for the use it was made for ([ADR 0047](../../../docs/adr/0047-the-repositories-are-not-served-over-http.md)). The authorization is the actions' own ([`:store-api-impl`](../br.com.wdc.kt.store.api.impl/README.md)): each one reads only the caller's rows and only the fields its answer has, and one for some roles checks them first ([ADR 0048](../../../docs/adr/0048-an-action-for-some-roles-declares-and-checks-them.md)).

`StoreApiRoutes.create()` builds the `RestApi`; `StoreApiRoutes.configure(config)` installs it on a Javalin. Used by the backend and the tests. An `AuthenticationService` must be registered when the API is built: the token (`Authorization: Bearer`) is resolved by it into a `StorePrincipal`, the caller of the actions.

## Files

```
src/main/kotlin/br/com/wdc/store/api/rest/
├── StoreApiRoutes.kt       # The RestApi: security, transactions, OpenAPI, the actions and the image route
├── StorePrincipal.kt       # The caller: the SecurityContext the token resolves to
├── ProductImageRoute.kt    # GET /image/product/{productId}.png
└── doc/
    └── StoreApiDocs.kt     # The OpenAPI intro, tags and security
```

The tests are in `:store-tests` (`StoreActionsRestTest`, `ProductImageEndpointTest`, `OpenApiSpecTest`, `ApiHostileInputProperties`, over `RestTestEnvironment`). See the [persistence architecture](../../../docs/architecture-persistence.md) and the [security architecture](../../../docs/security-architecture.md).
