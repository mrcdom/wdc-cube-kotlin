# framework-persistence

Transactions over JDBC (JVM).

- `TransactionServiceImpl` — the six propagations of `TransactionService`, on a connection from the `DataSource`. Works with coroutines: the transaction follows the block across suspensions. A block that joined the transaction and failed dooms it: the owner rolls back and throws `TransactionSystemException`. The after-commit tasks run once the transaction committed, also when the caller was cancelled meanwhile.
- `TransactionScope` — the thread's current transaction; data access finds the connection through it.
- `RemoteTransactionCoordinatorImpl` — keeps the transactions opened by remote clients, each holding a connection until it ends. The client names the transaction it begins (`begin(txId, ownerKey, quotaKey, parentTxId)`): the same begin again is the transaction already open, and a rollback of an id never begun is recorded, so a begin that arrives late is refused. Each has an owner, and a quota key (a user) has one of its own at a time: another begin waits its turn, in order, and is then refused (`TransactionLimitExceededException`, with the seconds to wait); one opened beside an open one (`parentTxId`, a `requiresNew`) waits for no turn. Outcomes are idempotent, and `status` answers the recorded outcome as soon as there is one. Call `startReaper(executor)` at startup so abandoned transactions are rolled back even when no one opens a new one.
- `RemoteTransactionOptions` — the limits, with defaults for short units of work: 5 seconds idle, 30 seconds in all, a sweep every second, one transaction of its own per quota key (4 begins may wait, 10 seconds each), 4 per quota key counting those beside another, 10 open in all. `fromConfig` reads them from `database.remoteTransaction.*` and, without `maxOpen`, makes the global cap the pool's size less `reservedConnections` (10).

The reasons are in [ADR 0024](../../../docs/adr/0024-a-call-is-carried-out-once.md), [0025](../../../docs/adr/0025-one-remote-transaction-per-user-at-a-time.md) and [0027](../../../docs/adr/0027-the-outcome-of-a-remote-commit-is-asked-about.md).

Published on Maven Central as `io.github.mrcdom.wdc.kt:framework-persistence`.

See the [persistence architecture](../../../docs/architecture-persistence.md).
