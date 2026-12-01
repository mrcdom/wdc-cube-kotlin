# 0033. The same call is the same id, method and address

- **Date:** 2026-12-01
- **Status:** Accepted (amends [0024](0024-a-call-is-carried-out-once.md))

## Context

[0024](0024-a-call-is-carried-out-once.md) made a write run once per caller and `X-Request-Id`: a second request with the same id gets the first one's answer and is not carried out. The contract says each call has an id of its own, and a client that keeps to it loses nothing.

A client that does not — one that reuses an id on another route — was told its second write had been done, with the answer of the first, and nothing was written. A mistake of the client, but one answered with a success that is false.

## Decision

**A write is the same call only when it comes from the same owner, with the same `X-Request-Id`, the same HTTP method and the same address.** The same id on anything else is another call, and is carried out.

- The address is the request's path as sent (`RequestContext.path`) and its query string, not the route's declared pattern: with the pattern, `/orders/1` and `/orders/2` under one id would be one call, and the second would be told it was done.
- `RestTransactions.once` passes `"<METHOD> <path>[?<query>]"` as the `call` of `IdempotentWrites.once(ownerKey, requestId, call, write)`. A call (`<METHOD> <address>`) longer than 256 characters enters the key by its SHA-256, so the kept keys stay bounded. With `call = null` — `IdempotentWrites` used directly — the id alone tells, as before.
- Nothing else of [0024](0024-a-call-is-carried-out-once.md) changes: how long an answer is kept and how many, the wait for a first that is still running, the refusal of a copy of a streamed answer, failed writes not kept, and the answers being each instance's own.

A copy an HTTP client sends by itself is the same to the letter, so it still gets the first one's answer.

## Consequences

- A client that reuses an id on another call has that call carried out, instead of being told so falsely.
- Two requests that differ only in the body, with one id and one address, are still one call: the body is not part of what tells them apart.
