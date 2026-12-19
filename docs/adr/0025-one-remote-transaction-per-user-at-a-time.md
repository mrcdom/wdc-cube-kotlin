# 0025. One remote transaction per user at a time: the other begins wait their turn

- **Date:** 2026-12-01
- **Status:** Accepted (supersedes the lifecycle limits of [0008](0008-remote-transactions-over-rest.md)); superseded by [0043](0043-the-presentation-calls-actions-the-repositories-stay-in-the-server.md), carried out by [0047](0047-the-repositories-are-not-served-over-http.md): there are no remote transactions

## Context

Each open remote transaction holds a pooled database connection until it ends. The limits were a global cap (128) and a cap per user (16), with a pool of 20 connections by default. Two weaknesses followed:

- **The global cap was above the pool.** One user, or a few, could take every connection and leave nothing for the rest of the API, the sign-in included.
- **A connection was held for a long time.** An abandoned transaction held its connection for 60 seconds, and one kept alive with calls held it for 10 minutes.

## Decision

**A user has one remote transaction of its own at a time, wherever it opens it from; the other begins wait their turn.**

- **One turn per user.** The count is per user (`user:<id>`, the coordinator's `quotaKey`; `anon:<X-Client-Id>` without a principal), not per client instance: a new `X-Client-Id` gets no new turn. The owner stays the user and its client instance — another tab still cannot use or finish the transaction.
- **A short queue.** A `begin` while the user's turn is taken waits, in the order the begins came (a fair lock), for up to 10 seconds (`queueWaitSeconds`). Up to 4 wait (`maxQueuedPerUser`); a fifth, and a begin that waited the whole time, is refused with **429** and `Retry-After`. Another tab of the same user thus waits a moment instead of failing at once.
- **`requiresNew` waits for no turn.** A transaction opened beside an open one carries its `parentTxId`: it belongs to the same owner, skips the queue — it would otherwise wait for the turn its own outer transaction holds — and is one at a time per transaction (`maxNestedPerTransaction`); a second one beside it is refused with **409**. While it is open, the outer one is not rolled back for idleness. A chain of them — one beside the one beside — is bounded by the user's transactions in all (`maxOpenPerOwner`, 4), which is checked before the turn, whoever asks.
- **Short times.** A transaction is rolled back after 5 seconds without a call, or 30 seconds in all; the sweep runs every second. An abandoned tab frees its user's turn within the queue's wait.
- **The global cap leaves connections for the rest.** Read from the configuration (`RemoteTransactionOptions.fromConfig`), it is by default the pool's size less a reserve of 10 connections (`reservedConnections`), and at least 1: remote transactions do not take the whole pool, unless the pool is no larger than the reserve. The options' own default is 10, the default pool of 20 less the reserve. The cap is checked when a begin arrives and again when its turn comes; it is a soft bound — two begins checked together may both pass.
- **Bounded memory.** The rollbacks of ids never begun here ([0024](0024-a-call-is-carried-out-once.md)) are recorded up to a bound (`maxRetainedOutcomes`, 10 000, counted apart from the outcomes of real transactions); past it, such a rollback answers the id as unknown.
- **At the proxy,** the compose setup's nginx limits `POST /api/tx/begin` per address (120 a minute, a burst of 20).

## Consequences

- A user who opens transactions from as many clients as it likes holds one connection — four at most, by opening each beside the last as a `requiresNew` would, for 30 seconds at most —; its other begins wait or are refused, and other users go on.
- The count is per instance: a user that reaches N instances can hold N transactions. An API client stays on one instance for its transaction anyway (routed by `X-Client-Id`), and the global cap of each instance still holds.
- A block of work that runs longer than 30 seconds, or pauses more than 5 seconds between calls, is rolled back: remote transactions are for short units of work.
- A user's second tab may wait up to 10 seconds for a `begin` while the first works in a transaction.
- A begin that waits holds its request thread (a virtual one) and no connection.

## Alternatives considered

- **A per-user count in the database,** shared by every instance: a write on each `begin` and each end, and a row left behind when an instance stops. Routing already keeps a client on one instance.
- **Refusing at once instead of queueing:** simpler, but two tabs of one user that save at the same moment would see one fail for nothing.
- **Counting `requiresNew` in the user's turn:** it would wait for its own outer transaction, forever.
