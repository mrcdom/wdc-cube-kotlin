# 0053. An action's failure is shown by the text of its code

- **Date:** 2026-12-21
- **Status:** Accepted. Builds on [0045](0045-an-action-is-a-rest-route-declared-in-a-contract-module.md); amends [0021](0021-ui-texts-in-one-catalog.md) and [0041](0041-an-unexpected-error-is-a-counted-toast.md) (an action's failure is no longer shown by its cause's message); follows the Java Store's `ApiErrorMessages`; amended by [0054](0054-a-failure-the-action-does-not-declare-is-api-internal.md): a code the action does not declare reaches the toast as `api.INTERNAL`, with its text; amended by [0099](0099-a-presenter-reads-an-actions-failure-by-its-code.md): a presenter reads the code, with no exception made for it

## Context

An action answers a failure as a code (`subject.NAME`, such as `purchase.INVALID_ITEM`), with params and a message ([0045](0045-an-action-is-a-rest-route-declared-in-a-contract-module.md)). The message travels in the failure's body, but it is meant for a log (`ApiError.message`): it is in English and may say what the user should not read. The presentation turned codes into texts case by case: the product screen mapped `product.INVALID_PRICE` and `api.FORBIDDEN` to catalog keys of its own (`error.productPriceInvalid`, `error.productPriceForbidden`), and a code no presenter handled reached the root's toast as "Unexpected error: " followed by the server's English message, in every language. A new error had no text until some presenter wrote one.

## Decision

**Each code has a text in the catalog, under a key made from the code.** `ApiErrorMessages` (`:store-presentation`) makes the key: `apiError.` + the subject + `.` + the name in lower camel case (`purchase.INVALID_ITEM` is `apiError.purchase.invalidItem`). `ApiErrorMessages.of(failure)` is the `Message` of a failure, its params as the arguments. The catalogs (`messages.<language>.json`, [0021](0021-ui-texts-in-one-catalog.md)) hold a text for each of the common errors (`Api.Error`) and for each error the Store's actions declare.

**The root's toast shows it.** `RootPresenter.unexpectedError` looks for an `ApiException` among the failure and its causes; when there is one, the toast is its code's text, in the user's language. Any other failure stays "Unexpected error", with the cause's message when it has one.

**A presenter that shows a failure on its screen uses the same text.** The product screen's refused price is `ApiErrorMessages.of(caught)`, for `product.INVALID_PRICE` and for `api.FORBIDDEN`; the two keys of its own are gone. A failure the presentation turns into an exception of its own (a product or a receipt not found, a cart the server refuses, wrong credentials, a lost session, a server away, too many attempts) keeps the screen's own message: it speaks of what the user was doing on that screen.

**`ApiErrorTextsTest` (`:store-tests`) fails for an error without its text.** The errors come from the actions themselves: `Api.Error` and the errors of every contract in `StoreApi.ALL`. It checks every language; a text missing in one language only is already `MessagesCatalogTest`'s failure.

## Consequences

- A new error declared by an action does not pass the build until each language has its text.
- The server's message of a declared code does not reach the user. The presentation's exceptions for a lost session and for too many calls carry the action's failure as their cause, so that they too reach the toast by its code's text.
- A code the action does not declare is a fault of the server: over HTTP the client answers it as an `IllegalStateException` that names it, and the toast shows it as an unexpected error, with that text.
- The common errors' texts carry no placeholder. `api.TOO_MANY_REQUESTS` may come without its `seconds`, and the catalog's placeholders are plain (`{name}`, left as it is when not given). The presentation shows too many sign-in attempts with the seconds through its own exception, as before.
- The generator makes a factory per key, as for any key (`Message.apiErrorPurchaseInvalidItem()`); the presentation uses `ApiErrorMessages.of`, and the tests use the factories to say which text they expect.

## Alternatives considered

- **A table written by hand, from each `ApiError` to a factory of the catalog.** It needs no naming rule, but each new error needs a line in the table besides its text, and it differs from the Java Store.
- **A blocking error that takes the user to the home.** An error listed by the screen becomes a warning alert, and closing it navigates away. No screen of the Store has such an error once it is open: a navigation that fails is undone and stays where it was. It waits for a screen restricted by role.
