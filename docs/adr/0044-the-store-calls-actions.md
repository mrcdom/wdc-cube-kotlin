# 0044. The WDC Store calls actions, and its security is always on

- **Date:** 2026-12-18
- **Status:** Accepted; applies [0043](0043-the-presentation-calls-actions-the-repositories-stay-in-the-server.md) to the WDC Store and amends [0007](0007-repositories-and-resource-calls.md) (the Store's presentation no longer has resource calls) and [0036](0036-a-remote-view-follows-its-user.md) (there is always a session to follow)

## Context

[0043](0043-the-presentation-calls-actions-the-repositories-stay-in-the-server.md) says the presentation reaches the data through actions only, and left two things to the Store's change: what the Store's actions are, and what replaces its local mode without security. That mode (`security.insecure = true`, no `security.jwt.secret`) served `/api/repo` to anyone and had no `/api/auth`. Only the remote views could sign in, checking the password against the stored verifier in process; a client's sign-in goes through `/api/auth`, which was not there. With actions that mode has no caller to give: an action that is not public needs one, and a client's caller is the user its token names.

The secret is the server's master key, not a key of the connection. It signs the access tokens, and keys derived from it encrypt the sessions' private keys, make up the salts of unknown users at sign-in, sign the remote view's session ids and prove an instance to the others of a cluster.

## Decision

**Six actions, each with types of its own.** `StoreActions` (`:store-domain`) declares them. The queries are `/catalog/products`, `/catalog/product`, `/catalog/prices`, `/purchases/page` and `/purchases/receipt`; the command is `/purchases/checkout`. Each answers types made for the screen that asks (`ProductSummary`, `ProductDetails`, `ProductPrice`, `PurchasePage`, `Receipt`), never the entities: no action gives a client a field, row or projection that it did not decide. The user is always the caller, never a field of the request. A failure a screen handles is declared: `productNotFound` (404) and `invalidCartItem` (400).

**A checkout carries an id of its own.** Before, a client whose commit answer was lost asked `/api/tx/status` what had happened ([0027](0027-the-outcome-of-a-remote-commit-is-asked-about.md)); without `/api/tx`, a lost answer would leave the cart full, and buying it again would make a second purchase. So the request of `/purchases/checkout` is a `Checkout`: its lines and a `checkoutId` (1 to 64 letters, digits, `-` or `_`) that `CartManager` makes at the first attempt and keeps until the cart changes or the purchase is made. The purchase records it (`EN_PURCHASE.CHECKOUT_ID`, unique with the user, `Migration_0015_PurchaseCheckoutId`), and the handler answers the purchase already made under the caller's id instead of making another: a retry is the same purchase whenever it comes, unlike `X-Request-Id`, which a server keeps for two minutes and only for the same call. The handler locks the caller's row before it looks the id up, so one user's checkouts run one after the other: a retry that arrives while the first is still being recorded waits for it and answers its purchase.

**The rules are in the handlers.** `StoreActionHandlers` (`:store-persistence`, next to the repositories) is the only code through which the presenters reach the data. It picks each projection, keeps each read to the caller's rows, caps what a request can ask for, and checks a cart before it writes: a well-formed checkout id, one to `PurchaseRepository.MAX_ITEMS` lines, each of at least one unit (`invalidCartItem` otherwise), of products that exist (`productNotFound` otherwise). One invoker serves both paths: `/api/action/*` for the clients, with the caller from the token, and `LocalActionRunner` for the remote views, with the caller from the session. A command runs in one transaction of `StoreTransactions`, the service the REST API's writes use too.

**The presentation holds a runner.** `RootPresenter.actions` is given by each platform: `RestRepositoryBootstrap.initialize` answers an `HttpActionRunner` over the client's `HttpTransport`, which now carries actions with the same token, renewal and call id as its other calls. The remote host runs the actions in process, as do the tests of the presentation (through the codecs, as over HTTP). The presenters call small helpers (`fetchProduct`, `checkout`, …) that turn the answers into scope values and the declared failures into the presentation's exceptions. The six resource calls are gone; the seventh, the sign-in, stays `CredentialsCheck` and is no action: it gives the actions their caller.

**The sign-in answers who the user is.** The login's answer carries the user's display name (`AuthResult.displayName`, and `displayName` in `/api/auth/login`), so `CredentialsCheck` reads nothing after the SCRAM exchange. Checking a password against a stored verifier outside the authentication service is gone.

**Without a secret, the backend makes one.** Security is always on. A backend without `security.jwt.secret` still starts only when `security.insecure = true` says the run is local, and then it makes a random key at startup (`JwtSecretRule.generate`). Sign-in, tokens and actions work as with a secret. `cluster.peers` is refused in that mode: no other instance can hold a key that one process made. The landing page says so. The backend never runs without security; the tests run with a secret, except the REST tests of `/api/repo` and `/api/tx` that do not deal with security.

## Consequences

- Once `/api/repo` goes, no client can read a field or a row that no screen shows.
- Every client signs in on a local run too.
- A local run behaves like a real one, except that a restart signs everyone out: the tokens, and the sessions stored with the old key, can no longer be checked. The made-up salts of unknown users change too, so across a restart a name gets another salt.
- Each screen that needs other data needs a change to an action or a new action, on both sides, with its codec.
- Until `/api/repo` and `/api/tx` go, the server serves both. The presentation no longer calls them: the clients still load the product images from the public `GET /api/repo/product/{id}/image`, and still install the repositories' HTTP mirror and the remote transaction service, which nothing calls.
- A checkout id lives with the cart in memory: after a reload of the page, the cart restored from the session is bought under a new id. A retry across a reload is not covered.
- Any change to the cart after a lost answer makes a new id, and buying it is a second purchase. That includes the change the cart makes itself: on each attempt it reads the prices again and drops a product that is gone. A quantity set to what it already was is no change.
- The repeat of a checkout id answers the purchase it made, whatever lines it carries: the id names the attempt, not the cart.
- In the remote views, the handlers' answers are shared objects, not copies. The tests of the presentation run the actions through their codecs, as over HTTP.
