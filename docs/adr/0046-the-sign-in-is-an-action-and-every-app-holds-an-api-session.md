# 0046. The sign-in is an action, and every app holds an API session

- **Date:** 2026-12-19
- **Status:** Accepted; amends [0012](0012-scram-sign-in.md) and [0018](0018-failed-sign-ins-in-the-database.md) (where the sign-in is served and limited), [0036](0036-a-remote-view-follows-its-user.md) and [0037](0037-a-notice-signs-out-only-who-changed.md) (how a remote view follows its user); amended by [0047](0047-the-repositories-are-not-served-over-http.md): a client connects with `StoreApiClient.connect`, which sets the transport's `accessTokenSupplier`; amended by [0057](0057-a-released-application-ends-its-session.md): `RootPresenter.release` signs out, for every host that releases its application. Amended by [0066](0066-the-runner-renews-the-session.md): the framework's runner renews a refused token, not the presentation. Correction (2026-12-23): the Java framework does sign addresses, on the server with the host's key (`RemoteAppSecurity.signAddress`); what only Kotlin has is the per-user key the web client signs and checks its own addresses with (`intentSignKey`). Amended by [0091](0091-the-client-address-comes-from-a-trusted-proxy.md): the per-address limit also counts the remote view's challenge, sign-in, resume and renewal. Note (2026-12-23): the Java port has since made its persistent token a server-side record too (its ADR 0054), and it keeps the saved cart when the session expires.

## Context

After [0045](0045-an-action-is-a-rest-route-declared-in-a-contract-module.md), every data call of the presentation was an action, but the sign-in was not. It had routes of its own, `/api/auth/challenge`, `login`, `refresh` and `logout`, served by `AuthApiController` with a limit per address of its own (`AuthRateLimit`). Two separate pieces held the session:

- **In a client app**, the REST client of the persistence held the session: `RestAuthClient` behind `RestAuthenticationService`. The app wrote the tokens into its session storage (`RootPresenter.saveAuthState`, through `writeAuthState`), and the client told it through a `SessionListener` when the session was renewed or lost. The transport renewed the session when the server refused a token.
- **In a remote view**, the presenters run on the server and there was no token at all. `CredentialsCheck` proved the password and then ended the session it had just made (`holdsSession` was `false` on the server). The actions ran for the user kept in memory. To find out that the user had changed, the page kept a digest of the user's login, roles and password verifier, taken at the sign-in (`AuthResult.userStamp`, [0037](0037-a-notice-signs-out-only-who-changed.md)), and compared it with the database.

The Java port settled this in its own ADR 0041. The sign-in is a set of public actions, and every presentation holds an API session, the server's own included. This decision brings that design here.

## Decision

**The session's actions** live in `:store-api` (package `session`), under the API's base:

| Action | Route | Public | Answers |
|---|---|---|---|
| `SignInChallenge` | `POST /auth/challenge` | yes | the nonce, salt and iterations of a SCRAM sign-in |
| `SignIn` | `POST /auth/login` | yes | `SignedIn`, with the server's signature and a persistent token |
| `SessionResume` | `POST /auth/resume` | yes | `SignedIn`, a new session opened with a persistent token |
| `SessionRenew` | `POST /auth/refresh` | yes | `SignedIn`, the refresh token replaced |
| `SignOut` | `POST /auth/logout` | yes | nothing |
| `SessionQuery` | `GET /session` | no | who the caller's session is for |

`SignedIn` carries the user (`SessionUser`: id, name and roles), the access and refresh tokens and when the access token expires. It also carries the key that signs the web client's addresses (`intentSignKey`, a Kotlin difference kept on purpose: the Java port has no signed addresses). A wrong password, an unknown user, or a nonce that is spent or someone else's all answer `session.INVALID_CREDENTIALS` (401). A refused persistent or refresh token answers the same. Too many failures on one user answer `api.TOO_MANY_REQUESTS` with the seconds to wait, as before.

**The implementations** are in `:store-api-impl` (`SessionApiImpls`), over the same `AuthenticationService` as before:

- **They open their own transactions.** `ApiRegistry.on(contract, ownTransactions = true)` runs a write outside the invoker's transaction, because a refused sign-in must still count the failure and spend the nonce.
- **The per-address limit stays, over REST only.** `AddressRateLimit` counts the challenge, the sign-in, the resume and the renewal per client address and minute (`StoreConfig.authRequestsPerMinute`, 60 by default). A call inside the server has no address, and only the per-account limit (`LoginThrottle`) holds it.
- **The persistent token is a record on the server, not a JWT.** It is 32 random bytes, which the server keeps only as their SHA-256, in `EN_PERSISTENT_LOGIN` (migration 0016, `PersistentLoginStore`). The row holds whose it is, until when it is good (30 days), and a stamp of the user's login, roles and verifier taken from the very row the proof was checked against. The stamp never leaves the server. `SessionResume` opens a new session only while the row exists, has not expired and the user is still what the stamp says. An expired row, and one for what the user no longer is, are removed as they are refused. Only a sign-in with the password gives a persistent token; a resume opens a session with the same token and does not replace it.
  - **A sign-out ends it.** `SignOut` takes the refresh token and the persistent token, and removes both (the app sends it whenever it ends a session: signing out, undoing a sign-in, a session that expired or was lost, a remote page released), so a copy of the token kept elsewhere opens nothing afterwards. A change of the user (`endSessionsOf`) and the user's deletion remove all of the user's rows.
  - This is where the Kotlin port departs from the Java one, whose persistent token is a JWT that carries the stamp. That token cannot be revoked by a sign-out, and anyone holding it can test password guesses against the stamp offline, since the challenge gives the salt and iterations to anyone.
