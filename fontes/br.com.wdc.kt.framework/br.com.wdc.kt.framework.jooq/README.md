# framework-jooq

Declarative queries over jOOQ (JVM).

- `JsonQueryBuilder` / `JsonQuery` — declares once how an entity maps to the table; given a projection, builds a single query that returns the requested graph as JSON and reads it back.
- `JsonQuery.insert(bean, projection)` — the `INSERT` by the same fields (`JsonQuery.fields()`), with the inserted row read back through the fetch projection: the bean comes out with the identity, the column defaults and whatever else the database filled in. The derived field (an expression, not a column) and the identity column are left out; a given primary key always goes in. `onConflictDoNothing = true` returns `false` on conflict (on H2, jOOQ emulates it by the primary key).
- `JsonQuery.fields()` for the repository's own writes (an `UPDATE` by the marked columns, for example): `projected` says whether the projection asks for the field, `mark` asks for it, `get` reads from the bean and `toColumn` converts the value to the column type (`Instant` in UTC, `Double` to `BigDecimal`, enum by its `toColumn`, the name by default), without repeating the mapping.
- `CriterionTranslator` — translates a criterion into jOOQ conditions (`translateAny` over several columns, `anyOf` for a criteria's alternative groups); a predicate whose operator and values disagree is refused, not dropped. A null operand means "has no value": `EQ null` is `IS NULL`, `NE null` is `IS NOT NULL`.
- `DataGuard` — a jOOQ listener to install on the `DSLContext` (`DefaultConfiguration().set(DataGuard())`). Before a statement runs, it refuses a bind value no column can hold (text with half of a surrogate pair, a NaN or infinite number); when the database refuses one, it turns a constraint violation (SQLState class 23) into `ConstraintViolationException` and a value the column cannot hold (text too long, a number out of range, a character the database does not store) into `InvalidRequestException` — a 400 through REST, not a 500. `DataGuard.decimal(double)` and `DataGuard.timestamp(instant)` convert a value for a column (the `addF64` and `addIlt` columns use them): the second cuts to the microsecond and refuses a date outside years 1 to 9999.
- A collection's `limit` above the row cap (`RowCap`, in `framework-domain`) is refused; without a limit the collection comes whole, and the SQL counts nothing: which collection must be asked with a limit is the repository's to say, in its projection check (`RowCap.requireLimit`, [ADR 0039](../../../docs/adr/0039-a-repository-says-which-collection-needs-a-limit.md)). The slice of a collection is cut in a derived table correlated with the parent row where the dialect allows it (`JsonDialect.supportsCorrelatedDerivedTable`: PostgreSQL), and is an `IN` over the child's primary key elsewhere (H2, which then needs the child table to have a single-column primary key). A projection may reach the same entity more than once, through any relations, and a collection is asked wherever it does: the builder decides nothing by the entities of a projection and bounds no depth. What must not be asked by the meaning of the relations (a row's parent with all the parent's rows again, a way round the model) is for the repository to refuse: `setProjectionCheck` gives the mapping a check that receives the projection asked of each query that starts from it (`fetchOne`, `fetchToList`, `select(projection, where)`) and throws `InvalidRequestException` for what cannot be given; it does not change the projection, and a shape that can start from several repositories is checked in each ([ADR 0038](../../../docs/adr/0038-an-entity-met-again-is-not-the-same-rows.md)). A collection asked without criteria comes in the child mapping's default order ([ADR 0030](../../../docs/adr/0030-the-row-cap-holds-for-collections.md)).
- `JsonDialect` — what changes from one database to another. There are dialects for H2 and PostgreSQL.
- `TransactionAwareConnectionProvider` — makes jOOQ use the current transaction's connection.

The scalar field adders have three letters after `add`, so declarations line up:

| Adder | Domain | Column |
|---|---|---|
| `addI64`, `addI32`, `addF64`, `addDec` | `Long`, `Int`, `Double`, `BigDecimal` | numeric |
| `addStr`, `addBit`, `addBin` | `String`, `Boolean`, `ByteArray` | text, boolean, binary |
| `addOdt`, `addLdt` | `OffsetDateTime` | `TIMESTAMP WITH TIME ZONE`, `TIMESTAMP` (in UTC) |
| `addIzt`, `addIlt` | `Instant` | `TIMESTAMP WITH TIME ZONE`, `TIMESTAMP` (in UTC) |
| `addDay` | `LocalDate` | `DATE` |
| `addUid` | `UUID` | `UUID` |

In 0.4.0, `addLocalDate`, `addUuid`, `addInstantFromOdt` and `addInstantFromLdt` became `addDay`, `addUid`, `addIzt` and `addIlt` (the old names are still there, deprecated, and go away in a later version). In `RelationKey`, `addLocalDate` and `addUuid` are gone for good: use `addDay` and `addUid`.

The tests run the same cases on H2 and on embedded PostgreSQL. Published on Maven Central as `io.github.mrcdom.wdc.kt:framework-jooq`.

See the [persistence architecture](../../../docs/architecture-persistence.md).
