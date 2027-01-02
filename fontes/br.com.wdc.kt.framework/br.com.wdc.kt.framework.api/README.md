# framework-api

The contract of the actions a presentation asks of its server, shared by the client and the server (KMP). An action is a REST route of its own: the contract says its method and route, what goes in the path, the query and the body, what it answers and the errors it may answer. No entity, repository or HTTP library is here, so a client depends on the contracts without seeing the server ([ADR 0045](../../../docs/adr/0045-an-action-is-a-rest-route-declared-in-a-contract-module.md)). It also holds the sign-in's SCRAM-SHA-256, which the client and the server both compute (`security`).

**Platforms:** JVM, Android, iOS, JS, wasmJs. Published on Maven Central as `io.github.mrcdom.wdc.kt:framework-api` (from 0.6.0). Brings along `framework-commons`.

| Type | What it is |
|---|---|
| `ApiAction<O>` | An action: an instance of a class, with the request as its fields; `O` is its outcome. Its `contract` is its companion object. |
| `ActionContract<A, B, O>` | How the action goes over REST: `HttpMethod` (`GET` reads; `POST`, `PUT`, `PATCH`, `DELETE` write), the route (`/orders/{orderId}`), the subject (`order`), a summary, the answer (`answer(codec)`, `answer(Codecs.BYTES)`, `ActionAnswer.none()`), the errors it declares, whether it is `public`, and whether a copy of the write gets the first one's answer (`keepsAnswer`, `false` for one that gives credentials). Its parameters are `path`, `query`, `queryList`, `sortList` (a list's order, `?sort=UNIT_PRICE:desc&sort=NAME`, over an enum of the fields, `ParamType.sortOf`; ADR 0151) and one JSON `body`; a number parameter may be bounded (`atLeast`, `atMost`) and a list counted (`upTo`), which the OpenAPI document says and a request out of the bounds, a term the fields cannot say or more values is refused for (`api.INVALID_INPUT`); `write`/`read` put an action into an `ActionRequest` and take it back, `outcome` makes the outcome of an `ApiReply`. `validate()` checks that the route is well formed, its variables are the path parameters, a `GET` has no body and no error is declared twice. |
| `ApiAction.Reporting<O, P>`, `ActionContract.reports` | An action that reports how far it got ([ADR 0146](../../../docs/adr/0146-a-long-action-reports-how-far-it-got-to-its-caller.md)): it implements `ApiAction.Reporting`, and its contract declares the reports, `reports(codec, type, doc)`, one JSON value each (`ActionContract.progress`). `run(action, progress)` of a runner hands them to the caller's `ProgressSink<P>` (`framework-commons`); a runner that cannot follow them runs the action as any other. |
| `ApiError` | A failure an action may answer: an enum item per subject, with its HTTP status. Its `code` is `subject.NAME` (`order.NOT_FOUND`). |
| `Api.Error` | The nine every application shares (subject `api`), which a client takes from any action: `SESSION_EXPIRED` 401, `FORBIDDEN` 403, `INVALID_INPUT` 400, `NOT_FOUND` 404, `METHOD_NOT_ALLOWED` 405, `IN_PROGRESS` 409 (a copy of the write still being carried out), `TOO_MANY_REQUESTS` 429, `UNAVAILABLE` 503, `INTERNAL` 500, each with a text of its own. `Api.Error.ofStatus` is the one a status means. The framework answers them around the action by itself; an implementation answers `FORBIDDEN`, `NOT_FOUND` and `TOO_MANY_REQUESTS` (`declaredByTheAction`) only when its action declares them. |
| `ApiException` | A failure as it is thrown, on the client and on the server: the error, a message and string `params` (`seconds`, on a 429). On the wire it is `ApiErrorBody`, `{"code", "message", "params"}`. |
| `ApiTiming` | How long the call took: `server`, from `Server-Timing: action;dur=…`, and `total`, measured by the runner. An outcome carries it. |
| `JsonCodec<T>`, `Codecs` | Writes and reads one value with the streaming JSON of `framework-commons`, without reflection. A structure is its own codec, through its companion: generated when it is a `@JsonRecord`, written by hand when its wire cannot be said so (`ApiErrorBody`, whose `params` is a map left out when empty). `Codecs` has the plain values, `nullable`, `listOf` (and `listOf(codec, name, what)`, the list of a field, which refuses a `null` item), `enumOf`, `required`, and the markers `BYTES` and `VOID`. |
| `JsonRecord`, `JsonField` | A structure whose codec is generated from its primary constructor, at compile time, by [`framework-api-processor`](../br.com.wdc.kt.framework.api.processor/README.md) (KSP): an object of its package named after its enclosing types and its own name (`ProductStructs.ProductItem` → `ProductStructsProductItemCodec`), which the companion hands out (`companion object Codec : JsonCodec<ProductItem> by ProductStructsProductItemCodec`). Each `val` goes under its name, in order; a type that is not nullable must be there, a nullable one reads `null` when missing and writes `null`; a list missing reads empty; a name the structure does not know is skipped. `@JsonField` gives another `name`, makes a `String` or a `List` `required` (a blank text refused both ways, a missing list refused), or leaves a `null` out (`omitNull`). `@JsonRecord(what)` names the structure in the refusals (by default its name in words: `PurchaseLine` → "the purchase line"). |
| `ActionRunner` | `suspend fun run(action)`: what a presentation holds, without knowing where the action runs. In the server's process it is `LocalActionRunner`, of [`framework-api-server`](../br.com.wdc.kt.framework.api.server/README.md). |
| `ApiSession` | The application's API session: its `accessToken`, and `renew(refused)`, which answers whether a call refused with that token can go again with the session's token now (by default it cannot). `ApiSession.ANONYMOUS` and `bearer(token)` never renew. `SessionTransport` and `LocalActionRunner` take one. |
| `ApiTransport` | The application's HTTP client, one per platform: `send(method, path, headers, body): ApiAnswer` sends one request with the headers it is told and gives back the status, the headers and the body; `newId()` makes an id (a random UUID by default). It knows no session, no token and no header of the API. |
| `SessionTransport` | The `ActionTransport` over an `ApiTransport` that owns everything a call carries besides itself ([ADR 0066](../../../docs/adr/0066-the-runner-renews-the-session.md)): the client's `X-Client-Id` (`Api.CLIENT_ID_HEADER`, made once per transport unless it is told), a fresh `X-Request-Id` on each write — made once per call, so the call sent again after a renewal is the same call —, the session's access token as `Authorization: Bearer` on each call that is not public, the told `Accept-Language` and `X-Time-Zone`, `Content-Type` and `Accept`, and `Prefer: respond-async` when the call prefers a task. When a call is refused as `api.SESSION_EXPIRED`, it asks the session to renew (`ApiSession.renew`) and sends the call once more. |
| `HttpActionRunner` | Runs over REST, under `/api` unless told otherwise, through an `ActionTransport` (`send(ActionCall): ApiAnswer`; an `ActionCall` is the method, the path and query, the JSON body, whether the action is public, whether it answers bytes and whether it prefers a task). It knows no session: it encodes the action, sends it and decodes the answer. `HttpActionRunner(http, session, locale)` builds it over a `SessionTransport`. A failure comes back as the same `ApiException` when the action declares its code or it is one of `Api.Error`. An answer without a code (the server's pipeline refused before the action) becomes the `Api.Error` of its status. A code the contract does not declare is `api.INTERNAL`, with the code and the server's message in its message; a failure without a code of no `Api.Error` status is `api.UNAVAILABLE` for a gateway's 502 or 504 and `api.INTERNAL` otherwise ([ADR 0054](../../../docs/adr/0054-a-failure-the-action-does-not-declare-is-api-internal.md)). A 429 names its wait from the failure's `seconds`, or else from `Retry-After` when it is a whole number of seconds; a date or anything else names none ([ADR 0102](../../../docs/adr/0102-a-token-expires-with-its-session-and-the-api-says-its-bounds.md)). `run(action, progress)` of an action that reports, with a sink that listens (not `ProgressSink.none()`), asks for a task (`ActionCall.prefersTask`), follows the `Location` the server gave, 50 ms after the start (`FIRST_LOOK`) and then every `pollInterval` (250 ms), tries a look refused for now (`429`, `503`) again after its `Retry-After` (five times in a row at most), hands each new report to the sink, and returns the action's answer. On any other way out — the sink no longer `wanted`, the caller cancelled, a failure — it sends the task's `DELETE`, best effort; the first two throw a `CancellationException`. |
| `security.Scram`, `security.ScramVerifier` | The sign-in's SCRAM-SHA-256 ([RFC 7677](https://www.rfc-editor.org/rfc/rfc7677)), shared by the server and its clients: the client's side (`respond(userName, password, nonce, saltBase64, iterations)`, which refuses a challenge out of bounds with `IllegalArgumentException`, and `ClientResponse.serverIsAuthentic`) and the server's (`verifier`, `verifyProof`, `serverSignature`). `ScramVerifier` is the stored form, in PostgreSQL's encoding (`encode`, `parse`). `PasswordUtil.hashPassword` is the old MD5 digest the key derivation starts from ([ADR 0071](../../../docs/adr/0071-the-sign-in-s-scram-is-in-the-framework.md)). |
| `security.CryptoProvider` | The hashing SCRAM needs (MD5, SHA-256, HMAC-SHA256), with the process's provider in `CryptoProvider.BEAN`. `JceCryptoProvider` on the JVM and Android; `PortableCryptoProvider`, in pure Kotlin, elsewhere (JS, wasmJs, iOS). On the JVM and Android, `PasswordVerifiers` makes a verifier with a fresh random salt (`fromPassword`, `fromDigest`). |
| `CodecFields` | Reads the fields of one JSON object a codec is given, by name, each refused with what it is for when missing or of the wrong type (`long`, `int`, `double`, `boolean`, `string`, `requiredString`, `bytes`, their `…OrNull`, and `nested`, `nestedOrNull` and `list` for what a nested codec read). The generated codecs read through it. |
| `session.*` | The session's six actions, the same for every application ([ADR 0138](../../../docs/adr/0138-sign-in-and-sessions-are-modules-of-the-framework.md)): `SignInChallenge`, `SignIn`, `SessionResume`, `SessionRenew` and `SignOut` (public, under `/auth`) and `SessionQuery` (`GET /session`), listed in `SessionApi.ALL`, with their structures (`SessionStructs`; the user is id, name and roles). `UserSession` is the client session over them, an `ApiSession`: it signs in with SCRAM (a wrong user or password is the refusal `session.INVALID_CREDENTIALS`), checks the server's signature, renews its token once for the calls refused together and hands the renewed user to its application (`onRenewed`), resumes with a persistent token, signs out, with the persistent sign-in it started with, and is closed with its application (`close`: from then on it neither starts nor signs out). `framework-auth` implements the actions on the server. |
| `doc.ApiDoc` | Documents a type or a field for the OpenAPI description `framework-api-server`'s `OpenApiWriter` writes: its text, an example, and a field's `pattern`, `minimum` and `maximum` (moved here from `framework-domain` in 0.6.0). |

## Example

```kotlin
// common code, seen by the server and its clients
object OrderStructs {
    enum class Error(override val status: Int, override val message: String) : ApiError {
        NOT_FOUND(404, "No such order");
        override val subject get() = "order"
    }

    @JsonRecord // its codec, OrderStructsOrderCodec, is generated from the constructor
    data class Order(val customer: String, @JsonField(required = true) val items: List<String>) {
        companion object Codec : JsonCodec<Order> by OrderStructsOrderCodec
    }
}

data class OrderQuery(val orderId: Long) : ApiAction<OrderQuery.Outcome> {
    override val contract get() = Contract

    data class Outcome(val order: OrderStructs.Order, val timing: ApiTiming)

    companion object Contract : ActionContract<OrderQuery, OrderStructs.Order, Outcome>(
        HttpMethod.GET, "/orders/{orderId}", "order", "One of the caller's orders",
        answer = answer(OrderStructs.Order), errors = listOf(OrderStructs.Error.NOT_FOUND),
    ) {
        private val orderId = path("orderId", ParamType.LONG, "The order")
        override fun write(request: ActionRequest, action: OrderQuery) { request[orderId] = action.orderId }
        override fun read(request: ActionRequest) = OrderQuery(request[orderId])
        override fun outcome(reply: ApiReply<OrderStructs.Order>) = Outcome(reply.body, reply.timing)
    }
}

// a client: GET /api/orders/42
val actions: ActionRunner = HttpActionRunner(http, session = { ApiSession.bearer(token) }) // http: the platform's ApiTransport
val order = try {
    actions.run(OrderQuery(42)).order
} catch (e: ApiException) {
    if (e.error == OrderStructs.Error.NOT_FOUND) null else throw e
}
```

A module that declares `@JsonRecord` structures in its common code runs the processor on it once, into the common source set, so that every target compiles the same codecs:

```kotlin
// build.gradle.kts of a Kotlin Multiplatform module
plugins {
    kotlin("multiplatform")
    id("com.google.devtools.ksp")
}

kotlin {
    sourceSets.commonMain { kotlin.srcDir("build/generated/ksp/metadata/commonMain/kotlin") }
}

dependencies {
    add("kspCommonMainMetadata", "io.github.mrcdom.wdc.kt:framework-api-processor:0.6.0")
}

// every compilation, and every task that reads the common sources, waits for the generated code
tasks.configureEach {
    if (name != "kspCommonMainKotlinMetadata" && (this is org.jetbrains.kotlin.gradle.tasks.KotlinCompilationTask<*> ||
            name.startsWith("ksp") || name.endsWith("SourcesJar"))) {
        dependsOn("kspCommonMainKotlinMetadata")
    }
}
```

A JVM module takes it as `ksp(…)` (`kspTest(…)` for its tests). KSP has no run for the common tests of a multiplatform module (`commonTest` is compiled only with each target's tests, and the code a target's run generates is not seen by the common sources), so a structure declared there keeps a codec written by hand. That is why the sample contract of this module's tests, a shop's orders, lives in a module of its own that is not published, [`framework-api-sample`](../br.com.wdc.kt.framework.api.sample/), whose common code the processor runs on; the tests of this module and the test fixtures of `framework-api-server` depend on it.

The server side (who does each action, for whom) is [`framework-api-server`](../br.com.wdc.kt.framework.api.server/README.md), whose `ApiDispatcher` answers the contracts over HTTP, and [`framework-rest`](../br.com.wdc.kt.framework.rest/README.md) serves it on Javalin.

## Files

```
src/commonMain/kotlin/br/com/wdc/framework/api/
├── ActionContract.kt   # HttpMethod, ApiAction, ActionContract, the parameters and the body, ActionRequest
├── ActionRunner.kt     # ActionRunner, ActionCall, ApiAnswer, ActionTransport, HttpActionRunner
├── ApiTransport.kt     # ApiTransport: the platform's HTTP client
├── ApiError.kt         # ApiError, Api (Api.Error, the header names), ApiException, ApiErrorBody
├── ApiSession.kt       # ApiSession: the access token, and its renewal
├── SessionTransport.kt # SessionTransport: the token, its renewal and the headers of every call
├── ApiTiming.kt        # ApiTiming, ApiReply
├── CodecFields.kt      # CodecFields: the fields of one object, read by name
├── JsonCodec.kt        # JsonCodec, Codecs
├── JsonRecord.kt       # @JsonRecord, @JsonField: the structures whose codec is generated
├── doc/
│   └── ApiDoc.kt       # @ApiDoc, read by the OpenAPI writer of framework-api-server
└── session/            # The session's actions (SessionApi.ALL), SessionStructs, and UserSession
src/commonTest/kotlin/br/com/wdc/framework/api/  # the shop's orders they call come from framework-api-sample
├── ActionContractTest.kt
├── HttpActionRunnerTaskTest.kt  # The runner follows a task, against a scripted server
└── SessionTransportTest.kt      # The headers of each call, and the renewal, against a scripted server
src/jvmTest/kotlin/br/com/wdc/framework/api/session/
└── ClientSessionStateTest.kt  # What UserSession keeps, forgets and refuses, against a scripted server
```