- **The URLs stay, the controller goes.** The actions answer at the old `/api/auth/*` paths, so nginx's limit on `location /api/auth/` still applies. `AuthApiController` and `AuthRateLimit` are gone, and the wire format is the actions': the sign-in answers `SignedIn` (with `user{}` in place of `userId` and `displayName`, and no `publicKey`), a renewal and a resume send `{"token"}`, a sign-out `{"token", "persistentToken"}`, and errors are `{code, message, params}`. A missing field answers `api.INVALID_INPUT`.

**Every app holds an API session**, `StoreSession` in `:store-presentation`:

- **It signs in, resumes, renews and signs out** through the public actions. It checks the server's SCRAM signature and ends at once a session whose server could not prove it holds the verifier.
- **It renews once, in the presentation.** An action refused with `api.SESSION_EXPIRED` renews the session and goes once more (`StoreActionCalls.call`). One renewal serves calls refused together. When the server will not renew, the user is forgotten and taken to the login, told that the session expired. The saved cart stays, as before: the Java port drops it.
- **Only the persistent token is kept between runs** (`RootPresenter.AUTH_TOKEN_KEY`). The access and refresh tokens live as long as the app. The first navigation resumes the session from the persistent token. The web clients do it before that, because the address they open may be signed with the user's key.
- **Each platform's runner carries the session's token.** A client's transport gets it as its `accessTokenSupplier`, which `RestRepositoryBootstrap.initialize(…, accessToken)` sets, and sends it on every action that is not public. In the server, the `LocalActionRunner` of the remote view (and the tests' mock) resolves the user from that token, so an expired or ended session is refused the same way as over HTTP. The runner asks for the caller only for an action that is not public, and answers a failure to find it out as the action's own failure: a database that cannot be reached is `api.UNAVAILABLE`.
- **A sign-out waits for a renewal under way**, so that it ends the session just renewed. A renewal refused for a session that was replaced meanwhile ends nothing. A lost session also ends the persistent sign-in on the server.

**A remote view follows its user through its session:**

- **The remote sign-in keeps its session**, one row in `EN_USER_SESSION` like any client's. `CredentialsCheck`, `AuthenticationService.holdsSession`, `Subject.stamp` and `AuthenticationServiceImpl.userStamp` are gone.
- **A notice asks the session, not a digest.** When a user's sessions are ended, or notices may have been missed, `RemoteRootPresenter.signOutUser` and `signOutUserIfChanged` run `SessionQuery` (`signOutIfChanged`). A session the server ended takes the user to the login. A page signed in after the change has a session of its own and stays signed in. After missed notices, the session cache was emptied first, so the query reads the database. The views of the instance that ended the sessions are told only after its last pass over them, so the query cannot find one that a read under way put back.
- **A page released for good signs out.** `RemoteRootPresenter.release` ends its session and persistent sign-in on the server instead of leaving them to expire.

**The client's persistence keeps no session.** `RestAuthClient`, `RestAuthenticationService` and `SessionListener` are gone, and so are the client-side members of `AuthenticationService` (`writeAuthState`, `readAuthState`, `signOut`, `setSessionListener`). The transport still renews on a refused token when someone sets its hook (`HttpTransport.refreshHandler`), but no app does. Only the HTTP tests set it (`TestSession.attach`); it leaves with `/api/repo` in a later change.

## Consequences

- One way to sign in and one session model, the same in every app and in the Java port. The OpenAPI document describes the session's actions with the others.
- A remote view's sign-in costs a stored session, and a persistent sign-in nobody resumes, until the page is released.
- A notice that ends a user's sessions without changing the user now signs their remote views out. Under [0037](0037-a-notice-signs-out-only-who-changed.md) it did not. The repository API does it: an update of a user that writes the roles or the login ends the user's sessions even when the value is the same (`UserApiController`). It leaves with `/api/repo`.
- A reload of a web page opens a new session from the persistent token, instead of reusing the stored tokens. The previous session is not ended: it lasts until its refresh token expires. Each resume counts in the per-address limit, so many reloads behind one address can be refused for a minute, and then the page starts signed out.
- An Android or iOS app that starts without a server starts signed out, keeping the persistent token for its next run. Before, it restored the user from its storage.
- A database table more, `EN_PERSISTENT_LOGIN`, cleaned of expired rows with the sessions and the challenges.
- The per-session RSA key pair is still made at each sign-in and resume, but no action answers its public key. Its one use, the password a write to `/api/repo/user` sends ciphered with it, leaves with `/api/repo`.
