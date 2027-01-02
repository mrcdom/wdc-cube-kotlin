# 0099. A presenter reads an action's failure by its code

- **Date:** 2026-12-23
- **Status:** Accepted; amends [0053](0053-an-actions-failure-is-shown-by-the-text-of-its-code.md) (what a presenter catches); amended by [0169](0169-small-forms-settled-by-the-review-of-the-deviations.md): `UnauthenticatedException` is gone; and by [0171](0171-the-presenters-run-the-actions-and-the-repository-keeps-the-images.md): `StoreActionCalls` is gone, and a presenter runs an action itself and reads its code

## Context

The Store's presenters call the server's actions through the helpers of `StoreActionCalls.kt`, and an action that fails answers an `ApiException` with a code. The helpers then turned some codes into exceptions of the domain before a presenter saw them: `api.SESSION_EXPIRED` became an `UnauthenticatedException`, `api.UNAVAILABLE` an `OfflineException`, `api.TOO_MANY_REQUESTS` a `TooManyRequestsException`, and the checkout's `purchase.INVALID_ITEM` an `InvalidCartItemException`. So a presenter caught two kinds of failure, and the same condition had two forms: the code on the wire, and an exception made only to be caught.

A presenter can read the code instead, which gives one form for each condition. The project owner chose that form.

## Decision

- **A presenter reads an action's failure by its code.** The helpers let the action's `ApiException` through, and a presenter asks it `caught.hasApiError(Api.Error.UNAVAILABLE)` (an extension of `Throwable` that also checks the type) or reads `caught.error` in a `when`. The seconds to wait of `api.TOO_MANY_REQUESTS` are its `seconds` parameter.
- **What stays the presentation's own:** `ProductNotFoundException` and `PurchaseNotFoundException`, for a product or a purchase that does not exist (a navigation fails with them, and the price change and the cart's restore catch the first).
- **The domain's exceptions stay the server's.** `UnauthenticatedException`, `OfflineException` and `TooManyRequestsException` are what a domain implementation throws, and the server's invoker turns them into these codes; the presentation no longer makes them. `InvalidCartItemException`, a class of the Store's domain that only the presentation made, is gone.
- `StoreApplication.alertUnexpectedError` passes over an `api.SESSION_EXPIRED` once the user is signed out, as it did for the exception.

## Consequences

- One form for each failure in the presentation, the one on the wire and in the error texts ([ADR 0053](0053-an-actions-failure-is-shown-by-the-text-of-its-code.md)).
- A presenter that catches a failure of an action catches `ApiException` and rethrows a code it does not treat, so the guard still shows it; the sign-in shows any other failure as a connection error, and the cart's restore logs it, as before.
