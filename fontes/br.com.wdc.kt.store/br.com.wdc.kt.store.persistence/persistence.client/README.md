# persistence.client

Multiplatform REST client: implements the domain's repositories and transaction service over HTTP.

**Platforms:** JVM, Android, iOS, JS, wasmJs

- `HttpReadOnlyRepository` / `HttpRepository` — the queries and, in the second, also the writes, once for every entity; each `HttpXxxRepository` only supplies the codec and the path. The row cap of the repository contract (`RowCap`) is checked before a request is sent, so a slice the server would refuse is refused the same way without a round trip.
- `HttpTransport` — `suspend` on every platform (no thread waits for the network). `BaseHttpTransport` handles the token, session renewal on 401 (once for calls refused together), the headers every call carries — `X-Client-Id`, `X-Request-Id` (a new id per call, the same when the call is repeated after a renewal: the server carries a write out once per id) and `X-Tx-Id` inside a remote transaction — and the server's refusals, which come back as the exception the server threw (400 `InvalidRequestException`, 401 `UnauthenticatedException`, 403 `AccessDeniedException`, 404 `NotFoundException`, 409 `TransactionConflictException`, 410 `RemoteTransactionNotFoundException`, 429 `TooManyRequestsException`); each platform only sends a request: `OkHttpTransport` (JVM and Android, OkHttp's asynchronous call, each call sent once — no retry of its own), `JsHttpTransport` and `WasmHttpTransport` (`fetch`), `IosHttpTransport` (`NSURLSession` data task). The remote transaction goes with the coroutine that opened it (`RestTransactionService`; `inRemoteTransaction` for one opened by hand).
- `RestTransactionService` — makes several writes atomic by opening a transaction on the server, under an id it makes itself: a begin that fails without telling whether it opened is rolled back by that id. When the outcome of a commit is in doubt — no answer, a 409, a cancelled call — it asks the server (`GET /api/tx/status`) before deciding; a block that fails or is cancelled still sends its rollback.
- `RestAuthClient` / `RestAuthenticationService` — the SCRAM-SHA-256 login (the client's proof, and the check of the server's signature) and session renewal.
- `RestRepositoryBootstrap.initialize(config, cryptoProvider)` — registers everything; every client entry point calls it.

Used by the local views (Compose and native), where the presenters run on the client. See the [persistence architecture](../../../../docs/architecture-persistence.md#http-client).
