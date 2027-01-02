# 0171. The presenters run the actions, and the repository keeps the images

- **Date:** 2026-12-30
- **Status:** Accepted. Amends [0047](0047-the-repositories-are-not-served-over-http.md), [0113](0113-small-choices-settled-by-the-better-form.md) and [0117](0117-the-stores-small-forms-and-what-stays-as-it-is.md) (the image cache is the product repository's), and [0046](0046-the-sign-in-is-an-action-and-every-app-holds-an-api-session.md), [0050](0050-a-load-runs-off-the-turn-of-the-actions.md), [0066](0066-the-runner-renews-the-session.md), [0081](0081-the-stores-screens-and-schema-take-clearer-names.md) and [0099](0099-a-presenter-reads-an-actions-failure-by-its-code.md) (`StoreActionCalls` is gone, and a presenter runs an action itself).

## Context

The review of [0169](0169-small-forms-settled-by-the-review-of-the-deviations.md) weighed the Store, and these forms did not pass:

- The presenters called the actions through extensions on `StoreApplication` (`StoreActionCalls`). The extensions turned the API's refusals into exceptions of their own, which a presenter then turned back (`ApiException(NOT_FOUND)` rebuilt for its message). The page of the purchases went from 1 to 0 and back. The cart's commit depended on the whole application.
- The rule of a valid price and of a valid image sat in the contract (`isValid`), which no client called, while the server checked it again.
- The image route filled the cache of the product images, originals and resized ones, while the repository only dropped them. Two owners for one cache.
- The tests of the framework's JSON reader and writer lived in the Store's suite.
- The row cap of the Store's lists was a literal in three places; a class only the tests used lived in the domain; the seed's dates were arrays of numbers.

## Decision

- **A presenter runs an action itself**, `app.actions.run(...)`, and reads the API's error code (`caught.error`): one vocabulary of failure. `signOutIfChanged` is the `RootPresenter`'s, and `CartManager.commit(actions)` takes the runner. `StoreActionCalls` is gone.
- **The rule of a valid price and image is the implementation's** (`ProductPriceUpdateImpl.isValid`, `ProductImageUpdateImpl.isValid`). The product presenter still checks a file's size and type before it reads it, so the user is told at once without sending a file the server would refuse.
- **The product repository keeps the images.** `ProductRepository.fetchImage(productId, size)` reads the cache outside a transaction, and on a miss reads the database and keeps the original and each size it scaled. Inside a transaction it reads the database and keeps nothing. The route only parses the request and answers with the ETag. The cache's limit, its LRU and the notice to the other instances stay as they were.
- **The JSON tests are the framework's**, split by subject in `framework-commons`.
- **`StoreApi.MAX_ROWS`** names the cap, and a test holds it equal to `RowCap.MAX_ROWS`. `ScramChallenge` moved to the tests, and the seed's dates are `LocalDateTime`s.

## Consequences

- A test drives an action as a presenter does, with no helper between.
- An instance that scales an image keeps it for the next read, and a change on another instance still drops it there.
