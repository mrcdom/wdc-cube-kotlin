# 0182. A refusal opens no transaction, and a test shows it

- **Date:** 2026-12-31
- **Status:** Accepted. Amends [0163](0163-every-implementation-is-an-object-made-for-each-call.md): what showed the rule was the invoker's order alone. Amended by [0183](0183-every-implementation-is-made-without-the-database.md): one test checks every implementation.

## Context

ADR 0163 made every implementation an object made for each call, before the call's transaction, and wrote the rule in `ApiCall`'s KDoc: the constructor decides who may (`context.requireRole(Xxx.ROLES)`, `context.requireUser().userId` kept in a field) and reads nothing, so a refused call is refused before any transaction opens. Nothing showed it held. An implementation that checked the role in `run` would still refuse the caller, with the same code, but only after the invoker had opened a transaction and taken a connection from the pool: every test would pass.

## Decision

- **`TransactionServiceImpl.transactionsBegun`** counts the physical transactions the service opened since it was made: one per `required` with no transaction around it, and one per `requiresNew`. A block that joins the current transaction, and one run without a transaction, open none.
- **The Store shows the rule** (`NoTransactionForARefusalTest`, with its users signed in through the session's actions): a price change by a customer opens no transaction, and the same change by an admin opens one; checking the role in `run` makes the test fail. A purchase with no user opens none either, but that one is the invoker's own guard: it refuses a call with no user to an action that is not public before it makes the implementation (`api.SESSION_EXPIRED`), so `requireUser()` in a constructor gives the user the invoker already made sure of. The count itself is shown on the module's transactions (`TransactionServiceImplTest`): nested blocks that join begin one, one beside them one more, and the blocks without a transaction none.

## Consequences

- A test reads how many transactions a call opened, with no database of its own.
- `ApiCall`'s KDoc says where who may is decided, and names the guard that holds it ([0183](0183-every-implementation-is-made-without-the-database.md)).
- The test covers one implementation; a guard over every implementation is [0183](0183-every-implementation-is-made-without-the-database.md).
