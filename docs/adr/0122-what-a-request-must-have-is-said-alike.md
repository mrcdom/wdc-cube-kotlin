# 0122. What a request must have is said alike

- **Date:** 2026-12-24
- **Status:** Accepted; amended by [0174](0174-the-framework-serves-the-actions-and-no-rest-toolkit.md): `JavalinApiRoutes` writes the security headers, and `RestApi` is gone; `Cors.addVary` adds nothing after a `*`, by [ADR 0193](0193-cors-takes-its-settings-and-answers-the-preflight-first.md)

## Context

A review of 2026-12-24 found, in the API, its configuration and its sign-in:

- `config/application.toml` took the double quotes off a value, and not the single ones: `jwt.secret = 'a-long-secret'` kept the quotes as part of the secret. An item of a list was not trimmed inside its quotes (`[' a:1 ']`).
- A product's price was checked for whole cents with a tolerance (`1e-6` of a cent): `19.990000001` passed.
- `ScramVerifier.parse` read a verifier with zero or fewer iterations (one whose count is not a number was already refused).
- The Store answers CORS for the whole server, outside its `RestApi`. The API wrote its security headers on a CORS preflight only when the API had installed CORS itself, so the Store's preflights went without them, though `SecurityHeadersOptions` promises them on the preflight.
- A sign-in whose session ended as it was made (the user's roles, login or password changed meanwhile) answered "not signed in", but was not counted as refused and left only an `INFO` line, or nothing.
- The function that adds a name to `Vary` without taking `Origin` away lived in the Store's backend, not in the framework's `Cors`, where CORS writes `Vary`.
- `Server-Timing` (`action;dur=…`) cut the time to the microsecond; the REST layer's total rounds it.
- A whole number in the query or the path with spaces around it (`?limit=%205`) was refused, as was such a `size` of an image; a decimal one was read on the JVM and refused on JS and Wasm.
- Without `config/application.toml`, the backend started on every default: a cluster's instance alone, with a key of its own, and nobody had chosen that.
- A field a request must have, missing or `null`, was refused as "must be a text", and a blank one went on to the service; the sign-in's implementation said "is required" for a blank one, with its own function.
- A request with `Origin: null` (a sandboxed page, a `file:` page) gets no CORS answer, also when any origin may read; this was not written down.

## Decision

- **A value in `application.toml` loses either quotes**, single or double, when they enclose it; an item of a list is also trimmed inside its quotes.
- **A price is in whole cents exactly:** the double nearest to some number of cents over 100 (`round(price * 100) / 100 == price`), which is the double a text such as `"0.29"` reads as. No tolerance.
- **`ScramVerifier.parse` refuses** a verifier whose iterations are zero or negative, as it already refused one whose count is not a number.
- **`RestApi` writes its security headers on every CORS preflight to its routes**, whoever answers CORS: under its own CORS path when it installs CORS, or on the paths of its routes when the host installed CORS for the whole server. A preflight to a path no route matches is the host's to answer. Without CORS of its own, the API still treats a preflight-shaped `OPTIONS` to an unknown path as any other unknown request (404, or 401 under `protectUnmatched`).
- **A sign-in that ends as it was made is refused**: counted in `store.signins{outcome=refused}` and logged as a `WARN`, for a changed user and for a changed password alike. This is the sign-in with a proof; a resume with a persistent token that ends so proved no credentials, and stays as it was: no session, nothing counted.
- **`Cors.addVary(ctx, name)`** adds a name to `Vary` after what is there, once, whatever its case; CORS and the Store's precompressed files both use it.
- **`Server-Timing` rounds to the nearest microsecond.**
- **A number is read without the spaces around it** (`ParamType.LONG`, `INT`, `DOUBLE`, and the image's `size`).
- **The backend does not start without `config/application.toml`:** `AppConfig.load` fails with "Configuration file not found: <path>". Every key in the file still has a default.
- **`Codecs.required(value, name, what)`** is the framework's check of a text a request must have: missing, `null` or blank (Unicode spaces included) is `api.INVALID_INPUT`, "The field '<name>' of <what> is required". A codec checks it when it writes and when it reads; a value of another kind still says what it must be. The Store's sign-in (`the credentials`), challenge (`who signs in`), tokens (`the token`) and checkout (`the checkout`) use it, and so does the sign-in's implementation, for a caller in the same process.
- **`Origin: null` gets no CORS answer**, with any policy, `*` included: a page with no origin of its own is no origin a policy names, and a policy of `*` is for pages that have one.

## Consequences

- A secret written in single quotes is the secret written; a configuration that relied on the quotes being kept (none should) changes.
- `19.990000001` and the like are refused as prices.
- The Store's CORS preflights carry `Cache-Control: no-store` and the security headers. `RestApi` registers one `after` filter per route path when the host answers CORS; a host that answers CORS on its own needs nothing more.
- A sign-in that loses a race with a change of the user shows in the metrics and the log as any other refusal.
- `Cors.addVary` is public; the Store's `varyAlso` is gone.
- `1.9995` ms reads `2.000`, as the total does.
- `?limit=%205` reads 5.
- A clone, a test or a container that starts the backend must write `config/application.toml` first: the work directory's README and the backend's say so. The Docker entrypoint and the browser tests already write one.
- The refusal of a field missing, `null` or blank says "is required" in those four structures; the structures the server writes (an answer's fields) keep saying what a field must be. The test servers of `ClientAddressTest` and `OpenApiSpecTest` listen on `127.0.0.1`, the address they are called on: on macOS a server on every address could share its port with another program's server on `127.0.0.1`, and the call reached that one.
