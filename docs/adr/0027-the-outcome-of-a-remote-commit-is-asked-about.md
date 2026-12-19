# 0027. The outcome of a remote commit is asked about whenever it is in doubt

- **Date:** 2026-12-01
- **Status:** Accepted (amends [0024](0024-a-call-is-carried-out-once.md) and [0025](0025-one-remote-transaction-per-user-at-a-time.md)); superseded by [0043](0043-the-presentation-calls-actions-the-repositories-stay-in-the-server.md), carried out by [0047](0047-the-repositories-are-not-served-over-http.md): there is no remote commit to ask about

## Context

[0024](0024-a-call-is-carried-out-once.md) made a client that got no answer to its commit ask the server what became of the transaction. A review of the code found doubt in more places than a lost answer, and places where the answer to the question was wrong:

- **A 409 on commit is not always a refusal of this commit.** The coordinator answers 409 ("being finished… try again", "in use… try again") to a commit that arrives while another sending of the same commit is being carried out. A client that got only that answer took it as final, rolled back and reported a failure — of a transaction that committed.
- **The status said `open` for a committed transaction** while its after-commit tasks ran: the registry was looked at before the recorded outcomes. With tasks slower than the client's questions, the client gave up and reported a failure.
- **A commit that failed at the database left no outcome**: the status was `unknown`, and the id could open another transaction.
- **An outer transaction was swept as idle the moment the one beside it ended** ([0025](0025-one-remote-transaction-per-user-at-a-time.md) spares it only while the other runs), and a transaction opened under `notSupported` did not name the one set aside, so it waited for the turn its own outer held.
- **A begin sent again while the first waited its turn** waited too, behind the transaction the first went on to open, was refused, and the client rolled the transaction back.
- **A block cancelled halfway did not send its rollback** (the call was cancelled with the coroutine), leaving the user's turn taken until the sweep.

## Decision

**Whenever the client cannot tell what became of its commit, it asks; and the server's answer is the recorded outcome from the moment there is one.**

- **Client** (`RestTransactionService`): a 409 on commit is asked about like a lost answer — `committed` is a success (the after-commit tasks run), `open` is rolled back and fails as refused, `rolledback` fails as refused. Other refusals of the server stay final. A commit whose call was cancelled is settled the same way. The rollback of a block that failed or was cancelled, of a block that never ran and of a begin that failed is sent under `NonCancellable`.
- **Status** (`RemoteTransactionCoordinatorImpl.status`): the recorded outcome first, then the registry, then the outcome again — `committed` or `rolledback` as soon as it is recorded, also while after-commit tasks run; `open` only before that; never `unknown` for a transaction that was there.
- **A commit or rollback that fails at the database is recorded as `rolledback`**, so its id opens no other transaction.
- **Idle time of an outer transaction counts from the end of the one beside it.** A transaction opened while another is set aside (`notSupported`, then `requiresNew` or `required`) names it as `parentTxId`, like one opened beside a current one.
- **A begin sent again while the first waits its turn is answered by the first**: the wait rechecks whether its id is already open.
- **Counts are exact**: the owner and quota counts are taken before a transaction becomes visible and given back once per transaction, whatever races with its begin.
- **Local transactions** (`TransactionServiceImpl`, `TransactionScope`): a call from a coroutine already cancelled returns the connection it took; the after-commit tasks of a transaction that committed run even when the caller was cancelled meanwhile, and a task that throws — an `Error` too — is logged and stops neither the others nor the call; a task's own timeout (a `CancellationException`) is not logged, stops neither, and is dropped by the transaction services; when neither the commit nor a rollback could be done, the connection is aborted instead of having its autocommit restored (restoring it commits what is pending).

## Consequences

- One doubt is left, and it is the database's: a commit it carried out and whose answer was lost before reaching the server is recorded as `rolledback`, like a commit that failed — the server cannot tell them apart.
- A commit carried out is reported as one in every other case found; the price is one status question on a 409, which a doomed transaction answers at once.
- After-commit tasks of a committed transaction are not cancellable: a consumer that relied on cancelling the caller to stop them no longer can.
- The pool gets back a connection that was aborted; whether it discards it at once depends on the pool's settings.
- Hosts of the same contract in other languages have the same doubts to settle; the report of this review lists them.
