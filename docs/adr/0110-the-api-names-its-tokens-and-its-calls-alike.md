# 0110. The API names its tokens and its calls alike

- **Date:** 2026-12-24
- **Status:** Accepted; amended by [0174](0174-the-framework-serves-the-actions-and-no-rest-toolkit.md): the token is read by `ApiDispatcher`, and `RestApi` is gone

## Context

A review of 2026-12-24 found:

- The sign-out's body named the refresh token `token` (`{"token", "persistentToken"}`), next to a `persistentToken`. The sign-in's answer names the same token `refreshToken`, which says which of the two it is; a client read it under one name and sent it back under another.
- `security.refresh.token.ttl.days` took any number. Zero or less made every refresh token spent at birth: no session could be renewed, and nothing said why.
- The key that tells a write's copy from another call took the query as the client wrote it: `?a=1&b=2` and `?b=2&a=1` were two calls, though they ask the same thing.
- The served document left out two descriptions: the bearer scheme's, and the error body's as a whole (its fields had theirs).
- Three behaviors had no test: the session stamp's form, the 413 of a request too large through the whole backend (whose last handler turns every other failure into a 500), and the floor of a refresh token's life.

A wrong `Authorization` scheme was checked too, and is answered alike: ignored on a public route (`RestApi.authenticate`), and 401 on a protected one.

## Decision

- **The sign-out names its refresh token `refreshToken`**: the action (`SignOut(refreshToken, persistentToken)`) and its body (`{"refreshToken", "persistentToken"}`). The renewal and the resume keep `{"token"}`: their body holds one token, and the action names it.
- **A refresh token lives a day at least**: `StoreConfig.Internals.setRefreshTokenTtlDays` refuses less, and the backend does not start with it.
- **A call's query is its names sorted**, each name's values in the order they came (`RestTransactions.once`): a client that reorders the names makes the same call; one that reorders a name's values makes another. The query is read decoded and each name and value is encoded again, so `?a=%41` and `?a=A` are one call, and a value that holds an encoded `&` or `=` (`?a=1%26b=2`) is not taken for two names (`?a=1&b=2`).
- **The document describes the bearer scheme** ("The access token of a sign-in") and the error body ("A failure: its code (`subject.NAME`), a message, and the values the message speaks of").

## Consequences

- The sign-out's body changes on the wire. The 0.6.0 is not published; the clients of this repository sign out through the action's codec, except the Docker check (`check.py`), which writes the body by hand and now sends `refreshToken`. A client that sends the old `token` is not refused: the field is skipped, and only the persistent sign-in ends.
- `RestTransactionsTest.theSameQueryInAnotherOrder_isTheSameCall` and `anEncodedSeparator_isNotTheSeparator`, `StoreConfigTest.theRefreshTokensLife_isADayAtLeast`, `SessionStampTest` (in `:store-tests`, with the text it digests written out) and `RequestSizeLimitTest` (in `:backend`, the whole server on an in-memory database) cover them.
- `docs/openapi.json` is generated again.
