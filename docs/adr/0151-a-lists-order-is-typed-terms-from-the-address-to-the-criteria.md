# 0151. A list's order is typed terms, from the address to the criteria

- **Date:** 2026-12-30
- **Status:** Accepted; amends [0149](0149-a-scopes-enum-keeps-its-constants-in-the-view-contract.md) (what the contract types)

## Context

The Store's criteria order by a provisioned ordering: one enum constant that is a whole order (`ProductCriteria.OrderBy.CHEAPEST_FIRST`), which the repository turns into columns and a tie-breaker by key ([architecture-persistence.md](../architecture-persistence.md), "Ordering"). A grid that sorts by its columns, one or more, each with a direction, does not fit one constant: its order is a list of terms (`unitPrice:desc,name`).

Nothing in the framework knew such an order, so an application would carry it as a text, and each layer would read it again by rules of its own: the view would build the text, the place's keys would split it and check each field against a list of their own, the action's contract would take a list of texts, and the implementation would split it once more and turn each field into the criteria's with a `when` over texts. A list's fields would be written three times, kept in step by hand, and a field left out of a `when` would fall to its `else`, another order, with no error.

The address has the same need for any enum (a record's tab, a report's period): it is the user's to type and keep, so it reads what it does not know as none, and its codes read as words, some of them kept from older addresses (`7d`). `CubeIntent` had no reader or writer for an enum at all.

## Decision

- **A term is `SortTerm<F : Enum<F>>(field: F, descending: Boolean = false)`**, a data class of `framework-commons` (`br.com.wdc.framework.commons.lang`): the one type of the criteria, the actions' contract, the scopes and the Kotlin/JS client. `SortTerm.asc(f)` and `SortTerm.desc(f)` make one; `wire` is `NAME` or `NAME:desc`, `code` the address's form.
- **Each layer has its enum of the fields, and they keep the same names.** The criteria's (server side) is the repository's to turn into `ORDER BY`, as any field of the criteria, the key last. The contract's travels. `terms.asFieldsOf<Target>()` goes from one to the other by name, with no `when`; a name the target lacks is the application's mistake (`IllegalStateException`, which the API answers as `api.INTERNAL`), found the first time a term of that field is used, which a test of the list's fields does.
- **An action takes an order with `sortList(name, Fields.entries, max, doc)`** (`ActionContract`), a query parameter sent once per term: `?sort=UNIT_PRICE:desc&sort=NAME`, by the contract enum's names, a term without a direction ascending (`:asc` may be said). A field the enum does not have, another direction, spaces around a term or more than `max` terms is `api.INVALID_INPUT` (400), before the implementation: the API takes exactly what its pattern says. `ParamType.sortOf(fields)` is the term's type, with a `pattern` made of the enum's names (`^(UNIT_PRICE|NAME)(:(asc|desc))?$`), and `ActionParam.upTo(n)` bounds any list parameter (`maxItems`). The OpenAPI document writes the parameter as an array of strings with `maxItems`, each item with its `pattern`.
- **The view contract carries a term.** A scope's field of terms goes out as `{"field": "NAME", "descending": true}` (`Scope.write`), and the enum of its fields is a type of the contract as any other ([ADR 0149](0149-a-scopes-enum-keeps-its-constants-in-the-view-contract.md)). TypeScript types it `{ field: ProductSort; descending: boolean }`; Kotlin/JS reads it as the framework's own `SortTerm<ProductSort>` over the generated enum (the client has `framework-commons` through the bridge), and leaves out a term whose field it does not know. An event's value of terms is sent as their names, comma-separated (`UNIT_PRICE:desc,NAME`), and read with `FormParam.asSort<Fields>(name)`: absent, `null` or `""` is no terms; a term that does not read, or more than `FormParam.MAX_SORT_TERMS` (16), is the client's mistake (`ClientInputException`).
- **The address writes an enum's constant by its code.** The code is the name in lower camel case (`CUSTOMER_REVIEWS` → `customerReviews`, `UNIT_PRICE` → `unitPrice`). An enum whose codes must be others implements `Coded` (`framework-commons`, `val code: String`) and gives each constant its own (`DAYS_7("7d")`). `CubeIntent.setParameter(name, constant)` writes it and `getParameterAsEnum<Type>(name, default)` reads it, a code no constant has being the default. A term goes by its field's code: `setSortParameter(name, terms)` writes `unitPrice:desc,name`, and `getParameterAsSort<Fields>(name, max)` reads it, dropping what does not read and a field met a second time, and keeping at most `max`.
- **A provisioned ordering stays** where a screen offers a few whole orders (the Store's `OrderBy`); terms are for a list that sorts by the fields it shows. Either way the repository breaks a tie by the key.

## Consequences

- A list's fields are its contract's enum: a field added to it and not to the criteria's fails the first time it is used, and a view that names one it does not have does not compile.
- Reading `field:dir` is the framework's, once for a request, once for an event, once for the address; each refuses or drops by the rule of its place: the API and an event refuse (400, `ClientInputException`), the address, the user's to type, drops.
- The Store does not change: its lists offer provisioned orderings, and its contract, its OpenAPI document and its addresses stay as they were.
- `GenerateViewContract.WireType` has one more case, `SortOf`: code that switches over the wire types needs the branch.
- `CubeIntent.setParameter` has an overload for an enum: an enum given to it now goes by its code, where it went by its `toString()`. A `null` argument resolves to the new overload, which takes the parameter away as before.
- `ParamType` has `pattern` and a constructor that takes it; the one without stays.

## Alternatives considered

- **One text per order** (`?sort=UNIT_PRICE:desc,NAME`): the same text as the address, but a second way of sending a list next to `queryList`, and the OpenAPI document could only describe the whole text.
- **`Coded` always** for an enum in the address: nothing implicit, but every enum would write its codes by hand, a list's fields too.
- **The name lowered** (`unit_price`): one rule and no interface, but addresses already kept (`7d`, `unitPrice`) would no longer open.
- **A term type generated into each client**, as each structure is: the Kotlin/JS client already has the framework's, which a view also uses to build an order, so a second class would be one more to convert to. TypeScript has no runtime of the framework, and an inline object type says all a term is.
