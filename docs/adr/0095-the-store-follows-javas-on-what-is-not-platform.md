# 0095. The Store follows Java's on what is not the platform's

- **Date:** 2026-12-23
- **Status:** Accepted; amends [0031](0031-sign-in-attempts-are-counted-before-they-are-judged.md); amends [0076](0076-ui-texts-are-grouped-by-screen-and-their-arguments-are-typed.md), [0081](0081-the-stores-screens-and-schema-read-as-the-java-ones.md)

## Context

The comparison of the two frameworks of 2026-12-23 found the Kotlin Store apart from Java's in points that the platform does not explain. The project owner accepted them as a block ("Store"), and also decided two more: the seed goes through the repositories, and the session's login column takes 255 characters on both sides.

- The Home read the purchases again on every navigation that ended at it, whether its content was already empty or not. Java reads them when the content goes back to empty: when the user comes back from a product, the cart or a receipt.
- When the Home restored the cart the session kept, an expired session was taken for a product that could not be read. The product call had already signed the user out (`sessionLost`, for any action that is not public), but the Home still opened, empty of the product and of a user, and the sign-in came in the navigation after it. Java lets the expired session go on, and the Home's navigation fails.
- Some code could not run, or ran only through the swallowed expired session:
  - The receipt refused a missing user. That was reachable only through the swallowed session above: the restricted guard sends any other navigation without a user to the sign-in.
  - The product screen caught a database failure around adding to the cart, which only changes the cart in memory. Its error 1 could not happen.
- The sign-in's `applyParameters` returned `false`, Java's `true`. The sign-in is the deepest place of its branch, so the navigation ends at it either way.
- The seed wrote its rows in SQL. It already made the password's verifier and the login's key, but it went around the rest of what the repositories do: the description's sanitizing, and the checks of the verifier, of the login and of the values (the data guard). A change of the schema needed both the repositories and the seed changed.
- `EN_USER_SESSION.USERNAME` took 100 characters, and `EN_USER.USERNAME` 255. Java's session column takes 255. The challenge's nonce (`EN_AUTH_NONCE.NONCE`) was already 64 characters, with 24 random bytes, as decided for both sides.

## Decision

- **The Home reads the purchases when its content goes back to empty** (`setContent(null)` with a content there before). A navigation that ends at the Home with its content already empty reads them no more. The first read comes from the view's first capacity, as before, and a page the address changes is read by `restorePage`.
- **`restoreCart` lets an expired session go on** (`UnauthenticatedException`). The Home's navigation fails and is undone. The sign-out the call started takes the user to the sign-in, with the session's notice. A product that is gone or cannot be read stays out of the cart, as before.
- **The unreachable code goes**: `WrongParametersException`, with the receipt's check, and the product screen's error 1, with its catch. Java keeps that error 1: here the Kotlin side leads, and the report to Java proposes it. `error.cart.unavailable` stays in `common.json`, which is the same file on both sides.
- **The sign-in's `applyParameters` returns whether it has a slot**, as the Home does. The session's notice is set either way.
- **The seed writes through the repositories** (`DBReset`, over `StoreRepositoryBootstrap.overConnection`):
  - The rows go through the application's rules, into the database whose connection `DBCreate` was given. That may not be the database the module was bound to: a schema test seeds a database of its own.
  - The repositories write through a context over that connection. The context is the seed's own (`StoreDSLContext.over`, a thread-local its coroutine carries), and what runs on another thread meanwhile still writes through the module's.
  - The emptying of the tables and the sequences stay in SQL.
  - The seed's purchases keep the prices paid back then. The repository prices a new item at the product's price, and the seed writes the old price after.
  - The rows are the same as before.
- **`EN_USER_SESSION.USERNAME` takes 255 characters**, as `EN_USER.USERNAME` does (`Migration_0020_SessionLoginAsTheUsers`). This is the schema of the Java Store. The repository still refuses a login, or its key, longer than 100 characters: a challenge and the failed sign-ins keep that much of it.

## Consequences

- A navigation to the Home whose content is already empty reads the purchases no more. Clicking the Home again no longer brings in purchases made meanwhile in another tab or on another device, as in Java. An address whose page differs reads them once, not twice.
- With a restored cart and an expired session, the Home is never shown. In the local views, the failed navigation is silent: there is no user left to tell. In a remote view, that failure is the session's first navigation: the host releases the session and closes the socket with 1011, which also drops the queued sign-out. The client then makes a new session. That session either resumes from the persistent token, if it is still good, or opens the sign-in without the session's notice. This happens only if the user's sessions end between the resume and the restored cart's reads, and Java behaves the same.
- Java's seed writes through the repositories bound to the module, whatever connection `DBCreate` was given. The next report to Java proposes the Kotlin form.
