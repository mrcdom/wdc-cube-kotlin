# 0079. Every failure of the API has a code, and its document reads as the Java one

- **Date:** 2026-12-22
- **Status:** Accepted. Amends [0065](0065-the-actions-answer-and-record-alike-in-process-and-over-rest.md) on the pipeline's error body. Amended by [0085](0085-one-name-for-each-public-concept-in-both-frameworks.md): the security scheme is `bearer`, Java's name; amended by [0088](0088-a-405-says-the-methods-the-path-has.md): a 405 says the path's methods in `Allow`. Note (2026-12-23): Java's bounds now refuse a request out of them too.

## Context

The final comparison of the two frameworks found the Kotlin API behind the Java one in a handful of points, with nothing of the platform behind any of them:

- the pipeline around the actions — a refused credential, a copy of a write still running, the per-minute limit — answered `{"error": "<message>"}`, with no code, and a path with no route answered Javalin's own body. The client read a 409 as `api.INTERNAL`, and `api.METHOD_NOT_ALLOWED` was never answered. Java answers every failure as an `ApiErrorBody` with its code, and has `api.IN_PROGRESS` for the 409;
- the texts of the common failures and of the Store's were labels (`"Forbidden"`), where Java's are sentences;
- the OpenAPI document wrote each path with `/api`, put the security once for the whole document, inlined the error body in every response and listed three path variables twice. Java's has the server `/api`, the security per operation, a shared `ApiErrorBody`, the `Server-Timing` header and the bounds of the parameters;
- `X-Client-Id` had no length limit, an invoker without a transaction service ran writes outside any transaction, and a `?size=` that was not a number was ignored. Java refuses all three (its image route answers its refusals with an empty body; ours has the error body);
- a write sent again after a renewal went with a new `X-Request-Id`, where Java's goes with the same.

The user took the Java way in each of them.

## Decision

**Every failure of the API has a code, and its document reads as the Java one.**

- **`api.IN_PROGRESS` (409)** is a common failure: a copy of a write still being carried out, or one whose answer could not be kept. The client reads it as such.
- **The pipeline's failures have a code.** `ExceptionMapping.errorBody` is, by default, the body of an action's failure, `{"code", "message"}`, with the `Api.Error` the status means (`Api.Error.ofStatus`) and its own text. A 400 keeps its detail, which says what to correct. Under the prefix of `actions(…)`, a path no action has is `api.NOT_FOUND`, and one an action has under another method is `api.METHOD_NOT_ALLOWED`. Elsewhere on the server, Javalin's own body stays unless the application sets `handleUnmatched`. A coded 429 still takes its wait from `Retry-After`.
- **The texts** of `Api.Error` and of the Store's failures are the Java framework's, word for word.
- **The document** has the server `/api` (`OpenApiConfig.basePath`, put after each configured server), and each action's path is written under it. A path outside the base, the products' image, names the servers without it (`/` when none). A path under the base and one outside it that read alike once the base is taken off are refused when the document is made. Each operation that needs a session lists the bearer scheme, and a public one lists none: there is no document-wide `security`. Every failure refers to `#/components/schemas/ApiErrorBody` (`OperationDoc.failure`, which the image route uses too). The scheme keeps its name, `bearerAuth` (Java's is `bearer`): a name inside the document, which no client reads. Every success carries `Server-Timing`. A path variable is listed once, as the contract describes it.
- **A parameter may be bounded** (`atLeast`, `atMost`). The document says the bounds, and, past Java here, a request out of them is refused with `api.INVALID_INPUT`. Java's bounds only document. Bounds are only for parameters of a number type. The Store's `limit`, `page` and `pageSize` are bounded, as their implementations already refused; the maxima (1000) are the Store's own, past Java's. A call in process that skips the codecs relies on the implementation's checks, as before.
- **`Api.CLIENT_ID_HEADER`** is the framework's. As in Java, it is read only on a write whose answer is kept and that names its `X-Request-Id`; there, trimmed, one longer than 64 characters is refused (400).
- **The invoker requires its transaction service.** No write runs outside a transaction because none was given: a service that cannot be had fails the call as `api.INTERNAL`; a test with no store gives one that runs the work as it is.
- **A `?size=` that is not a number is refused** (400, `api.INVALID_INPUT`); a number outside 16..1024 is brought into it, as in Java.
- **A call's `X-Request-Id` is made once, by the runner** (`ApiCall.requestId`), and the call sent again after a renewal keeps it. This is safe twice over: the first call was refused before it ran, and a write that fails keeps no answer; and the two calls have different owners — the refused one had no valid token, the second has the user's —, so neither could meet the other's answer anyway. The renewal itself stays in the runner, as ADR 0066 decided; only the id is Java's.

## Consequences

- A client of the actions never meets a failure without a code from this server. One from a gateway (502, 503, 504) is `api.UNAVAILABLE`; any other without a code is the `Api.Error` of its status, or `api.INTERNAL` when none has it (a proxy's 413). On the server, `Api.Error.ofStatus` gives the pipeline's own 413 the code `api.INVALID_INPUT`.
- The 405 has no `Allow` header, and the unmatched routes cover `GET`, `POST`, `PUT`, `PATCH` and `DELETE`.
- The committed `docs/openapi.json` is a little over half its former size, because the error body is now shared; its paths lose the `/api` prefix.
- An application that read `{"error": …}` from `framework-rest`'s defaults reads `{"code", "message"}` now, or sets its own `errorBody`.
- Report section 8.39 will ask Java to refuse a request out of a parameter's bounds, as here.
