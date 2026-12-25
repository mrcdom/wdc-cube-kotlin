# 0118. The message catalog and the API document say more

- **Date:** 2026-12-24
- **Status:** Accepted

## Context

A review of 2026-12-24 found:

- The message generator (`GenerateMessages.check`) refused a key missing or extra in a language, a placeholder of a type not known or of another type in another language, and two keys that make one accessor. It did not refuse a key that is not dotted camelCase words, nor one placeholder written with two types in one text, where the last one silently won.
- Several schemas of the API document said less than the code does: the sign-in challenge (made-up parameters for an unknown user), the credentials (the password never leaves the client), the tokens of a sign-out, the roles (in alphabetical order, checked again by an action that asks for one), a purchase line (its price is not sent), a receipt (the signed-in user's, its total the sum over its lines of price times quantity). Prices said "dollars". `ApiErrorBody.message` said "for a log", though it is also the detail a refused request shows.

## Decision

- **The generator refuses a key that is not dotted camelCase words** (`cart.title`, `error.home.loadFailed`), and **a placeholder with two types in one text**: the accessor takes one parameter for each name.
- **The API document describes what the code does**, in the fuller words where they are true of it: the schemas above, "US dollars" for every price field, and `ApiErrorBody.message` as "What went wrong: the failure's own text, or the detail of a refused request". `docs/openapi.json` is generated again.

## Consequences

- A catalog with a key such as `Cart.Title` or `cart-x`, or a text with `{n,number}` and `{n}`, no longer generates.
- Only descriptions changed in `docs/openapi.json`: no path, schema or field.
- `MessagesCatalogTest` (`aKeyThatIsNotDottedCamelCaseWords_isRefused`, `aPlaceholderOfTwoTypesInOneText_isRefused`) and `OpenApiSpecTest` cover it.
