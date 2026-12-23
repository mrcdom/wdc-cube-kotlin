# 0068. The Store uses the names of the Java Store

- **Date:** 2026-12-22
- **Status:** Accepted; amends [0048](0048-an-action-for-some-roles-declares-and-checks-them.md)

## Context

The two frameworks' Stores are the same demonstration, but a comparison of the two found that the Kotlin one had drifted in names and in a few small behaviors. None of these differences came from the platform:

- **The demonstration data was partly in Portuguese.** The repository is written in US English, but two seed logins and three product images were not: `fulano`, `beotrano`, `cafeteira.png`, `vedarosca.png` and `pendrive2gb.png`. A fourth image, `wilson.png`, named a brand and not the product.
- **`EN_USER_SESSION.PERMISSIONS` holds role names.** It kept `entity:operation` permissions before the data policies (0.5.0), and has held only roles since. Java names the column `ROLES`.
- **The expired rows are purged by columns that have no index.** The backend deletes expired sessions, persistent sign-ins, sign-in nonces and old sign-in failures by `EXPIRES_AT` or `LAST_FAILURE`. Without an index, every purge reads the whole table. Java indexes them.
- **The login place was `public/login`.** Java's is `login`, a child of the open area (`OpenKeys`), as in Kotlin, but with no extra segment.
- **The cart row scope had its own view id and field name.** Kotlin used the view id `5d9e3c7a1f42` and the field `productId`. Java uses the view id `c8a1f0e2b7d4` and the field `id`. This is what the remote clients see.
- **A quantity accepted as asked left an earlier cart message on screen** until its 3-second timer ran out. Java clears it at once.
- **`RootPresenter.expireSession` had no caller.** The session is lost through `sessionLost`, which [0066](0066-the-runner-renews-the-session.md) left as the only path.

## Decision

The Kotlin Store takes Java's names and behaviors:

- **The seed is the Java seed.** The logins are `jdoe` (John Doe) and `jroe` (Jane Roe). The images are `coffee-maker.png`, `thread-seal-tape.png`, `flash-drive-2gb.png` and `wilson-ball.png`. The products have Java's names and descriptions word for word: the flash drive is `2GB Flash Drive` (it was `USB Flash Drive 2GB`), which puts it first by name. `DBReset` names the ids `JOHN_DOE_ID`, `JANE_ROE_ID`, `COFFEE_MAKER_ID` and so on.
- **The session column is `ROLES`.** `DBCreate` creates it with that name. Migration 0018 renames `PERMISSIONS` in an older database, only when that column is there — on PostgreSQL, in the schema in use, as `DBCreate` looks for tables: another schema of the same database may still have the old name. The jOOQ classes are generated again.
- **The four purge columns are indexed**, in `DBCreate` and, with `CREATE INDEX IF NOT EXISTS`, in migration 0018:
  - `IX_USER_SESSION_EXPIRES` on `EN_USER_SESSION (EXPIRES_AT)`;
  - `IX_PERSISTENT_LOGIN_EXPIRES` on `EN_PERSISTENT_LOGIN (EXPIRES_AT)`;
  - `IX_AUTH_NONCE_EXPIRES` on `EN_AUTH_NONCE (EXPIRES_AT)`;
  - `IX_LOGIN_FAILURE_LAST` on `EN_LOGIN_FAILURE (LAST_FAILURE)`.
- **The login place is `login`.** An address saved with `public/login` no longer opens it: an unknown place is the root, which goes to the restricted area; that sends a user with no session to the open area, and so to the login. A user with a session lands on the Home.
- **The cart row is `CartItemScope` with view id `c8a1f0e2b7d4` and field `id`**, the product of the row. The views that show the product's image read it (iOS and Android); the type of the TypeScript view follows the name. The catalogs that name the view id (the remote host, the React Kotlin view, the TypeScript view, the stress client) take the new one.
- **A quantity accepted as asked clears the cart's message**, as in Java, **and its timer**, which would only clear it again. A quantity kept at the most a cart takes still shows its notice.
- **`expireSession` is removed.**

## Consequences

- A database made before this change gets migration 0018 at the next start: the column is renamed and the indexes are made. A database with the new name is left as it is.
- Users of the demonstration who signed in as `fulano` or `beotrano` sign in as `jdoe` or `jroe` after a database reset. Nothing else depends on the old names.
- A remote client built for the old view id or field does not draw the cart row. The protocol of 0.6.0 is not published, so no released client is affected.
- Nothing goes to the Java side: it already has all of this.
