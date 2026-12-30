# store-domain

The WDC Store application domain: entities, criteria and repository contracts.

**Platforms:** JVM, Android, iOS, JS, wasmJs

Each entity has its own package — `product`, `user`, `purchase`, `purchaseitem` — with three classes:

| Class | Role |
|---|---|
| `Xxx` | The entity. Also serves as a projection: field set = "fetch this field" |
| `XxxCriteria` | The filters and ordering of a query. Each field is set by its `withXxx`: `withXxx(value)` for equality, `withXxx { it.… }` for any other condition, one a call ([ADR 0162](../../../docs/adr/0162-every-field-of-a-criteria-is-set-by-its-with.md)) |
| `XxxRepository` | The contract, implemented on the server only (jOOQ, `:store-persistence`): the clients reach the data through the actions ([ADR 0047](../../../docs/adr/0047-the-repositories-are-not-served-over-http.md)) |

`LoginKey` (in [`framework-domain`](../../br.com.wdc.kt.framework/br.com.wdc.kt.framework.domain/README.md)) is what the same login is, however it is typed — trimmed and in lower case. The sign-in, the count of failed sign-ins and the uniqueness of a login all go by it; `UserCriteria.withLogin(typed)` filters by it (the criterion `loginKey`, whose other conditions go by `withLoginKey { … }`), while a filter by `userName` compares the login as written.

Also here: `StoreTransactions` (the application's transaction service), security (`Role`; `IntentSignKeys`, the per-user key that signs the web clients' addresses, which the Store's action `IntentKeyQuery` hands out from `IntentSignKeys.BEAN`; and `Scram.respond(userName, password, challenge)`, the client's side for a `ChallengeResult`. The sign-in service, `AuthenticationService` with `AuthResult`, `ChallengeResult` and `SecurityContext`, is in [`framework-domain`](../../br.com.wdc.kt.framework/br.com.wdc.kt.framework.domain/README.md); the SCRAM-SHA-256 computation, `Scram`, `ScramVerifier` and `CryptoProvider`, in [`framework-api`](../../br.com.wdc.kt.framework/br.com.wdc.kt.framework.api/README.md)) and configuration (`StoreConfig`, on the JVM).

See also the [security architecture](../../../docs/security-architecture.md).

See the [persistence architecture](../../../docs/architecture-persistence.md).
