# 0158. An update sets the columns whose fields changed, in a list with no condition per column

- **Date:** 2026-12-30
- **Status:** Accepted; amended by [0167](0167-a-day-and-a-wall-clock-time-bind-with-no-zone-by-the-columns-type.md) (a conversion receives null; `putExpression`); amended by [0170](0170-the-review-of-the-deviations-in-the-persistence-and-the-texts.md) (`setIf(column, field, accepts[, convert])`, of which `setIfNotNull` is the common case; a change is seen by `deepEquals`); amended by [0177](0177-an-insert-writes-the-fields-it-carries.md) (`NewColumns`, the insert's list of columns, beside it; bytes bound by `setBytes`); amended by [0178](0178-a-value-is-a-value-and-a-projection-a-shape.md) (an expression given as a value is refused)

## Context

A repository's `update(newBean, oldBean, projection)` writes only what changed: a field the projection marks whose value differs from the old bean's (bytes by content). The rule was `BaseRepositoryImpl.changed`, in the WDC Store's persistence, and each of the four repositories wrote its update as a flat list with an `if` per column, a flag of its own (`hasChanges = true` in each) and a first `.set(ID, id)` only to open jOOQ's `UPDATE` step:

```kotlin
val step = dsl().update(EN_PRODUCT).set(EN_PRODUCT.ID, id)
var hasChanges = false
if (changed(newBean, base, prj) { it.name }) {
    step.set(EN_PRODUCT.NAME, newBean.name)
    hasChanges = true
}
// ... one per column
if (!hasChanges) {
    return false
}
val updated = step.where(EN_PRODUCT.ID.eq(id)).execute() > 0
```

Each `if` added to the update's complexity, and a flag forgotten in a new one sent no `UPDATE` when that column was the only change; a `set` forgotten left the column out of the `UPDATE`. Besides a column set to the field's value, the updates had: a value converted on the way (a price as a decimal, a description sanitized, an instant as a UTC date-time cut to the microsecond), a value derived from the entity (a related entity's id), one field written in two columns (a login and its key), a column a `null` never clears (the password), a rule that reads two fields (an item's price, taken from the product when the product or the price changes), and what the update does after it when a field changed (an image dropped from a cache, the user's sessions ended). The rule lived in the Store, so another application on the framework had to write it again.

## Decision

`framework-jooq` has `ChangedColumns<E>`: the columns of one update, each set only when its field changed, and the `UPDATE` they make, which goes out only when one was set. The rule moves into it from the Store's `BaseRepositoryImpl`.

```kotlin
val columns = ChangedColumns(dsl(), EN_PRODUCT, newBean, base, prj)
columns.set(EN_PRODUCT.NAME, Product::name)
columns.set(EN_PRODUCT.PRICE, Product::price, DataGuard::decimal)
columns.set(EN_PRODUCT.DESCRIPTION, Product::description, ProductDescriptions::sanitized)
val imageWritten = columns.set(EN_PRODUCT.IMAGE, Product::image) { it.takeIf(ByteArray::isNotEmpty) }
val updated = columns.execute(EN_PRODUCT.ID.eq(id)) // false, and no UPDATE, when no column was set
```

- `set(column, field)` and `set(column, field, convert)`: the column, when the field changed. The column comes first, as in jOOQ's `set` and SQL's `SET column = value`. The field may be any function of the entity, a property reference or a derived value; it is read from the projection, the new bean and the old one alike. The conversion runs only for a column that is set, and only on a value: a `null` is written as `null`, so a conversion takes the value's non-null type (`DataGuard::decimal`) and a check it makes checks what is written.
- `setIfNotNull(column, field)` and its form with `convert`: the column, when the field changed and has a value; a `null` leaves it as it is (a required column an update never clears). Since [0170](0170-the-review-of-the-deviations-in-the-persistence-and-the-texts.md) it is the common case of `setIf(column, field, accepts[, convert])`, which sets the column only when the predicate takes the value, and a change is seen by `deepEquals`.
- `setAll(field) { value -> mapOf(...) }`: the columns one field is written in (the login and its key).
- `put(column, value)` and `put(column, expression)`: a column for a rule of the repository's own, which reads more than one field.
- Each `set` answers whether it set its column; `changed(field)` asks the same of a field no column holds. What the update does after it reads those answers.
- `execute(where)` answers whether a row changed; with no column set it runs nothing and answers `false`. `isEmpty` says whether one was set.

The columns are kept in a map and the `UPDATE` is made only at `execute`, so no first `.set(ID, id)` opens it. It goes through the `DSLContext`'s listeners like any other statement, the `DataGuard` among them. What the repository passes as the projection and the old state stays its own: without a projection, its default one (with the image, or the password, which a read leaves out); with neither, the empty entity as the old state, so that only the fields with a value go in. The four Store repositories are written with it, as the reference.

## Consequences

- A repository's update is the list of its columns, one call each: no `if` per column and no flag, and a column added to the list cannot be left out of the `UPDATE`.
- What an update answers does not change: `false`, with no statement, when nothing changed; otherwise whether the row was found. The Store's entities have no version column, so no optimistic check rides on it; one would be a condition of `execute` and a `put` of the next version.
- A rule that reads more than one field is still an `if`, around a `put`: it is the repository's own, and reads as one.
- Each `set` reads its field from the projection, the new bean and the old one; a field that derives a value derives it up to four times (three reads to compare, one to write).
- `ChangedColumnsRuleTest` checks the rule of a changed field without a database, a derived value compared by content among its cases. `ChangedColumnsTest` runs on H2 and on PostgreSQL: only the changed columns go into the statement, nothing changed sends none, a field the projection leaves out, a `null` that clears and one that is absent, a conversion that runs only for a column set and never on a `null`, `setIfNotNull`, `setAll`, `put` of an expression, no row picked, the `DataGuard` on what is written, and a date-time cut by its conversion.

## Alternatives considered

- **A builder lambda** (`dsl().updateChanged(EN_PRODUCT, newBean, base, prj) { set(...) }`): the list reads the same, but what the update does after it needs the answers of the calls inside, kept in variables outside the lambda.
- **The field first** (`set(Product::price, EN_PRODUCT.PRICE, DataGuard::decimal)`): it reads as well, but every other place that writes a column with jOOQ names the column first.
- **Keeping jOOQ's step** and wrapping only the flag: the first `.set(ID, id)` stays, and a column of several values is harder to add.
