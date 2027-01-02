# 0159. A page past the last is the last

- **Date:** 2026-12-30
- **Status:** Accepted; amended by [0166](0166-the-purchases-api-counts-its-pages-from-1.md) (the purchases API answers its page from 1); amends [0141](0141-queries-get-an-ambient-folded-text-counts-aggregates-and-joins.md) (item 3) and [0155](0155-pages-count-from-1-where-a-person-reads-them.md) (the Store's purchases panel)

## Context

`ReadOnlyRepository.fetchPage(criteria, page, pageSize)` answered a page past the last row empty, with the real total, and the page as it was asked. A list keeps its page in the address and across changes of its rows: an address kept from before, a panel that now fits more rows a page, or rows gone since all ask a page past the last. Each caller that shows a list then counted the pages from the total and asked again for the last one: the Store's Home did, a second `PurchasesPageQuery`, and every other list would have to repeat it.

## Decision

**`fetchPage` answers a page past the last as the last one, and with no row at all the first, empty; `Page.page` says which page it is.** A page that is there is asked once, as before. Only a page that comes back empty, is not the first, and has rows counted is asked again, from the total: the last page, `(totalItems - 1) / pageSize`. A page whose offset does not fit an `Int` is only counted, and then answered as the last one too; no query is asked with a wrapped offset. Rows gone between the two leave the second answer as it comes.

Over a repository whose `fetchAndCount` is one statement (`JsonQuery.fetchAndCount`), a page in range takes one statement, and a page past the last three: the empty slice, its count, and the last page.

The pages stay counted from 0 in the repositories and the API ([0155](0155-pages-count-from-1-where-a-person-reads-them.md)). The Store's `PurchasesPageQuery` answers the last page past it (its `page` param and `PurchasePage.page` say so in the API document), and the Home's presenter shows the page it is answered, `page.page + 1`, with no count of its own and no second call.

## Consequences

- A list shows a page for any page it asks, and no caller counts first to bring its page into range.
- `Page.page` may differ from the page asked: a caller that compares them learns that the page was past the last.
- The Store's Home asks one `PurchasesPageQuery` for a page past the last, where it asked two.
- A program that pages through the API until an empty page now stops at `totalPages` instead (the answer's `page` stops growing); the Store's views read `totalPages`.

## Alternatives considered

- **The last page in two statements past the last**: a second statement with the last page and its total, its offset worked out in SQL from the count. One statement fewer on a path an address kept from before takes, for a `fetchPage` of its own in `JsonQuery` that every repository overrides beside `fetchAndCount`.
- **Keep the empty page and let each presenter ask again**: what the Home did; every list repeats it, and a page past the last costs a round trip to the server.
