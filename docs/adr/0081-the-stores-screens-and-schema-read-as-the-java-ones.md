# 0081. The Store's screens and schema read as the Java ones

- **Date:** 2026-12-22
- **Status:** Accepted. Amends [0035](0035-a-login-is-one-users-however-it-is-typed.md) (the name of the login key's unique constraint). The event's text parameter is now `FormParam.asString` ([0085](0085-one-name-for-each-public-concept-in-both-frameworks.md)). Note ([0095](0095-the-store-follows-javas-on-what-is-not-platform.md)): the Java Store took the Kotlin text of `apiError.api.tooManyRequests`, so `common.json` is now the same file on both sides; amends [0073](0073-events-are-declared-by-the-scope.md)

## Context

The final comparison with the Java Store found small differences in the WDC Store that no platform requires. In each case the Java side was better, or the Kotlin side had a defect:

- The login screen sent its form as `userName` and `password`, the Java one as `p.userName` and `p.password`. Its errors used codes of its own (too many attempts 6, session ended 7), where Java uses 7 and 9. It also kept an `onSync` that copied the typed user name into the scope, which the sign-in event already does since it carries its values (ADR 0073).
- The Home took a page or a capacity its view did not name (`null`) as the first. Java ignores it. A failed load of the purchases went to the root's unexpected-error toast (the products' load already only logged); in Java both only go to the log, because the user did nothing, and the next load tries again.
- The product screen wrote its own texts for a product that is gone and for a server that does not answer. Java shows the texts of the API error codes (`product.NOT_FOUND`, `api.UNAVAILABLE`). It also left an earlier price refusal on the screen while asking about the next price.
- The cart took a nullable product id in its actions and had an error for a malformed one, although the id each row's events act on is a `Long`, captured when the row is bound.
- The schema named its keys in its own way (`UQ_USER_USERNAME_KEY`, `FK_US_USER`, ...). Java uses `UK_`/`FK_` with the tables' whole names (Java has no `EN_USER_INTENT_SECRET`; its key takes a name of the same pattern). Java also has `EN_USER_SESSION.ROLES` as `VARCHAR(255)` and a unique key on the migration log's script and step.
- The cart's checkout id was 32 hex digits. Java uses a UUID with hyphens.
- `common.json` lacked `connection.insecurePage`, which the Java catalog has.

## Decision

**The Store does as the Java one in each of these points.**

- **Login:** the fields are `p.userName` and `p.password` (`LoginScope.onEnter = eventOf2(1, FormParam.asString("p.userName"), FormParam.ciphered("p.password"))`), in every client: the TypeScript and Kotlin React views and the stress client. The error codes are Java's: too many attempts 7, session ended 9. `onSync` is gone: `onEnter` keeps the user name it receives. Java's code 6 (access denied) is not copied: the sign-in declares no `api.FORBIDDEN`, so that branch can never run. Report 8.39, still to be written, will propose removing it in Java.
- **Home:** `onPageChange(null)` and `onItemSizeCapacityChanged(null)` change nothing. A load of the products or the purchases that fails logs the failure (`Failed to load …`) and leaves the screen as it was. A session that ended is not hidden: the call has already signed the user out (`sessionLost`, in `StoreActionCalls`), and the failure is rethrown as in Java.
- **Product:** a product that is gone shows `apiError.product.notFound`, and a server that does not answer shows `apiError.api.unavailable`, through `ApiErrorMessages`. Asking about a new price first clears the previous error.
- **Cart:** its actions take a `Long`. `error.cart.productMalformed` is gone from `kotlin.json`.
- **Schema:** migration 0019 (`Migration_0019_ConstraintNamesAsJava`) renames the keys and `DBCreate` makes them with the new names:

  | Before | After |
  |---|---|
  | `UQ_USER_USERNAME_KEY` | `UK_USER_LOGIN` |
  | `UQ_PURCHASE_CHECKOUT` | `UK_PURCHASE_CHECKOUT` |
  | `UQ_US_REFRESH` | `UK_USER_SESSION_REFRESH` |
  | `FK_US_USER` | `FK_USER_SESSION_USER` |
  | `FK_UIS_USER` | `FK_USER_INTENT_SECRET_USER` |
  | `FK_PL_USER` | `FK_PERSISTENT_LOGIN_USER` |

  The same migration sets `EN_USER_SESSION.ROLES` to `VARCHAR(255)`, removes repeated lines from the migration log, and adds `UK_MIGRATION_LOG_STEP` on its script and step. The earlier migrations that look for a key by name (0012, 0015) also accept the new name.
- **Checkout id:** a UUID with hyphens (`Uuid.random().toString()`), within the rule the server already applies (1 to 64 letters, digits, `-` or `_`).
- **Catalog:** `common.json` has `connection.insecurePage`, at the Java position. It has the Java catalog's 112 keys in the same order, and differs from it only in `apiError.api.tooManyRequests` (ADR 0076).

## Consequences

- A remote client that still sends `userName` and `password` no longer signs in: the event reads `p.userName` and `p.password`. The bridges' READMEs show the new names.
- A screen that reads the login's error codes sees 7 and 9, and 6 no longer means too many attempts.
- A Home that fails to load shows what it had, with no error. The user sees fresh data at the next load that works.
- A database made before this change gets the new names at its next start. `SchemaMigrationTest` checks that a migrated database has the same schema as a new one, and that a new one has the expected key names (`theKeys_areNamedAsInTheJavaStore`). Only H2 runs these tests; on PostgreSQL the migration's statements are written for both but not exercised by a test.
- Purchases made before this change keep their hex checkout ids. Both forms are valid.
