# framework-persistence

Transactions over JDBC (JVM).

- `TransactionServiceImpl` — the six propagations of `TransactionService`, on a connection from the `DataSource`. Works with coroutines: the transaction follows the block across suspensions. A block that joined the transaction and failed dooms it: the owner rolls back and throws `TransactionSystemException`. The after-commit tasks run once the transaction committed, also when the caller was cancelled meanwhile.
- `TransactionScope` — the thread's current transaction; data access finds the connection through it.

Up to 0.5.0 this module also held a coordinator of transactions opened by remote clients (`/api/tx`); it went with the generic repository API, when the clients started calling actions instead ([ADR 0047](../../../docs/adr/0047-the-repositories-are-not-served-over-http.md)).

Published on Maven Central as `io.github.mrcdom.wdc.kt:framework-persistence`.

See the [persistence architecture](../../../docs/architecture-persistence.md).
