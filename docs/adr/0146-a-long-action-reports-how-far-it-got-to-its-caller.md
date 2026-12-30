# 0146. A long action reports how far it got to its caller

- **Date:** 2026-12-30
- **Status:** Accepted; amended by [0165](0165-a-task-learns-it-is-no-longer-wanted-and-a-cancelled-one-leaves-the-queue.md) (the close tells the tasks they are no longer wanted, `ProgressSink.listens`, a 30-second cap on a refused look). Extends [0131](0131-a-load-reports-how-far-it-got.md)

## Context

A presenter runs an action off the turn of the actions in a `Delivery`, and `Delivery.reporting` lets that call report how far it got ([0131](0131-a-load-reports-how-far-it-got.md)). That covers a wait the presentation does itself. It does not cover the work of the action: inside `ApiImpl.run` the implementation had no way to tell its caller anything before its answer. A long action, such as an import that reads and writes every row of a file, looked to the screen like one silent step. The only way out was to split the work into one action per batch and report between them, which moves the action's rules (one transaction, the validation of the whole file) into the presentation.

The caller is in the same process when the presenter runs on the server (the remote views), and across REST when it does not (Compose, the native views, any HTTP client).

## Decision

**An action that reports says so in its contract, its implementation reports through its context, and the runner hands the reports to the caller's sink: in the process as they come, over REST through a task the runner follows.**

1. **An action that reports declares it.** It implements `ApiAction.Reporting<Outcome, P>`, and its contract declares what it reports: `reports(codec, type, doc)`, one JSON value per report (`ActionContract.progress`). The registry refuses at start an action that is one without the other, and a route under `/tasks`.
2. **The implementation reports through its context.** `context.progress(action)` gives a `ProgressSink<P>` (`framework-commons`): `report(value)`, and `wanted`, which turns `false` once the caller no longer wants the answer. Stopping is the implementation's choice: it checks and throws, which undoes a write's transaction. With nobody listening, the sink drops every report.
3. **The caller hands its sink to the runner.** `ActionRunner.run(action, progress)` runs the action and hands its reports to `progress`; by default it runs the action as any other, without them. A presenter passes its delivery's `Progress`, which is a `ProgressSink`, so the action's reports reach it with the delivery's guards and merging; `progress.from(map)` turns the action's values into what the screen shows. `SessionApplication.call(action, progress)` does the same, and loses the session on `api.SESSION_EXPIRED` as `call(action)` does.
4. **In the process, the reports come as they are given.** `LocalActionRunner` hands the implementation the caller's sink, through the report's codec when it runs `throughCodecs`.
5. **Over REST, a task.** A request that prefers it (`Prefer: respond-async`, RFC 7240) is answered at once, `202`, with `Location: <api>/tasks/<id>`, `Preference-Applied` and `{"task": "<id>", "progress": null}`. `GET /tasks/<id>` answers `202` with the last report while the action runs, then the action's own answer, as the request would have had it without the preference, kept for two minutes (`ApiTasks.KEPT`). `DELETE /tasks/<id>` tells the implementation it is no longer wanted, and drops a task already done. Without the preference the action answers when it is done, as before. `HttpActionRunner.run(action, progress)` asks for a task only when the sink listens (not `ProgressSink.none()`), follows the `Location` the server gave (from where its base path begins), looks 50 ms after the start (`FIRST_LOOK`) and then every 250 ms (`pollInterval`), and hands each new report to the sink. A look refused for now (`429`, `503`) is tried again after its `Retry-After`, up to five times in a row. On any way out but the answer — the sink no longer wanted, the caller's coroutine cancelled, a failure — it sends a best-effort `DELETE`; the first two throw a `CancellationException`. A token refused as expired while it follows is renewed, as for the action. `ApiTasks.close()` refuses new tasks (`api.UNAVAILABLE`), cancels the ones still running and waits for them, five seconds at most (`CLOSING_WAIT`); a task it cancelled answers `api.UNAVAILABLE`. An implementation's own `CancellationException` is its failure, answered as it would have been without the preference.
6. **A task is its owner's, and this instance's.** Its owner (`TaskOwner`) is the user the token names and the client's id (`X-Client-Id`); the user alone, with a token and no client id; or, for a public action, whose call reads no token, the client's id alone. A request with no owner is answered when the action is done. A look at the task reads the owner as its start did, by whether the task's action is public, so a client that sends its token to a public action still finds its task, and a renewed token is the same user. The id is a random UUID; another owner gets `404` — another user with the same client id too —, as does a task no longer kept, and for an action that is not public a token that no longer holds gets `401`, so the client renews it and asks again.
   - **Limits.** A signed-in caller holds at most four tasks (`HELD_PER_OWNER`), counted by user whatever its client id; an anonymous one four per client id. A task is held from its start until its answer is read to the end, or its time is up; one more is `429` `api.TOO_MANY_REQUESTS`. A task read to the end is kept for its two minutes all the same, for a copy of the request (whose kept `202` names the same task) or a look whose answer was lost, and no longer counts. At most 10,000 tasks are held (`MAX_TASKS`): past it, the tasks read to the end make room, and a new task is refused, `429`, rather than dropping an answer no one has read.
   - **The per-minute limit.** A look at the caller's own task does not count in it, since a runner looks four times a second; a look at any other id counts, so guessing ids is limited as any request is.
   - The tasks are in the memory of the instance that runs them, as the kept answers are: an API client is routed by its `X-Client-Id`.
