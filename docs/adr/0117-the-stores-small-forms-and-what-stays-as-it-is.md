# 0117. The Store's small forms, and what stays as it is

- **Date:** 2026-12-24
- **Status:** Accepted; the two refusals of a delete by its key are withdrawn by [ADR 0124](0124-a-repository-refuses-only-a-delete-that-names-no-row.md). Amended by [0171](0171-the-presenters-run-the-actions-and-the-repository-keeps-the-images.md): the image cache is the repository's. Amended by [0180](0180-the-work-directory-is-the-frameworks.md): an optional `application.local.toml` is read over the configuration. It extends the forms of the platform of [0113](0113-small-choices-settled-by-the-better-form.md). Amended by [0184](0184-the-configuration-is-versioned-and-the-secrets-are-local.md): `application.toml` is versioned, and the secrets go in `application.local.toml`.

## Context

A review of 2026-12-24 found:

- `PurchaseRepository.insertForCheckout` left on the purchase the instant it was given, or the one it took, to the nanosecond, while the column keeps it to the microsecond: the bean said another instant than a read of the row.
- `br.com.wdc.store.domain.exception` held three aliases of the framework's exceptions (`BusinessException`, `AccessDeniedException`, `OfflineException`), imported only by tests and the HTTP transports; one was imported by no one.
- The repositories refused an update without its key, or a delete without any criterion, in a different wording each (`user update requires the id`, `purchase delete requires at least one criteria field set`).
- No test fixed that a login with a no-break space (U+00A0) around it is the same login, or that one of only such spaces is no login.
- Some forms of the framework and the Store had no record saying they are kept on purpose, and why.

## Decision

- **A checkout's purchase carries the instant as stored**: `insertForCheckout` puts on the bean the instant cut to the microsecond, the one a read of the row gives. When a copy of the checkout was already recorded, nothing is written and the bean keeps what was tried; the id returned is the copy's.
- **The Store uses the framework's exceptions by their own names**; `store.domain.exception` is gone.
- **A repository says a missing key or criterion in one form**: `update of <Entity> without the key (id)`, `delete of <Entity> without any criterion`. A refusal that states a rule keeps its words: `a product is deleted by its key (productId)`, `a user is deleted by its key (userId)`, the password stored as its verifier, an item's purchase that does not bring its items.
- These forms stay as they are, and the forms of the platform of [ADR 0113](0113-small-choices-settled-by-the-better-form.md) take them in:
  - `Field.setSilently` on a field that holds scopes throws `IllegalArgumentException`: the field is passed as a property reference, an argument (`setSilently(scope::x, value)`).
  - `CubeApplication.await` takes a coroutine's `Deferred`, and waits only in the coroutine of an action, which `runAction` marks in its context.
  - A presenter released unbinds only the events of its own scope that it bound (`AbstractPresenter.markReleased`): a segment's or a row's scope goes with its presenter, and its guard runs nothing after.
  - A field that the views must not set is a property with an `internal set`, which only the framework's module may set (the dialog's title and message), not a sealed field.
  - Optional arguments are parameters with defaults (`Dialogs.confirm`, `CubeIntent.getParameterAs…`), not overloads.
  - The configuration is one file, `config/application.toml`, local to the work directory and not versioned; its model is `application.example.toml`. There is no second file over it.
  - The image cache keeps the original and each resized image, and the image route uses it.
  - The columns of `EN_USER_SESSION` keep their order: a column's place has no effect on a query that names it.

## Consequences

- A caller that compares a checkout's purchase it recorded with the row read back sees the same instant.
- Code that imported `br.com.wdc.store.domain.exception` imports `br.com.wdc.framework.domain.exception`.
- `AbstractPurchaseRepositoryTest` (`insertForCheckout_withoutADate_givesBackTheInstantTheColumnKeeps`, `insertForCheckout_ofAnInstantFinerThanTheColumn_givesItBackCutToTheMicrosecond`) and `StoreLoginTest` (`aLoginWithANoBreakSpaceAround_isTheSameLogin`, `aLoginOfOnlyNoBreakSpaces_isNotRecognized`) cover it.
