# Security Architecture

How WDC Store protects its data and its sessions, and why it is built this way: the trust boundaries of each kind of view, authentication, the authorization of the server's actions, and the limitations an adopter has to weigh. It is written for whoever evaluates or extends the design; the persistence side is in [Persistence architecture — Security](architecture-persistence.md#security).

## Contents

- [Scope and threat model](#scope-and-threat-model)
- [Trust boundaries per view](#trust-boundaries-per-view)
- [Security is always on](#security-is-always-on)
- [Authentication](#authentication)
- [Authorization of the actions](#authorization-of-the-actions)
- [Navigation signing](#navigation-signing)
- [Known limitations and hardening](#known-limitations-and-hardening)
- [Decisions](#decisions)

---

## Scope and threat model

**What is protected:** the users' credentials and personal data, each customer's purchases, the catalog (only `ADMIN` and `MANAGER` may change a product's price, and no action changes anything else in it), and the integrity of what is recorded — a customer must not set the price it pays, nor record a purchase in someone else's name.

| Actor | Can do | Must not be able to |
|-------|--------|---------------------|
| Anonymous client | Reach the sign-in, the product images, `/openapi.json` and the static pages | Run any other action, read or write any data |
| Signed-in user with a **modified client** | Call any action, with any parameters | Read other users' data, choose prices, run an action for roles it does not hold (a customer changing a product's price), record a purchase in someone else's name, read a password back |
| Network observer | See the traffic | Read credentials — assumes TLS in production (the login exchange can't be replayed, but a captured one lets an observer guess the password offline at a PBKDF2 run per guess) |

Every client is assumed to be modifiable. The Compose and native views run the presenters **on the user's device** and reach the data through the server's actions over HTTP (each at its own route under `/api`: `/api/products…`, `/api/purchases…`), so their code is no more trustworthy than a hand-written HTTP call. What such a call reaches is the same set of actions: the repositories are not served over HTTP ([ADR 0047](adr/0047-the-repositories-are-not-served-over-http.md)).

The roles (`ADMIN`, `CUSTOMER`, `MANAGER`) are carried by the session. Every signed-in user may do the same, each with their own data, except what an action reserves to some roles: today only the change of a product's price (`ProductPriceUpdate`), for `ADMIN` and `MANAGER` ([ADR 0048](adr/0048-an-action-for-some-roles-declares-and-checks-them.md)). In the demo data, `admin` may change prices; `fulano` and `beotrano`, customers, may not.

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
        HOST["Remote view host<br/><small>presenters on the server</small>"]
        REPO["Repositories"]
    end
    CV -->|"HTTP + JWT: /api/products…, /api/purchases…"| ACT
    NV -->|"HTTP + JWT: /api/products…, /api/purchases…"| ACT
    HC -->|"HTTP + JWT"| ACT
    RR -->|"WebSocket: events"| HOST
    HOST -->|"in process"| ACT
    ACT --> REPO
```

| View | Where the presenters run | What crosses the boundary | Who authorizes |
|------|--------------------------|---------------------------|----------------|
| **Compose** (web, desktop, Android, iOS) and **native** (web, Android, iOS) | On the device | Action calls: each action's own request, never a criteria, a projection or an entity | The action's **implementation**, for the user the token names |
| **Remote React** | On the server | Events with their form data; scopes back | The same **implementations**, run in process for the session's user; the **presenter** decides what goes into its scope |
| **External HTTP clients** | — | Action calls | The action implementations |

Hence one authorization mechanism: the **action implementations**, the only way any client reaches the data, each acting for its caller ([ADR 0043](adr/0043-the-presentation-calls-actions-the-repositories-stay-in-the-server.md), [ADR 0044](adr/0044-the-store-calls-actions.md), [ADR 0045](adr/0045-an-action-is-a-rest-route-declared-in-a-contract-module.md), [ADR 0047](adr/0047-the-repositories-are-not-served-over-http.md)). **The repositories check nothing**: their caller is server code — an action's implementation, which the user cannot tamper with — and a client never composes a query.

---

## Security is always on

The backend's key is `security.jwt.secret` in `config/application.toml` of its working directory. With it, `StoreRepositoryBootstrap.initializeSecurity` registers the `AuthenticationService`, and `StoreApiRoutes.create()` builds the API with a bearer authenticator (`Authorization: Bearer`, resolved into a `StorePrincipal`). The actions' routes are public to the API's pipeline, which still reads the token when one is sent: the route itself refuses an action that is not public without a caller (401, `api.SESSION_EXPIRED`). Of the Store's actions the public ones are the session's, which give the token or take it in their body (`/api/auth/challenge`, `login`, `resume`, `refresh` and `logout`; below). The product image (`GET /image/product/{productId}.png`) and `GET /openapi.json` are open.

**The secret has to be one.** The backend refuses to start with a `security.jwt.secret` shorter than 32 bytes (of its UTF-8 text), or equal to the text the example configuration shows (`JwtSecretRule`, checked by `BusinessContext` before anything else starts): the secret signs the access tokens with HMAC-SHA256, and the keys that make an unknown user's salt, sign the remote view's session ids and let the instances of a cluster recognise each other are derived from it — a short one can be guessed off line from a single token. The start-up error names the key and the rule, never the value. `openssl rand -hex 32` gives one.

Without the secret the backend **refuses to start**, unless `security.insecure = true` says it is a local run. Then it makes a random key at startup (`JwtSecretRule.generate`, in `BusinessContext.requireSecurityOrInsecure`) and logs a warning, and the landing page says so: sign-in, tokens and actions work as with a secret, but a restart signs everyone out (the tokens and stored sessions were the old key's), and `cluster.peers` is refused, since no other instance can share the key. There is no mode with an open API.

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
5. Authorization: Bearer <accessToken>     on every action that is not public
```

**What the server stores** (`EN_USER.PASSWORD`) is a verifier, in PostgreSQL's encoding: `SCRAM-SHA-256$<iterations>:<salt>$<StoredKey>:<ServerKey>` (`ScramVerifier`). The salt is random per user (`PasswordVerifiers`), and the iteration count (4096, RFC 7677's minimum and PostgreSQL's default) is kept per verifier, so it can be raised later. From the verifier, `AuthenticationServiceImpl` checks a proof — `SHA-256(proof XOR HMAC(StoredKey, AuthMessage))` must be the StoredKey, compared in constant time — but cannot produce one: a leak of the user table does not let anyone sign in, and guessing a password from it costs a PBKDF2 run per guess. The client answers a challenge only when its iteration count is between 4096 and 1,000,000 and its salt has at least 16 bytes (`Scram.respond`): the proof goes out before the server has proved anything, and whoever answers in the server's place must not get one made with a single iteration, nor keep the device busy.

**The password digest.** The password goes into PBKDF2 as its MD5 digest in base 36 (`PasswordUtil.hashPassword`), the form the application stored before SCRAM. That is what let migration 0009 turn every stored digest into a verifier without knowing the passwords, so no user had to change theirs. The digest neither adds nor removes security: the salted PBKDF2 is what protects the password.

**Both sides prove something.** The client proves it knows the password; the server's signature proves it holds the verifier. A client that does not get the signature it expects ends at once the session it was given (`StoreSession.signIn`): it is not talking to the real server.

**What a refusal does not tell.** An unknown user gets a challenge with a made-up salt — derived from the JWT secret, the same for the same name — and the default iteration count, and the server checks the proof against a decoy verifier: the answers and the work are the same as for a wrong password. The nonce is bound to the user it was made for, consumed on use and expires in 60 seconds, so a captured proof cannot be replayed, nor used for another account. Nonces are kept in the database (`EN_AUTH_NONCE`), and using one up is a single `DELETE` that only removes it if it is the user's and has not expired: the challenge and the login may reach different backend instances, and a nonce still works once. The made-up salt is derived from the name exactly as the user is looked up by — its key (below): written another way (a space, another case), a name gets the same salt, the user's own or the made-up one, whether or not it exists, so two spellings tell nothing either.

**A login is one user's, however it is typed.** Beside the login as written (`EN_USER.USERNAME`, what the screens show and what a session carries), each user has its **key** (`EN_USER.USERNAME_KEY`): the login without the white space around it, in lower case (`LoginKey.of`, the only place that says so). The database keeps the key unique (`UQ_USER_USERNAME_KEY`), so `ADMIN` or `" admin"` cannot be registered beside `admin` — the repository's insert or update is refused as a value that is already taken. The sign-in looks the user up by the key of the name that was typed (`AuthenticationServiceImpl.findUser`, through `UserRepositoryImpl.findByLogin`): `"Admin "` signs in as `admin`. The nonce is bound to the key, the failed sign-ins are counted under it, and the made-up salt of an unknown name comes from it — one rule for all four. The key is written by the repository with every login it writes (and by the demo data and the migration), never by the database: H2 and PostgreSQL do not lower-case every text alike, and the same two logins must be the same one wherever the data lives. `AuthMessage` still carries the name as the client typed it, on both sides. A filter by `userName` through the repository contract is not a sign-in: it stays exact and case-sensitive (`ilike` leaves case aside). The contract also has the criterion `loginKey` (`UserCriteria.withLogin`), which compares the key. A login, or its key, longer than 100 characters is refused where it would be written: that much of it is kept by a session and a challenge.

**Failed sign-ins slow down, per user.** `LoginThrottle`, inside `AuthenticationServiceImpl`: five failures in a row are free; then each attempt on that account waits 30 seconds, doubling with each failure up to 15 minutes, and a success clears the count. It applies whichever way the login comes — over REST, or from a remote view whose presenters run the session's actions in the server's own process. A wait, not a lock: nobody can lock an account out for good by failing on purpose. The count is kept in the database (`EN_LOGIN_FAILURE`: the count and the last attempt; an attempt reads the row and changes it only if it is still as read, reading again otherwise), so attempts spread over several backend instances count as one. Failures older than an hour are forgotten (`LoginThrottle.forgetAfter`), and the authentication service's cleanup, every minute, deletes them. The refusal is `TooManyRequestsException`: 429 with `Retry-After` at the API, and the login screen says how long to wait. Over REST, the challenge, the sign-in, the resume and the renewal are also limited per client address and minute (`AddressRateLimit`, in `:store-api-impl`); a call inside the server has no address, and only the per-user wait holds it. An attempt is counted **before** it is judged, in one step with the check of the wait (`LoginThrottle.attempt`): attempts sent together are held to the same count as attempts sent one after the other, and a success clears the count.

**Who runs the exchange.** `StoreSession` (`:store-presentation`), the API session every app holds, wherever the presenters run: in a client app its actions go over HTTP to `/api/auth`; in the remote view, in the server's process, through the same implementations (`SessionApiImpls`, over `AuthenticationServiceImpl`). The session it opens is the app's from then on, the remote view's included: one row in `EN_USER_SESSION` like any client's, and every action that is not public carries its access token — over HTTP as `Authorization: Bearer`, in the remote view to the `LocalActionRunner`, which resolves the user from it, so an expired or ended session is refused there the same way. The sign-in's answer carries who the user is (`SessionUser`: id, name and roles), so the presentation reads no repository to show it. The tests that talk to the API directly sign in through the same actions (`TestSession`, `RestTestEnvironment.actionsAs`, in `:store-tests`).

**A remote view follows its user.** A remote view's session is ended with the user's other sessions when they are ended (a change of the password, roles or login, or the user's deletion, by whatever writes through the user repository); the page finds out at once, without waiting for its next action:

- The authentication service tells whoever listens whose sessions ended (`AuthenticationServiceImpl.onUserSessionsEnded`) — **once the change is committed**, so a change that is rolled back signs no one out and a sign-in made before the commit, with what the user still was, is reached too. It tells the listeners of its own instance, and the other instances through the notices between them (`SessionEvents.userSessionsEnded`: the mesh's `user-sessions-ended`, or PostgreSQL's `NOTIFY` on `wdc_store_user_sessions_ended`), whose authentication services tell theirs.
- The remote host listens (`RemoteUserSessions`, which the backend points at the authentication service) and asks **every** remote application of its registry to sign that user out (`RemoteRootPresenter.signOutUser`). Each one answers as an action of its own, after the one in progress (`RootPresenter.launchNavigation`) — an application in the middle of a sign-in answers as whoever it then is. If its user is that one, it asks the server whether its session still stands (`SessionQuery`, `GET /api/session`, through `signOutIfChanged`): a session the server ended takes the user to the login with the notice that the session expired, what a client app does when the server refuses its session. A page signed in after the change has a session of its own and stays signed in, so a notice that arrives late, or twice, signs out no one who signed in after the change ([ADR 0037](adr/0037-a-notice-signs-out-only-who-changed.md), [ADR 0046](adr/0046-the-sign-in-is-an-action-and-every-app-holds-an-api-session.md)). A server that cannot answer leaves the user signed in: the next action tells.
- The browser gets the login at the registry's next flush (every 50 ms); a page whose socket is down gets it when it reconnects within the session's life (3 minutes; later it gets a new session, at the login).
- **When notices between instances may have been missed** (the mesh's connection or the PostgreSQL listener's came back), nobody knows whose sessions ended meanwhile. The instance has already dropped every session it held in memory (below), and each remote application then asks after its session the same way (`RemoteRootPresenter.signOutUserIfChanged`), which now reads the database: it is signed out if its session no longer stands. The check costs one query per signed-in remote view each time it runs.

On a local run without `security.jwt.secret` (`security.insecure = true`) all of this works the same; only the key is the process's own.

### Sessions and tokens

| Token | Form | Lifetime | Where it lives |
|-------|------|----------|----------------|
| Access token | JWT, HS256 signed with `security.jwt.secret`; claims `sid` (session id), `sub` (user id), `usr` (login), `iat`, `exp` | 30 minutes | The app's memory (`StoreSession`) |
| Refresh token | Random UUID, one per session | **Rotated** on each refresh: a new session id and refresh token. Spent once: the old session's row is deleted on the condition that it still has that token, so of two refreshes with the same token, even on two instances, only one gets a new session | Server; the app's memory |
| Persistent token | Random (32 bytes, Base64url), not a JWT, so it opens no action but `SessionResume`; the server keeps only its SHA-256, in `EN_PERSISTENT_LOGIN` (`PersistentLoginStore`), with the user it is for and a stamp of the user's login, roles and password verifier, which never leaves the server: a copy of the table opens nothing. Given only by a sign-in with the password | 30 days; a sign-out removes its row (`SignOut` takes it in its body), a change of the user's login, roles or password, or the user's deletion, removes all of the user's (`endSessionsOf`), and `SessionResume` still compares the stamp with the user as now, for one given while such a change was being committed | The app's session storage (`RootPresenter.AUTH_TOKEN_KEY`; see below) |

**Where an app keeps its session.** Only the persistent token survives a restart of the app: the access and refresh tokens and the intent signing key live in memory, as long as the app (`StoreSession`). The first navigation opens a new session with the persistent token (`SessionResume`, `POST /api/auth/resume`; `RootPresenter.resumeSession`, once per run); the web clients call it before their first navigation, because the address they open may be signed with the user's key. A token the server no longer takes is forgotten; a server that cannot be reached keeps it for the next run. The token is kept in the app's `SessionStorage`, which is protected on each platform: on **iOS**, the Keychain (`IosPersistentSessionStorage`: generic-password items readable only on this device after its first unlock, left out of backups); on **Android**, `SharedPreferences` with every value AES-256-GCM-encrypted under a key that lives in the Android Keystore and never leaves it (`AndroidPersistentSessionStorage`; a value that does not decrypt reads as absent). The **web** apps use the browser's `sessionStorage`, which a script running in the page can read — see the limitations. The desktop app keeps it only in memory.

**How an app follows its session** (`StoreSession`, in the presentation; `StoreActionCalls.call`). When the server refuses an action for its access token (`api.SESSION_EXPIRED`, 401), the presentation renews the session (`SessionRenew`, `POST /api/auth/refresh`, a public action that takes the refresh token in its body) and runs the action **once** more. One renewal at a time: calls refused together are served by the first one, since the refresh token is rotated and a second renewal with the same one would be refused. When the server refuses the renewal (the refresh token expired or was revoked, or the server no longer knows the session), the app forgets the session and the user and goes to the login, saying the session expired (`RootPresenter.sessionLost`). The saved cart stays, so the same user finds it after signing in. A server that cannot be reached is not a lost session: the call fails, and the session is kept. Signing out (`SignOut`, `POST /api/auth/logout`) revokes the session on the server by its refresh token, and the persistent sign-in by its token, a public action that works even after the access token expired. Then the app clears its session storage. The HTTP transport does not renew by itself: an action refused for the session comes back as such, the same inside the server and out of it.

Each login creates a **session** (`AccessContext`): user id, login, the user's **role names**, the refresh token and the intent signing secret. **A session decides with what the user is now**: a renewal reads the user's roles and login again (a user who no longer exists renews nothing, and the session ends), and a change of the user's roles, login or **password**, or the user's deletion, ends every session of the user on every instance (`AuthenticationService.endSessionsOf`, called by the user repository, `UserRepositoryImpl.update` and `delete`, so whatever writes the user gets it; a new password shuts out whoever signed in with the old one; a user's sessions, persistent sign-ins and intent signing secret are deleted with the user). No action writes a user today. A session read from the database is held in memory only if no session was let go of meanwhile, so a read under way never puts back one that ended. Sessions are kept in memory (`AccessContextCache`) and persisted in the `EN_USER_SESSION` table (`SessionStore`), so a server restart does not sign anyone out. A token is accepted only while **its own session** (the `sid` claim) is alive and unexpired; logout removes the session of its refresh token, and that session's access token stops working at once; it also removes the persistent sign-in of the token it is given. With several backend instances, the instance that ends or renews a session tells the others, and they drop it from memory within a moment (and the instance that ends a user's sessions also tells them whose, for the remote views signed in as that user — above): through the instances' own mesh when `cluster.peers` names them (`ClusterMesh`, whose two ends prove a key derived from the JWT secret), otherwise on **PostgreSQL** through the database (`PostgresSessionEvents`: `NOTIFY` on the channel `wdc_store_session_ended`, each instance `LISTEN`s on a connection of its own). Since some notices may have been missed, an instance drops every session it holds when its listening connection to PostgreSQL comes back, and, with the mesh, each time another instance connects to it (at that one's start, or after a drop). On H2 without the mesh nothing is sent ([running-several-instances.md](running-several-instances.md)). An access token past its 30 minutes answers for nothing, but does not end the session: the refresh token stays good for its own window. A session is made only with what the user is: once stored, the user's login and roles are read again (`AccessContextCache.createSession`), and then the verifier the proof was checked against (`AuthenticationServiceImpl.login`), and a session made across a change of login or roles is ended as it is made (the sign-in is refused as wrong credentials are, the renewal ends the session; the user signs in again); a sign-in made across a change of the password is ended the same way, and a renewal across one is ended by the change itself (its old token is gone, or the pass after the commit finds the new session); the change ends the user's sessions as it is written, inside its transaction, and again, by the user, once it commits. A renewal stores the new session before it spends the old refresh token, so one that fails on the way leaves the old session to be renewed again. A sign-out lets go of the session in memory before and after its row is deleted, so a call that read it in between does not put it back.

On the server, the authenticated caller is a `StorePrincipal` over the session's `SecurityContext`, from which the caller of the actions is made: `StoreCaller(userId, roles)`, the user's id and role names (`StoreCaller.of`). The role names are the ones the session holds, so checking one needs no query: read when the user signs in and again at every renewal, and a change of them ends the user's sessions (above). Sessions stored before the role names (with `entity:operation` permissions) are not restored — their clients sign in again.

---

## Authorization of the actions

The presenters reach the data only through the server's actions (`StoreApi`, in `:store-api`), wherever they run: over HTTP from a device (each at its own route under `/api`, `HttpActionRunner`), in process in the remote view (`RemoteRootPresenter.actions`, a `LocalActionRunner`). Both take the same path, `StoreApiImpls.invoker` (`:store-api-impl`), and each implementation is server code, which chooses every query and every projection. An action that is not public is refused without a caller (`api.SESSION_EXPIRED`, 401 over HTTP); one for some roles is refused to a caller holding none of them (`api.FORBIDDEN`, 403); each answers structures of its own (`ProductItem`, `Receipt`, …), never an entity, so no client asks for a field the screen does not show. An exception the implementation does not map leaves as `api.INTERNAL`, with its detail only in the server's log. Three duties come with that, and a fourth where the presenters run on the server:

1. **The user is the caller, never a request field.** Over HTTP it is the user the token names; in a remote view too: its `LocalActionRunner` resolves the user, and the user's roles, from the access token of the app's session (`StoreCaller.of`). No action takes a user id, nor a role.
2. **Ids that come from the client are untrusted.** A route parameter, or an id in a request, is chosen by the user. Every implementation that takes one must restrict it to the caller: `ReceiptQuery` (`GET /api/purchases/{purchaseId}/receipt`) looks up a purchase by id **and** by the caller's user id, so another user's receipt is `purchase.NOT_FOUND`, the same as one that does not exist; `PurchaseCreate` (`POST /api/purchases`) records the purchase for the caller and the repository prices each item from its product.
3. **An action for some roles declares them and checks them first.** The contract names them (`ProductPriceUpdate.ROLES = setOf("ADMIN", "MANAGER")`, holding any is enough) and lists `api.FORBIDDEN` among its errors; the implementation's first line is `requireRole(ProductPriceUpdate.ROLES)` (`framework-api-server`), before any lookup or validation of its own, so a caller who may not run it learns nothing about the data: to a customer, a product that does not exist, or a well-formed price out of range, is 403, not 404 or 400 (a request the route cannot read is 400 `api.INVALID_INPUT` for anyone). The screen offers the change only to whoever holds a role (`ProductScope.priceEditable`, from `Subject.holdsAny`, over the roles the session gave the client at the sign-in and at each renewal), but that decides nothing: a modified client, or a remote client sending the event anyway, is refused by the server, and the screen then shows the refusal, stops offering the change and forgets the roles the server refused ([ADR 0048](adr/0048-an-action-for-some-roles-declares-and-checks-them.md)).
4. **The scope crosses the wire** (remote view). Whatever the presenter puts in its scope reaches the browser. It must not carry a field the screen does not show; a field that must never be sent is declared `field(initial, sent = false)` (the password the user types in `LoginScope`).

The remote channel itself — the HMAC-SHA256-signed session id, the per-connection ECDH handshake that sets up an AES-256-GCM key for sensitive values, the HMAC-signed navigation — is described in [React architecture — Security](architecture-react.md#security).

Access to the restricted screens goes through a guard place, as in the Java version: every restricted screen is below `restricted` (`RestrictedKeys`), whose `RestrictedPresenter` — no scope, no view — redirects to the open area (`OpenKeys`, and from there to the login) when there is no signed-in subject. Its counterpart, `OpenPresenter`, sends a signed-in user back to the restricted area.

---

## Navigation signing

In the Compose web view, every navigation in the address is signed with HMAC-SHA256 (Base62, the `sign` parameter), with the per-user `intentSignKey` returned at login (`IntentSecretStore`, table `EN_USER_INTENT_SECRET`) or, for public screens, a fixed anonymous key. The client signs and verifies by itself, with no call to the server. It guards against hand-edited addresses in the UI; **it does not replace the server's authorization** — the action implementations are what protect the data. Details: [compose.web README](../fontes/br.com.wdc.kt.store/br.com.wdc.kt.store.view.compose/compose.web/README.md#navigation-security--hmac-signing-of-intents).

---

## Known limitations and hardening

The reference implementation favors clarity over a hardened deployment. Before production, weigh these — and, for more than one backend instance, what each keeps in its own memory ([running-several-instances.md](running-several-instances.md)):

| Area | As implemented | Consequence | Hardening |
|------|----------------|-------------|-----------|
| JWT secret | One value in the configuration, from which every other key is derived; refused at start when shorter than 32 bytes or equal to the example's text (`JwtSecretRule`) | The rule measures length, not randomness: 32 repeated letters pass | Generate it (`openssl rand -hex 32`); keep it out of the repository and of the image |
| Password storage | SCRAM-SHA-256 verifier: salted PBKDF2-HMAC-SHA256, 4096 iterations, derived in each client's own code | A leak of the user table lets no one sign in; guessing a password costs a PBKDF2 run per guess — 4096 iterations is the standard minimum, cheap next to a memory-hard hash | Raise the iteration count of new verifiers (each keeps its own); a memory-hard hash (Argon2) or OPAQUE, if the clients can afford it |
| Login attempts | Per **user** (`LoginThrottle`, every way in: five free failures, then a wait from 30 s doubling up to 15 min; in the database, shared by every instance) and, over REST, on the session's actions, per client **address** and minute (`AddressRateLimit`, `security.auth.requestsPerMinute`, default 60; in memory, per instance); both 429 with `Retry-After`; the address is the connection's | Guessing one account is slow from any number of addresses and instances; someone who knows a login can make its owner wait, never lock them out; behind a proxy every client shares the proxy's address, and with N instances the per-address limit is N times the configured one | Limit per address at the proxy ([running-several-instances.md](running-several-instances.md)); the client address from a trusted proxy header |
| Session in web apps | The browser's `sessionStorage` holds the persistent token; the access and refresh tokens and the intent signing key are in the app's memory | A script injected into the page (XSS) can read the persistent token and open sessions with it, for up to 30 days or until the user signs out or the user's password, login or roles change | A strict Content Security Policy; the persistent token in an `HttpOnly` cookie, out of the script's reach |
| Session storage | `EN_USER_SESSION` keeps each session's user, roles, expiry and refresh token, the token as it is; `EN_PERSISTENT_LOGIN` holds only the SHA-256 of each persistent token | A leak of `EN_USER_SESSION` lets whoever has it renew the sessions it lists, until they expire or end; a leak of `EN_PERSISTENT_LOGIN` opens nothing | Keep only a hash of each refresh token, as the persistent sign-ins do |
| Expiry of refresh tokens and nonces | A refresh token is refused (and its session removed) past `security.refresh.token.ttl.days` after the access token it came with; the backend evicts expired sessions and unanswered nonces every minute (`AuthenticationServiceImpl.startCleanup`) | The window slides with each refresh: an active user stays signed in, an idle one signs in again after the TTL | An absolute maximum session age, if the deployment needs one |
| Roles | Read at sign-in and at each renewal, and carried by the session; a change of the user's roles, login or password through the user repository, or the user's deletion, ends the user's sessions on every instance | A change made straight in the database, outside the repository, reaches a session only at its next renewal (within 30 minutes), a remote view's too (it is signed out at once only when the user's sessions are ended through the repository), and stops a persistent token at once. On H2 without the mesh, a remote view on another instance is not told | Change users through the repository, or end their sessions by hand; with several instances, use the mesh or PostgreSQL |
| Product descriptions | HTML, stored with only the basic markup (jsoup's `Safelist.basic()`: paragraphs, lists, emphasis, links); scripts, event handlers, images and `javascript:` links are dropped when written | The views show the description as text; a client that draws it as markup draws nothing that runs | — |
| Metrics | `/metrics` on the public port, only with `management.token` set, behind `Authorization: Bearer`; the health checks are open and tell only whether the process and the database answer and, with `cluster.peers`, how many mesh connections are up | Without TLS, the token can be read on the way | Serve the backend behind TLS; or keep `/metrics` from the outside at the proxy |
| Navigation signing | Signed and verified on the client; the anonymous key is fixed and known | Protects the UI from stale or edited addresses, not the data | Nothing to add: the action implementations protect the data |
| Action implementations | The only authorization: each one restricts what it reads and writes to its caller, and one for some roles checks them first | An implementation that takes an id from the client and forgets to restrict it reaches someone else's data | Review each implementation that takes an id from the client; test it with another user's id |

---

## Decisions

| Topic | Decision |
|-------|----------|
| Where authorization lives | In the action implementations, for the caller, for every client. Never in the repositories (no `SecuredXxxRepository`), which are not served over HTTP ([ADR 0047](adr/0047-the-repositories-are-not-served-over-http.md)) |
| Roles | ADMIN, CUSTOMER, MANAGER; a role carries no permissions of its own: an action that only some roles may run names them in its contract and checks them on its first line (`requireRole`); today `ProductPriceUpdate`, for ADMIN and MANAGER ([ADR 0048](adr/0048-an-action-for-some-roles-declares-and-checks-them.md)) |
| What a client may ask | An action's own request, never a criteria, a projection or an entity; each answers structures of its own |
| Ids from the client | Restricted to the caller by the implementation; another user's row is the same "not found" as one that does not exist |
| Password | Stored as a SCRAM-SHA-256 verifier; no action writes or returns one |
| Purchases | A receipt: a customer creates their own, through the checkout; no action changes or deletes one |
| Price of an item | Decided by the server, from the product, by the item repository: on every insert, and on an update that touches the price or the product |
| Disjunction across criteria fields | Alternative groups (`anyOf`), built by server code only; a search over columns is a field of its own (`translateAny`) |
