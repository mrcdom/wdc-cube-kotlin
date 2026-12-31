# 0142. A mapping reads a day, a wall-clock time and a time of day as they are

- **Date:** 2026-12-30
- **Status:** Accepted; amended by [0167](0167-a-day-and-a-wall-clock-time-bind-with-no-zone-by-the-columns-type.md) (`Zoneless`, given by the column, in place of `WallClock`); amended by [0177](0177-an-insert-writes-the-fields-it-carries.md) (the mapping's insert is gone: `NewColumns` cuts a value at its column's digits, and `DataGuard` refuses the years)

## Context

A domain has plain days (a release, a due date), wall-clock times with no zone (when a title entered a catalog, a note) and times of day (opening hours, the hour of an event): `LocalDate`, `LocalDateTime` and `LocalTime`, kept in `DATE`, `TIMESTAMP` and `TIME` columns. `JsonQueryBuilder` mapped a `DATE` (`addDay`), but no `TIME`, and `addLdt`, whose name says a `LocalDateTime`, mapped a `TIMESTAMP` to an `OffsetDateTime`, read as UTC. A wall-clock time read as an instant takes a zone it never had. And `addDay` was typed `DATETIME` to the readers of a mapping, so `distinctValues` refused the days of a `DATE` field as if they were timestamps.

## Decision

1. `addLdt` maps a `TIMESTAMP` column to a `LocalDateTime`, and `addTim` a `TIME` column to a `LocalTime`, each with the column as `{ t -> column }` or `{ t, ctx -> column }`, as `addDay` does for a `DATE`. Their JSON is the ISO form (`2026-01-15`, `2026-01-15T09:30:00.000001`, `08:00:00`), read back exactly to the microsecond. The insert cuts a `LocalDateTime` and a `LocalTime` to the microsecond, never rounding up, and refuses a `LocalDateTime` outside years 1 to 9999 (`DataGuard.timestamp`, `DataGuard.time`, as `addIlt` does for an instant): rounded by the database, `9999-12-31T23:59:59.999999999` would be year 10000 and `23:59:59.9999999` would be `24:00:00`, which no reader parses back, and every read of the table would fail. The date and time adders take `java.time`'s types (`addIzt` and `addIlt` take a `kotlin.time.Instant`). The name `addDay` stays; every adder has three letters (`I64`, `Str`, `Day`, `Ldt`, `Tim`, `Utc`…), so the fields of a mapping line up.
2. What `addLdt` did, an instant kept in a `TIMESTAMP` as UTC read as an `OffsetDateTime`, is `addUtc`. That meaning was published in 0.5.0; it is renamed rather than kept, because the name now means what it says, and the erased signature leaves no room for both on the JVM. A mapping that used `addLdt` with an `OffsetDateTime` stops compiling, instead of reading a different value.
3. **A wall-clock time is bound as it is** (`WallClock`). jOOQ 3.21 binds a `LocalDateTime` as a `java.sql.Timestamp` (`Timestamp.valueOf`), through the JVM's default zone: a time in that zone's daylight-saving gap (`2026-03-29T02:30` in Berlin) was written an hour later on PostgreSQL, and not found by a condition on H2. `WallClock.TYPE` binds it with `setObject(LocalDateTime)` and reads it with `getObject(LocalDateTime)`. The insert of a mapping, `CriterionTranslator` and the values an aggregate reads use it; a condition written by hand takes `WallClock.value(at)`. A `LocalTime` needs nothing: jOOQ binds it with `setObject`, and a time of day has no gap.
4. `JsonFieldType` gains `DATE` and `TIME`: `addDay` and `RelationKey.addDay` are `DATE`, `addTim` and `RelationKey.addTim` are `TIME`. The JSON dialects write them as they write a `DATETIME` (an ISO text); the difference is for the readers of a mapping.
5. `distinctValues` lists the days of a `DATE` field and the times of a `TIME` field: before, `addDay` was typed `DATETIME` and refused with the timestamps. It still refuses a timestamp, which has about as many values as rows. The other readers needed no change: an aggregate reads a key or a `min`/`max` through the column's own type (`row.get("oldest", LocalDate::class)`), and `fetchAndCount` reads through the mapping. A `ComparableCriterion<C, LocalDate>` compares with a `DATE` column and a `ComparableCriterion<C, LocalTime>` with a `TIME` one, through `CriterionTranslator`, unchanged.
6. `ProjectionValues` gains `localDateTime` and `localTime` next to `localDate` (common code: `kotlinx.datetime`'s types, as `localDate`).

## Consequences

- A day, a wall-clock time and a time of day never pass through a zone between the database and the bean.
- The Store maps no wall-clock time: its purchase date is an instant, `addIlt` (a `kotlin.time.Instant` kept in a `TIMESTAMP` as UTC), and stays so.
- A mapping that used `addLdt` for an `OffsetDateTime`, as 0.5.0 published it, renames it to `addUtc`; the compiler finds each one. Code that tested `type == JsonFieldType.DATETIME` to find a day field now finds `DATE`.
- A wall-clock time and a time of day are kept to the microsecond: the columns are `TIMESTAMP(6)` and `TIME(6)` (a `TIME` of less precision rounds on its own, and may still reach `24:00:00`).
- A condition over a `LocalDateTime` column written by hand with jOOQ, outside the mapping and the criteria, still binds through the JVM's zone unless it takes `WallClock.value`; a JVM in UTC has no gap.
- The tests (`DatesTest`) run the same cases on H2 and on embedded PostgreSQL.

## Alternatives considered

- **Keep `addLdt` and add `addLocalDateTime`:** nothing that exists changes, but `addLdt` keeps a name that promises a `LocalDateTime` and gives an `OffsetDateTime`, and the new name leaves the pattern of the others.
- **A deprecated `addLdt` with the old meaning for a version (it was published in 0.5.0):** not possible beside the new one on the JVM, which sees the same signature for both; and the old name promised a `LocalDateTime`.
- **Require the JVM to run in UTC** instead of `WallClock`: no binding of our own, but a requirement nothing enforces, and a wrong value written in silence when it is not met.
