# 0138. Sign-in and sessions are modules of the framework

- **Date:** 2026-12-30
- **Status:** Accepted; amended by [0164](0164-every-action-of-a-session-application-sees-the-session-lost.md) (the session is lost in the application's `actions`, over the platform's `runner`, not in `call`). Completes [0080](0080-the-sign-in-service-is-the-frameworks.md), and changes how the Store hands out its address-signing key. Amends [0046](0046-the-sign-in-is-an-action-and-every-app-holds-an-api-session.md): the session's actions and `UserSession` are the framework's, and `SignedIn` no longer carries `intentSignKey`. Amended by [0206](0206-an-action-is-asked-for-from-outside-a-coroutine-through-the-application.md): `sessionEnded` and `userRenewed` are `suspend`.

## Context

An application that signs its users in needs the same pieces the WDC Store has:

- the six session actions;
- the client session that signs in with SCRAM, renews its token once and resumes with a persistent token;
- the service that checks the proof, keeps the sessions in the database and tells the other instances about them;
- the wait after failed sign-ins, and the limit per client address;
- the four tables;
- on the presentation side, the cycle of a session: started, resumed, undone, ended, lost.

All of this lived in the Store's modules, bound to its user repository, its generated jOOQ classes and its configuration. A second application would have to copy it, and its copy would drift from the Store's.

## Decision

**Sign-in and sessions are three pieces of the framework. The application gives its users, the names of its tables and its limits, and adds what is its own in hooks.**

