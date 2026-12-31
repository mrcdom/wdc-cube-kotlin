# 0183. Every implementation is made without the database, in one test

- **Date:** 2026-12-31
- **Status:** Accepted. Amends [0182](0182-a-refusal-opens-no-transaction-and-a-test-shows-it.md): the rule is checked over every implementation, not one of each kind.

## Context

ADR 0182 showed, for one implementation of each kind of refusal, that a refused call opens no transaction. The rule it shows is wider: no constructor reaches the database, whoever calls, since the invoker makes the object before it opens the call's transaction. In Kotlin a constructor cannot suspend, and every repository read does, so a read there takes a blocking bridge (`runBlocking`) or a plain jOOQ statement; nothing in the build stops either. A test of one implementation at a time leaves every other one unchecked, and a read placed after the role check is reached only by a caller who holds the role.

## Decision

- **`ImplementationChecks`, in `framework-api-server`,** makes each implementation of a started registry with the contexts the invoker makes for it: a public action's once, with no user (the invoker gives it none); an action that is not public twice, with a user who holds no role and with a user who holds every role of the application, who goes past each role check to the end of the constructor (the invoker refuses a call with no user before it makes the implementation). Each time the implementation may refuse (an `ApiException`) or be made. It may not touch the database, nor fail otherwise, by an exception or an error (a `CancellationException` and an `OutOfMemoryError` alone go through: they are the coroutine's and the JVM's). A registry that has not started (`requireExactly`) may hold fewer implementations than the application declares, and is refused (`IllegalStateException`) instead of being checked in part. Each problem is one line naming the action and the context: `ProductPriceUpdate, made with a user with every role, touched the database: a constructor reads only its context, and the reads are run's`.
- **The application gives the roles and the count:** `ImplementationChecks.assertMadeWithoutTheDatabase(registry, everyRole) { transactions.transactionsBegun + connections.connectionsAcquired }`. `madeWithTheDatabase` answers the lines, for a test that reports them its own way.
- **`TransactionAwareConnectionProvider.connectionsAcquired`** (`framework-jooq`) counts the connections the statements asked for, inside a transaction and outside one: a read with no transaction counts too.
- **The Store checks all its implementations** (`NoTransactionForARefusalTest.noImplementation_touchesTheDatabase_whenItIsMade`), with the roles of `Role`. A read put for a moment after the role check of `ProductPriceUpdateImpl` was named, by the one context that reaches it.

## Consequences

- An implementation that reads as it is made fails one test, naming it, in any application that runs the check.
- The check makes each implementation with a context of its own, on a user the application does not know (`userId` `Long.MAX_VALUE`): a constructor that looks the user up would be reported, which is the rule.
