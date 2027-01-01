# 0140. The background work gets its scheduler

- **Date:** 2026-12-30
- **Status:** Accepted; amended by [0165](0165-a-task-learns-it-is-no-longer-wanted-and-a-cancelled-one-leaves-the-queue.md) (a cancelled task leaves the queue at once); the registry's `start(scheduler)` became `init(scheduler, cleanUp)`, which pushes its stop on a `Defer` ([0185](0185-the-backend-starts-in-the-reference-shape.md)); the expiry interval is fixed at 30 seconds, by [ADR 0194](0194-the-registry-checks-the-expired-sessions-every-30-seconds.md)

## Context

Two parts of the framework run work in the background on a server:

- the remote sessions' registry sends what changed in a session off a message (every 50 ms), and releases the sessions whose client went away (every 30 s);
- the authentication service evicts the expired sessions, challenges and forgotten sign-in failures (first after 10 minutes, then every hour).

Each one had to be started apart, and nothing said so when it was not. The registry's flush made a thread of its own (`startFlushing`), and its release ran on an executor given to another method (`startCleanup`). A server that forgot `startFlushing` served pages that drew only what their last answer carried. One that forgot `startCleanup` kept the sessions of gone clients in memory for good. The service's eviction also waited for its own call (`startCleanup`), so a server that never made it kept every expired row. The Store's backend wrote an adapter from `ScheduledExecutorService` to the framework's `ScheduledExecutor`, and a thread factory, both of its own. Its scheduler was never shut down.

## Decision

**The background work receives its scheduler, and the framework provides one.**

1. `ThreadScheduledExecutor` (`framework-commons`, JVM) is a `ScheduledExecutor` over a `ScheduledExecutorService`. `ofVirtualThreads(name)` runs the tasks on four virtual threads named `<name>-<n>`. A periodic task never overlaps itself, and a slow one (an hourly eviction over a large table, a flush waiting for a session's write lock) holds up only its own thread: the 50 ms flush, which had a thread of its own before, goes on while it runs. Removing a registration cancels its task without interrupting a run; `close()` stops the service: a delayed task that has not started does not run, and a run in progress is waited for.
2. The registry starts its two tasks together, on the scheduler it is given: `start(scheduler, expiryInterval = 30 s)`. It is started once at a time (a start while it is started fails, and so does an expiry interval that is not positive), and closing the result stops both, that start only; the registry can then be started again. `startFlushing`, `stopFlushing` and `startCleanup` are gone.
3. `AuthSettings` takes the scheduler with what it requires (the users, the secret, the `DSLContext`). The service schedules its eviction when it is made, and `close()` cancels it. `startCleanup` is gone.
4. `ScheduledExecutor.BEAN` stays: it is the application's, for its presenters' timers, and each local host sets its own. A server makes one scheduler, hands it to the framework and sets it there too.

```kotlin
val scheduler = ThreadScheduledExecutor.ofVirtualThreads("background")
cleanUp.push { scheduler.close() }
ScheduledExecutor.BEAN.set(scheduler)
val auth = AuthenticationServiceImpl(AuthSettings(users, jwtSecret, dsl, scheduler)) // closed on clean-up
val work = registry.start(scheduler) // with the HTTP server; closed before it stops
```

## Consequences

- The eviction cannot be forgotten: there is no service without a scheduler. The registry's flush and release start in one call, so neither can be started without the other.
- The registry can still be served without being started; nothing in the framework refuses it, because the Store installs its own routes and has no host module to hold the start. Its backend starts the registry with the HTTP server.
- The Store's backend writes no adapter and no thread factory, and closes its scheduler last.
- A scheduler with one thread would serialize the flush behind every other task; four keep it going while one task is slow. More than four slow tasks at once would still hold it up.
- Starting and stopping servers in one JVM leaves nothing scheduled behind: the eviction and the registry's tasks are cancelled with the rest.
- A test that makes a service it does not close passes a scheduler that runs nothing; the tests of the eviction and of the registry's start keep what was scheduled and run it themselves, or use a real scheduler.
- `RemoteHosting.forEachApplication` still runs on the caller's thread, since an application's actions are coroutines ([ADR 0136](0136-the-client-is-one-host-and-the-framework-makes-the-remote-sessions.md)): it needs no scheduler.

## Alternatives considered

- **Look the scheduler up in `ScheduledExecutor.BEAN`, and fail when it is empty.** Fewer signatures change, but the dependency stays in a global that is the application's, and a missing scheduler shows only when the code first runs.
- **Make a scheduler when none is given.** No setup at all, but no one would own its threads or stop them.
