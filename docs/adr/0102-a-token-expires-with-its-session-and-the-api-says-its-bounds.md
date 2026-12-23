# 0102. A token expires with its session, and the API says its bounds

- **Date:** 2026-12-23
- **Status:** Accepted

## Context

A review of the API and its security found a few places where the server or its client did less than they should:

- An access token's `exp` was the time it was made plus its lifetime, read off another clock reading than the session's expiry, and kept to the second. The token outlived its session by up to a second, and the cache had a note to explain it.
- A session copy held in memory past its access time answered for nothing, even when another instance had renewed the session meanwhile. Only the notice of the renewal brought it back.
- The client copied a 429's `Retry-After` into the failure's `seconds` as it came: an HTTP date there reached the presentation as a wait.
- An attempt to sign in whose row other attempts kept changing read it again for ever.
- An input refused with a blank detail went out with an empty message, not the code's own text.
- The in-process runner gave back `null` where the action's answer is not optional; the HTTP runner already refused it.
- The OpenAPI document said a field's bounds in its description only: a checkout's id pattern, a price's range, a line's least quantity.

## Decision

- **A token expires with its session.** `JwtUtil.create` takes the session's `expiresAt` and writes it cut down to the second as `exp`; a token is expired from that second on, and a session from its instant on (it was after it). The token never outlives the session; it may end up to a second before it, and the runner then renews it as any expired session.
- **A copy past its time reads the session again** from the database, which another instance may have renewed.
- **The client reads `Retry-After` only as a whole number of seconds**, of at most nine digits; anything else names no wait.
- **An attempt to sign in reads its row again at most 8 times**; then it is refused as too many at once, with a wait of 1 second.
- **An input refused with no detail, or a blank one, carries the code's own text.**
- **The in-process runner refuses an answer missing where the action promises one**, as the HTTP runner does.
- **`@ApiDoc` takes a field's `pattern`, `minimum` and `maximum`**, and the OpenAPI document carries them. The Store declares the checkout id's pattern, a new price's range and a line's least quantity. The implementations still check them.

## Consequences

- A body larger than the server takes is still answered 413 beside a backend that answers every other failure with 500: the API's own pipeline reads the body first. A test shows it.
- The committed OpenAPI document changes in those three fields.
- The tests cover a token that expires with its session, the per-address limit's window, the outages the server tells apart, a page past its bounds, every path the document lists being served, a copy renewed on another instance, a `Retry-After` that is not a number of seconds, an answer missing in process, a blank input detail, and an attempt whose row keeps changing.
