# 0066. The runner renews the session

- **Date:** 2026-12-22
- **Status:** Accepted. Amends [0046](0046-the-sign-in-is-an-action-and-every-app-holds-an-api-session.md) (who renews a refused token). Amended by [0079](0079-every-failure-of-the-api-has-a-code-and-the-document-reads-as-the-java-one.md): a write sent again after the renewal keeps its `X-Request-Id`.

## Context

The Kotlin and the Java framework are the same architecture on two platforms; where no platform forces a difference, both take the better solution.

They renewed a session refused as expired in different places:

- **Kotlin:** the Store's presentation renewed. `StoreActionCalls.call` caught `api.SESSION_EXPIRED`, asked `StoreSession` to renew, set the user's roles from the renewal, and ran the action again. The framework's runners knew nothing of a session. The HTTP transport read the token from a supplier the app set on it (`HttpTransport.accessTokenSupplier`). Another application would have had to write the same renewal again.
- **Java:** the framework renews. An `ApiSession` holds the access token and renews it (`renew(refused)`). The HTTP call and the in-process run both renew once on `api.SESSION_EXPIRED` and go again. But the Store's session does not take the roles of the renewal: when a user's roles change and the session goes on, the screens keep offering what the old ones allowed, such as the price change, until the next sign-in. In Kotlin a change of roles through the user repository ends the user's sessions, so that case is a change the repository did not make (straight in the database, say); the renewal reads the user again, and the app should follow what it reads.

## Decision

- **The framework has the session, and the runner renews it.** `ApiSession` (`framework-api`) holds `accessToken` and `renew(refused): Boolean`. `renew` answers whether the call can go again with the session's token now; by default it does not renew. `ApiSession.ANONYMOUS` and `ApiSession.bearer(token)` are sessions that never renew.
- **Both runners take the session and do the same.** `HttpActionRunner(transport, session = { … })` and `LocalActionRunner(invoker, session = { … }) { token -> caller }` ask for the session at each call, so its holder may make it after the runner.
  - The runner takes the session's access token for each call that is not public, and none for a public one. Over REST it goes in the call (`ApiCall.accessToken`); in process, the runner gives it to its caller function, which says who it names.
  - When a call with a token is refused as `api.SESSION_EXPIRED`, the runner asks the session to renew with the refused token. If the session renews, the runner runs the action **once** more with the new token. If the action is refused again, or the session cannot renew, the refusal goes to the caller.
  - Over REST, the refusal is a 401 whose body's code is `api.SESSION_EXPIRED`; a 401 without that code (a proxy's, say) is not renewed, as in Java. In process, it is the invoker's `ApiException`, and the caller is made again from the new token. A call sent again over REST is a new call, with a new `X-Request-Id`: the server refused the first before running it.
- **The transport only sends.** `ActionTransport` sends the token the call carries as `Authorization: Bearer`; it keeps no session. `HttpTransport.accessTokenSupplier` is gone.
- **The application's session renews one at a time, and takes the roles of the renewal.** `StoreSession` is the Store's `ApiSession`. Calls refused together are served by the first renewal, since the refresh token is rotated. A renewal done here calls `StoreSession.onRenewed`, outside its lock. Through it, the `RootPresenter` sets the user's roles from the renewal, in a turn of the actions (`subject.roles = session.roles`), so the screens offer what the user may do now.
- **What a lost session does stays the application's.** `StoreActionCalls.call` only catches the refusal that is left after the runner's one renewal, for an action that is not public. It then takes the user to the login (`RootPresenter.sessionLost`, in a turn of the actions) and lets the refusal go on.
- **The entry points give the session, not a token.** `StoreApiClient.connect(transport, cryptoProvider, session)` answers an `HttpActionRunner` over the app's session; every platform passes `{ app.session }`. The remote view's `LocalActionRunner` takes `session = { session }`.
- **Java is asked to take the roles of the renewal too** (in the report to the Java framework): its Store's session would set the user's roles from the renewal, as here.

## Consequences

- Every application gets the renewal from the framework, the same in process and over REST; only what to do when the session is lost is its own.
- A runner renews once per call, never in a loop: a token the server keeps refusing ends in one renewal and one refusal.
- A test that refuses a token builds its runner over the app's session (`RootPresenterMock.runnerFor`): a runner that does not go through the framework's would skip the renewal.
- A transport written for an earlier version that read the token elsewhere must read `ApiCall.accessToken`.
