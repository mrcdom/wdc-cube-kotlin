# 0155. Pages count from 1 where a person reads them

- **Date:** 2026-12-30
- **Status:** Accepted; amended by [0166](0166-the-purchases-api-counts-its-pages-from-1.md) (the API counts from 1 too); amended by [0159](0159-a-page-past-the-last-is-the-last.md) (the purchases panel shows the page it is answered, and the presenter no longer counts pages)

## Context

The Home's purchases panel counted its pages from 0, as the API and the repositories do: the address of the second page was `home?hm-page=1`, the panel's `page` was 1, and each view added 1 to show "Page 2 of 3" and compared with `totalPages - 1` to stop at the last. An address is what a person reads and types, and every view repeated the same shift, each with a chance to miss it.

The number of pages was counted in each view too, each its own way (`(total + size - 1) / size`, or a `ceil` over doubles); the first overflows for a total near the largest `Int`.

## Decision

**A page counts from 1 in the address, in the scope and in the presenter, as a person counts.** The API's and the repositories' pages stay counted from 0: they are offsets for programs, and the presenter converts at the call (`app.fetchPurchases(page - 1, …)`).

- **In the address**, `CubeIntent.setPageParameter(name, page)` writes a page, and leaves out the first, so the address of the first page names none; `getParameterAsPage(name)` reads one, and gives the first for none and for a text that is no page (`0`, `-2`, `x`, `1.5`). A number too large for an `Int` is `Int.MAX_VALUE`, so every page past the list, however large, comes to the same: the list's last, which the list brings it back to (`PageCount.clamp`). An address is the user's to type: a page that is none or too large is never an error.
- **`PageCount(total, size)`** (`framework-commons`) counts the pages of a list without overflow (`pages`, at least 1: an empty list has one, empty page), brings a page within them (`clamp`) and gives a page's offset (`offsetOf`); `PageCount.pagesOf(total, size)` is 1 while the size is not known (a panel's page size is `-1` until its view measured itself, and a view draws before that). The presenter and every Kotlin view of the Store count their pages with it.
- **The Store's purchases panel**: `PurchasesPanelScope.page` starts at 1; `HomeKeys.purchasesPage` reads and writes it from 1; the presenter brings a page asked below the first to the first and one past the last to the last, as before. The views show `page` as it is, enable "previous" past the first and "next" before the last, and send `page ± 1`. `hm-page=2` is the second page.
- **An event's page that is none** (the view sends `0` or `-3`) is the first, as an address's; one the view does not name changes nothing.

## Consequences

- An address saved before this change points one page further (`hm-page=1` was the second page; it is now the first, and the address drops it). The Store's addresses are not bookmarks of record: nothing else follows.
- The API's `page` stays "from 0" in its contract and in the OpenAPI document: a program that pages through it is not a person, and changing it would break its clients for nothing.
- Every view of the Store (Compose, the native web, Android and iOS views, both React clients) changed the same way, and the stress client turns pages 1 to 3.

## Alternatives considered

- **From 1 in the address only**, the scope and the views from 0 (each view adding 1 to show it). The shift would stay in every view, which is what this record removes.
- **From 1 in the API too.** See Consequences.
