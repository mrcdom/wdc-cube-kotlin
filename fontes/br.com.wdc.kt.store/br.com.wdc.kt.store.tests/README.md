# store-tests

Integration tests of the WDC Store application: repositories, the HTTP API (actions and images), transactions, security, schema and presenters.

```bash
cd fontes
./gradlew test                         # in-memory H2
./gradlew :store-tests:testPostgres    # the same suite on embedded PostgreSQL
./gradlew check                        # both
./gradlew :store-tests:test --tests "br.com.wdc.store.test.StoreWorkflowTest"   # one class
./gradlew :store-tests:test --tests "*HostileInputProperties" -PpropertyTries=2000  # the generated properties, deeper
```

- `testPostgres` uses an embedded PostgreSQL, which starts on its own. With `STORE_TEST_PG_URL` (+ `_USER`, `_PASSWORD`) it uses that server **and deletes its data**: point it at a dedicated schema with `?currentSchema=…`.
- `live/LiveBackendSmokeTest` only runs with `STORE_LIVE_BACKEND_URL` set: it exercises a running backend and writes a purchase to it.
- The generated properties (`hostile/`, `fault/`, below) run with the suite, 100 cases each by default (fewer where a case is a whole session of the remote channel); `-PpropertyTries=N` sets another number for all of them.

- The repository tests (`repository/Abstract*RepositoryTest`) run straight on the server's repositories; `repository/ProductImageEndpointTest` covers `GET /image/product/{productId}.png` (sizes, `ETag`, a new image reaching what it serves).
- `presentation/`, `navigation/`, `service/` and the tests at the root of the package cover the presenters without a view (`mock/` is their view layer, and `StoreApplicationMock` runs on a `TestHost` of `framework-cube-test`, with a fixed clock and locale, its history recorded; `ConfirmViewMock` and `AlertViewMock` stand for the dialogs, answered as the user would with `StoreApplicationMock.answer(yes)` and `closeAlert()`): navigation and guards, the sign-in and the lost session, the cart and the checkout, the server's actions (`:store-api`, `:store-api-impl`) in process (`StoreActionsTest`) and over HTTP (`StoreActionsRestTest`), and the action only some roles may run: the price change in process (`ProductPriceUpdateTest`: an admin and a manager change a price, a customer is refused before anything is read, a bad price and an unknown product are refused) and over HTTP (`StoreActionsRestTest`: 200 for the admin, 403 `api.FORBIDDEN` for a customer, 401 without a token), and on the product screen (`presentation/ProductPriceEditTest`: the editor offered to the admin and not to a customer, who is refused when sending the event anyway).
- `transaction/` covers the atomic checkout; `security/` the SCRAM login and its throttle of failed sign-ins (shared by instances), the sign-in's limit per address, and the sessions — the persistent token, the remote view's own session and their end across instances, and the sign-out (`SignOutTest`); the tests that call the API over HTTP sign in with `util/TestSession` (`RestTestEnvironment.session`, `loginAs`), which answers the challenge with `util/ScramChallenge.kt` (`Scram.respond` for a `ChallengeResult`, the client's side the tests play); `schema/` covers the migrations and the jOOQ classes; `doc/` checks the OpenAPI against the routes the server serves (each action's, and the products' images). `util/RestTestEnvironment` serves what the server serves over HTTP (`StoreApiRoutes`) and exposes the server's repositories in process, to arrange the data and to check what a call wrote.
- `hostile/` holds the **hostile input properties**: the surfaces a client other than this project's can reach, sent what no client of this project writes (`HostileJson`: the API's own field names with values of any type, criteria with operators and values out of place, deep nesting, text that is no JSON). `ApiHostileInputProperties` calls every operation the OpenAPI document lists — the actions and the products' images —, signed in, with hostile bodies, path ids and headers (`X-Request-Id`): never a 5xx, and every table still reads. `AuthHostileInputProperties` does the same to the sign-in endpoints, and calls the API with forged tokens, which never read anything. `RemoteHostileInputProperties` talks to the remote host over a real WebSocket after a real handshake, signed in or not (`util/RemoteChannelClient`): request ids of any type, events for the views the host sent and for made-up ones, codes out of range, form data of any shape. The session must still answer a valid navigation, and the host must log no error (`util/HostErrorLog`).
- `fault/` holds the **fault injection properties**: writes made while something underneath fails, and what the caller was told compared with what the database holds. `FaultyDataSource` is the database: the n-th JDBC operation (getting a connection, preparing or running a statement, committing, rolling back, switching autocommit) fails, and it counts the connections not given back. `DatabaseFaultProperties` writes in process over the faulty database: what returned is written, what failed is not, a `requiresNew` block stands on its own outcome, no connection is left borrowed and no transaction left bound. `RemoteChannelFaultProperties` signs a user in over the remote channel, who opens a product, adds it to the cart and buys it, while the socket drops right after a step is sent; the client reconnects to the same session and sends the step again with the same request id: one purchase, with the quantity asked, and no error in the host's log.

## Mutation testing

[`mutation.sh`](mutation.sh) runs [PIT](https://pitest.org) over the classes the framework's and the Store's modules compiled for the JVM, with this module's tests and each module's own: it changes the code a little at a time (a `<` for a `<=`, a condition negated, a call removed) and tells which changes no test noticed. It is not part of the build — a full run takes about half an hour.

```bash
export JAVA_HOME=…/jdk-21
./mutation.sh                                 # everything
./mutation.sh 'br.com.wdc.framework.jooq.*'   # some classes
```

The report is `build/pit-reports/index.html` (and `mutations.csv`). The generated properties stay out of the run (a random sample would notice a change in one run and not in the next), and so does the test that starts a PostgreSQL server. `PIT_THREADS` sets the threads (6 by default), `PIT_TESTS` narrows the tests that run (`br.com.wdc.*` by default), and `PIT_SKIP_BUILD=1` runs on what is already compiled.

PIT changes bytecode, and Kotlin compiles to more of it than the source shows: a change that survives on a line with a null check, a `suspend` function's signature, a default argument or a log message is not a missing test. One that survives in code that decides something — who may, how many, what is written, what is answered — is.

Details in the [persistence architecture](../../../docs/architecture-persistence.md#tests).
