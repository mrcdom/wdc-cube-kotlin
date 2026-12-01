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
- `fault/` holds the **fault injection properties**: writes made while something underneath fails, and what the caller was told compared with what the database holds. `FaultProxy` is the network between a client and the server: it loses a request or its response, delivers a request twice, or answers 502 in the server's place. `FaultyDataSource` is the database: the n-th JDBC operation (getting a connection, preparing or running a statement, committing, rolling back, switching autocommit) fails, and it counts the connections not given back. `RemoteTransactionFaultProperties` writes through the API over the faulty network, in remote transactions and outside them: a block told to have worked wrote each row once, one that failed with the server's answer wrote none, one left without an answer wrote all or none, and no remote transaction stays open. `DatabaseFaultProperties` (in process) and `RemoteDatabaseFaultProperties` (through the API) write over the faulty database: what returned is written, what failed is not, a `requiresNew` block stands on its own outcome, no connection is left borrowed and no transaction left bound. `RemoteChannelFaultProperties` signs a user in over the remote channel, who opens a product, adds it to the cart and buys it, while the socket drops right after a step is sent; the client reconnects to the same session and sends the step again with the same request id: one purchase, with the quantity asked, and no error in the host's log.

## Mutation testing

[`mutation.sh`](mutation.sh) runs [PIT](https://pitest.org) over the classes the framework's and the Store's modules compiled for the JVM, with this module's tests and each module's own: it changes the code a little at a time (a `<` for a `<=`, a condition negated, a call removed) and tells which changes no test noticed. It is not part of the build — a full run takes about half an hour.

```bash
export JAVA_HOME=…/jdk-21
./mutation.sh                                 # everything
./mutation.sh 'br.com.wdc.framework.jooq.*'   # some classes
```

The report is `build/pit-reports/index.html` (and `mutations.csv`). The generated properties stay out of the run (a random sample would notice a change in one run and not in the next), and so does the test that starts a PostgreSQL server.

PIT changes bytecode, and Kotlin compiles to more of it than the source shows: a change that survives on a line with a null check, a `suspend` function's signature, a default argument or a log message is not a missing test. One that survives in code that decides something — who may, how many, what is written, what is answered — is.
- `testPostgres` uses an embedded PostgreSQL, which starts on its own. With `STORE_TEST_PG_URL` (+ `_USER`, `_PASSWORD`) it uses that server **and deletes its data**.
- `live/LiveBackendSmokeTest` only runs with `STORE_LIVE_BACKEND_URL` set: it exercises a running backend and writes a purchase to it.

Details in the [persistence architecture](../../../docs/architecture-persistence.md#tests).
