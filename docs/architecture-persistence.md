# Persistence Architecture

How WDC Store stores and queries data: the repository contract, criteria, projection, transactions, and the HTTP API the clients reach it through. The repositories live in the server; every presentation reaches the data through the server's actions — in process for a remote view, over HTTP for a client app — and the rule of each use is the action's.

## Contents

- [Overview](#overview)
- [Modules](#modules)
- [Repository](#repository)
- [Criteria](#criteria)
- [Projection](#projection)
- [Server implementation (jOOQ)](#server-implementation-jooq)
- [Schema, migrations, and codegen](#schema-migrations-and-codegen)
- [Transactions](#transactions)
- [HTTP API](#http-api)
- [HTTP client](#http-client)
- [Security](#security)
- [Configuration and supported databases](#configuration-and-supported-databases)
- [Tests](#tests)
- [How to add an entity](#how-to-add-an-entity)

---

## Overview

```mermaid
graph TB
    subgraph "Domain — KMP, commonMain"
        ENT["Entity + XxxCriteria"]
        REPO["XxxRepository : Repository&lt;E, C, K&gt;"]
        TX["StoreTransactions.BEAN"]
    end

    subgraph "Actions — KMP contracts"
        API["StoreApi (:store-api)"]
    end

    subgraph "Server — JVM"
        ROUTES["StoreApiRoutes<br/>(:store-api-rest)"]
        ACT["StoreApiImpls<br/>(:store-api-impl)"]
        IMPL["XxxRepositoryImpl (jOOQ)"]
        TXS["TransactionServiceImpl"]
        DB[("H2 or PostgreSQL")]
    end

    subgraph "Client — KMP"
        RUN["HttpActionRunner<br/>(StoreApiClient.connect)"]
    end

    REPO --> IMPL
    IMPL --> DB
    TX --> TXS
    RUN -- "GET/POST /api/…" --> ROUTES
    ROUTES --> ACT
    ACT --> IMPL
    API -. "same contract" .-> RUN
    API -. "same contract" .-> ACT
```

Three ideas underpin the design:

1. **The repositories stay in the server.** `Repository<E, C, K>` is implemented on top of jOOQ and called only by server-side code. The presenters run the server's actions (`StoreApi`, in `:store-api`), whose implementations (`StoreApiImpls`, in `:store-api-impl`) call the repositories on their behalf — in process for a remote view, over each action's route for a client app ([ADR 0043](adr/0043-the-presentation-calls-actions-the-repositories-stay-in-the-server.md), [ADR 0045](adr/0045-an-action-is-a-rest-route-declared-in-a-contract-module.md), [ADR 0047](adr/0047-the-repositories-are-not-served-over-http.md)).
2. **The action is the unit of access.** A client may do with the data what an action does, for the use it was made for: each implementation reads only the caller's rows and only the fields its answer has. There is no generic data API to guard.
3. **The transaction belongs to whoever knows the unit of work.** Repositories neither open nor close transactions: they join whichever one is open. The use case — an action's write — draws the boundaries.

---

## Modules

| Module | Platform | Contents |
|---|---|---|
| `:framework-api` | KMP | The actions' contract: `ActionContract`, `ApiError`/`ApiException`, `ApiTiming`, `JsonCodec`, `ActionRunner`, `HttpActionRunner`, `SessionTransport` and `ApiTransport` (the platform's HTTP client), `@ApiDoc`; the sign-in's SCRAM (`Scram`, `ScramVerifier`, `CryptoProvider`) |
| `:framework-processor` | JVM (KSP, in the build) | The symbol processors that write, from its constructor, the `JsonCodec` of each `@JsonRecord` structure and the JSON of each `@ScopeStruct` |
| `:framework-api-server` | JVM | `ApiRegistry` (with its `ApiAuthenticator`), `ApiContext`, `ApiInvoker`, `LocalActionRunner`; over HTTP `ApiDispatcher` (no web server of its own: the route, the caller, writes carried out once, the tasks of the actions that report, `ApiTasks`) and `OpenApiWriter` |
| `:framework-domain` | KMP | `Repository`, `Page`, `RowCap`, criteria, projection, transaction contract, exceptions |
| `:framework-persistence` | JVM | `TransactionServiceImpl` (JDBC), `TransactionScope` |
| `:framework-jooq` | JVM | `JsonQueryBuilder`, H2 and PostgreSQL dialects, `CriterionTranslator` |
| `:framework-rest` | JVM | The actions' dispatcher on Javalin (`JavalinApiRoutes`): one route per action, the security headers, `Server-Timing`, the body read in full; CORS and the client's address |
| `:store-domain` | KMP | Entities, `XxxCriteria`, `XxxRepository`, `StoreTransactions`, `IntentSignKeys` (the sign-in service, `AuthenticationService`, is `framework-domain`'s) |
| `:store-api` | KMP | The contracts of the presentation's actions (`StoreApi`), by subject (`product`, `purchase`, `session`), with their structures and errors |
| `:store-api-impl` | JVM | `StoreApiImpls`: what the server does for each action, over the repositories |
| `:store-persistence` | JVM | `XxxRepositoryImpl`, generated jOOQ classes, the Store's side of the sign-in (its users for `framework-auth`, the address-signing secrets), the products' image cache, bootstrap |
| `:store-api-rest` | JVM | The WDC Store API on Javalin (`StoreApiRoutes`): the actions through `framework-rest`, and beside them the products' images and `/openapi.json` |
| `:store-api-client` | KMP | `StoreApiClient.connect`, the per-platform HTTP transports of the actions |
| `:store-scripts` | JVM | `DBCreate`, `DBReset`, migrations, and `StoreCodegen`, the configuration of `framework-codegen`'s generators (the jOOQ classes among them) |
| `:store-tests` | JVM | The tests of all of it: each repository, the actions in process and over HTTP, the image route, transactions, sessions, the schema, and the generated properties (hostile input, fault injection) |

The jOOQ implementation lives under the `br.com.wdc.kt.store.persistence/` directory, as `persistence.impl` (`:store-persistence`); the API modules are `br.com.wdc.kt.store.api` (`:store-api`), `….api.impl`, `….api.rest` and `….api.client`.

In the domain, each entity has its own package: `domain.product`, `domain.user`, `domain.purchase`, `domain.purchaseitem`. It extends `KeyedEntity` (`framework-domain`) and answers its `key`: two instances of one class with the same key are equal, whatever else they hold, and one without a key only to itself ([ADR 0210](adr/0210-an-entity-is-equal-by-its-key.md)).

---

## Repository

The contract has two levels: code that only queries implements (or asks for) the read-only one; the full one adds writing.

```kotlin
interface ReadOnlyRepository<E, C, K> {
    suspend fun count(criteria: C): Int
    suspend fun fetch(criteria: C): List<E>
    suspend fun fetch(criteria: C, offset: Int, limit: Int): List<E>
    suspend fun fetchAndCount(criteria: C): Counted<E>
    suspend fun fetchAndCount(criteria: C, offset: Int, limit: Int): Counted<E>
    suspend fun fetchPage(criteria: C, page: Int, pageSize: Int): Page<E>
    suspend fun fetchById(id: K, projection: E? = null): E?
    fun ownFieldsProjection(): E
}

interface Repository<E, C, K> : ReadOnlyRepository<E, C, K> {
    suspend fun insert(bean: E, projection: E? = null): Boolean
    suspend fun update(newBean: E, oldBean: E? = null, projection: E? = null): Boolean
    suspend fun insertOrUpdate(newBean: E, oldBean: E?, projection: E? = null): Boolean
    suspend fun delete(criteria: C): Int
}
```

`ReadOnlyRepository` serves two situations:

- **Data that isn't written through here** — a dashboard view, a report, an aggregate computed in the database. The repository implements only the queries, without having to invent what to do with an `insert`.
- **Code that only reads** — code that declares a dependency on `ReadOnlyRepository` states, through the type, that it changes nothing, and accepts either a read-only repository or a full one.

All four WDC Store entities have a full repository.

- **`update` is partial.** The `projection` says which fields to consider, and a marked field with a null value clears the column. With `oldBean`, only the fields that changed are included. With neither, only fields with a value, as in `insert`: a bean read with a narrow projection and handed back does not erase what it didn't read. To clear a column, mark it in a projection.
  Each repository writes it with `ChangedColumns` (`framework-jooq`, [ADR 0158](adr/0158-an-update-sets-the-columns-whose-fields-changed.md)), one call per column, and the `UPDATE` goes out only when a column was set; with none, the update answers `false` and sends nothing:

  ```kotlin
  val columns = ChangedColumns(dsl(), EN_USER, newBean, base, prj)
  val loginChanged = columns.setAll(User::userName, ::loginColumns)        // the login and its key
  val passwordChanged = columns.setIfNotNull(EN_USER.PASSWORD, User::password) { it.also(::requireVerifier) }
  columns.set(EN_USER.NAME, User::name)
  val rolesChanged = columns.set(EN_USER.ROLES, User::roles)
  val updated = columns.execute(EN_USER.ID.eq(id))                         // false, and no UPDATE, when none was set
  if (updated && (loginChanged || passwordChanged || rolesChanged)) endSessionsOf(id)
  ```

  A field may be derived (a related entity's id), compared by content when it is an array of any type (bytes, nested arrays too), and by its key when it is an entity (a list of them alike); a conversion runs only for a column that is set, and gets a `null` too, so it may give the column's own value for none (`{ it?.let(DataGuard::decimal) }`, `ProductDescriptions::sanitized`); a check it makes checks what is written, `setIf(column, field, accepts)` leaves the column as it is for a value `accepts` refuses, and `setIfNotNull`, its common case, for a `null`; each `set` answers whether it set its column, for what the update does after it; `changed(field)` asks the same of a field no column holds, `put(column, value)` sets a value for a rule that reads more than one field, and `putExpression(column, expression)` an expression (`PurchaseItemRepositoryImpl`: the price, a subquery over the product when the product or the price changes). A value is bound with its column's type, a day and a wall-clock time with no zone (`Zoneless`), bytes by `setBytes` (`Binary.BytesBinding`, which `GenerateJooqSchema` gives every binary column: jOOQ's own binding makes a `Blob` on H2, which the session keeps for its `LOB_TIMEOUT`). The statement goes through the `DataGuard` like any other.
- **`insert` also accepts a projection.** It says which fields go into the `INSERT`; whatever is left out gets the column default. Without a projection, the fields that have a value go in (null ones are left out). The bean comes back with its key, and with what a column keeps in a form of its own: the WDC Store's product and item take their price back through `RETURNING` (a price at the column's two decimal places), and a purchase its date cut to the microsecond.
- **`insertOrUpdate`** inserts when `oldBean` is `null` and updates otherwise — it doesn't query the database to decide. The projection applies to both.
- **`fetch`** takes the criteria alone, or the criteria with both `offset` and `limit`; `0` in either means "no skip" and "no limit". There is no form with one number: `fetch(c, 10)` could read as a skip or as a limit, so it does not compile, and one row is `fetch(c, 0, 1)`. `fetchAndCount` has the same two forms.
- **The row cap is part of the contract** (`RowCap`, `framework-domain`): at most 1000 rows. A negative `offset` or `limit` is refused (`InvalidRequestException`), and so is a `limit` above the cap; a `fetch` without a limit that would bring more rows is refused rather than cut short — a list cut at the cap would look complete. Each implementation queries with `RowCap.queryLimit` (one row past the cap when there is no limit) and returns through `RowCap.fetched`. For the collections of a row ([ADR 0030](adr/0030-the-row-cap-holds-for-collections.md), [ADR 0039](adr/0039-a-repository-says-which-collection-needs-a-limit.md)): a collection's `limit` above the cap is refused; without a limit a collection comes whole, and the SQL counts nothing. Which collection may grow so that it must be asked with a limit is the repository's to say, in its projection check, with `RowCap.requireLimit(collection, name, max)`: the items of a purchase must be asked with a limit of at most `PurchaseRepository.MAX_ITEMS` (1000), paged with the offset. On PostgreSQL the slice of a collection is cut in a derived table correlated with the parent row (the rows are read once); H2 takes neither that nor `LATERAL`, and the slice there is an `IN` over the child's primary key. A projection may reach the same entity more than once, through any relations — an entity met again is not taken for the same rows —, and the builder bounds no depth. What a projection must not ask for, by the meaning of the relations, is refused by the repository the query starts from, in the projection check of its mapping (`setProjectionCheck`): the repository of items refuses an item's purchase with its items (item → purchase → items), which would bring the whole collection again for each of its rows, and the repository of purchases refuses the same from its side (purchase → items → purchase → items). The check only refuses — it does not trim the projection —, and a shape that can start from several repositories is checked in each ([ADR 0038](adr/0038-an-entity-met-again-is-not-the-same-rows.md)).
- **`fetchPage`** returns `Page(items, page, totalPages, totalItems)`. The page counts from 0, an offset (the address, the presenter and the API's `page` count from 1, as a person does, and the action converts: [ADR 0155](adr/0155-pages-count-from-1-where-a-person-reads-them.md), [ADR 0166](adr/0166-the-purchases-api-counts-its-pages-from-1.md)) and holds 1 to 1000 rows (`RowCap.checkPage`): a page of 0 rows would be the whole table. It is made of `fetchAndCount`, a slice with its total (`Counted`): by default a `fetch` and a `count`; the purchase repository answers it with `JsonQuery.fetchAndCount`, one statement for both (the count is an uncorrelated subquery in the select list, asked again alone only for a slice past the end). **A page past the last is answered as the last one**, and with no row at all as the first, empty: `Page.page` is the page answered, which may differ from the one asked. Only then is the last page asked, from the total — over the purchases, three statements past the last (the empty slice, its count, the last page), one in range; a page whose offset does not fit an `Int` is only counted before that, never asked with a wrapped offset ([ADR 0159](adr/0159-a-page-past-the-last-is-the-last.md)).
- **`delete` with empty criteria is refused** (`InvalidRequestException`, `delete of <Entity> without any criterion`) for all four entities, by `BaseRepositoryImpl.requireFilter`: criteria that set none of the entity's own fields, an alternative group alone (`anyOf`) included. Deleting everything because a filter was forgotten is not a use case. It is the only rule a repository puts on a delete: which rows a delete may take is the rule of the action that asks it (ADR 0124).
- **`fetchById`** is a default method on each entity's interface: it builds the criteria from the key and calls `fetch`. Fetching by id thus goes through the same projection and transaction rules as other queries.

Repositories are registered in holders (`ProductRepository.BEAN`, …) by the composition root: the backend and the tests register the jOOQ implementations (`StoreRepositoryBootstrap`). A client app registers none.

---

## Criteria

Each entity has an `XxxCriteria` with one field per filter. The field is created with the criteria and is never `null`; it accumulates **comparison requests**. **Each field is set by its `withXxx`** ([ADR 0162](adr/0162-every-field-of-a-criteria-is-set-by-its-with.md)): `withXxx(value)` asks for equality, `withXxx { it.… }` hands the field's criterion to the lambda for any other condition, one condition a call.

```kotlin
val criteria = ProductCriteria()
    .withPrice { it.ge(10.5) }                       // two conditions on one field: AND
    .withPrice { it.le(50.5) }
    .withProductId { it.isIn(listOf(1L, 2L, 3L)) }    // set
    .withName { it.or().startingWith("Wilson") }       // "or" within the field…
    .withName { it.containing("Tape") }                // …with this other request
    .withOrderBy(ProductCriteria.OrderBy.CHEAPEST_FIRST)

ProductCriteria().withName("Wilson Ball")            // equality
```

- Requests on **the same field** combine with `AND`; after `or()`, with `OR`. **Different fields always combine with `AND`.** Two `withXxx` calls on one field are two requests of its criterion, so they hold together, on H2 and on PostgreSQL alike.
- The lambda takes the criterion as its parameter, not as its receiver: as a receiver, the criterion's own `name` (the field's) would shadow a `name` of the class that builds the criteria. The fields stay public, for the repository's translation, `Criteria.without` and an operation on a criteria already made (`criteria.productId.clear()`).
- **Alternative groups** (`anyOf`, server side only): a criteria may carry groups — each one a criteria of the same entity — and then matches when its own fields match **and** at least one group does. The repository translates them with `CriterionTranslator.anyOf` as an `OR` of the groups. They are for code on the server that builds them for a purpose of its own; no request of a client carries them.
- A field with no request doesn't filter. The `withXxx(value)` shortcuts ignore `null`.
- `isIn(null)` doesn't filter ("not provided"), but `isIn(emptyList)` filters by nothing: the query matches no rows, and `delete` deletes nothing.
- There are three families, and the compiler only offers what each one allows: `Criterion` (equality, `ne`, `isIn`, nullness), `ComparableCriterion` (plus `gt`/`ge`/`lt`/`le`/`between`), and `TextCriterion` (plus `like`/`ilike`/`startingWith`/`containing`, and the folded ones below).
- **Text is compared as written, on both databases.** `eq`, `ne`, `isIn`, `like`, the comparisons and `between` see the case of a text; leaving case aside is asked for, with `ilike`, `containing` or `startingWith` — on H2 and on PostgreSQL alike (no column ignores case by itself: `EN_PRODUCT.NAME` was `VARCHAR_IGNORECASE` on H2 until migration 0013). What "the same letter in another case" means outside ASCII is each database's: H2 uses the JVM's rules, PostgreSQL its database's locale.
- **Folded text** ([ADR 0141](adr/0141-queries-get-an-ambient-folded-text-counts-aggregates-and-joins.md)): `flike`, `containingFolded` and `startingWithFolded` (`Operator.FLIKE`) compare after folding both sides: the canonical decomposition, the combining marks removed, the letters of `Words.FOLDS` spelled out (ß and ẞ → ss, æ → ae, œ → oe, ø → o, đ and ð → d, ł → l, þ → th, ı → i), then lower case (`Sao` finds `São`, `strasse` finds `Straße`). Nothing else is folded: a compatibility ligature (ﬁ, ĳ) stays as it is. `matchingWords` (`Operator.WORDS`) takes the rows where every word of the query starts some word of the text: each word is a prefix. A word of `Words.MAX_WORD` (512) characters or more is no word for the search on any database; a query made only of such words matches no row. The rule is `Words.fold` (`framework-domain`, common code), and the database repeats it: `FoldedText.migration` (`framework-jooq`) makes `wdc_fold` and `wdc_words`, SQL generated from the same rule on PostgreSQL 18 or later (with `pg_trgm`, and `foldIndex`/`wordsIndex` for indexes meant to serve them), aliases of `Words` on H2. The functions hold the JVM's Unicode of the day the migration ran: after a JVM upgrade, a new migration step runs `FoldedText.functionsDdl` again and rebuilds the indexes. A schema that uses them runs the migration; the Store's does not yet.
- **`Criteria.without(criteria, names…) { copy }`** is a copy without the named predicates: the counts of a filter panel for one field leave that field's own filter out.
- **The order of texts is each database's.** `NAME_A_TO_Z` and `LOGIN_A_TO_Z` sort by the column as the database sorts text: H2 by the characters' codes (every capital before every small letter, accents after `z`), PostgreSQL by the collation the database was created with (usually the language's: `apple`, `Banana`, `cherry`). The same holds for `gt`/`lt`/`between` on a text. It is not made equal here: forcing one collation in every `ORDER BY` would put the ordering indexes out of use on one of the databases, and leave the comparisons apart from the order. A deployment that needs the same order on both creates the PostgreSQL database with the `C` collation.
- **Ordering is named by its effect** — `NAME_A_TO_Z`, `MOST_RECENT_PURCHASE_FIRST` — not by column. The repository translates the name into columns and adds the tie-breaker by key. Each ordering has an index backing it, declared in `DBCreate`.
- **A list that sorts by its fields orders by terms** ([ADR 0151](adr/0151-a-lists-order-is-typed-terms-from-the-address-to-the-criteria.md)): a grid that sorts by its columns, one or more, each with a direction, takes a criteria field `List<SortTerm<Field>>` over an enum of the fields it offers (`SortTerm`, `framework-commons`), which the repository turns into `ORDER BY`, the key last. The action's contract has an enum of its own with the same names (`sortList(name, Fields.entries, max, doc)`), and the implementation goes from one to the other with `action.sort.asFieldsOf<XxxCriteria.Field>()`; a name the criteria's enum lacks is the application's mistake (`api.INTERNAL`), found the first time a term of that field is used, which a test of the list's fields does. The fields are few for the same reason as a provisioned ordering's: each is an order the database is ready for. The Store's lists offer provisioned orderings only.
- Some fields are not columns of the table itself: `PurchaseCriteria.productId` (purchases that contain the product) and `PurchaseItemCriteria.userId` (items of the user's purchases) become `EXISTS` over the other table. To whoever builds the filter, they are fields like any other.

A null operand means "has no value": `EQ null` is `IS NULL`, `NE null` is `IS NOT NULL`, and `IN` with a null among its values also takes the rows without one. A `LIKE` or `ILIKE` pattern that ends in an escape character that escapes nothing is refused (`InvalidRequestException`).

---

## Projection

The projection is an instance of the entity itself: **a filled-in field means "bring this field"**. The values come from `ProjectionValues`, by its short name `PV` (a type alias, `import br.com.wdc.framework.domain.projection.PV`; [ADR 0161](adr/0161-a-projection-reads-its-values-by-a-short-name.md)), and are only markers.

```kotlin
val projection = Purchase().apply {
    id = PV.i64
    buyDate = PV.instant
    user = User().apply { id = PV.i64; name = PV.str }
    items = PV.singletonList(
        PurchaseItem().apply { id = PV.i64; price = PV.f64; product = Product().apply { name = PV.str } },
        PurchaseItemCriteria().withOrderBy(PurchaseItemCriteria.OrderBy.MOST_EXPENSIVE_FIRST),
        limit = 3,
    )
}
val purchases = repo.fetch(PurchaseCriteria().withUserId(userId).withProjection(projection))
```

- An **association** (`user`) is projected by another instance. When it asks only for the key, the value comes from the row itself, without a subquery.
- A **collection** (`items`) is projected by a one-element list — the shape of each item. With `PV.singletonList(shape, criteria, limit, offset)` the collection is also filtered, ordered, and sliced.
- Without a projection, each repository uses its default one (`ownFieldsProjection()`): the scalar fields and the association keys. The product image and the user password are left out (the image comes when a projection asks for it, or through `fetchImage`).

---

## Server implementation (jOOQ)

Each `XxxRepositoryImpl` declares once how the entity relates to the table:

```kotlin
val QUERY: JsonQuery<PurchaseItem, EnPurchaseitem> = JsonQueryBuilder<PurchaseItem, EnPurchaseitem>()
    .setAlias("pi")
    .setBeanFactory(::PurchaseItem)
    .setTableFactory { alias -> EN_PURCHASEITEM.`as`(alias) }
    .setDSLContextSupplier(BaseRepositoryImpl::dsl)
    .setOrdering(::orderingOf)
    .addI64("id", { it.id }, { b, v -> b.id = v }, { it.ID })
    .addI32("amount", { it.amount }, { b, v -> b.amount = v }, { it.AMOUNT })
    .addF64("price", { it.price }, { b, v -> b.price = v }, { it.PRICE })
    .lazy { qb ->
        qb.addBeanField("product", { it.product }, { b, v -> b.product = v }, ProductRepositoryImpl.QUERY,
            { cq -> cq.where().and(cq.childTable.ID.eq(cq.superTable.PRODUCTID)) },
            { key -> key.addI64("id") { it.PRODUCTID } })
    }
    .build()
```

From that mapping and a projection, `JsonQuery` builds **a single query** that returns the requested graph as JSON — associations and collections go in as correlated subqueries — and reads it back into the entities. There is no N+1, and only the projected columns are selected.

- Relations live inside `lazy { }` because purchase and item reference each other.
- **A relation projected only by its key is read from the row** (the `key` of `addBeanField`): `{ key -> key.addI64("id") { it.PRODUCTID } }` turns the subquery into the object of the key's columns, read from the row (on H2, `JSON_OBJECT(KEY 'id' VALUE pi.PRODUCTID)`). A key whose every column is `NULL` names no row, so the shortcut gives no object, as the subquery finds no row: a nullable relation reads as `null` by either path ([ADR 0143](adr/0143-a-relation-whose-key-is-null-reads-as-no-bean.md)).
- `CriterionTranslator` translates each criteria field into a jOOQ condition; values are always *bind values*.
- The module's `DSLContext` (`StoreDSLContext.BEAN`) uses the current transaction's connection or, outside a transaction, a standalone connection in autocommit.
- Repositories don't wrap exceptions: the real one propagates; an action's implementation maps what it expects to one of its errors, and the rest is `api.INTERNAL`.
- **Every statement goes through the data guard** (`DataGuard`, `framework-jooq`, installed on the `DSLContext` by `StoreRepositoryBootstrap`): a bind value no column can hold is refused before the statement runs — text with half of a surrogate pair (H2 stores it and then fails every JSON read of the row: one such name took the whole product listing down), a NaN or infinite number, and a day or a moment outside the years 1 to 9999 —, every moment and time of day it binds is cut at the microsecond the column keeps (the database would round `9999-12-31T23:59:59.999999999` up into year 10000, which no read of the table parses back, and `23:59:59.9999999` into `24:00:00`), and a constraint violation (SQLState class 23: a required field without a value, a reference to a row that does not exist, a value already taken) becomes `ConstraintViolationException`, an `InvalidRequestException` (400). An insert goes through it as any other statement.
- **A value a column cannot hold is the request's fault** (`DataGuard.violationOf`): text longer than the column (SQLState 22001), a number out of its range (22003), a character the database does not store (22021, PostgreSQL's NUL) are `InvalidRequestException` (400). An instant goes to a `TIMESTAMP` column through `DataGuard.timestamp`, which gives its UTC wall-clock time, cut to the microsecond and refused outside years 1 to 9999.
- **A query may read an ambient** (`QueryAmbient`: the language, the reference day): `QUERY.withAmbient(ambient)` is a copy whose statements carry it in the `QueryContext`, and each scalar field's column, the conditions and the order may be asked in that context (`{ t, ctx -> … }`). A field read in the context is an expression to the insert, which never writes it: a required column made context-read is no longer inserted.
- **A table joined on demand** (`JsonJoin`): a callback asks `ctx.join(t, JOIN)`, and only the select that reads it gets the `LEFT JOIN`, once. It must join by a key of the other side: nothing checks that it does not multiply the rows.
- **Dates keep their kind** ([ADR 0142](adr/0142-a-mapping-reads-a-day-and-a-wall-clock-time-as-they-are.md)): `addDay` maps a `DATE` to a `LocalDate`, `addLdt` a `TIMESTAMP` to a `LocalDateTime` (the wall-clock time), `addTim` a `TIME` to a `LocalTime`, `addOdt`/`addIzt` a `TIMESTAMP WITH TIME ZONE`, and `addUtc`/`addIlt` an instant kept in a `TIMESTAMP` as UTC (an `OffsetDateTime`, a `kotlin.time.Instant`: the purchase date is `addIlt`). A wall-clock time and a time of day are cut at the digits their column keeps when written, the microsecond at most (a year outside 1 to 9999 is refused), and a `LocalDate` and a `LocalDateTime` are bound and read with no zone (`Zoneless`: jOOQ's own binding passes them through the JVM's zone and calendar, where a daylight-saving gap moves a time an hour and a day before 1582 is counted in the Julian calendar). `GenerateJooqSchema` gives every `DATE` and `TIMESTAMP` column the `Zoneless` types, so an update or a condition written by hand over a generated column binds them as they are; the mapping, the criteria, the aggregates, `NewColumns` and `ChangedColumns` take a column declared another way through `Zoneless.of`. `distinctValues` lists the days of a `DATE` field and the times of a `TIME` field.
- **Aggregates and distinct values** come from the same mapping: `JsonQuery.aggregate(AggregateSpec)` groups by mapped fields or expressions and measures them (`Measure`: count, distinct, sum, avg, min, max, first, last; filtered, rounded), with `having`, an order, a limit and a limit per group; `JsonQuery.distinctValues` answers a field's values with their counts, the blank first, at most a limit, matched by a folded text. A repository offers the latter as `DistinctValuesRepository`. The answer is the same on H2 and PostgreSQL up to `DistinctValues.candidates(limit)` values (at least 300); past it each database cuts the candidates in its own order.
- **Rows come in key order when the criteria asks for none.** Each repository's ordering falls back to the key: without it the database returns rows in whatever order it finds them (on PostgreSQL an updated row moves), and a slice of that — `offset`, `limit`, a page — is a page of nothing.
- **An update without a projection writes the image too**, when it carries one: the default projection of a read leaves the image out, but a field with a value is written.
- **A login is one user's, however it is typed.** `EN_USER.USERNAME_KEY` holds the login as a sign-in compares it (`LoginKey.of`: trimmed, lower case), unique in the database. The user repository writes it with every login it writes — on insert and on update alike, beside `USERNAME`, from the same list of the login's columns (`loginColumns`, given to `setAll`) —, so a login that is another user's in any case, or with spaces around, is refused as a value already taken (400, `ConstraintViolationException`). The key is not a field of `User`, and is never read into one. `UserCriteria` has a criterion for it — `loginKey`, set by `withLogin(typed)`, which applies `LoginKey.of`. A filter by `userName` stays exact. The sign-in looks a user up by the key: `UserRepositoryImpl.findByLogin`, in the authentication service (the sign-in action answers who the user is, `SessionUser`, so the client reads no repository at sign-in). Whoever writes `EN_USER` past the repository (the demo data, a migration, a test's SQL) writes the key too — the column is required.
- **Passwords are stored as verifiers only.** The user repository refuses a password that is not a SCRAM verifier (as typed, it would be kept in the clear); whoever has the password makes the verifier first (`PasswordVerifiers.fromPassword`). A null password never clears the stored one.
- **`insert` is the list of its columns** ([ADR 0177](adr/0177-an-insert-writes-the-fields-it-carries.md)), through `NewColumns` (`framework-jooq`), the sibling of `ChangedColumns`: one call per column, in a chain, and the mapping only reads. `set(column, field[, convert])` writes a field the projection marks (every field, with none) and the bean gives a value; a conversion gets a `null` too, as in an update, and a `null` it gives leaves the column to its default; `put` and `putExpression` are the repository's own (the key, the price's subquery). A related key is a getter of one line, `{ it.user?.id }`, marked when the projection marks the key. The WDC Store repositories fill in the id from the sequence and `put` it; `insert()` hands jOOQ's step, which the product and the item end with `returning(PRICE)` and the checkout with `onConflict(USERID, CHECKOUT_ID).doNothing()`:

  ```kotlin
  val inserted = NewColumns(dsl, EN_PRODUCT, bean, projection)
      .put(EN_PRODUCT.ID, id)
      .set(EN_PRODUCT.NAME, Product::name)
      .set(EN_PRODUCT.PRICE, Product::price) { it?.let(DataGuard::decimal) }
      .set(EN_PRODUCT.DESCRIPTION, Product::description)
      .set(EN_PRODUCT.IMAGE, Product::image)
      .insert()
      .returning(EN_PRODUCT.PRICE)
      .fetchOne() ?: return false
  ```

  On H2 jOOQ renders `RETURNING` as `SELECT … FROM FINAL TABLE (INSERT …)`, which, failing a constraint in autocommit, still keeps the row (seen on 2.4.240): like every write, such an insert belongs in a transaction, and a failure there must roll it back; a transaction that catches the failure and commits keeps the row.

---

## Schema, migrations, and codegen

**The DDL in `DBCreate` is the schema's source of truth.** It creates missing tables, runs pending migrations and, on a new database, loads the demo data (`DBReset`).

To change the schema:

1. Change the DDL in `DBCreate`.
2. Write a `Migration_NNNN_…` that brings existing databases to the same result and register it in `DBCreate.run()`.
3. Regenerate the jOOQ classes and commit whatever changes:
   ```bash
   cd fontes && ./gradlew :store-scripts:generateJooqSchema
   ```

Two tests guard this: `JooqSchemaTest` fails if the generated classes diverge from the DDL, and `SchemaMigrationTest` compares a migrated old database with a new one.

**Dates.** Date/time columns are `TIMESTAMP` without time zone and store the instant **in UTC**, on write and on read. In the domain, the date is `kotlin.time.Instant`.

Migration details in [store-scripts](../fontes/br.com.wdc.kt.store/br.com.wdc.kt.store.scripts/README.md).

---

## Transactions

The contract is `TransactionService`, with the six usual propagations (`required`, `requiresNew`, `mandatory`, `supports`, `notSupported`, `never`). The block receives a `TransactionContext`.

```kotlin
StoreTransactions.BEAN.get().required { tx ->
    purchaseRepo.insert(purchase)
    purchaseItemRepo.insert(item)
    // tx.setRollbackOnly() rolls everything back without throwing
}
```

- **A normal return commits; any exception rolls back** and propagates intact, with its original type.
- **A nested block that fails dooms the whole transaction.** If a `required` (or `mandatory`, `supports`) inside another one throws, everything is rolled back even when the caller catches the exception and carries on, and the outer `required` throws `TransactionSystemException` ("The transaction was rolled back: a call inside it failed.") instead of returning its result. Only `setRollbackOnly()` rolls back without throwing.
- `ApiInvoker` is given the service and requires it: one that cannot be had (no `StoreTransactions` registered) fails the call as `api.INTERNAL`. A test without persistence gives its own (one that runs the block directly).
- For the presentation, a write is an action whose method writes (`POST`, `PUT`, `PATCH`, `DELETE`), which `ApiInvoker` runs exactly this way: `required` on `StoreTransactions`, unless the action was registered with `registerOwnTransactions`. This is how checkout works: `CartManager.commit` runs `PurchaseCreate` (`POST /api/purchases`), whose implementation (`PurchaseApiImpls`) inserts the purchase and its items in one transaction, on the server — called in process (a remote view) or over HTTP (a client). A failure halfway doesn't leave an orphan purchase. **A checkout whose answer is lost is not bought twice:** the cart sends it under an id of its own (`Checkout.checkoutId`), made at the first attempt and kept until the cart changes or the purchase is made. The purchase records the id (`EN_PURCHASE.CHECKOUT_ID`, unique per user), and the same id again answers that purchase and buys nothing — however long after, and also while the first is still being recorded: the purchase goes in with `INSERT … ON CONFLICT (USERID, CHECKOUT_ID) DO NOTHING` (`PurchaseRepository.insertForCheckout`), so a copy that loses the race waits for the first one's transaction and then reads its purchase, without locking anything else of the user. H2 runs the clause as a `MERGE` that fails on that copy instead of doing nothing; the repository treats that failure as the conflict it is, there only. A malformed id is `api.INVALID_INPUT`. The id lives with the cart in memory: a reload of the page starts another.
- `afterCommit { … }` schedules a task for after the current physical transaction commits (notifying a background process, for example): it runs only if the transaction commits, in scheduling order, already outside it; if rolled back, the task is discarded. Without a transaction, it runs immediately. A task failure goes to the log and doesn't change the transaction's outcome. The tasks of a transaction that committed run even when the caller was cancelled meanwhile; a task that throws an `Error` is logged like any other failure, and a task's own timeout stops neither the other tasks nor the call.

The implementation is `TransactionServiceImpl` (`framework-persistence`): a JDBC transaction on the connection from the module's `DataSource`, registered in `StoreTransactions.BEAN` by `StoreRepositoryBootstrap`. A client app holds no transaction of its own: each of its writes is one action, which the server runs in one transaction.

---

## HTTP API

`StoreApiRoutes.configure()` (`:store-api-rest`) installs the whole API on the backend's Javalin: the presentation's actions, each at its own method and route under `/api`, answered by the framework's `ApiDispatcher` ([`framework-api-server`](../fontes/br.com.wdc.kt.framework/br.com.wdc.kt.framework.api.server/README.md#over-http-the-dispatcher)) through [`framework-rest`](../fontes/br.com.wdc.kt.framework/br.com.wdc.kt.framework.rest/README.md)'s `JavalinApiRoutes`; and, as Javalin routes of the Store's own served beside them with the same security headers and failure body, the products' images and `/openapi.json`. The repositories are not served ([ADR 0047](adr/0047-the-repositories-are-not-served-over-http.md)).

| Action | Route | What it answers |
|---|---|---|
| `ProductListQuery` | `GET /api/products?limit` | The products by name, without their descriptions |
| `ProductQuery` | `GET /api/products/{productId}` | One product, with its description; `product.NOT_FOUND` |
| `ProductPricesQuery` | `GET /api/products/prices?productId=…` | What the products cost now |
| `ProductPriceUpdate` | `PUT /api/products/{productId}/price` (body `{"price"}`) | The product with its new price; for the roles `ADMIN` and `MANAGER` only, `api.FORBIDDEN` (403) to anyone else; `product.INVALID_PRICE` (400), `product.NOT_FOUND` |
| `ProductImageUpdate` | `PUT /api/products/{productId}/image` (body `{"image"}`, Base64) | Nothing; for the roles `ADMIN` and `MANAGER` only, `api.FORBIDDEN` (403) to anyone else; bytes that are no PNG or JPEG of at most 2 MB `product.INVALID_IMAGE` (400), `product.NOT_FOUND`. The image route then serves the new bytes, with a new `ETag`; it reports its step (`CHECKING`, `SAVING`), as a task with `Prefer: respond-async` (below) |
| `PurchasesPageQuery` | `GET /api/purchases?page&pageSize` | One page of the caller's purchases |
| `ReceiptQuery` | `GET /api/purchases/{purchaseId}/receipt` | The receipt of one of the caller's purchases; `purchase.NOT_FOUND` |
| `PurchaseCreate` | `POST /api/purchases` | The purchase id; `purchase.INVALID_ITEM` (400) for an empty cart or a quantity out of range, `api.INVALID_INPUT` (400) for a malformed checkout id, `purchase.PRODUCT_NOT_FOUND` (404) |
| `SignInChallenge`, `SignIn`, `SessionResume`, `SessionRenew`, `SignOut` | `POST /api/auth/challenge`, `login`, `resume`, `refresh`, `logout` | The session's actions, public ([security-architecture.md](security-architecture.md)) |
| `SessionQuery` | `GET /api/session` | Who the caller's session is for |

The parameters go in the path and the query, a body as JSON, each through the contract's codecs; a structure's codec is generated from its constructor (`@JsonRecord`, written by `:framework-processor` at compile time). Each runs in the invoker of the server's registry (`StoreApiImpls.REGISTRY`, the one the remote views run too) for the user the token names, with the session's roles (the registry's `ApiAuthenticator`, over the `AuthenticationService`, the one place a token becomes a caller, over REST and in process alike) — an action that is not public without a token is 401 (`api.SESSION_EXPIRED`) — and a write (the checkout, the price change) in one `StoreTransactions` transaction, which the invoker opens: the route opens none. The answer carries `Server-Timing: action;dur=…`. A failure answers its status and `{"code", "message", "params"}`, the code `subject.NAME`: one the action declares, or one of the common `api.*` codes (`api.INVALID_INPUT`, `api.UNAVAILABLE`, `api.INTERNAL`, …); each operation of the OpenAPI document lists exactly the codes it may answer, and an implementation answers `api.FORBIDDEN`, `api.NOT_FOUND` or `api.TOO_MANY_REQUESTS` only when its action declares it (`api.INTERNAL` otherwise). The message of a common code is the code's own text, never the exception's, except `api.INVALID_INPUT`, which says what was wrong. The database out of reach (a connection refused or lost, anywhere among the causes) is `api.UNAVAILABLE` (503); while the token is read, before any action, it is a 503 `api.UNAVAILABLE` too: every failure has its code, the dispatcher's own included (a path no action has is `api.NOT_FOUND`, one an action has under another method `api.METHOD_NOT_ALLOWED`, a copy of a write still running `api.IN_PROGRESS`). A code the action does not declare is the server's mistake: it is logged and answered as `api.INTERNAL` ([ADR 0054](adr/0054-a-failure-the-action-does-not-declare-is-api-internal.md)). The session's actions from one address above `security.auth.requestsPerMinute` (`AddressRateLimit`), and a sign-in while the user's failed sign-ins are being slowed down (`LoginThrottle`), are `api.TOO_MANY_REQUESTS` (429) with `Retry-After`: the challenge, the sign-in, the resume and the renewal declare it, and only they.

**The client's language and time zone** go with every call, `Accept-Language` and `X-Time-Zone` (an IANA zone or an offset): the invoker resolves them (`ApiInvoker.locales`, an `ApiLocales`) to one of the catalog's languages — the same tag, else the same base language (`pt-PT` is `pt-BR`), else `en-US` — and a zone, the client's or the server's, and the action reads them in its context (`language`, `zone`, `today()`). A remote view's actions run in its browser's ([ADR 0133](adr/0133-the-client-tells-its-language-and-time-zone.md)). An action run in the process (`LocalActionRunner`) reads the application's clock (`clock`, asked at each call; the server's when it gives none), so a test that fixes the application's day fixes the day its actions read from their context; what persistence and the tokens record (a purchase's moment, an expiry) stays on the server's clock, and over REST the clock is the server's ([ADR 0154](adr/0154-an-action-run-in-the-process-reads-the-applications-clock.md)).

**A write is carried out once, public or not.** Every write of the client carries `X-Request-Id`, made once per call by the client's `SessionTransport` (the call sent again after a renewal keeps it), and every call `X-Client-Id`, the same for every call of one client (at most 64 characters). The server keeps the answer of a write that succeeded, per caller (the user and the `X-Client-Id`, or the `X-Client-Id` alone for a public write, which reads no token: never the address), id, method and address — and, without a user, the body (by its digest), so a kept answer goes back only to a copy of the same request. The sign-in, the resume and the renewal keep none (`keepsAnswer = false`): their answers are tokens, and a copy runs again, refused by its own one-time checks (the path as sent, with the query, its names sorted), for two minutes (in the dispatcher, `framework-api-server`, in the instance's memory): the same call again — an HTTP client sends one again on its own when its connection drops before the response — gets that answer instead of writing twice (a copy arriving while the first runs waits for it, up to 30 seconds, then 409 `api.IN_PROGRESS`). An id used again on another method or address is another call, and is carried out. The JVM and Android transport (`OkHttpTransport`) sends each call once. The checkout is also idempotent by its own id (`Checkout.checkoutId`, [Transactions](#transactions)).

**A long action reports how far it got** ([ADR 0146](adr/0146-a-long-action-reports-how-far-it-got-to-its-caller.md)). An action that implements `ApiAction.Reporting<Outcome, P>` declares its reports in its contract (`reports(codec, type, doc)`), and its implementation reports through `context.progress(action)`, a `ProgressSink<P>` whose `wanted` turns `false` once the caller no longer wants the answer. In the process, `LocalActionRunner.run(action, progress)` hands the reports to the caller's sink. Over REST, a request with `Prefer: respond-async` is answered at once, `202`, with `Location: /api/tasks/<id>` and `{"task", "progress"}`; `GET /api/tasks/<id>` answers `202` with the last report while the action runs, then the action's own answer, kept for two minutes once done, and `DELETE` says it is no longer wanted. A task is its owner's — the user the token names and the `X-Client-Id`; the user alone, with a token and no `X-Client-Id`; or, for a public action, whose call reads no token, the `X-Client-Id` alone —, and a look at it reads the owner as its start did: anyone else gets `404`. A signed-in caller holds at most four tasks, counted by user whatever its `X-Client-Id` (an anonymous one per `X-Client-Id`), until each answer is read to the end (`429` past it); the instance holds at most 10,000, and past it refuses a new task rather than drop an unread answer. The tasks (`ApiTasks`, in `framework-api-server`) run on virtual threads, one per task, and are dropped on the server's background scheduler, in the instance's memory; closing them refuses new ones (`api.UNAVAILABLE`), cancels those still running and waits for them, a few seconds at most. `StoreApiRoutes.configure(…, tasks)` serves them. Without the preference the action answers when it is done. `HttpActionRunner.run(action, progress)` asks for a task when its sink listens (not `ProgressSink.none()`), follows the `Location` the server gave, 50 ms after the start and then every 250 ms, tries a look refused for now (`429`, `503`) again after its `Retry-After`, and tells the server (`DELETE`) on any way out but the answer.

**A product's image** is not an action: a page points an `<img>` at `GET /image/product/{productId}.png` (the backend's `ImageController`; also `/<context>/image/product/{productId}.png`), public. `?size=` scales it to fit 16 to 1024 pixels on its longer side (a number outside is brought into it; one that is not a number is 400, `api.INVALID_INPUT`); the answer carries an `ETag` the browser revalidates by (`If-None-Match` → 304); 204 when the product has no image, 404 when there is no such product, 400 when the id is not a number, 503 when the database is out of reach, 500 otherwise. The route only parses the address and answers by HTTP's rules: the image comes from the repository (`ProductRepository.fetchImage(productId, size)`), which scales it and keeps what it read, original and scaled (below). No route writes an image: server-side code does, through the repository (`ProductRepository.updateImage`, or an update that carries the image).

**The full description is at `GET /openapi.json`** (OpenAPI 3), and a copy is committed at [`docs/openapi.json`](openapi.json): under the server `/api`, each action from its contract — its parameters with their bounds, the fields of its body with the bounds their `@ApiDoc` declares, the answer with its `Server-Timing`, the token only on one that is not public, and exactly the failures it may answer, each with the body `ApiErrorBody`; an action that reports, its `Prefer` header and its `202` with the task —, the tasks' routes (`/tasks/{task}`), the image route from its own description (public, with its own server, `/` or the context's, added by `StoreApiDocs`' customizer of the framework's `OpenApiWriter`), and the intro, the license (MIT) and the tags from `StoreApiDocs`. `OpenApiSpecTest` checks that the document is valid, that every reference points to something that exists, that it documents each action, the image route and the tasks' routes and nothing else, that a public operation needs no token while every other one does, that each parameter is listed once, that every failure has the error body and every success its `Server-Timing`, and that a bounded parameter says its bounds; and that the committed copy is what the code describes (after a change to the API, `./gradlew :store-tests:test --tests "*OpenApiSpecTest*" -PacceptOpenApi` writes it again, to be committed).

---

## HTTP client

`StoreApiClient.connect(transport, cryptoProvider, session, locale)` (`:store-api-client`) registers the platform's `CryptoProvider` and answers an `HttpActionRunner` over a `SessionTransport` of the platform's transport, the app's API session and its client's language and time zone (each platform passes `{ app.session }` and `{ app.clientLocale }`): the session transport puts the session's token in each call that is not public, and renews a token refused as expired once ([ADR 0066](adr/0066-the-runner-renews-the-session.md)). Every client entry point calls it and gives the runner to its `StoreApplication` (`runner`); the presenters reach the data only through the application's `actions`, which runs on it and loses the session when an action that needs one is refused for it. The client keeps no session of its own: the sign-in, its renewal and the sign-out are actions too ([ADR 0046](adr/0046-the-sign-in-is-an-action-and-every-app-holds-an-api-session.md)).

The runner (`HttpActionRunner`) only encodes an action into an `ActionCall` (its method, path and query, JSON body, whether it is public, whether it answers bytes and whether it prefers a task) and decodes the answer. The framework's `SessionTransport` does what every platform does the same way — the session's token (`Authorization: Bearer`) unless the action is public, `X-Client-Id` on every call (one per transport), on each write a new `X-Request-Id`, the told `Accept-Language` and `X-Time-Zone`, `Accept` (`application/octet-stream` for an answer of bytes) and `Prefer: respond-async` when the call prefers a task — over the platform's `ApiTransport` (`send(method, path, headers, body): ApiAnswer`, `suspend` on every platform: no thread waits for the network), which only sends a request and awaits its answer, its headers included: `OkHttpTransport` (JVM and Android: OkHttp's asynchronous call, so Android needs no `permitNetwork`), `JsHttpTransport` and `WasmHttpTransport` (the browser's `fetch`), `IosHttpTransport` (an `NSURLSession` data task). The platform's transport holds no session: the session transport renews a token refused as `api.SESSION_EXPIRED` and repeats the call once (`SessionTransport`, over `UserSession`; [security-architecture.md](security-architecture.md#sessions-and-tokens)), as `LocalActionRunner` does in the server's process.

---

## Security

**Repositories check neither permission nor data ownership.** They are called only from inside the server: by the actions' implementations (`StoreApiImpls`), for every presentation — a remote view's presenters run them in process, a client's over their routes under `/api` —, and by the server's own code (the authentication service, the demo data, the tests). A client has no way to call a repository: only what an action does is executed, and each implementation reads and writes only what is the caller's — the user the session or the token names, never one the request names — and only the fields its answer has. The rule of each use is the implementation's ([ADR 0047](adr/0047-the-repositories-are-not-served-over-http.md)).

The whole model — authentication, sessions, trust boundaries, limitations — is in [Security architecture](security-architecture.md). This section covers what the persistence layer does.

The backend always runs with a JWT secret: every action requires `Authorization: Bearer` unless it is public (the session's actions, `/api/auth/*`), and the product image and `/openapi.json` are open. A secret shorter than 32 bytes, or the example configuration's text, is refused at start (`JwtSecretRule`). Without the secret, the backend uses the key its work directory keeps (`config/jwt.secret`, made on the first start without one, `JwtSecretFile.ensure`), so the sessions outlive a restart; `cluster.peers` needs the secret. `RestTestEnvironment` always runs with security too.

The security context carries the user's **role names** (`Role.ADMIN`, `CUSTOMER`, `MANAGER`), and so does the actions' caller (`ApiContext.user`). A role carries no permissions of its own: what it allows is what the actions that name it do. Today two do: `ProductPriceUpdate` and `ProductImageUpdate` name `ADMIN` and `MANAGER` in their contracts (`ROLES`), and each implementation checks them as it is made (`requireRole`, in its `init`), before it validates the price or looks the product up, so to anyone else a product that does not exist is a refusal too ([ADR 0048](adr/0048-an-action-for-some-roles-declares-and-checks-them.md)).

**Passwords are stored as verifiers only** (see [Server implementation](#server-implementation-jooq)); no action writes a password, and none ever returns one.

**The date of a purchase is the server's.** The purchase repository dates a purchase that comes without one when it records it (UTC, like every `TIMESTAMP` here); the checkout (`PurchaseCreate`) sends none. A caller in process may still state when a purchase was made.

**A product's description keeps only the basic markup.** The product repository cleans it on insert and update with jsoup (`ProductDescriptions`, `Safelist.basic()`): scripts, event handlers, images and `javascript:` links are dropped. Text with half of a surrogate pair goes on as it came, for the data guard to refuse.

**A user's sessions follow the user.** The user repository ends the user's sessions (`AuthenticationService.endSessionsOf`) when a change writes the login, the roles or the password, and for each user it deletes; once the write commits, the authentication service signs out the remote views signed in as that user, on every instance ([security-architecture.md](security-architecture.md)). Whatever writes the user — an action, a script, a test — gets it, since it is the repository's. Deleting a user also deletes its sessions, persistent sign-ins and intent signing secret (they refer to the user's row).

**The price of a purchase item is the server's.** On insert, alone or inside a purchase, the item repository (`PurchaseItemRepositoryImpl`) takes the product's current price in the `INSERT` itself, by a subquery, inside the caller's transaction — on every path; the price recorded comes back through `RETURNING`. The checkout's lines carry only a product and a quantity (`PurchaseLine`). An item without a product, or of one that does not exist (the price's subquery finds none, and the column is required), is refused (`InvalidRequestException`; 400 if it reaches an action's caller), and so is a quantity below 1; the checkout refuses a line of a product that does not exist before, with `PRODUCT_NOT_FOUND` (404). An update that writes the price or the product also gets the product's current price, in the same `UPDATE` (a subquery on the product the row ends up with). A price that is no finite number is refused (400) even though its value is never used.

**The product image** is read by `fetchImage(productId, size)` and written by `updateImage` (or an update that carries it); an empty image is no image (the column goes back to `NULL`; the route answers 204). With a `size`, the repository answers the image scaled to that many pixels on its longer side (`ProductImageScaling`; one already within it as it is). **The image cache is the repository's**: outside a transaction, `fetchImage` answers from `ProductImageCache` what it holds, and keeps what it reads, the original once and each size scaled from it (at most 200 images, the one asked for longest ago going first); inside a transaction it reads the database alone and keeps nothing, since the transaction may have written the image itself. A product with no image is not kept. A write of the image, or a product's deletion, drops the product's images, original and scaled, once it commits, and tells the cache's listeners (with several instances, the mesh passes it on); a read that started before a drop does not put back what it saw (the cache counts its drops).

### In the presentation

There the care is with what arrives through navigation: a route parameter is chosen by the user. When it identifies a piece of data — the receipt's `purchaseId`, for example —, the action fetches it restricted to the caller (`ReceiptQuery`: its implementation looks the purchase up by id **and** by the caller's user id, and answers `purchase.NOT_FOUND` for another user's), and never by key alone; no action takes the user from the request.

---

## Configuration and supported databases

The backend runs on **H2** (default: a file in the data directory) or on **PostgreSQL**; the database is chosen by the URL. Connections come from an Agroal pool.

The keys live in the `[database]` section of `config/application.toml` (or of `application.local.toml`, read over it), in the backend's working directory: `url`, `username`, `password`, `schema` (PostgreSQL only), `reset`, `logSql`, and `pool.*`. All of them, with their defaults, are in [`application.example.toml`](../fontes/work/config/application.example.toml).

The startup order (`BackendServer`, then `BusinessContext` with the remote host, `RemoteHostBootstrap`, [ADR 0185](adr/0185-the-backend-starts-with-one-clean-up.md)):

1. Working directory (required: `--workdir=<folder>` or `STORE_WORKDIR`; without it the backend prints why and exits with code 2), logging (`LogBootstrap`: `config/logback.xml`, or the console only without it), and configuration (`config/application.toml`, with an optional `application.local.toml` over it, whose reading makes `data/`, `log/` and `tmp/`; `StoreConfig.config`); then the JWT secret, checked before the database is opened, cryptography and the scheduled executor.
2. `SqlDataSourceSupport` builds the pool.
3. `StoreRepositoryBootstrap.initialize(…)` registers the `DSLContext`, the `TransactionService`, and the repositories.
4. `DBCreate` creates what is missing and runs the migrations; the seed writes through repositories of its own, over the same connection.
5. The store's actions start (`StoreApiImpls.start`, which keeps the registry in `StoreApiImpls.REGISTRY`).
6. With the JWT secret — the configured one, or the work directory's (`config/jwt.secret`) —, the remote view's sessions: their hosting (`RemoteHostBootstrap.configureHosting`), signing with a key derived from the secret (`RemoteSigningKey`, in a `RemoteAppSecurity`); then the metrics and health checks start (`Observability`), following them.
7. The mesh to the other instances, if `cluster.peers` names them (`ClusterMesh`; the backend does not start with peers and no JWT secret). It connects once the server is up.
8. With the same secret, `StoreRepositoryBootstrap.initializeSecurity(…)` registers the framework's authentication service (`framework-auth`, over the Store's users) — with the session-end notices going through the mesh, and without it to no one (`SessionEvents.NONE`) — which evicts expired sessions and persistent sign-ins, nonces and old failed sign-ins on the same scheduler, given in its `AuthSettings`, until the backend stops; the remote views start following the authentication service (`RemoteHostBootstrap.signOutUser`, `signOutChangedUsers`): a user whose sessions are ended is signed out of them.
9. Last, the tasks of the actions that report (`ApiTasks`) and the dispatcher the API is served by (`ApiDispatcher`), which the context keeps: the tasks close first, while what they run on is still there.
10. The routes (the remote host's, the API at the root and under each deployed context, the mesh's), then the remote sessions' background work (the flush, and the release of the sessions whose client went away, on the backend's one scheduler: `RemoteApplicationRegistry.init`), then the HTTP server, then the connections to the other instances.

Every step pushes its undoing on the server's one clean-up (a `Defer`), which runs in the reverse order: the remote sessions' work and the HTTP server stop first, then the context. The shutdown hook is registered before the start, so a start that fails is undone too.

---

## Tests

Repository tests are written in `AbstractXxxRepositoryTest` classes and run on the jOOQ repositories directly. The actions are tested in process (`StoreActionsTest`) and over HTTP (`StoreActionsRestTest`, HTTP client → embedded Javalin → action → repository), and the image route, in `:backend`, by `ImageControllerTest` (an image source of its own) and `ProductImageEndpointTest` (the whole backend, over its repository).

```bash
cd fontes
./gradlew test                              # suite on H2
./gradlew :store-tests:testPostgres      # the same suite on embedded PostgreSQL
./gradlew check                             # both
```

- `testPostgres` starts an embedded PostgreSQL by itself. With `STORE_TEST_PG_URL` (and `STORE_TEST_PG_USER`, `STORE_TEST_PG_PASSWORD`) it uses that server — **and deletes its data**; point it at a dedicated schema with `?currentSchema=…`.
- `RestTestEnvironment(name)` serves what the server serves over HTTP (`StoreApiRoutes`), always with security on; `env.actionsAs("jdoe")` (or `loginAs`) signs a client in, `anonymousActions()` does not, and the repositories it exposes are the server's own, in process, to arrange the data and check what a call wrote.
- `LiveBackendSmokeTest` exercises a running backend the way an HTTP client would (sign-in, catalog and image, checkout, statement and receipt). It only runs with `STORE_LIVE_BACKEND_URL` set, and writes a purchase to that backend.

Beside the written cases, two groups of **generated properties** (kotest-property) run with the suite, on both databases:

- **Hostile input** (`hostile/`): the HTTP API (the actions and the image), the sign-in and the remote view channel sent what no client of this project writes — never a 5xx, every table still reads, the session still answers.
- **Fault injection** (`fault/`): writes made while the database or the remote view's socket fails — what the caller was told must be what the database holds.

Each runs 100 cases by default; `-PpropertyTries=2000` digs deeper. Mutation testing (PIT, `mutation.sh`) is run by hand. All of it is described in the [store-tests README](../fontes/br.com.wdc.kt.store/br.com.wdc.kt.store.tests/README.md).

---

## How to add an entity

1. **Domain** (`:store-domain`, package `domain.<entity>`): the entity (a `KeyedEntity`, with nullable fields), the `XxxCriteria` with the filter fields and the `OrderBy`, and the `XxxRepository` interface with `ownFieldsProjection()`, `fetchById`, and the `BEAN` holder.
2. **Schema** (`:store-scripts`): the table, the sequence, and the ordering indexes in `DBCreate`; the migration for existing databases; the seed data in `DBReset`, if applicable. Regenerate the jOOQ classes.
3. **Server** (`:store-persistence`): the `XxxRepositoryImpl` with the `QUERY` mapping, the conditions, and the ordering; registration in `StoreRepositoryBootstrap`.
4. **Actions**: if a screen needs it, an action in `:store-api` (a class with its contract, in the package of its subject, answering structures of its own, never the entity; added to `StoreApi.ALL`), its implementation in `:store-api-impl` (for the caller: never a user id from the request; reading only the fields its answer has; a private class `XxxImpl : ApiCall<Xxx, …>` of its subject's `XxxApiImpls`, made for each call by its constructor, `register(Xxx, ::XxxImpl)`, which takes the call's `ApiContext`, keeps the caller and the repositories in final fields and reads nothing — the reads are `run`'s; an action for some roles names them in its contract and calls `requireRole` in the class's `init`: [ADR 0163](adr/0163-every-implementation-is-an-object-made-for-each-call.md)), and the presenter that needs it runs it (`app.actions.run(Xxx(…))`). `StoreApiRoutes` serves it at its route with nothing more, and the OpenAPI document describes it from its contract. The presentation never reaches the repository.
5. **Tests**: an `AbstractXxxRepositoryTest` with its subclass, and the action in `StoreActionsTest` and `StoreActionsRestTest`.

For read-only data (a dashboard, for example), the interface extends `ReadOnlyRepository`.

The four existing repositories serve as models; `Product` is the simplest, and `Purchase`/`PurchaseItem` show associations, a collection, and a mutual relation.
