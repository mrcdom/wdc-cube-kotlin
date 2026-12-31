# 0178. A value is a value, and a projection a shape

- **Date:** 2026-12-31
- **Status:** Accepted. Amends [0158](0158-an-update-sets-the-columns-whose-fields-changed.md) and [0177](0177-an-insert-writes-the-fields-it-carries.md): `ChangedColumns` and `NewColumns` refuse a part of a query given as a value. Amends [0167](0167-a-day-and-a-wall-clock-time-bind-with-no-zone-by-the-columns-type.md): `GenerateJooqSchema` writes the blanks of a type's name as `\s`, in the expression of the wall-clock types too.

## Context

A review of the framework against the rules its records state found five places where the code kept a rule only in part:

- **A part of a query could go in as a value.** `ChangedColumns` and `NewColumns` have two names for what a column gets: `put` for a value and `putExpression` for an expression, "so that no value of an untyped column is taken for an expression". But nothing refused a part of a query given by the name meant for a value. On a typed column, `put` and `set` do not type-check with one; `setAll`, whose values are `Any?`, and `put` on an untyped column do. jOOQ then bound it as a value of the column's type:
  - an untyped column got the object itself, which the driver refuses;
  - a text column got the expression's SQL text;
  - a number column got `NULL`, since that text does not parse.
  
  A bind value made with `DSL.val` was taken for its value.
- **A projection could be changed.** `ProjectionList` is the shape of a collection in a projection: one item, its criteria and its slice. It was a `MutableList`, so a repository or a test could add to a shape, or empty it. The WDC Store's `Purchase.items` was typed `MutableList` too, although no code changed it.
- **A log line could carry what a client sent whole.** A form value the client sent that does not convert is named in the failure, which goes to the log. A day, a moment and a time cut the client's text at 40 characters, with no mark of the cut. A whole number, an enum's constant and an order's term repeated it whole: the number through the message of the parser's own exception.
- **One type expression matched nothing.** jOOQ reads the expression of a forced type with `COMMENTS`, so a blank in it is ignored ([0177](0177-an-insert-writes-the-fields-it-carries.md) writes the binary types so). The wall-clock types' expression had `TIMESTAMP … WITHOUT TIME ZONE` with plain blanks, so that alternative matched no name. No column was left out because of it. jOOQ matches a forced type against several names of a column's type: for a PostgreSQL `TIMESTAMP` they are `timestamp without time zone` and the column's `udt_name`, `timestamp`, and the first alternative takes the second. But no test generated a PostgreSQL schema with a date or a moment, so nothing showed it.
- **A migration step's moment was written whole.** `MigrationRunner` writes the moment each step ran on JDBC, past the data guard, and wrote it whole, nanoseconds included. Every other moment the framework writes is cut at the microsecond ([0167](0167-a-day-and-a-wall-clock-time-bind-with-no-zone-by-the-columns-type.md)).

## Decision

- **A value is never a part of a query.** `ChangedColumns` and `NewColumns` refuse a jOOQ `QueryPart` given as a value: an expression, a subquery, or a bind value made with `DSL.val`. The refusal is an `IllegalArgumentException` that names the column and says that an expression goes by `putExpression`. The check is in the one function that binds a value, so every path but `putExpression` keeps it:
  - in `ChangedColumns`: `set`, `setIf`, `setIfNotNull`, `setAll` and `put`;
  - in `NewColumns`: `set`, `setAll` and `put`.
- **A projection is a shape.** `ProjectionList` is a read-only `List`, made with its one item by its constructor. A slice of its own is another `ProjectionList`. `withLimit` and `withOffset` still answer a copy, deprecated as before. The WDC Store's `Purchase.items` is a `List`. The Store's domain has relations by list only, so no set of its own is added.
- **The client's text is quoted, cut short.** `FormParam` names a value it cannot read through one helper, used for a whole number (`asInt`, `asLong`), a day, a moment, a time, an enum and an order. The text goes in quotes, cut at `FormParam.QUOTED_MAX` (40) characters with `…` when it is longer. A short text goes whole. A whole number's failure does not keep the parser's own exception as its cause, since that exception's message carries the text whole; a test looks for the text along the whole chain of causes.
- **Every blank of a type's name is `\s`.** `GenerateJooqSchema` keeps its three expressions in constants:
  - `DATE_TYPES`;
  - `TIMESTAMP_TYPES`, whose long form is `TIMESTAMP\s+WITHOUT\s+TIME\s+ZONE`;
  - `BINARY_TYPES`.
  
  A test matches each constant, compiled with `COMMENTS` as jOOQ compiles it, against the long names. Another generates a PostgreSQL schema with a day, two wall-clock times, a moment with a time zone and a time of day, as one already does on H2. The day and the two wall-clock times take the zoneless bindings, and the other two take none. That second test passes with either expression, since the first alternative takes the columns.
- **A migration step's moment is cut at the microsecond**, in UTC, as the column keeps it.

## Consequences

- A part of a query given by `put` or `setAll` fails when the list is built, not in the database or as a column written with its SQL text or `NULL`. A bind value made with `DSL.val`, which went in before as its value, is refused too: the value goes by `put` as it is.
- Some code no longer compiles:
  - code that adds to, removes from or clears a `ProjectionList`;
  - a relation typed `MutableList` that is given one.
  
  The framework and the WDC Store changed no projection's list; the Store's `Purchase.items` is a `List` now.
- A log line keeps at most 40 characters of a whole number, a day, a moment, a time, an enum's constant or an order's term the client sent. A decoder of the application's own (`FormParam.of`) says in its failure what it chooses.
- The public API changes:
  - `ProjectionList` is a `List` (`framework-domain`). On the JVM it still answers `java.util.List`'s mutators, which throw `UnsupportedOperationException`, so a Java caller compiles and fails when it runs. On JS it no longer has `asJsArrayView`.
  - `FormParam.quoted` is internal, published to the inline `asEnum` (`framework-cube`).
- A PostgreSQL schema generated before this change binds the same columns: nothing to generate again.
