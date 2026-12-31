# auth

The server side of the sign-in and the sessions, for any application ([ADR 0138](../../../docs/adr/0138-sign-in-and-sessions-are-modules-of-the-framework.md)). JVM.

```kotlin
dependencies {
    implementation("io.github.mrcdom.wdc.kt:framework-auth:0.6.0")
}
```

## What the application gives

- **Its users**, the one thing it implements: `AuthUsers`, with `byLogin(login)` and `byId(id)`. `byLogin` must match by `LoginKey`: the module keys the challenges, the failed sign-ins and the made-up salts by it. Each answers an `AuthUser`: id, login, name, SCRAM verifier, roles and stamp. The stamp changes when anything a session stands for changes; `AuthUsers.stamp(parts)` makes one.
- **Its settings**: `AuthSettings(users, jwtSecret, { dsl }, scheduler)`, with how the module reaches the database and the server's scheduler, which the expired sessions are evicted on. The secret follows `JwtSecretRule`, which the settings apply: at least 32 bytes, and none of the examples' texts this framework's configurations show; a refusal is an `IllegalStateException` that says how to make one. An application whose own configurations show other examples refuses them with `JwtSecretRule.require(secret, *itsExamples)`. Optional, with `withX`:
  - the tables' names (`AuthTables`, `EN_` and `EN_USER(ID)` unless set);
  - how long a refresh token renews (7 days unless set);
  - the notices to the other instances (`SessionEvents`);
  - the meters (`AuthMeters`);
  - the wait after failed sign-ins (`LoginThrottle.Policy`).

## What the host does

```kotlin
MigrationRunner(connection).run(AuthTables.DEFAULT.migration(connection))  // first: the four tables

val secret = JwtSecretRule.require(JwtSecretFile.ensure(workDir.load()))  // the configured one, or the work directory's own
val auth = AuthenticationServiceImpl(AuthSettings(users, secret, { dsl }, scheduler)) // close() stops its eviction
AuthenticationService.BEAN.set(auth)

SessionApiImpls.register(registry, signInsPerMinute = { 60 }) { caller -> caller.userId }
```

- **The secret** (`JwtSecretFile`): the configured `security.jwt.secret`, or, without one, the work directory's own, `config/jwt.secret`, made on the first start (48 random bytes, Base64), readable by its owner only, and read on every start after, so the sessions outlive a restart. The file is read as it is: the host checks what `ensure` gives with `JwtSecretRule.require`, a configured key and a kept one alike. A made key is this instance's alone: instances that accept each other's tokens need the same one, configured.
- **The migration** makes `<prefix>USER_SESSION`, `<prefix>AUTH_NONCE`, `<prefix>LOGIN_FAILURE` and `<prefix>PERSISTENT_LOGIN`, the sessions and the persistent sign-ins referring to the users table. A step makes the tables and indexes that are missing and changes none that exists, so on a database that has the tables it is only recorded. It is recorded under a name of its prefix, so two prefixes in one database are two migrations.
- **The service** (`AuthenticationServiceImpl`) checks the SCRAM proof, keeps the sessions in memory and in the database, signs the access tokens (JWT), gives and takes the persistent tokens, and slows down failed sign-ins per user, in the database (`LoginThrottle`). It drops what expired on the scheduler its `AuthSettings` gives (first after 10 minutes, then every hour), until `close()`.
- **The actions** (`SessionApiImpls`): the challenge, the sign-in, the resume, the renewal, the sign-out and who the session is for, with their contracts in `framework-api`. The challenge, the sign-in, the resume and the renewal are limited per client address and minute (`signInsPerMinute`; `0` turns it off). The challenge and the sign-out go through the service the host installed, by its interface; the actions that open a session, and the session's query, run over this module's service, which must be the one installed (another is refused before a session opens), and a session that starts or is renewed greets the user as the service read them last: a successful sign-in kept signed in asks seven statements, its challenge two ([ADR 0160](../../../docs/adr/0160-a-sign-in-fits-in-seven-statements.md)).

The tables are reached by name through jOOQ, with no generated code.

## Files

```
src/main/kotlin/br/com/wdc/framework/auth/
├── AuthUsers.kt, AuthUser.kt     # What the application implements
├── AuthSettings.kt, AuthMeters.kt
├── JwtSecretRule.kt, JwtSecretFile.kt # What a secret must be, and the work directory's own
├── AuthTables.kt                 # The tables' names and their migration
├── AuthenticationServiceImpl.kt  # The service
├── AccessContext.kt, AccessContextCache.kt, JwtUtil.kt, SessionStore.kt, SessionEvents.kt
├── NonceStore.kt, LoginThrottle.kt, PersistentLogins.kt
└── api/
    ├── SessionApiImpls.kt        # The session actions
    └── AddressRateLimit.kt
```

The tests: `AuthTablesTest` (the migration, the names, the stores on them), `AuthUsersStampTest`, `JwtSecretRuleTest`, `JwtSecretFileTest` and `api/AddressRateLimitTest`. The WDC Store's tests cover the service through its sign-in (`:store-tests`, `security/`).
