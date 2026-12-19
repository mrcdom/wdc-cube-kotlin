# store-domain

The WDC Store application domain: entities, criteria, repository contracts and the codecs all of it travels with.

**Platforms:** JVM, Android, iOS, JS, wasmJs

Each entity has its own package — `product`, `user`, `purchase`, `purchaseitem` — with four classes:

| Class | Role |
|---|---|
| `Xxx` | The entity. Also serves as a projection: field set = "fetch this field" |
| `XxxCriteria` | The filters and ordering of a query |
| `XxxRepository` | The contract, implemented on the server (jOOQ) and on the client (HTTP) |
| `XxxCodec` | JSON reading and writing — the same on client and server |

The `user` package also has `LoginKey`: what the same login is, however it is typed — trimmed and in lower case. The sign-in, the count of failed sign-ins and the uniqueness of a login all go by it; `UserCriteria.withLogin(typed)` filters by it (the criterion `loginKey`), while a filter by `userName` compares the login as written.

Also here: `StoreTransactions` (the application's transaction service), security (`SecurityContext`, `Role`, `AuthenticationService` (the server's: the session's actions run on it), the SCRAM-SHA-256 computation `Scram`/`ScramVerifier` shared by server and clients, `CryptoProvider`) and configuration (`StoreConfig`, on the JVM).

See also the [security architecture](../../../docs/security-architecture.md).

See the [persistence architecture](../../../docs/architecture-persistence.md).
