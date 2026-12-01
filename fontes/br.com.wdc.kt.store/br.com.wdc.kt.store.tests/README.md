# store-tests

Integration tests of the WDC Store application: repositories, REST API, transactions, security, schema and presenters.

```bash
cd fontes
./gradlew test                         # in-memory H2
./gradlew :store-tests:testPostgres    # the same suite on embedded PostgreSQL
./gradlew check                        # both
```

- The repository tests (`repository/Abstract*RepositoryTest`) run in two modes: straight on the repository and through the full REST path.
- `transaction/` covers the atomic checkout and the remote transaction; `repository/SecuredRest*` covers the API's data policies (what each role reads and writes, per-user scope); `security/` the SCRAM login and its throttle of failed sign-ins (shared by instances), the `/api/auth` limit per address, and the sessions — their life on the client and their end across instances; `schema/` covers the migrations and the jOOQ classes; `doc/` checks the OpenAPI against the domain.
- `contract/` holds the **contract properties** (kotest-property): `ProductContractProperties`, `UserContractProperties` and `PurchaseContractProperties` generate sequences of operations with hostile values (any script, control characters, half of a surrogate pair, NaN, numbers and dates out of range, text longer than a column, slices out of bounds) and run each sequence against the server's repository and then, on a new database, against the HTTP client: every answer and the final tables must match, and no operation may fail with an error the contract does not name (a 500, a raw driver exception). They run with the suite (100 sequences each; `-PpropertyTries=2000` digs deeper), on H2 and on PostgreSQL; a failure prints the shrunk sequence and the seed that repeats it.
- `hostile/` holds the **hostile input properties**: the surfaces a client other than this project's can reach, sent what no client of this project writes (`HostileJson`: the API's own field names with values of any type, criteria with operators and values out of place, deep nesting, text that is no JSON). `ApiHostileInputProperties` calls every repository and transaction operation the OpenAPI document lists, with hostile bodies, path ids and headers (`X-Tx-Id`, `X-Request-Id`), and every field of every entity with each value of the wrong type: never a 5xx, and every table still reads. `AuthHostileInputProperties` does the same to the sign-in endpoints, and calls the API with forged tokens, which never read anything. `RemoteHostileInputProperties` talks to the remote host over a real WebSocket after a real handshake, signed in or not (`util/RemoteChannelClient`): request ids of any type, events for the views the host sent and for made-up ones, codes out of range, form data of any shape. The session must still answer a valid navigation, and the host must log no error (`util/HostErrorLog`).
- `testPostgres` uses an embedded PostgreSQL, which starts on its own. With `STORE_TEST_PG_URL` (+ `_USER`, `_PASSWORD`) it uses that server **and deletes its data**.
- `live/LiveBackendSmokeTest` only runs with `STORE_LIVE_BACKEND_URL` set: it exercises a running backend and writes a purchase to it.

Details in the [persistence architecture](../../../docs/architecture-persistence.md#tests).
