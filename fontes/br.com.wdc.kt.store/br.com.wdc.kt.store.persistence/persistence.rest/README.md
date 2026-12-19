# persistence.rest

REST endpoints of the repositories, on top of [`framework-rest`](../../../br.com.wdc.kt.framework/br.com.wdc.kt.framework.rest/README.md) (Javalin).

| Path | What it is |
|---|---|
| `/api/repo/<entity>/…` | The repository operations (`insert`, `update`, `delete`, `count`, `fetch`, `fetch-page`, `fetch-by-id`, `GET {id}`), for `user`, `product`, `purchase` and `purchase-item` |
| `/api/repo/product/{id}/image` | The product image: `GET` (public; `?size=N` scales it down; 204 without an image, 404 without the product; revalidated by `ETag`) and `PUT` (checked as an update of the `image` field). The images served are cached in memory (`ProductImageCache`), cleared after the commit of a change |
| `/api/products…`, `/api/purchases…`, `/api/auth/…`, `/api/session` | The presentation's actions (`StoreApi.ALL`, of [`:store-api`](../../br.com.wdc.kt.store.api/README.md)), each at its own method and route: `GET /api/products`, `GET /api/products/{productId}`, `GET /api/products/prices`, `GET /api/products/{productId}/image` (public), `GET /api/purchases`, `GET /api/purchases/{purchaseId}/receipt`, `POST /api/purchases`, and the session's: `POST /api/auth/challenge`, `login`, `resume`, `refresh` and `logout` (public; SCRAM-SHA-256), `GET /api/session`. Run by an invoker of the API's own (`StoreApiImpls.newInvoker()`) for the user the token names (401, `api.SESSION_EXPIRED`, without one); the checkout in one transaction, carried out once per `X-Request-Id`; a failure is `{code, message, params}`. The sign-in's are limited per client address (`AddressRateLimit`, `security.auth.requestsPerMinute`, one count per API) and, on failed sign-ins, per user (`LoginThrottle`, counted in the database); 429 with `Retry-After` above either ([ADR 0046](../../../../docs/adr/0046-the-sign-in-is-an-action-and-every-app-holds-an-api-session.md)). What the presenters use |
| `/api/tx/…` | Client-driven remote transaction (`begin`, with the id the client names it by, `commit`, `rollback`, `status`) |
| `/openapi.json` | The API's OpenAPI description, derived from the domain |

Each controller configures the `RepositoryRpc` of its entity, which reads and writes with the domain codec — the same one the client uses. **Access is decided by the entity's data policy** (package `security`, on `framework-rest`'s [data policy](../../../br.com.wdc.kt.framework/br.com.wdc.kt.framework.rest/README.md#data-policy)) — the only authorization of the repository API; the routes only require an authenticated caller. Every write is atomic, and carried out once per call (`X-Request-Id`); errors are mapped to status codes (400, 401, 403, 404, 409, 410 for an unknown or expired remote transaction, 429).

| Entity | ADMIN | CUSTOMER | MANAGER |
|---|---|---|---|
| `user` | reads every user (not the password), creates, updates, deletes | reads their own user | reads their own user in full, the others by name with the login masked (`f*****`) |
| `product` | reads, creates, updates, deletes (image included) | reads the catalog | as ADMIN |
| `purchase` | reads, creates, updates (date, buyer), deletes | reads and creates their own purchases — for themselves only, without a date | reads their own purchases |
| `purchase-item` | reads, creates, updates, deletes | reads the items of their own purchases; creates items only with a new purchase, without a price | reads the items of their own purchases |

- **A purchase is a receipt**: once written, only an ADMIN changes it or its items — a CUSTOMER creates items only inside the purchase they come with, and a stored purchase, their own included, takes no new line. The server dates it: a CUSTOMER that sends `buyDate` is refused (403).
- **A new row comes without its key**, and so do the rows of its collections: the server assigns it, and one sent is 400, with security on or off.
- **The password is write-only**: in no read grant; projecting it is refused (403, naming `password`), with security on or off. On insert and update it is stored as a SCRAM-SHA-256 verifier with a fresh salt (`PasswordVerifiers.fromPassword`, in `beforeInsert`/`beforeUpdate`, after the policy's check): encrypted with the session's RSA key when there is a session (otherwise 400), as typed without security.
- **A new password ends the user's sessions**, as a change of roles or login does, and the user's deletion (`AuthenticationService.endSessionsOf`, in `beforeUpdate`/`beforeDelete`); once the change commits, the remote views signed in as that user are signed out too, on every instance (with the mesh or PostgreSQL between them; on H2 without the mesh, on this instance). With security on, only an ADMIN updates a user, so only an ADMIN changes a password — anyone's, their own included (which signs them out).
- **A login is one user's**: another user's login, in any case or with spaces around, is refused on insert and update (400, a value that is already taken).
- **The price of an item is the server's**: the item repository takes the product's on every insert, and on an update that touches the price or the product — in process as through the API.
- **Queries have a cap**: at most 1000 rows; a `limit` or `pageSize` above it, a `fetch` without a limit that would bring more, and a collection past it are 400 — refused, not cut.
- **Default shapes**, for a read without a projection (security on): a purchase is its receipt (date, buyer's name, items with quantity, price and the product's name and price); an item is its quantity, price and product (name and price); a user or a product, every field the role reads. Without security, the repository's own fields.
- Projecting, filtering or sorting by a field the caller's roles do not read is 403, naming it; the alternative groups of a criteria (`anyOf`) are refused (400).
- The security context carries the user's **role names** (`Role.ADMIN`, `CUSTOMER`, `MANAGER`); roles carry no permissions of their own.

`RepositoryApiRoutes.create()` builds the `RestApi`; `RepositoryApiRoutes.configure(config)` installs it on a Javalin. Used by the backend and the tests. Security is on if an `AuthenticationService` is registered when the API is built; the backend always registers one, so only a test builds the API without it.

See the [persistence architecture](../../../../docs/architecture-persistence.md#rest-api) and the [security architecture](../../../../docs/security-architecture.md).
