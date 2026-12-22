# store-domain

The WDC Store application domain: entities, criteria and repository contracts.

**Platforms:** JVM, Android, iOS, JS, wasmJs

Each entity has its own package — `product`, `user`, `purchase`, `purchaseitem` — with three classes:

| Class | Role |
|---|---|
| `Xxx` | The entity. Also serves as a projection: field set = "fetch this field" |
| `XxxCriteria` | The filters and ordering of a query |
| `XxxRepository` | The contract, implemented on the server only (jOOQ, `:store-persistence`): the clients reach the data through the actions ([ADR 0047](../../../docs/adr/0047-the-repositories-are-not-served-over-http.md)) |

The `user` package also has `LoginKey`: what the same login is, however it is typed — trimmed and in lower case. The sign-in, the count of failed sign-ins and the uniqueness of a login all go by it; `UserCriteria.withLogin(typed)` filters by it (the criterion `loginKey`), while a filter by `userName` compares the login as written.

Also here: `StoreTransactions` (the application's transaction service), security (`SecurityContext`, `Role`, `AuthenticationService` (the server's: the session's actions run on it), and `ChallengeResult` with `Scram.respond(userName, password, challenge)`; the SCRAM-SHA-256 computation itself, `Scram`, `ScramVerifier` and `CryptoProvider`, is in [`framework-api`](../../br.com.wdc.kt.framework/br.com.wdc.kt.framework.api/README.md)) and configuration (`StoreConfig`, on the JVM).

See also the [security architecture](../../../docs/security-architecture.md).

See the [persistence architecture](../../../docs/architecture-persistence.md).
