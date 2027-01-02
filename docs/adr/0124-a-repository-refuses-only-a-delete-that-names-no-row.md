# 0124. A repository refuses only a delete that names no row, and one limit says how long a login is

- **Date:** 2026-12-25
- **Status:** Accepted; withdraws the rule of [0106](0106-small-forms-take-the-clearest-shape.md) that a user is deleted only by its key, the rule of [0113](0113-small-choices-settled-by-the-better-form.md) that a product is deleted by its key, and the two refusals of a delete by its key of [0117](0117-the-stores-small-forms-and-what-stays-as-it-is.md)

## Context

A review of 2026-12-24 found, in the Store and in the texts its data layer refuses with:

- The longest login was written in three places: `UserRepositoryImpl.MAX_LOGIN_LENGTH`, `LoginThrottle.MAX_KEY` and the literal `VARCHAR(100)` of `EN_AUTH_NONCE.USERNAME` and `EN_LOGIN_FAILURE.USERNAME` in `DBCreate`. Changing one would let a stored login fail to sign in, or a failed sign-in be kept under a hash it was not meant to be.
- A product and a user were deleted only by their key ([ADR 0106](0106-small-forms-take-the-clearest-shape.md), [ADR 0113](0113-small-choices-settled-by-the-better-form.md)), and the guard only asked that the key be set: `productId.ne(1)` or `userId.ge(0)` set it, and would delete every row they leave out. No code of the Store deletes a product or a user: only the tests do. Since the repositories are no longer served over HTTP ([ADR 0047](0047-the-repositories-are-not-served-over-http.md)), what reaches them comes from an action, and which rows an action may take, and for whom, is the action's rule. A rule of the business in the repository guarded a way that no action takes.
- The purchase and item repositories refused a delete that sets none of their own fields, each in its own words.
- The login caught `Exception` and a cancellation around the sign-in call. An `Error` passed through and left `loading` set: the fields stayed disabled.
- The Home worked out the number of pages from the total and the page size, instead of reading the count the answer brings.
- Two refusal texts of the data layer said the case less well than the alike case beside them: a date out of range did not say the range, and a `LIKE` pattern that ends in an escape was said otherwise than the database's own refusal of it (SQLSTATE 22025).
- Several behaviors had no test: a delete of purchases or items with only an alternative group (`anyOf`), a refused delete of a product a purchase holds, an image written to no product, a page past the end with no purchase, the no-break spaces around a login or a price.

## Decision

- **One limit.** `LoginKey.MAX_LENGTH = 100`, in the domain beside `LoginKey.COLUMN_WIDTH`, is the longest login. The repository refuses a longer login (or one whose key is longer) with it; `LoginThrottle` keeps a key longer than it by its hash; `DBCreate` writes the width of both `USERNAME` columns from it. The past migrations keep the literal they ran with.
- **A repository refuses only a delete that names no row.** The repositories handle persistence; the business rules are the actions'. `BaseRepositoryImpl.requireFilter(criteria, entity)` refuses a delete whose criteria sets none of the entity's own fields, as `delete of <Entity> without any criterion`: it would be a `DELETE` with no `WHERE`, and empty the table. An alternative group alone (`anyOf`) is no field. The four repositories (product, user, purchase, item) take it, and nothing else: the rules that a product or a user is deleted only by its key go. A product that a purchase holds is still refused by the database's reference, and the delete with it.
- **The fields come back after an `Error`.** `LoginPresenter.onEnter` sets `loading` to `false` and rethrows on an `Error` and on a cancellation, as it already did for any other failure of the call.
- **The Home reads the page count of the answer.** The last page is `max(0, totalPages - 1)`; a page asked past it reads the last one, which with no purchase is the first.
- **One wording for each refusal.** The data layer says `A date is out of the years 1 to 9999: <instant>` and `criterion: a <op> pattern ends with an escape that escapes nothing`, as the 22025 refusal ends. The other texts of the data guard, the criterion translator and the repositories stay as they are.
- **The tests that were missing, and the ones of the old rule rewritten** (a delete by a name takes the product or the user it picks), in `AbstractPurchaseRepositoryTest`, `AbstractPurchaseItemRepositoryTest`, `AbstractProductRepositoryTest`, `AbstractUserRepositoryTest`, `HomePurchasesPanelTest`, `ProductPriceEditTest`, `StoreLoginTest` and a new `LoginKeyTest`.

## Consequences

- A new table that keeps a login takes its width from `LoginKey.MAX_LENGTH`.
- A delete of a product or a user by any of its fields takes the rows it picks. An action that deletes says which rows, and the repository does not second-guess it.
- A caller that matched the two old texts of the data layer reads the new ones; both are still `InvalidRequestException` (400).
