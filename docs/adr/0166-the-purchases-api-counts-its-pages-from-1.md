# 0166. The purchases API counts its pages from 1

- **Date:** 2026-12-30
- **Status:** Accepted. Amends [0155](0155-pages-count-from-1-where-a-person-reads-them.md) (the API's page) and [0159](0159-a-page-past-the-last-is-the-last.md) (the page answered).

## Context

[0155](0155-pages-count-from-1-where-a-person-reads-them.md) counted a page from 1 in the address, the scope and the presenter, and kept the API's `page` from 0, as the repositories' offset: the presenter converted at the call (`fetchPurchases(asked - 1, …)`, then `page.page + 1`). So `GET /api/purchases?page=1` was the second page, while the Home's `hm-page=1` was the first. Whoever reads the API reads the same pages a person does, and two counts for one list is one conversion too many, done at the call where it is easy to forget.

## Decision

- **`PurchasesPageQuery.page` counts from 1**, as the address and the panel do: `1` when absent, the last when past it, `api.INVALID_INPUT` below 1 (`page is at least 1` at the door; `page from 1, pageSize from 1 to 1000` in the implementation). The page answered (`PurchasePage.page`) counts from 1 too.
- **The implementation converts, once:** `fetchPage(criteria, action.page - 1, …)` and `page.page + 1`. The repositories' `Page` stays counted from 0: it is an offset, the code's, not what a person reads.
- **The presenter calls the action with the page it shows** (`fetchPurchases(asked, …)`). `fetchPurchases` answers a `Page`, from 0 as every `Page`, and the panel shows `page.page + 1`.

## Consequences

- A client of the API that asked `page=0` for the first page is refused: the API changes for its clients, in 0.6.0's Store, which no published client uses.
- The OpenAPI document (`docs/openapi.json`) says "from 1", with a minimum of 1.
- The tests: `StoreActionsTest` (a page of 0 is refused), `StoreActionsRestTest` (`page=0` answers `page is at least 1`), and the service and live tests ask from page 1.