7. **The tasks run on virtual threads; the server's scheduler drops them.** `ApiTasks(scheduler)` (`framework-rest`) runs each action in a coroutine of its own scope, on a dispatcher that starts a virtual thread for each run (closed with the tasks), as Javalin's requests run: an implementation that blocks, such as a JDBC write, holds no pooled thread. It drops the tasks done on the scheduler of [0140](0140-the-background-work-gets-its-scheduler.md), every minute. `close()` stops that, refuses new tasks, cancels the ones still running and waits for them, a few seconds at most. The Store's backend makes the tasks after its data source, repositories and authentication, so that they close first. `actions(invoker, contracts, prefix, tasks)` serves `/tasks/{task}` when it is given the tasks; without them, every action answers when it is done.
8. **The OpenAPI document says so.** An action that reports gets the `Prefer` header, a `202` with `Location`, `Preference-Applied` and its task's schema (`<Action>Task`, whose `progress` is the report's schema), and `429`; the document gets `GET` and `DELETE /tasks/{task}` (`TaskFollow`, `TaskStop`, tag `task`), when the routes are given the tasks. `TaskFollow` answers, besides its `202`, the success and the failures of each action it follows; the tasks' routes have the security of those actions.

```kotlin
// the contract
init { reports(Step.Codec, typeOf<Step>(), "The step the server reached") }
// the implementation
val progress = context.progress(action)
progress.report(Step.CHECKING)
// the presenter, in a delivery's call: the server's steps come as its own reports
imageUpload.start { progress -> app.changeImage(productId, image, progress.from(::messageOf)) }
// the server
val tasks = ApiTasks(scheduler) // made last, closed first: before the repositories and the scheduler
StoreApiRoutes.configure(config, tasks = tasks)
```

## Consequences

- An action keeps its rules and its transaction however long it runs, and the screen shows how far it got on every platform: in the process the reports come as the implementation gives them, over REST every quarter of a second.
- Over REST a report is seen only when the runner looks: reports between two looks are merged, and those made just before the action is done come as its answer. The screen shows the newest report anyway, as a delivery merges what comes faster than its turns.
- A task does not survive its instance. A client whose task is gone gets `404`, as for a kept answer, and the action's answer is lost to it.
- A running task holds a virtual thread, no more: while its implementation blocks on the database, no pooled thread waits with it. The scheduler's four threads do only the sweep, so a long task never holds up the remote views' flush.
- The Store's image change reports its steps (`ProductImageUpdate.Step`: `CHECKING`, `SAVING`), and the product screen shows them after its own "Reading the image".

## Alternatives considered

- **Nothing over REST.** The reports would reach only the presenters on the server, and an HTTP client, Compose or the native views would see one silent step. The task costs one class on the server and a loop in the runner.
- **The tasks in the database.** Any instance could answer a look at a task, but each report would be a write. The tasks follow the kept answers, which are in memory for the same reason.
- **Always a task for an action that reports.** One behavior, but a client such as `curl` would need two calls for every such action, and the preference is what HTTP has for this.
- **The tasks run on the scheduler.** One pool for all the background work, but a task would hold one of its four threads while it runs, and four long imports would stop the flush of every remote view.
- **The tasks run on `Dispatchers.IO`.** No thread of their own to make, but the persistence is blocking JDBC: each task would hold a thread of a pool shared with the rest of the process for as long as it writes.
- **At the limit, the oldest answers make room.** No refusal, but a user's answers, unread, could be dropped by someone else's tasks: a write made, and a look that finds nothing.
- **A sink typed by nothing.** `run(action, progress)` on any action, with `context.progress()` giving a sink of `Any?`, would save `ApiAction.Reporting`, but a report of one type read as another would fail only when it came, in a turn of the presenter.
