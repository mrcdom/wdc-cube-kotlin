# 0024. A call is carried out once: the client names its transactions and its writes

- **Date:** 2026-12-01
- **Status:** Accepted (supersedes the `begin` of [0008](0008-remote-transactions-over-rest.md)); amended by [0047](0047-the-repositories-are-not-served-over-http.md): the remote transactions go; a write is still carried out once per `X-Client-Id` and `X-Request-Id`; amended by [0065](0065-the-actions-answer-and-record-alike-in-process-and-over-rest.md): a public write is carried out once too, owned by its `X-Client-Id` (and, without a token, its body), but a write that gives credentials keeps no answer; a client sends `X-Request-Id` on its writes only; amended by [0043](0043-the-presentation-calls-actions-the-repositories-stay-in-the-server.md) once the WDC Store had moved to actions, which [0047](0047-the-repositories-are-not-served-over-http.md) carried out

## Context

Between an HTTP client and the REST API a request or its response may be lost. Two ways a call could then be carried out other than once (found by injecting such losses; both are present here):

- **A write made twice.** An HTTP client may send a call again on its own when the connection it reused drops before the response: OkHttp did, by default, and a browser does too. The server may have carried the first copy out. An insert was then made twice — in a transaction that committed — and the client was told it succeeded.
- **A transaction nobody can finish.** The server named a remote transaction in the answer to `POST /api/tx/begin`. When that answer was lost, the transaction stayed open with an id the client never learned: it held a pooled connection until the sweep rolled it back, and every write of that client outside a transaction got the lost-header guard's 409 meanwhile.

## Decision

**The client names what it asks for, so that a copy, or a loss, is recognized by the name.**

- **Transactions.** `POST /api/tx/begin` carries `{"txId": "<id>"}`, an id the client made (a UUID; 1 to 64 letters, digits or `-`). The same begin again is the transaction already open. An id another owner holds, or one already finished, is refused (409); one that is no such token, or a begin with no `txId`, 400. When a begin fails — no answer, or an answer that does not tell, such as a proxy's 502 — `RestTransactionService` rolls it back by that id, and the block fails. A rollback of an id the server never saw is recorded as rolled back (for a caller with an owner key, and up to a bound, [0025](0025-one-remote-transaction-per-user-at-a-time.md)), so a begin arriving after it is refused instead of opening a transaction nobody will finish.
- **Writes.** Every call carries `X-Request-Id`, a new id per call (the same when the call is repeated after the session is renewed). `framework-rest` carries a `transactional` route out once per caller (the remote transactions' owner key) and id: the answer of a write that succeeded is kept for two minutes from when it began (`IdempotentWrites`; 20 000 answers at most, the oldest going first), and the same call again gets it without being carried out; a copy that arrives while the first runs waits for it, up to 30 seconds, and then is refused (409). An id longer than 64 characters is refused (400). A write that failed left nothing behind — its transaction rolled back, or the remote transaction it joined is doomed — and is not kept: the same call again is carried out.
- **The JVM and Android transport sends each call once** (`retryOnConnectionFailure(false)`), and keeps a pooled connection idle for less time than the server does, which is the case that retry was for.
- **The status of a transaction being finished is `open`.** A transaction stays in the coordinator's registry until its outcome is recorded: a client that lost the commit's answer and asks does not read `unknown` for a commit that is succeeding. A commit or rollback meanwhile is refused (409). `RestTransactionService` tells the two kinds of `open` apart by rolling back: accepted, the transaction was open and is now rolled back; refused, it is being finished, and the client asks for the status again, a few times, until the outcome is there. If finishing itself fails on the server, no outcome is recorded and the status is `unknown`.

## Consequences

- An HTTP client's own retry, a browser's included, cannot make a write twice. The guarantee is the server's, whatever the client.
- The answers live in the instance's memory. That suffices because an API client stays on one instance (routed by `X-Client-Id`, [running several instances](../running-several-instances.md)) and a copy comes right after the first. A caller with no owner key (no principal and no `X-Client-Id`) gets no such guarantee, nor does a call without `X-Request-Id`.
- What is kept is the value the handler returned, rendered again for the copy. A stream cannot be rendered twice: the copy of a write that answered with one is refused (409) instead of carried out again.
- A begin whose answer was lost no longer holds a connection until the sweep, unless the rollback is lost too.
- The begin's body changed: a client that sends `{}` is refused (400). Every client of this project goes through `RestTransactionService`.

## Alternatives considered

- **Leaving the retry to each HTTP client's configuration:** a browser's cannot be turned off, and the next client written would have to remember.
- **Keeping the answers in the database,** for any instance to answer a copy: a write per write, for a copy that reaches the same instance within seconds.