1. **`framework-api`, package `api.session`: the contract and the client session.**
   - The six actions: `SignInChallenge`, `SignIn`, `SessionResume`, `SessionRenew`, `SignOut` and `SessionQuery`. Their routes are fixed, under `/auth` and `/session`, and so is their error subject, `session`. `SessionApi.ALL` lists them. An application may add actions of its own under `/session`, in the same subject, as the Store does.
   - `SessionStructs`, and `CodecFields`, which reads a body's fields and which the contracts use.
   - `UserSession`: the client session (the Store's `StoreSession` until now). It is multiplatform, like the rest of the module.
2. **`framework-auth`, server only: the service, the stores, the action implementations and the table migration.**
   - `AuthUsers` is the one thing the application implements: `byLogin(login)` and `byId(id)`. Each answers an `AuthUser`: id, login, name, verifier, roles and stamp. `AuthUsers.stamp(parts)` makes the stamp. `byLogin` must match by `LoginKey` (`framework-domain`, moved from the Store), because the module keys the challenges, the failed sign-ins and the made-up salts of unknown users by it.
   - `AuthSettings` holds the users, the JWT secret and how the module reaches the database (a `() -> DSLContext`), and optionally (`withX`) the items below. The end of a user's sessions also waits for the commit of the transaction of `framework-persistence` it runs in.
     - the table names (`AuthTables`);
     - how long a refresh token renews;
     - the notices between instances (`SessionEvents`);
     - the meters (`AuthMeters`);
     - the wait policy (`LoginThrottle.Policy`).
   - The host installs `AuthenticationServiceImpl(settings)` in `AuthenticationService.BEAN`. It registers the actions with `SessionApiImpls.register(registry, signInsPerMinute, userIdOf)`. They go through the installed service by its interface. Who a session is for comes from the users of this module's service, which must be the one installed; the actions that open a session read them before it opens, so a session is never opened and left without an answer.
   - The tables are reached by name through jOOQ, with no generated code. Each field is qualified by its table.
   - `AuthTables.migration(connection)` creates the tables:
     - a prefix names them (`EN_` unless set);
     - the users table and its id column are the target of the foreign keys;
     - a step creates the tables and indexes that are missing, and changes none that exists, so on a database that already has the tables it is only recorded;
     - the migration is recorded under a name of its prefix (`AuthTables` for `EN_`), so two prefixes in one database are two migrations.
   - The framework takes no metrics library: `AuthMeters` is the hook the host counts with.
3. **`framework-cube-session`: the cycle of a session, on top of the cube.**
   - `SessionApplication : CubeApplication` holds the `UserSession` and the user signed in (`user`). The runner of its actions is the application's (`actions`), as each platform gives it.
   - It keeps the persistent token in the client's secure persistent storage, under a key the application names.
   - It runs the cycle:
     - `startSession`, `resumeSession` (once per run), `undoSignIn`, `endSession` and `sessionLost`;
     - `call(action)` runs an action for the session, and loses the session when a non-public action is refused with `api.SESSION_EXPIRED`.
   - Hooks: `sessionStarted(user)`, `sessionEnded(how)` and `userRenewed(user)`.
   - `framework-cube` still does not depend on the API.

**The session's answer carries only what is the framework's: id, name and roles.** Whatever else the application keeps about its user, it reads with an action of its own, in `sessionStarted`. The framework's contracts stay fixed and typed, with nothing opaque on the wire.

The Store runs on the three pieces:

- `StoreAuthUsers` reads `EN_USER`.
- `StoreSecurityMeters` keeps its Micrometer counters.
- `StoreRepositoryBootstrap.authSettings` makes the settings.
- `DBCreate` runs `AuthTables.DEFAULT.migration(conn)` first.
- `StoreApplication` makes its `Subject`, clears the cart and goes to the login in the hooks.
- The key a web client signs its addresses with leaves the sign-in's answer, where [ADR 0080](0080-the-sign-in-service-is-the-frameworks.md) had kept it. It becomes the Store's own action, `GET /session/intent-key` (`IntentKeyQuery`), which the Compose web and native web clients read in `sessionStarted` (`signsItsAddresses`). The secrets stay in the Store's `EN_USER_INTENT_SECRET`. The action reads them from `IntentSignKeys.BEAN`, which the Store installs together with the sign-in service, so the key no longer comes from the service itself.

The other routes do not change. `docs/openapi.json` gains the new action, and the sign-in's answer loses `intentSignKey`.

## Where it differs by platform

- **The migration takes a `Connection`**, because the migrations run on JDBC (`framework-migration`).
- **`SessionApiImpls.register` takes `userIdOf`**, the user id of the registry's caller. The registry is generic in the caller's type (`ApiRegistry<P>`), so the framework cannot read it on its own.
- **`startSession` takes the whole `SignedIn`, and `startSession` and `sessionStarted` suspend**, so that `sessionStarted` can call an action. A failure there undoes the sign-in, as a home that does not open does.
- **A refusal for the session is caught in `call`**, which every action of the Store's presenters goes through, so no presenter has to catch it.
- **After the release, the cycle tells the application nothing more**, but for a session the release interrupted as it started, which ends as `UNDONE`. `undoSignIn` only signs out on the server, and a session that opens after the release is signed out as it opens, with the persistent token it made. The token the client keeps stays, for the next run.

## Consequences

- An application signs its users in by:
  - implementing `AuthUsers`;
  - running the migration;
  - installing the service;
  - registering the actions.

  Its presentation extends `SessionApplication`.
- The Store keeps its generated jOOQ classes of the four tables: its user repository deletes a user's sessions and persistent sign-ins through them, and its tests read them, so the Store keeps the default names (`AuthTables.DEFAULT`).
- The made-up salts of unknown users and the users' stamps are derived as before, so existing answers do not change and the persistent sign-ins stay good.
- The check after a sign-in or a resume compares the user as now with the one the proof or the token was checked against on all of their login, roles, verifier and stamp, where it compared the verifier only.
- `framework-api` takes `kotlinx-coroutines-core` (`UserSession` renews under a `Mutex`).
- The texts of the sign-in in the API document state the default wait after failures; an application with another policy (`withThrottle`) serves the same texts.
- A web client that signs its addresses makes one more request after each sign-in or resume. If it fails, the client signs with the anonymous key, and an address it signed before, with the user's key, does not verify until the key is read again.

## Alternatives considered

- **The cycle inside `framework-cube`.** One module fewer, but every cube application would carry the API, with or without sessions.
- **The application's data in the session's answer** (for the Store, the intent key). One request fewer after a sign-in, but the framework's contracts would carry a field only one application uses.
- **Tables without foreign keys.** The framework would not need to know the users table, but a session could refer to a user that does not exist.
