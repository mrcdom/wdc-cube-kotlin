# Security Architecture

How WDC Store protects its data and its sessions, and why it is built this way: the trust boundaries of each kind of view, authentication, the authorization of the server's actions, the authorization of the repository API by data policies, and the limitations an adopter has to weigh. It is written for whoever evaluates or extends the design; the API reference of the policies is in [`framework-rest`'s README](../fontes/br.com.wdc.kt.framework/br.com.wdc.kt.framework.rest/README.md#data-policy), and the persistence side in [Persistence architecture — Security](architecture-persistence.md#security).

## Contents

- [Scope and threat model](#scope-and-threat-model)
- [Trust boundaries per view](#trust-boundaries-per-view)
- [Security is always on](#security-is-always-on)
- [Authentication](#authentication)
- [Authorization at the REST API — data policies](#authorization-at-the-rest-api--data-policies)
- [Authorization of the actions](#authorization-of-the-actions)
- [Navigation signing](#navigation-signing)
- [Remote transactions](#remote-transactions)
- [Known limitations and hardening](#known-limitations-and-hardening)
- [Decisions](#decisions)

---

## Scope and threat model

**What is protected:** the users' credentials and personal data, each customer's purchases, the catalog (against unauthorized changes), and the integrity of what is recorded — a customer must not set the price it pays, nor record a purchase in someone else's name.

| Actor | Can do | Must not be able to |
|-------|--------|---------------------|
| Anonymous client | Reach the login, the product images, `/openapi.json` and the static pages | Read or write any repository |
| Authenticated customer with a **modified client** | Send any request its token allows — any criteria, any projection | Read other users' data, write beyond its role, choose prices |
| Manager | Run the catalog | Change purchases or users |
| Administrator | Everything on the data | Read passwords back |
| Network observer | See the traffic | Read credentials — assumes TLS in production (the login exchange can't be replayed, but a captured one lets an observer guess the password offline at a PBKDF2 run per guess) |

Every client is assumed to be modifiable. The Compose and native views run the presenters **on the user's device** and reach the data through the server's actions over HTTP (each at its own route under `/api`: `/api/products…`, `/api/purchases…`), so their code is no more trustworthy than a hand-written HTTP call — which can also reach the repository API (`/api/repo`, `/api/tx`), still served though the presenters no longer use it.

Out of scope: denial of service, the hosting infrastructure, and the security of the database server itself.

---

## Trust boundaries per view

The same presenters run in every view, and the boundary between trusted and untrusted code is not in the same place for each:

```mermaid
graph LR
    subgraph Untrusted["Untrusted — runs on the user's device"]
        CV["Compose views<br/><small>web, desktop, Android, iOS</small>"]
        NV["Native views<br/><small>web, Android, iOS</small>"]
        RR["Remote React client"]
        HC["Any HTTP client"]
    end
    subgraph Trusted["Trusted — runs on the server"]
        ACT["Actions<br/><small>implementations, for the caller</small>"]
        REST["Repository API<br/><small>data policies</small>"]
        HOST["Remote view host<br/><small>presenters on the server</small>"]
        REPO["Repositories"]
    end
    CV -->|"HTTP + JWT: /api/products…, /api/purchases…"| ACT
    NV -->|"HTTP + JWT: /api/products…, /api/purchases…"| ACT
    HC -->|"HTTP + JWT"| ACT
    HC -->|"HTTP + JWT: /api/repo"| REST
    RR -->|"WebSocket: events"| HOST
    HOST -->|"in process"| ACT
    ACT --> REPO
    REST --> REPO
```

| View | Where the presenters run | What crosses the boundary | Who authorizes |
|------|--------------------------|---------------------------|----------------|
| **Compose** (web, desktop, Android, iOS) and **native** (web, Android, iOS) | On the device | Action calls: each action's own request, never a criteria, a projection or an entity | The action's **implementation**, for the user the token names |
| **Remote React** | On the server | Events with their form data; scopes back | The same **implementations**, run in process for the session's user; the **presenter** decides what goes into its scope |
| **External HTTP clients** | — | Action calls; repository calls (`/api/repo`) | The action implementations; the data policies |

Hence the two authorization mechanisms below: the **action implementations**, the only way every view's presentation reaches the data, each acting for its caller ([ADR 0043](adr/0043-the-presentation-calls-actions-the-repositories-stay-in-the-server.md), [ADR 0044](adr/0044-the-store-calls-actions.md), [ADR 0045](adr/0045-an-action-is-a-rest-route-declared-in-a-contract-module.md)); and **data policies** at the repository API, where the client composes the request. **The repositories check nothing**: inside the server their caller is an action's implementation, which the user cannot tamper with.

---

## Security is always on

The backend's key is `security.jwt.secret` in `config/application.toml` of its working directory. With it, `StoreRepositoryBootstrap.initializeSecurity` registers the `AuthenticationService`, and `RepositoryApiRoutes.create()` builds the API with a bearer authenticator: `Authorization: Bearer` on everything except `GET /api/repo/product/{id}/image`, `GET /openapi.json` and the actions' routes. The actions' routes are public to the API's pipeline, which still reads the token when one is sent: the route itself refuses an action that is not public without a caller (401, `api.SESSION_EXPIRED`). Of the Store's actions the public ones are the product image (`GET /api/products/{productId}/image`) and the session's, which give the token or take it in their body (`/api/auth/challenge`, `login`, `resume`, `refresh` and `logout`; below).

**The secret has to be one.** The backend refuses to start with a `security.jwt.secret` shorter than 32 bytes (of its UTF-8 text), or equal to the text the example configuration shows (`JwtSecretRule`, checked by `BusinessContext` before anything else starts): the secret signs the access tokens with HMAC-SHA256, and the keys that encrypt the sessions' private keys, sign the remote view's session ids and let the instances of a cluster recognise each other are derived from it — a short one can be guessed off line from a single token. The start-up error names the key and the rule, never the value. `openssl rand -hex 32` gives one.

Without the secret the backend **refuses to start**, unless `security.insecure = true` says it is a local run. Then it makes a random key at startup (`JwtSecretRule.generate`, in `BusinessContext.requireSecurityOrInsecure`) and logs a warning, and the landing page says so: sign-in, tokens, data policies and actions work as with a secret, but a restart signs everyone out (the tokens and stored sessions were the old key's), and `cluster.peers` is refused, since no other instance can share the key. There is no mode with an open API.

Only a test builds the repository API without an authentication service (`RestTestEnvironment` without a `jwtSecret`): there is then no sign-in and no caller, and the data policies reach every row and every field and do not check writes, **except the password, which is refused and never returned, not even inside a related row**, and the key of a new row, which the server always assigns. Every action that is not public is then refused, having no caller.

---

## Authentication

### Login by challenge and response: SCRAM-SHA-256

The login is SCRAM-SHA-256 (RFC 5802, RFC 7677), the scheme PostgreSQL uses, run through two public actions of `:store-api` (package `session`: `SignInChallenge`, then `SignIn`; [ADR 0046](adr/0046-the-sign-in-is-an-action-and-every-app-holds-an-api-session.md)). The password never travels, and what the server keeps does not let anyone sign in:

```
1. POST /api/auth/challenge { userName }   → { nonce, salt, iterations, expiresAt }   nonce: single use, this user, 60 s
2. SaltedPassword = PBKDF2-HMAC-SHA256(password digest, salt, iterations)
   ClientKey = HMAC(SaltedPassword, "Client Key")     StoredKey = SHA-256(ClientKey)
   AuthMessage = "n=<userName>,r=<nonce>"
   proof = ClientKey XOR HMAC(StoredKey, AuthMessage)
3. POST /api/auth/login { userName, proof, nonce }
                                           → { user: { id, name, roles }, accessToken, refreshToken, expiresAt,
                                               intentSignKey, serverSignature, persistentToken }
4. the client checks serverSignature = HMAC(ServerKey, AuthMessage), ServerKey = HMAC(SaltedPassword, "Server Key")
5. Authorization: Bearer <accessToken>     on every action and repository call
```

**What the server stores** (`EN_USER.PASSWORD`) is a verifier, in PostgreSQL's encoding: `SCRAM-SHA-256$<iterations>:<salt>$<StoredKey>:<ServerKey>` (`ScramVerifier`). The salt is random per user (`PasswordVerifiers`), and the iteration count (4096, RFC 7677's minimum and PostgreSQL's default) is kept per verifier, so it can be raised later. From the verifier, `AuthenticationServiceImpl` checks a proof — `SHA-256(proof XOR HMAC(StoredKey, AuthMessage))` must be the StoredKey, compared in constant time — but cannot produce one: a leak of the user table does not let anyone sign in, and guessing a password from it costs a PBKDF2 run per guess. The client answers a challenge only when its iteration count is between 4096 and 1,000,000 and its salt has at least 16 bytes (`Scram.respond`): the proof goes out before the server has proved anything, and whoever answers in the server's place must not get one made with a single iteration, nor keep the device busy.

**The password digest.** The password goes into PBKDF2 as its MD5 digest in base 36 (`PasswordUtil.hashPassword`), the form the application stored before SCRAM. That is what let migration 0009 turn every stored digest into a verifier without knowing the passwords, so no user had to change theirs. The digest neither adds nor removes security: the salted PBKDF2 is what protects the password.

**Both sides prove something.** The client proves it knows the password; the server's signature proves it holds the verifier. A client that does not get the signature it expects ends at once the session it was given (`StoreSession.signIn`): it is not talking to the real server.

**What a refusal does not tell.** An unknown user gets a challenge with a made-up salt — derived from the JWT secret, the same for the same name — and the default iteration count, and the server checks the proof against a decoy verifier: the answers and the work are the same as for a wrong password. The nonce is bound to the user it was made for, consumed on use and expires in 60 seconds, so a captured proof cannot be replayed, nor used for another account. Nonces are kept in the database (`EN_AUTH_NONCE`), and using one up is a single `DELETE` that only removes it if it is the user's and has not expired: the challenge and the login may reach different backend instances, and a nonce still works once. The made-up salt is derived from the name exactly as the user is looked up by — its key (below): written another way (a space, another case), a name gets the same salt, the user's own or the made-up one, whether or not it exists, so two spellings tell nothing either.

**A login is one user's, however it is typed.** Beside the login as written (`EN_USER.USERNAME`, what the screens show and what a session carries), each user has its **key** (`EN_USER.USERNAME_KEY`): the login without the white space around it, in lower case (`LoginKey.of`, the only place that says so). The database keeps the key unique (`UQ_USER_USERNAME_KEY`), so `ADMIN` or `" admin"` cannot be registered beside `admin` — the insert or update is refused as a value that is already taken (400). The sign-in looks the user up by the key of the name that was typed (`AuthenticationServiceImpl.findUser`, through `UserRepositoryImpl.findByLogin`): `"Admin "` signs in as `admin`. The nonce is bound to the key, the failed sign-ins are counted under it, and the made-up salt of an unknown name comes from it — one rule for all four. The key is written by the repository with every login it writes (and by the demo data and the migration), never by the database: H2 and PostgreSQL do not lower-case every text alike, and the same two logins must be the same one wherever the data lives. `AuthMessage` still carries the name as the client typed it, on both sides. A filter by `userName` through the repository contract is not a sign-in: it stays exact and case-sensitive (`ilike` leaves case aside). The contract also has the criterion `loginKey` (`UserCriteria.withLogin`), which compares the key; the policy allows it to whoever may filter by the login. A login, or its key, longer than 100 characters is refused where it would be written (400): that much of it is kept by a session and a challenge.

**Failed sign-ins slow down, per user.** `LoginThrottle`, inside `AuthenticationServiceImpl`: five failures in a row are free; then each attempt on that account waits 30 seconds, doubling with each failure up to 15 minutes, and a success clears the count. It applies whichever way the login comes — over REST, or from a remote view whose presenters run the session's actions in the server's own process. A wait, not a lock: nobody can lock an account out for good by failing on purpose. The count is kept in the database (`EN_LOGIN_FAILURE`: the count and the last attempt; an attempt reads the row and changes it only if it is still as read, reading again otherwise), so attempts spread over several backend instances count as one. Failures older than an hour are forgotten (`LoginThrottle.forgetAfter`), and the authentication service's cleanup, every minute, deletes them. The refusal is `TooManyRequestsException`: 429 with `Retry-After` at the API, and the login screen says how long to wait. Over REST, the challenge, the sign-in, the resume and the renewal are also limited per client address and minute (`AddressRateLimit`, in `:store-api-impl`); a call inside the server has no address, and only the per-user wait holds it. An attempt is counted **before** it is judged, in one step with the check of the wait (`LoginThrottle.attempt`): attempts sent together are held to the same count as attempts sent one after the other, and a success clears the count.

**Who runs the exchange.** `StoreSession` (`:store-presentation`), the API session every app holds, wherever the presenters run: in a client app its actions go over HTTP to `/api/auth`; in the remote view, in the server's process, through the same implementations (`SessionApiImpls`, over `AuthenticationServiceImpl`). The session it opens is the app's from then on, the remote view's included: one row in `EN_USER_SESSION` like any client's, and every action that is not public carries its access token — over HTTP as `Authorization: Bearer`, in the remote view to the `LocalActionRunner`, which resolves the user from it, so an expired or ended session is refused there the same way. The sign-in's answer carries who the user is (`SessionUser`: id, name and roles), so the presentation reads no repository to show it. The tests that talk to the API directly run the same exchange with `TestSession` (`:store-tests`).

**A remote view follows its user.** A remote view's session is ended with the user's other sessions when they are ended (a change of the password, roles or login through the API, or the user's deletion); the page finds out at once, without waiting for its next action:

- The authentication service tells whoever listens whose sessions ended (`AuthenticationServiceImpl.onUserSessionsEnded`) — **once the change is committed**, so a change that is rolled back signs no one out and a sign-in made before the commit, with what the user still was, is reached too. It tells the listeners of its own instance, and the other instances through the notices between them (`SessionEvents.userSessionsEnded`: the mesh's `user-sessions-ended`, or PostgreSQL's `NOTIFY` on `wdc_store_user_sessions_ended`), whose authentication services tell theirs.
- The remote host listens (`RemoteUserSessions`, which the backend points at the authentication service) and asks **every** remote application of its registry to sign that user out (`RemoteRootPresenter.signOutUser`). Each one answers as an action of its own, after the one in progress (`RootPresenter.launchNavigation`) — an application in the middle of a sign-in answers as whoever it then is. If its user is that one, it asks the server whether its session still stands (`SessionQuery`, `GET /api/session`, through `signOutIfChanged`): a session the server ended takes the user to the login with the notice that the session expired, what a client app does when the server refuses its session. A page signed in after the change has a session of its own and stays signed in, so a notice that arrives late, or twice, signs out no one who signed in after the change ([ADR 0037](adr/0037-a-notice-signs-out-only-who-changed.md), [ADR 0046](adr/0046-the-sign-in-is-an-action-and-every-app-holds-an-api-session.md)). A server that cannot answer leaves the user signed in: the next action tells.
- The browser gets the login at the registry's next flush (every 50 ms); a page whose socket is down gets it when it reconnects within the session's life (3 minutes; later it gets a new session, at the login).
- **When notices between instances may have been missed** (the mesh's connection or the PostgreSQL listener's came back), nobody knows whose sessions ended meanwhile. The instance has already dropped every session it held in memory (below), and each remote application then asks after its session the same way (`RemoteRootPresenter.signOutUserIfChanged`), which now reads the database: it is signed out if its session no longer stands. The check costs one query per signed-in remote view each time it runs.

On a local run without `security.jwt.secret` (`security.insecure = true`) all of this works the same; only the key is the process's own.

### Sessions and tokens

| Token | Form | Lifetime | Where it lives |
|-------|------|----------|----------------|
| Access token | JWT, HS256 signed with `security.jwt.secret`; claims `sid` (session id), `sub` (user id), `usr` (login), `iat`, `exp` | 30 minutes | The app's memory (`StoreSession`) |
| Refresh token | Random UUID, one per session | **Rotated** on each refresh: a new session id, refresh token and RSA key pair. Spent once: the old session's row is deleted on the condition that it still has that token, so of two refreshes with the same token, even on two instances, only one gets a new session | Server; the app's memory |
| Persistent token | Random (32 bytes, Base64url), not a JWT, so it opens none of the API's routes; the server keeps only its SHA-256, in `EN_PERSISTENT_LOGIN` (`PersistentLoginStore`), with the user it is for and a stamp of the user's login, roles and password verifier, which never leaves the server: a copy of the table opens nothing. Given only by a sign-in with the password | 30 days; a sign-out removes its row (`SignOut` takes it in its body), a change of the user's login, roles or password, or the user's deletion, removes all of the user's (`endSessionsOf`), and `SessionResume` still compares the stamp with the user as now, for one given while such a change was being committed | The app's session storage (`RootPresenter.AUTH_TOKEN_KEY`; see below) |

**Where an app keeps its session.** Only the persistent token survives a restart of the app: the access and refresh tokens and the intent signing key live in memory, as long as the app (`StoreSession`). The first navigation opens a new session with the persistent token (`SessionResume`, `POST /api/auth/resume`; `RootPresenter.resumeSession`, once per run); the web clients call it before their first navigation, because the address they open may be signed with the user's key. A token the server no longer takes is forgotten; a server that cannot be reached keeps it for the next run. The token is kept in the app's `SessionStorage`, which is protected on each platform: on **iOS**, the Keychain (`IosPersistentSessionStorage`: generic-password items readable only on this device after its first unlock, left out of backups); on **Android**, `SharedPreferences` with every value AES-256-GCM-encrypted under a key that lives in the Android Keystore and never leaves it (`AndroidPersistentSessionStorage`; a value that does not decrypt reads as absent). The **web** apps use the browser's `sessionStorage`, which a script running in the page can read — see the limitations. The desktop app keeps it only in memory.

**How an app follows its session** (`StoreSession`, in the presentation; `StoreActionCalls.call`). When the server refuses an action for its access token (`api.SESSION_EXPIRED`, 401), the presentation renews the session (`SessionRenew`, `POST /api/auth/refresh`, a public action that takes the refresh token in its body) and runs the action **once** more. One renewal at a time: calls refused together are served by the first one, since the refresh token is rotated and a second renewal with the same one would be refused. When the server refuses the renewal (the refresh token expired or was revoked, or the server no longer knows the session), the app forgets the session and the user and goes to the login, saying the session expired (`RootPresenter.sessionLost`). The saved cart stays, so the same user finds it after signing in. A server that cannot be reached is not a lost session: the call fails, and the session is kept. Signing out (`SignOut`, `POST /api/auth/logout`) revokes the session on the server by its refresh token, and the persistent sign-in by its token, a public action that works even after the access token expired. Then the app clears its session storage. The HTTP transport of the repository client still has hooks to renew on a refused token (`HttpTransport.refreshHandler`, `onAuthFailure`), but no app sets them: only the tests of `/api/repo` do.

Each login creates a **session** (`AccessContext`): user id, login, the user's **role names**, an RSA-2048 key pair of its own, and the refresh token. **A session decides with what the user is now**: a renewal reads the user's roles and login again (a user who no longer exists renews nothing, and the session ends), and a change of the user's roles, login or **password** through the API, or the user's deletion, ends every session of the user on every instance (`AuthenticationService.endSessionsOf`, called by `UserApiController`; a new password shuts out whoever signed in with the old one — the session that asked for the change included, when an ADMIN changes their own: the request under way is answered, and the next one signs in again; only an ADMIN has a grant to update a user, so nobody else changes a password through the API, not even their own; a user's sessions, persistent sign-ins and intent signing secret are deleted with the user). A session read from the database is held in memory only if no session was let go of meanwhile, so a read under way never puts back one that ended. Sessions are kept in memory (`AccessContextCache`) and persisted in the `EN_USER_SESSION` table (`SessionStore`), so a server restart does not sign anyone out. A token is accepted only while **its own session** (the `sid` claim) is alive and unexpired; logout removes the session of its refresh token, and that session's access token stops working at once; it also removes the persistent sign-in of the token it is given. With several backend instances, the instance that ends or renews a session tells the others, and they drop it from memory within a moment (and the instance that ends a user's sessions also tells them whose, for the remote views signed in as that user — above): through the instances' own mesh when `cluster.peers` names them (`ClusterMesh`, whose two ends prove a key derived from the JWT secret), otherwise on **PostgreSQL** through the database (`PostgresSessionEvents`: `NOTIFY` on the channel `wdc_store_session_ended`, each instance `LISTEN`s on a connection of its own). Since some notices may have been missed, an instance drops every session it holds when its listening connection to PostgreSQL comes back, and, with the mesh, each time another instance connects to it (at that one's start, or after a drop). On H2 without the mesh nothing is sent ([running-several-instances.md](running-several-instances.md)). An access token past its 30 minutes answers for nothing, but does not end the session: the refresh token stays good for its own window. A session is made only with what the user is: once stored, the user's login and roles are read again (`AccessContextCache.createSession`), and then the verifier the proof was checked against (`AuthenticationServiceImpl.login`), and a session made across a change of login or roles is ended as it is made (the sign-in is refused as wrong credentials are, the renewal ends the session; the user signs in again); a sign-in made across a change of the password is ended the same way, and a renewal across one is ended by the change itself (its old token is gone, or the pass after the commit finds the new session); the change ends the user's sessions before it is written and again, by the user, once it commits. A renewal stores the new session before it spends the old refresh token, so one that fails on the way leaves the old session to be renewed again. A sign-out lets go of the session in memory before and after its row is deleted, so a call that read it in between does not put it back.

On the server, the authenticated caller is a `StorePrincipal` over the session's `SecurityContext`; the data policies read its `roles`. The role names are the ones the session holds: read when the user signs in and again at every renewal, and a change through the API ends the user's sessions (above). Sessions stored before the role names (with `entity:operation` permissions) are not restored — their clients sign in again.

### Passwords sent by clients

When a client creates or changes a user, the password goes encrypted with the session's RSA public key (RSA-OAEP with SHA-256). No action answers that public key: the session's actions do not carry it, and only the tests, which read it where the server keeps it (`TestSession.encryptPassword`), write passwords through `/api/repo/user`; it leaves with `/api/repo`. `UserApiController` decrypts it with the session's private key and stores it as a SCRAM-SHA-256 verifier with a fresh salt (`PasswordVerifiers.fromPassword`), in `beforeInsert`/`beforeUpdate`, after the policy's check. One that does not decrypt is refused (400), never stored as it came. Only an API built without an authentication service (some tests) has no session key, and there the password comes as typed; the backend always has one.

---

## Authorization at the REST API — data policies

### The problem

The REST repository API is flexible on purpose: the client sends any criteria and any projection, and gets back exactly the fields it asked for. That is what let the Compose and native views run the same presenters as the server without a transfer object per screen; the presenters now run the server's actions instead ([ADR 0043](adr/0043-the-presentation-calls-actions-the-repositories-stay-in-the-server.md)), and the repository API is still served for the tests and other clients. At a boundary open to modified clients, the same flexibility means that a check written by hand per endpoint — "remove the password from this projection", "add `userId = me` to that criteria" — has to be remembered for every new field and endpoint, and gives no way to say that a role reads a field only partially, or only on some rows. That is how the API was protected until 0.5.0 (`entity:operation` permissions per role, a `data:all` permission, a per-user scope and a password filter in each controller); the data policies replaced all of it.

**The design:** one declaration per entity — per role, which rows, which fields, which masks, which writes — applied to every request by the generic RPC. **The projection stays the contract**: no transfer object is created; the client asks with the projection it already uses, and the policy decides whether it may.

### The model

A **`DataPolicy`** gives each **role** one or more **`DataGrant`s** over an entity:

| Part | Meaning |
|------|---------|
| `rows(scope)` | Which rows it reaches — every row by default, or a `RowScope` (the requester's own user, their purchases) |
| `read(fields…)` | Fields read as they are. Only these can be used in filters and orderings |
| `mask(mask, fields…)` | Fields read through a `Mask` (`keepFirst`, `keepLast`) — text fields only |
| `create(fields…)` | Fields that may be set when creating a row |
| `update(fields…)` | Fields that may be changed in a reachable row |
| `delete()` | The reachable rows may be deleted |

Fields are named by **property reference** (`User::name`). The key is never declared: whoever reads a row reads its key. A field is a value, a **relation** to one row of another entity (`purchase.user`) or a **collection** (`purchase.items`); in a grant, a relation or a collection is one field — reading it means reading the related key. An **`EntityDescriptor`**, a Kotlin DSL, tells the policy what it cannot infer: each field and its kind, the write-only fields, the criteria field → entity field mapping, the fields each ordering sorts by, the related entities' policies, and the default shape of a read.

```kotlin
val USER: EntityDescriptor<User, UserCriteria> = EntityDescriptor("user", ::User, ::UserCriteria) {
    projection(UserCriteria::projection, UserCriteria::withProjection)
    anyOf(UserCriteria::anyOf, UserCriteria::withAnyOf)
    key(User::id, PV.i64)
    value(User::userName, PV.str)
    writeOnly(User::password, PV.str)
    value(User::name, PV.str)
    value(User::roles, PV.str)
    criterion("userId", User::id)
    criterion("loginKey", User::userName)   // filtering by the login's key is reading the login
    orderings { c -> /* NAME_A_TO_Z → name, LOGIN_A_TO_Z → userName */ }
}

val POLICY: DataPolicy<User, UserCriteria> = DataPolicy(USER) {
    grant(Role.ADMIN.name) {
        read(User::userName, User::name, User::roles)
        create(User::userName, User::password, User::name, User::roles)
        update(User::userName, User::password, User::name, User::roles)
        delete()
    }
    grant(Role.CUSTOMER.name, Role.MANAGER.name) {
        rows(OWN)
        read(User::userName, User::name, User::roles)
    }
    grant(Role.MANAGER.name) {
        read(User::name)
        mask(Mask.keepFirst(1), User::userName)
    }
}
```

The WDC Store's policies (`:persistence-rest`, package `security`):

| Role | Users | Products | Purchases and items |
|------|-------|----------|---------------------|
| ADMIN | Every user: login, name, roles; creates, updates, deletes | Reads and writes, image included | Every purchase and item: reads, creates, updates, deletes |
| CUSTOMER | Its own user | Reads | Its own: reads and creates — a purchase is a receipt; no price on items |
| MANAGER | Its own user in full; the others by name, login masked (`f*****`) | Reads and writes | Its own: reads |

No grant reads a password: it is declared `writeOnly`, written when a user is created or changed, and never read back.

A role carries no permissions of its own (`Role` is just `ADMIN`, `CUSTOMER`, `MANAGER`); the policies grant by role name.

### Rules

**Roles combine row by row.** The model is *allow-wins* — a user gets every grant of every role — but the fields of a returned row are those the grants **that reach that row** allow. Adding up the fields of every role and the rows of every role would hand a user who reads everyone's name in one role and their own document in another **everyone's document**; per row, the other users' rows are reached only by the first role. Per field of each row: read as it is by a reaching grant → as it is; else masked by a reaching grant → masked; else → absent. The MANAGER reads its own login in full (the `OWN` grant) and the others' masked.

Each `RowScope` is written twice, and both must agree: `restrict(group, requester)` as criteria, so the database returns only reachable rows; `covers(row, requester)` in memory, on each returned row and on each row written. What `covers` reads is declared as a projection (`RowScope.projection()`), possibly through relations, fetched for the check.

**Filtering and sorting count as reading.** `startingWith("1")`, `startingWith("12")`, … reads a value one character at a time without ever projecting it. Every field the criteria filters or sorts by must be **read as it is** by one grant, and only the rows of the grants that read all of them are returned. A MANAGER filtering users by login reaches only its own row.

**Writing.**

- Create: the new row and every row of its collections come **without their key** (400, with or without security): a key a client chose would be planted ahead of the sequence, failing later inserts, and whether it collides would tell which rows exist. One grant allows every field sent, and reaches the new row. The server **does not force the owner**: a CUSTOMER's purchase for someone else, or without a user, is a 403.
- Update: one grant reaches the **stored** row, allows every changed field, and **still reaches the row after the change** — a grant over one's own rows cannot hand a row to someone else. A caller with no update grant on the entity gets a 403 at once. When they have one but it does not reach the row, the answer is **404 if they cannot read the row either** (the same answer as a missing row: a 403 would tell the row exists) and **403 if they can**. In the WDC Store purchases and items are updated only by ADMIN, over every row, so a CUSTOMER or MANAGER update of them is always a 403 — their own purchase included. A row that does not exist answers the same 404 to a requester who does not update every row (told apart, the two answers would say which keys exist); to one who does, the update simply changes nothing.
- Delete: only the rows of grants that delete, filtered by fields those grants read; a caller with no delete grant gets a 403.
- A grant that masks a field cannot write it, so a masked value echoed back is a 403, never an overwrite.
- A relation is written by its key only.
- What the server decides is not writable: the price of an item a customer buys is the price of its product, read by the item repository right before each `INSERT` (`PurchaseItemRepositoryImpl`), on every path; a CUSTOMER that sends a price gets a 403 naming `price`. An update that touches an item's price or product gets the product's current price, in the repository (only ADMIN updates items through the API). The date of a purchase is the server's too: the purchase repository dates one that comes without it, the checkout sends none, and a CUSTOMER that sends one gets a 403 naming `buyDate`.
- A purchase is a receipt: a CUSTOMER creates items **only with the purchase they belong to** (`PurchaseItemDataPolicy.IN_A_NEW_PURCHASE`, which reaches no stored row). An item sent on its own, into its own stored purchase included, is a 403. A line has at least one unit (400). An item sent on its own with a purchase that names none (`"purchase": {}`) is refused by the policy, not left for the column to stop.

**Refusing, not trimming.** A forbidden request is a **403 naming the fields** (`{"error": "not allowed to read user fields [password]"}`). Quietly trimming would make a screen show blanks with nobody knowing why. The client is not sent the policy: a correct client never asks for what its roles do not allow, so a 403 is an unexpected error, and the field list serves whoever reads the log.

**No projection means "the default shape, trimmed".** A read without a projection gets the entity's default shape (`defaultShape` in the descriptor; every field but the collections and write-only ones when none is declared), trimmed to what the requester may read — never refused, since the client asked for nothing in particular. A purchase's default shape is its receipt (date, buyer's name, and the items with quantity, price, and the product's name and price); an item's is its quantity, price, and product. Without security, the repository's own default (`ownFieldsProjection()`).

**Hooks are transformations.** `RepositoryRpc.policy`, when set, is the only authorization of the routes: `rule`, `scope` and the `sanitize*` hooks are not consulted. `beforeInsert`/`beforeUpdate`/`beforeDelete` still run, after the policy's check, inside the write's transaction — the WDC Store keeps these: the password's verifier and the end of a user's sessions (`UserApiController`) and the image cache (`ProductApiController`).

### Relations

Each entity has **one set of rules wherever it appears**: a purchase's buyer goes through the user policy, its items through the item policy, an item's product through the product policy. Otherwise the same row would have two sets of rules, and the looser would win.

- **Reading.** The owner's grant decides whether the relation is read (its key). The fields asked inside go through the related entity's policy, row by row — `purchase.user.password` is a 403 even for an ADMIN. The rows of a collection are restricted by the related policy too, also when they are asked by key only (`"items": []`).
- **Writing.** A relation is written by its key only. The rows of a collection sent with a new owner — the items of a new purchase — are created through the related policy **as children of that owner** (the descriptor names the back-reference: `collection(Purchase::items, inverse = PurchaseItem::purchase)`), so a grant over "items of a new purchase" reaches the items of the purchase being created. An item inserted on its own comes with its purchase by key: only an ADMIN creates one.

### Alternative groups in the criteria, server side only

Restricting rows by several scopes needs a disjunction **across fields**; the fields of a criteria join with `AND`, and `or()` only joins the requests of one field. So a `Criteria` may have **alternative groups** (`anyOf`, in `framework-domain`): the criteria matches when its fields match and at least one group matches. The policy adds one group per distinct row scope, each carrying the groups the criteria already had:

```
criteria: fields AND (a1 OR a2)
policy:   fields AND ( (own AND (a1 OR a2)) OR (other AND (a1 OR a2)) )
```

The repository translates them with `CriterionTranslator.anyOf` (`framework-jooq`). **The groups do not travel**: the codecs refuse them on both sides of the wire (`CriterionCodec.refuseAnyOf` when writing; an `anyOf` key reaching the server is a 400). A client free to send any tree of `OR`s over any columns sends, sooner or later, the query no index supports — the same reason the orderings are named, not free. A client's search over several columns is a criteria field of its own, translated by the repository with `CriterionTranslator.translateAny`.

### How a request flows

```mermaid
sequenceDiagram
    participant C as Client
    participant RPC as RepositoryRpc
    participant A as DataAccess
    participant R as Repository
    C->>RPC: POST /api/repo/purchase/fetch {criteria, projection}
    RPC->>A: call.accessTo(policy) (by the roles, nobody behind the call is refused)
    RPC->>A: prepareRead(criteria)
    Note over A: projected fields seen by some grant?<br/>filtered fields read by one grant?<br/>row groups added to anyOf (also inside collections)<br/>row-check fields added to the projection
    A-->>RPC: ReadPlan (or 403)
    RPC->>R: fetch(criteria)
    R-->>RPC: rows
    RPC->>A: plan.applyAll(rows)
    Note over A: per row and per related row:<br/>as it is, masked or cleared
    RPC-->>C: items
```

`RepositoryRpc` calls one `DataAccess` method per operation — `prepareRead`, `restrictCount`, `checkCreate`, `checkUpdate` (with a loader for the stored row), `restrictDelete`, and `readBack` for the entity an insert answers with. A handler of one's own uses the same methods: `PUT /api/repo/product/{id}/image` calls `ProductDataPolicy.POLICY.accessFor(principal).checkUpdate(…)` as an update of the `image` field.

### Where the pieces live

| Piece | Module | Why there |
|-------|--------|-----------|
| `DataPolicy`, `DataGrant`, `DataAccess`, `RowScope`, `Mask`, `EntityDescriptor` | `framework-rest` (`policy`) | They apply at the REST boundary, next to `RestPrincipal` and `RepositoryRpc` |
| `Criteria.anyOf`, `CriterionCodec.refuseAnyOf` | `framework-domain` (`criteria`) | Every criteria may have them on the server; the wire refuses them |
| `CriterionTranslator.anyOf`, `translateAny` | `framework-jooq` | The single translation to SQL |
| `UserDataPolicy`, `ProductDataPolicy`, `PurchaseDataPolicy`, `PurchaseItemDataPolicy` | `:persistence-rest` (`security`) | The WDC Store's rules, applied only at its REST API |
| Price of a new item | `:store-persistence` (`PurchaseItemRepositoryImpl`) | The server decides it, in every view |
| `Role`, `SecurityContext` | `:store-domain` (`security`) | Role names only; no permissions |

### What the policies refuse (tested)

`SecuredRestUserRepositoryTest`, `SecuredRestPurchaseRepositoryTest`, `SecuredRestProductRepositoryTest`, `PolicyBoundariesTest` and `RestUserRepositoryTest` (in `:store-tests`) run against the REST API, and `DataPolicyTest` covers the framework. The same module sends the API, the sign-in and the remote view channel what no client of this project writes (`hostile/`: bodies, ids, headers and tokens of any shape — never a 5xx, and a forged token never reads anything):

| Request | Answer |
|---------|--------|
| A customer reads, counts or fetches by id another user, purchase or item | Not found / not counted |
| Any role projects a password, directly or through `purchase.user` — with security on or off | 403 naming `password` |
| A customer updates or deletes a purchase or an item, its own included, or moves its item to someone else's purchase | 403 |
| A customer writes products or uploads a product image; a manager writes purchases | 403 |
| A manager reads other users | Name, and the login masked |
| A customer creates a purchase for someone else, or without a user | 403 |
| A customer sends the price of an item | 403 naming `price`; the price comes from the product |
| A customer sends the date of a purchase | 403 naming `buyDate`; the server dates it |
| A customer adds an item to a stored purchase, its own included | 403 |
| A new row, or a row of its collections, comes with its key — with security on or off | 400 |
| A line of no units, or fewer | 400 |
| A criteria with an `anyOf` key | 400 |

---

## Authorization of the actions

The presenters reach the data only through the server's actions (`StoreApi`, in `:store-api`), wherever they run: over HTTP from a device (each at its own route under `/api`, `HttpActionRunner`), in process in the remote view (`RemoteRootPresenter.actions`, a `LocalActionRunner`). Both take the same path, `StoreApiImpls.invoker` (`:store-api-impl`), and there is no policy there: each implementation is server code, and chooses every query and every projection. An action that is not public is refused without a caller (`api.SESSION_EXPIRED`, 401 over HTTP); each answers structures of its own (`ProductItem`, `Receipt`, …), never an entity, so no client asks for a field the screen does not show. An exception the implementation does not map leaves as `api.INTERNAL`, with its detail only in the server's log. Two duties come with that, and a third where the presenters run on the server:

1. **The user is the caller, never a request field.** Over HTTP it is the user the token names; in a remote view too: its `LocalActionRunner` resolves the user from the access token of the app's session. No action takes a user id.
2. **Ids that come from the client are untrusted.** A route parameter, or an id in a request, is chosen by the user. Every implementation that takes one must restrict it to the caller: `ReceiptQuery` (`GET /api/purchases/{purchaseId}/receipt`) looks up a purchase by id **and** by the caller's user id, so another user's receipt is `purchase.NOT_FOUND`, the same as one that does not exist; `PurchaseCreate` (`POST /api/purchases`) records the purchase for the caller and the repository prices each item from its product.
3. **The scope crosses the wire** (remote view). Whatever the presenter puts in its scope reaches the browser. It must not carry a field the screen does not show; a field that must never be sent is declared `field(initial, sent = false)` (the password the user types in `LoginScope`).

The remote channel itself — the HMAC-SHA256-signed session id, the per-connection ECDH handshake that sets up an AES-256-GCM key for sensitive values, the HMAC-signed navigation — is described in [React architecture — Security](architecture-react.md#security).

Access to the restricted screens goes through a guard place, as in the Java version: every restricted screen is below `restricted` (`RestrictedKeys`), whose `RestrictedPresenter` — no scope, no view — redirects to the open area (`OpenKeys`, and from there to the login) when there is no signed-in subject. Its counterpart, `OpenPresenter`, sends a signed-in user back to the restricted area.

---

## Navigation signing

In the Compose web view, every navigation in the address is signed with HMAC-SHA256 (Base62, the `sign` parameter), with the per-user `intentSignKey` returned at login (`IntentSecretStore`, table `EN_USER_INTENT_SECRET`) or, for public screens, a fixed anonymous key. The client signs and verifies by itself, with no call to the server. It guards against hand-edited addresses in the UI; **it does not replace the server's authorization** — the data policies are what protect the data. Details: [compose.web README](../fontes/br.com.wdc.kt.store/br.com.wdc.kt.store.view.compose/compose.web/README.md#navigation-security--hmac-signing-of-intents).

---

## Remote transactions

A REST client can make several calls atomic (`/api/tx/begin`, `commit`, `rollback`, `status`, with the `X-Tx-Id` header). A transaction belongs to whoever opened it — `user:<id>/client:<X-Client-Id>` when authenticated, the `X-Client-Id` alone without security — and no one else may use it (403); an unknown or expired one answers 410. Each open one holds a database connection, so they cannot be used to starve the rest of the API: a user has **one at a time**, whatever `X-Client-Id` it sends (another begin waits its turn a few seconds, then gets 429), a transaction lives 30 seconds at most and 5 without a call, and all of them together leave a reserve of the pool's connections free ([ADR 0025](adr/0025-one-remote-transaction-per-user-at-a-time.md)). The policies check each call inside the transaction like any other: a row created earlier in it is seen by the row checks. Details: [Persistence architecture — Remote transaction](architecture-persistence.md#remote-transaction).

---

## Known limitations and hardening

The reference implementation favors clarity over a hardened deployment. Before production, weigh these — and, for more than one backend instance, what each keeps in its own memory ([running-several-instances.md](running-several-instances.md)):

| Area | As implemented | Consequence | Hardening |
|------|----------------|-------------|-----------|
| JWT secret | One value in the configuration, from which every other key is derived; refused at start when shorter than 32 bytes or equal to the example's text (`JwtSecretRule`) | The rule measures length, not randomness: 32 repeated letters pass | Generate it (`openssl rand -hex 32`); keep it out of the repository and of the image |
| Password storage | SCRAM-SHA-256 verifier: salted PBKDF2-HMAC-SHA256, 4096 iterations, derived in each client's own code | A leak of the user table lets no one sign in; guessing a password costs a PBKDF2 run per guess — 4096 iterations is the standard minimum, cheap next to a memory-hard hash | Raise the iteration count of new verifiers (each keeps its own); a memory-hard hash (Argon2) or OPAQUE, if the clients can afford it |
| Login attempts | Per **user** (`LoginThrottle`, every way in: five free failures, then a wait from 30 s doubling up to 15 min; in the database, shared by every instance) and, over REST, on the session's actions, per client **address** and minute (`AddressRateLimit`, `security.auth.requestsPerMinute`, default 60; in memory, per instance); both 429 with `Retry-After`; the address is the connection's | Guessing one account is slow from any number of addresses and instances; someone who knows a login can make its owner wait, never lock them out; behind a proxy every client shares the proxy's address, and with N instances the per-address limit is N times the configured one | Limit per address at the proxy ([running-several-instances.md](running-several-instances.md)); the client address from a trusted proxy header |
| Session in web apps | The browser's `sessionStorage` holds the persistent token; the access and refresh tokens and the intent signing key are in the app's memory | A script injected into the page (XSS) can read the persistent token and open sessions with it, for up to 30 days or until the user signs out or the user's password, login or roles change | A strict Content Security Policy; the persistent token in an `HttpOnly` cookie, out of the script's reach |
| Session storage | `EN_USER_SESSION` keeps each session's RSA private key **encrypted** (AES-256-GCM with a key derived from the JWT secret; sessions stored in the clear before 0.5.0 are not restored) | A leak of the table alone does not expose the keys; a leak of the table **and** the JWT secret does. `EN_PERSISTENT_LOGIN` holds only the SHA-256 of each persistent token: a leak of it opens nothing | Keep the keys only in memory, or in a key store |
| Expiry of refresh tokens and nonces | A refresh token is refused (and its session removed) past `security.refresh.token.ttl.days` after the access token it came with; the backend evicts expired sessions and unanswered nonces every minute (`AuthenticationServiceImpl.startCleanup`) | The window slides with each refresh: an active user stays signed in, an idle one signs in again after the TTL | An absolute maximum session age, if the deployment needs one |
| Roles | Read at sign-in and at each renewal, and carried by the session; a change of the user's roles, login or password through the API, or the user's deletion, ends the user's sessions on every instance | A change made straight in the database, outside the API, reaches a session only at its next renewal (within 30 minutes), a remote view's too (it is signed out at once only when the user's sessions are ended through the API), and stops a persistent token at once. On H2 without the mesh, a remote view on another instance is not told | Change users through the API, or end their sessions by hand; with several instances, use the mesh or PostgreSQL |
| Product descriptions | HTML, stored with only the basic markup (jsoup's `Safelist.basic()`: paragraphs, lists, emphasis, links); scripts, event handlers, images and `javascript:` links are dropped when written | The views show the description as text; a client that draws it as markup draws nothing that runs | — |
| Metrics | `/metrics` on the public port, only with `management.token` set, behind `Authorization: Bearer`; the health checks are open and tell only whether the process and the database answer and, with `cluster.peers`, how many mesh connections are up | Without TLS, the token can be read on the way | Serve the backend behind TLS; or keep `/metrics` from the outside at the proxy |
| Navigation signing | Signed and verified on the client; the anonymous key is fixed and known | Protects the UI from stale or edited addresses, not the data | Nothing to add: the action implementations and the data policies protect the data |
| Data policies | Apply only at the repository API (`/api/repo`), not to the actions | Each action's implementation must restrict client-provided ids to the caller itself | Review each implementation that takes an id from the client |

---

## Decisions

| Topic | Decision |
|-------|----------|
| Where authorization lives | In the action implementations, for the caller, for every view's presentation; at the repository API, by data policies. Never in the repositories (no `SecuredXxxRepository`) |
| Roles | ADMIN, CUSTOMER, MANAGER; a role carries no permissions — the policies grant by role name |
| Policy declaration | Kotlin DSL over property references (`EntityDescriptor`, `DataPolicy`) |
| Several roles | Allow-wins, resolved row by row |
| Forbidden request | 403 naming the fields; the client is not sent the policy |
| Update outside the reach | No update grant: 403. A grant that does not reach the row: 404 when the row cannot be read either, 403 when it can |
| Filter and ordering | Only fields read as they are |
| Writing | Fields per grant for create and update; the row scope on create, on update (before and after) and on delete; masked values never written; relations by key; the owner is not forced |
| No projection | The entity's default shape, trimmed to what the requester may read |
| Password | Write-only, with or without security; stored as a SCRAM-SHA-256 verifier; sent encrypted with the session key when written |
| Purchases | A receipt: customers read and create their own; only an ADMIN changes or deletes them or their items |
| Price of an item | Decided by the server, from the product, by the item repository: on every insert, and on an update that touches the price or the product |
| Disjunction of row scopes | Alternative groups (`anyOf`), server side only; a client's search over columns is a field of its own (`translateAny`) |
