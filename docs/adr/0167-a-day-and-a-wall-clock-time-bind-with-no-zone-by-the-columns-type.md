# 0167. A day and a wall-clock time bind with no zone, by the column's type

- **Date:** 2026-12-30
- **Status:** Accepted. Amends [0142](0142-a-mapping-reads-a-day-and-a-wall-clock-time-as-they-are.md) (`WallClock` gives way to `Zoneless`, given by the column) and [0158](0158-an-update-sets-the-columns-whose-fields-changed.md) (a conversion receives null; an expression is set with `putExpression`). Amended by [0177](0177-an-insert-writes-the-fields-it-carries.md): the mapping's insert, and the H2 insert past jOOQ, are gone; `NewColumns` binds and cuts as `ChangedColumns` does; `GenerateJooqSchema` also gives every binary column `Binary.BytesBinding`. Amended by [0178](0178-a-value-is-a-value-and-a-projection-a-shape.md): every blank of a type's name in `GenerateJooqSchema` is `\s`, the wall-clock types' long form too.

## Context

[0142](0142-a-mapping-reads-a-day-and-a-wall-clock-time-as-they-are.md) bound a `LocalDateTime` with no zone (`WallClock`) on the paths of the framework: the mapping's insert, the criteria and the aggregates. Four gaps stayed:

- **A day was not covered.** jOOQ binds a `LocalDate` through `java.sql.Date`, which counts the days before 1582 in the Julian calendar: `0001-01-01` came back as `0000-12-29`.
- **The columns had jOOQ's own types.** The generated tables (`SQLDataType.LOCALDATETIME(6)`) and `AuthTables`, so an update through `ChangedColumns` and a condition written by hand bound a `LocalDateTime` through `java.sql.Timestamp`, in the JVM's zone: a time in that zone's daylight-saving gap (`2026-03-29T02:30` in Berlin) was written an hour later.
- **The guard on dates ran only where the mapping called it.** Cutting to the microsecond and refusing years outside 1 to 9999 were helpers of `DataGuard`; the listener looked only at text and floating numbers. A value set by hand, `9999-12-31T23:59:59.999999999`, was rounded up by the database to the year 10000, which no reader parses.
- **A conversion of `ChangedColumns` never saw null.** A null field was written as null, so a `NOT NULL` column could not be given its default (an empty text, a zero) from it.

## Decision

- **`Zoneless`** (`framework-jooq`) replaces `WallClock`:
  - **two types.** `DAY` is a `DATE` read as a `LocalDate`, and `WALL_CLOCK` is a `TIMESTAMP(6)` read as a `LocalDateTime`.
  - **how they bind.** Both bind with `setObject` and read with `getObject` of the `java.time` class, which take no zone and no calendar, on H2 and PostgreSQL alike. An inlined value is written as `date '…'` or `timestamp '…'`, with its seconds always; a bind value is typed, `cast(? as …)`, unless the cast mode says never.
  - **the helpers.** `value(day)` and `value(dateTime)` make bind values. `of(field)` gives a field of either type these bindings, unless it has them already.
- **The column carries the type.** `GenerateJooqSchema` gives every `DATE` and `TIMESTAMP` column (without time zone) these bindings, and `AuthTables` declares its `TIMESTAMP` columns with `WALL_CLOCK`. Whatever uses such a column binds through them: an insert, an update, a criterion, a condition written by hand. The mapping's insert, the criteria, the aggregates and `ChangedColumns` take a column declared another way through `Zoneless.of`.
- **The listener of `DataGuard` guards every bind value of a date or time.** It cuts a `LocalDateTime`, `OffsetDateTime`, `Instant`, `LocalTime` or `OffsetTime` at the microsecond, never rounding up, and rewrites the bind value: no parameter carries more, and the database would round the rest (`9999-12-31T23:59:59.999999999` into the year 10000). It refuses a `LocalDate`, `LocalDateTime`, `OffsetDateTime` or `Instant` outside the years 1 to 9999. The values of a batch are checked, not cut, and a `LocalDate` is checked, not cut. The guarded insert of H2, which runs on JDBC, cuts and checks its values the same way.
- **A value written is cut at what its column keeps; a value compared stays whole.** A `TIMESTAMP(0)` column would round `2026-12-30T23:59:59.7` into the next day, so a write the framework builds cuts each value at the fractional digits the column's type declares (`TIMESTAMP(0)`: the second; `TIME(3)`: the millisecond; 6 at most, and 6 when none is declared): `ChangedColumns` and the mapping's insert, which the H2 guarded insert takes too. `Zoneless.of` keeps the digits a column declares. A write made by hand with jOOQ passes its value through `DataGuard.cut(value, column)`. The listener cannot tell a written value from a compared one, since jOOQ does not say which part of the statement a bind value comes from, so it does not cut at the column's digits: a criterion `at >= 10:00:00.5` on a `TIMESTAMP(0)` column would become `at >= 10:00:00` and find the 10:00:00 row, and `<`, `=`, `<>` and `IN` would change too. The database compares the whole value correctly.
- **`ChangedColumns`:**
  - **a conversion receives null.** `set(column, field, convert)` hands it the field's value, null included; a conversion that has nothing to do with null gives it back. `setIfNotNull` still leaves the column as it is.
  - **values stay values.** Every value is bound as a value of its column (`DSL.val(value, Zoneless.of(column))`), so a value is never taken for an expression. An expression is set with `putExpression(column, expression)`. `put(column, value)` takes values only, and so does `setAll`.

## Consequences

- `WallClock` (new in 0.6.0) is gone. A condition written by hand on a generated column needs nothing; on a column declared by hand it takes `Zoneless.value(at)` or `Zoneless.of(column)`.
- An application regenerates its jOOQ classes to give its columns the bindings. The Store's are regenerated: it has no `DATE` column, and its `TIMESTAMP` columns name `Zoneless.WallClockBinding`.
- `framework-auth` depends on `framework-jooq` (`api`).
- `put(column, expression)` no longer compiles on a typed column: an expression is set with `putExpression`. On an untyped column (`Field<Any?>`) it would compile and bind the field object as a value, which fails.
- `DatesTest` and `ChangedColumnsTest` run on H2 and on PostgreSQL; `DataGuardTest` and `GenerateJooqSchemaTest` on H2:
  - `DatesTest` and `ChangedColumnsTest` cover `0001-01-01` and the Berlin gap through the insert, the update, a criterion, an aggregate and a condition written by hand, on a table declared as the generator writes it and on one declared with jOOQ's own types;
  - `ChangedColumnsTest` covers the guard's cut and refusal, and a conversion that turns null into a default;
  - `DataGuardTest` covers each type, and the digits a type declares;
  - `DatesTest` writes the last second of a day in a `TIMESTAMP(0)` through the mapping, through `ChangedColumns` (in `ChangedColumnsTest`) and by hand with `DataGuard.cut`, and reads the same day; `aComparison_isMadeWithTheWholeValue_notCutAtTheColumnsDigits` compares with `>=`, `<`, `=`, `<>` and `IN` against 10:00:00.5;
  - `GenerateJooqSchemaTest` shows which columns get the bindings.
