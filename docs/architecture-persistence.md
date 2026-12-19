# Persistence Architecture

How WDC Store stores and queries data: the repository contract, criteria, projection, transactions, and the REST path. The same use case runs on the server, talking to the database, and on a client, talking HTTP — guaranteeing that is why this architecture exists.

## Contents

- [Overview](#overview)
- [Modules](#modules)
- [Repository](#repository)
- [Criteria](#criteria)
- [Projection](#projection)
- [Server implementation (jOOQ)](#server-implementation-jooq)
- [Schema, migrations, and codegen](#schema-migrations-and-codegen)
- [Transactions](#transactions)
- [REST API](#rest-api)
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
        CODEC["XxxCodec (JSON)"]
        TX["StoreTransactions.BEAN"]
    end

    subgraph "Server — JVM"
        IMPL["XxxRepositoryImpl (jOOQ)"]
        CTRL["XxxApiController<br/>(access control)"]
        TXS["TransactionServiceImpl"]
        DB[("H2 or PostgreSQL")]
    end

    subgraph "Client — KMP"
        HTTP["HttpXxxRepository"]
        RTX["RestTransactionService"]
    end

    REPO --> IMPL
    REPO --> HTTP
    IMPL --> DB
    CTRL --> IMPL
    HTTP -- "POST /api/repo/…" --> CTRL
    CODEC -. "same codec" .-> CTRL
    CODEC -. "same codec" .-> HTTP
    TX --> TXS
    TX --> RTX
    RTX -- "/api/tx/…" --> TXS
```

Three ideas underpin the design:

1. **One contract, two implementations.** `Repository<E, C, K>` is implemented on the server on top of jOOQ and on the client on top of HTTP. Whoever uses a repository doesn't know which side it is on. The presenters use neither: they run the server's actions (`StoreApi`, in `:store-api`), whose implementations (`StoreApiImpls`, in `:store-api-impl`) are the server-side code that calls the repositories on their behalf ([ADR 0043](adr/0043-the-presentation-calls-actions-the-repositories-stay-in-the-server.md), [ADR 0045](adr/0045-an-action-is-a-rest-route-declared-in-a-contract-module.md)).
2. **The same codec on both sides.** Each entity has an `XxxCodec` that reads and writes the entity and the criteria as JSON. The REST controller and the HTTP client use the same class, without reflection — what one writes, the other reads.
3. **The transaction belongs to whoever knows the unit of work.** Repositories neither open nor close transactions: they join whichever one is open. The use case draws the boundaries.

---

## Modules

| Module | Platform | Contents |
|---|---|---|
| `:framework-api` | KMP | The actions' contract: `ActionContract`, `ApiError`/`ApiException`, `ApiTiming`, `JsonCodec`, `ActionRunner`, `HttpActionRunner`, `@ApiDoc` |
| `:framework-api-server` | JVM | `ApiRegistry`, `ApiInvoker`, `LocalActionRunner` |
| `:framework-domain` | KMP | `Repository`, `Page`, criteria, projection, codecs, transaction contract, exceptions |
| `:framework-persistence` | JVM | `TransactionServiceImpl` (JDBC), `TransactionScope`, remote transaction coordinator |
| `:framework-jooq` | JVM | `JsonQueryBuilder`, H2 and PostgreSQL dialects, `CriterionTranslator` |
| `:framework-rest` | JVM | REST APIs on Javalin: routes, pluggable security, exception map, per-request context and transaction, OpenAPI, `RepositoryRpc`, the actions' routes (`actions(…)`) |
| `:store-domain` | KMP | Entities, `XxxCriteria`, `XxxCodec`, `XxxRepository`, `StoreTransactions` |
| `:store-api` | KMP | The contracts of the presentation's actions (`StoreApi`), by subject (`product`, `purchase`), with their structures and errors |
| `:store-api-impl` | JVM | `StoreApiImpls`: what the server does for each action, over the repositories |
| `:store-persistence` | JVM | `XxxRepositoryImpl`, generated jOOQ classes, authentication, bootstrap |
| `:persistence-rest` | JVM | The WDC Store API on `framework-rest`: the actions, each entity's RPC with access control, `/api/tx`, `/openapi.json` |
| `:store-persistence-client` | KMP | `HttpRepository`, per-platform transports, `RestTransactionService` |
| `:store-scripts` | JVM | `DBCreate`, `DBReset`, migrations, jOOQ class generator |
| `:store-tests` | JVM | The tests of all of it: each repository in process and through REST, the data policies, transactions, sessions, the schema, and the generated properties (contract, hostile input, fault injection) |

The three WDC Store persistence modules are grouped under the `br.com.wdc.kt.store.persistence/` directory, as `persistence.impl` (`:store-persistence`), `persistence.rest`, and `persistence.client`.

In the domain, each entity has its own package: `domain.product`, `domain.user`, `domain.purchase`, `domain.purchaseitem`.

---

## Repository

The contract has two levels: code that only queries implements (or asks for) the read-only one; the full one adds writing.

```kotlin
interface ReadOnlyRepository<E, C, K> {
    suspend fun count(criteria: C): Int
    suspend fun fetch(criteria: C, offset: Int = 0, limit: Int = 0): List<E>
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
- **`insert` also accepts a projection.** It says which fields go into the `INSERT`; whatever is left out gets the column default. Without a projection, the fields that have a value go in (null ones are left out). The bean comes back complete: the generated key and whatever the database filled in.
- **`insertOrUpdate`** inserts when `oldBean` is `null` and updates otherwise — it doesn't query the database to decide. The projection applies to both.
- **`fetch`**: `0` in `offset` or `limit` means "no skip" and "no limit". Watch the positional order: `fetch(c, 10)` skips ten rows; to limit, name the argument — `fetch(c, limit = 10)`.
- **The row cap is part of the contract** (`RowCap`, `framework-domain`): at most 1000 rows. A negative `offset` or `limit` is refused (`InvalidRequestException`), and so is a `limit` above the cap; a `fetch` without a limit that would bring more rows is refused rather than cut short — a list cut at the cap would look complete. Each implementation queries with `RowCap.queryLimit` (one row past the cap when there is no limit) and returns through `RowCap.fetched`; the HTTP client checks before sending. The same call is refused the same way in-process and through REST. For the collections of a row ([ADR 0030](adr/0030-the-row-cap-holds-for-collections.md), [ADR 0039](adr/0039-a-repository-says-which-collection-needs-a-limit.md)): a collection's `limit` above the cap is refused; without a limit a collection comes whole, and the SQL counts nothing. Which collection may grow so that it must be asked with a limit is the repository's to say, in its projection check, with `RowCap.requireLimit(collection, name, max)`: the items of a purchase must be asked with a limit of at most `PurchaseRepository.MAX_ITEMS` (1000), paged with the offset. On PostgreSQL the slice of a collection is cut in a derived table correlated with the parent row (the rows are read once); H2 takes neither that nor `LATERAL`, and the slice there is an `IN` over the child's primary key. A projection may reach the same entity more than once, through any relations — an entity met again is not taken for the same rows —, and the builder bounds no depth. What a projection must not ask for, by the meaning of the relations, is refused by the repository the query starts from, in the projection check of its mapping (`setProjectionCheck`): the repository of items refuses an item's purchase with its items (item → purchase → items), which would bring the whole collection again for each of its rows, and the repository of purchases refuses the same from its side (purchase → items → purchase → items). The check only refuses — it does not trim the projection —, and a shape that can start from several repositories is checked in each ([ADR 0038](adr/0038-an-entity-met-again-is-not-the-same-rows.md)).
- **`fetchPage`** returns `Page(items, page, totalPages, totalItems)`. The page counts from 0 and holds 1 to 1000 rows (`RowCap.checkPage`): a page of 0 rows would be the whole table. A page whose offset does not fit an `Int` is empty, with the real total.
- **`delete` with empty criteria is refused** (`InvalidRequestException`) for all four entities. Deleting everything because a filter was forgotten is not a use case.
- **`fetchById`** is a default method on each entity's interface: it builds the criteria from the key and calls `fetch`. Fetching by id thus goes through the same projection, security, and transaction rules as other queries.

Repositories are registered in holders (`ProductRepository.BEAN`, …) by the composition root: the backend and the tests register the jOOQ implementations; the clients, the HTTP ones.

---

## Criteria

Each entity has an `XxxCriteria` with one field per filter. The field is created with the criteria and is never `null`; it accumulates **comparison requests**.

```kotlin
val criteria = ProductCriteria()
    .withName("Wilson Ball")                       // equality
    .withOrderBy(ProductCriteria.OrderBy.CHEAPEST_FIRST)

criteria.price.between(10.5, 50.5)                 // range
criteria.productId.isIn(listOf(1L, 2L, 3L))        // set
criteria.name.or().startingWith("Wilson")            // "or" within the field…
criteria.name.containing("Tape")                   // …with this other request
```

- Requests on **the same field** combine with `AND`; after `or()`, with `OR`. **Different fields always combine with `AND`.**
- **Alternative groups** (`anyOf`, server side only): a criteria may carry groups — each one a criteria of the same entity — and then matches when its own fields match **and** at least one group does. The repository translates them with `CriterionTranslator.anyOf` as an `OR` of the groups. They exist for the REST API's [data policies](#security), which restrict the rows of several roles at once; **they do not travel**: the codec refuses them on the client, and an `anyOf` key reaching the server is a 400.
- A field with no request doesn't filter. The `withXxx(value)` shortcuts ignore `null`.
- `isIn(null)` doesn't filter ("not provided"), but `isIn(emptyList)` filters by nothing: the query matches no rows, and `delete` deletes nothing. On the wire, it goes out as `{ "o": "IN" }` with no values.
- There are three families, and the compiler only offers what each one allows: `Criterion` (equality, `ne`, `isIn`, nullness), `ComparableCriterion` (plus `gt`/`ge`/`lt`/`le`/`between`), and `TextCriterion` (plus `like`/`ilike`/`startingWith`/`containing`).
- **Text is compared as written, on both databases.** `eq`, `ne`, `isIn`, `like`, the comparisons and `between` see the case of a text; leaving case aside is asked for, with `ilike`, `containing` or `startingWith` — on H2 and on PostgreSQL alike (no column ignores case by itself: `EN_PRODUCT.NAME` was `VARCHAR_IGNORECASE` on H2 until migration 0013). What "the same letter in another case" means outside ASCII is each database's: H2 uses Java's rules, PostgreSQL its database's locale.
- **The order of texts is each database's.** `NAME_A_TO_Z` and `LOGIN_A_TO_Z` sort by the column as the database sorts text: H2 by the characters' codes (every capital before every small letter, accents after `z`), PostgreSQL by the collation the database was created with (usually the language's: `apple`, `Banana`, `cherry`). The same holds for `gt`/`lt`/`between` on a text. It is not made equal here: forcing one collation in every `ORDER BY` would put the ordering indexes out of use on one of the databases, and leave the comparisons apart from the order. A deployment that needs the same order on both creates the PostgreSQL database with the `C` collation.
- **Ordering is named by its effect** — `NAME_A_TO_Z`, `MOST_RECENT_PURCHASE_FIRST` — not by column. The repository translates the name into columns and adds the tie-breaker by key. Each ordering has an index backing it, declared in `DBCreate`.
- Some fields are not columns of the table itself: `PurchaseCriteria.productId` (purchases that contain the product) and `PurchaseItemCriteria.userId` (items of the user's purchases) become `EXISTS` over the other table. To whoever builds the filter, they are fields like any other.

In JSON, a criteria is the object with the requests, and a bare value is a shortcut for equality:

```json
{ "price": { "p": [ { "o": "GE", "v": [10.5] }, { "o": "LE", "v": [50.5] } ] },
  "name":  { "or": true, "p": [ { "o": "LIKE", "v": ["Wilson%"] }, { "o": "EQ", "v": ["Thread Seal Tape"] } ] },
  "productId": 3,
  "orderBy": "CHEAPEST_FIRST" }
```

An operator the server doesn't know is ignored; an unknown `orderBy` is refused with 400, stating the value received and the accepted ones. So is a request whose values do not fit its operator (`BETWEEN` with one value, `EQ` with none, `null` in an ordering comparison, `LIKE` or `BETWEEN`) or a value that does not read as the field's type (`""` for a number): only the JSON `null` is a null operand. A null operand means "has no value": `EQ null` is `IS NULL`, `NE null` is `IS NOT NULL`, and `IN` with a null among its values also takes the rows without one. A `LIKE` or `ILIKE` pattern that ends in an escape character that escapes nothing is refused (400).

---

## Projection

The projection is an instance of the entity itself: **a filled-in field means "bring this field"**. The values come from `ProjectionValues` and are only markers.

```kotlin
val pv = ProjectionValues
val projection = Purchase().apply {
    id = pv.i64
    buyDate = pv.instant
    user = User().apply { id = pv.i64; name = pv.str }
    items = pv.singletonList(
        PurchaseItem().apply { id = pv.i64; price = pv.f64; product = Product().apply { name = pv.str } },
        PurchaseItemCriteria().withOrderBy(PurchaseItemCriteria.OrderBy.MOST_EXPENSIVE_FIRST),
        limit = 3,
    )
}
val purchases = repo.fetch(PurchaseCriteria().withUserId(userId).withProjection(projection))
```

- An **association** (`user`) is projected by another instance. When it asks only for the key, the value comes from the row itself, without a subquery.
- A **collection** (`items`) is projected by a one-element list — the shape of each item. With `pv.singletonList(shape, criteria, limit, offset)` the collection is also filtered, ordered, and sliced. This crosses REST: the projection collection travels as an envelope `{ shape, where, limit, offset }`.
- Without a projection, each repository uses its default one (`ownFieldsProjection()`): the scalar fields and the association keys. The product image and the user password are left out (the image comes when a projection asks for it). Through the REST API with security on, a read without a projection gets the entity's **default shape** instead, cut to what the caller's roles read (see [Security](#security)).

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
- `CriterionTranslator` translates each criteria field into a jOOQ condition; values are always *bind values*.
- The module's `DSLContext` (`StoreDSLContext.BEAN`) uses the current transaction's connection or, outside a transaction, a standalone connection in autocommit.
- Repositories don't wrap exceptions: the real one propagates, and the REST layer translates it into a status.
- **Every statement goes through the data guard** (`DataGuard`, `framework-jooq`, installed on the `DSLContext` by `StoreRepositoryBootstrap`): a bind value no column can hold is refused before the statement runs — text with half of a surrogate pair (H2 stores it and then fails every JSON read of the row: one such name took the whole product listing down) and a NaN or infinite number — and a constraint violation (SQLState class 23: a required field without a value, a reference to a row that does not exist, a value already taken) becomes `ConstraintViolationException`, an `InvalidRequestException` (400). The H2 insert, which runs straight on JDBC, applies it by hand.
- **A value a column cannot hold is the request's fault** (`DataGuard.violationOf`): text longer than the column (SQLState 22001), a number out of its range (22003), a character the database does not store (22021, PostgreSQL's NUL) are `InvalidRequestException` (400). A date goes to a `TIMESTAMP` column through `DataGuard.timestamp`: cut to the microsecond the column keeps (the database would round `9999-12-31T23:59:59.999999999Z` up into year 10000, which no read of the table parses back) and refused outside years 1 to 9999.
- **Rows come in key order when the criteria asks for none.** Each repository's ordering falls back to the key: without it the database returns rows in whatever order it finds them (on PostgreSQL an updated row moves), and a slice of that — `offset`, `limit`, a page — is a page of nothing.
- **An update without a projection writes the image too**, when it carries one: the default projection of a read leaves the image out, but a field with a value is written, as through the API.
- **A login is one user's, however it is typed.** `EN_USER.USERNAME_KEY` holds the login as a sign-in compares it (`LoginKey.of`: trimmed, lower case), unique in the database. The user repository writes it with every login it writes — on insert through a mapping of its own (`INSERT`, the read mapping plus the key, worked out from the login and never read into a user), on update beside `USERNAME` —, so a login that is another user's in any case, or with spaces around, is refused as a value already taken (400, `ConstraintViolationException`). The key is not a field of `User`, and is never read into one. `UserCriteria` has a criterion for it — `loginKey`, set by `withLogin(typed)`, which applies `LoginKey.of`; on the wire `"loginKey"`, allowed by the data policy to whoever may filter by the login. A filter by `userName` stays exact. The sign-in looks a user up by the key: `UserRepositoryImpl.findByLogin`, in the authentication service (the sign-in action answers who the user is, `SessionUser`, so the client reads no repository at sign-in). Whoever writes `EN_USER` past the repository (the demo data, a migration, a test's SQL) writes the key too — the column is required.
- **Passwords are stored as verifiers only.** The user repository refuses a password that is not a SCRAM verifier (as typed, it would be kept in the clear); whoever has the password makes the verifier first (`PasswordVerifiers.fromPassword`), as the REST API does. A null password never clears the stored one.
- **`insert` also comes from the mapping:** `QUERY.insert(bean, projection)` builds the `INSERT` from the mapping's columns (associations by the foreign key declared in `key`; derived fields and identity columns are left out) and reads the inserted row back through the same JSON projection as fetch. On PostgreSQL it is a single statement (`WITH … INSERT … RETURNING`); on H2, a plain `INSERT` followed by a `SELECT` by key — H2's `FINAL TABLE` (seen on 2.4.240) leaves the row written when the statement fails on a constraint. The WDC Store repositories only fill in the id from the sequence before calling it (the item repository also the price, below).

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
- **A nested block that fails dooms the whole transaction.** If a `required` (or `mandatory`, `supports`) inside another one throws, everything is rolled back even when the caller catches the exception and carries on, and the outer `required` throws `TransactionSystemException` ("The transaction was rolled back: a call inside it failed.") instead of returning its result. Only `setRollbackOnly()` rolls back without throwing. The same holds on the server and in the client's remote transaction.
- The use case must tolerate the service being absent — `StoreTransactions.BEAN.getOrNull()` — and run directly in that case (tests without persistence).
- For the presentation, a write is an action whose method writes (`POST`, `PUT`, `PATCH`, `DELETE`), which `ApiInvoker` runs exactly this way: `required` on `StoreTransactions` when there is one, directly otherwise. This is how checkout works: `CartManager.commit` runs `PurchaseCreate` (`POST /api/purchases`), whose implementation (`PurchaseApiImpls`) inserts the purchase and its items in one transaction, on the server — called in process (a remote view) or over HTTP (a client). A failure halfway doesn't leave an orphan purchase. **A checkout whose answer is lost is not bought twice:** the cart sends it under an id of its own (`Checkout.checkoutId`), made at the first attempt and kept until the cart changes or the purchase is made. The purchase records the id (`EN_PURCHASE.CHECKOUT_ID`, unique per user), and the same id again answers that purchase and buys nothing — however long after, and also while the first is still being recorded: the implementation locks the user's row first (`PurchaseRepositoryImpl.idOfCheckout`), so one user's checkouts run one after the other. The id lives with the cart in memory: a reload of the page starts another.
- `afterCommit { … }` schedules a task for after the current physical transaction commits (notifying a background process, for example): it runs only if the transaction commits, in scheduling order, already outside it; if rolled back, the task is discarded. Without a transaction, it runs immediately. A task failure goes to the log and doesn't change the transaction's outcome. On the server, a task scheduled inside a remote transaction runs on its commit. The tasks of a transaction that committed run even when the caller was cancelled meanwhile; a task that throws an `Error` is logged like any other failure, and a task's own timeout stops neither the other tasks nor the call.

There are two implementations, and the use case doesn't know which one it is using:

| Where | Implementation | What it does |
|---|---|---|
| Server | `TransactionServiceImpl` | JDBC transaction on the connection from the module's `DataSource` |
| REST client | `RestTransactionService` | Opens a **remote transaction** on the server and closes it over HTTP |

### Remote transaction

A REST client that needs several atomic writes opens a transaction on the server:

1. `POST /api/tx/begin` with `{ "txId": "…" }`, an id **the client made** (a UUID) → the same `{ "txId": "…" }`
2. Subsequent calls carry the `X-Tx-Id` header and join the same physical transaction.
3. `POST /api/tx/commit` or `POST /api/tx/rollback` ends it. `GET /api/tx/status` tells what happened, for whoever lost the response.

`RestTransactionService` does this under `required { }`. On the server, a coordinator keeps the open transactions and applies the safeguards:

- **Owner.** The transaction belongs to whoever opened it — the authenticated user **and** the client instance (`X-Client-Id`), or, without security, just the `X-Client-Id` — and no one else may use it (403). The same user on two clients (desktop and web) doesn't block themselves.
- **Lost header.** A write **without** `X-Tx-Id` from someone who has an open transaction is refused (409), instead of committing on its own outside the transaction.
- **Failing request.** The write runs as a participant in the remote transaction: if it fails halfway, the transaction is doomed, and the commit rolls it back and responds 409, instead of committing the partial write.
- **One at a time per user.** Each open transaction holds a pooled connection, so a user has one of its own at a time, whatever `X-Client-Id` it sends: another `begin` waits its turn, in order, for up to 10 seconds (4 may wait), and past that gets 429 with `Retry-After`. A `requiresNew` inside an open transaction names it (`parentTxId`), waits for no turn, and is one at a time beside each transaction (409 for a second); a user's transactions in all, those included, are 4 at most. In total, the open transactions never take the whole pool: the backend's cap is the pool's size less a reserve of 10 connections ([ADR 0025](adr/0025-one-remote-transaction-per-user-at-a-time.md)).
- **Abandonment.** A transaction without a call for 5 seconds, or open for 30, is rolled back by the server, by a sweep that runs every second (`remoteTransaction.*` in `[database]`) and on every `begin`. A call that carries an unknown `txId`, or one the server already rolled back, responds 410; a **commit** of a transaction the server rolled back answers 409 while its outcome is remembered (it is not committed, and the status says so).
- **Lost begin.** The client names the transaction, so a `begin` that fails without telling whether it opened is rolled back by that id — even before it arrives: the rollback of an id never begun is recorded (for a caller the server can tell apart, up to a bound), and the begin arriving late is refused (409). The same `begin` again is the transaction already open ([ADR 0024](adr/0024-a-call-is-carried-out-once.md)).
- **In use.** A rollback requested while a request is using the transaction takes effect immediately, but the connection only closes when the request finishes; a commit at that moment is a conflict (409).
- **Repetition.** Repeating the same outcome is harmless; asking for the opposite is a conflict (409).
- **Lost response.** If the commit fails in transport (timeout, dropped connection), the client asks for the `status` before deciding: committed is success, open is rolled back. A transaction being finished answers `open` until its outcome is recorded, not `unknown`, and refuses the rollback (409): the client then asks again, a few times, until the outcome is there. The same question settles a **409 on commit** — it may be the answer to a second sending of a commit that is being carried out — and a commit whose call was cancelled; the status is the recorded outcome as soon as there is one, also while the transaction's after-commit tasks run ([ADR 0027](adr/0027-the-outcome-of-a-remote-commit-is-asked-about.md)). A block that fails or is cancelled still sends its rollback.
- **A write is carried out once.** Every call of the client carries `X-Request-Id`, a new id per call. The server keeps the answer of a write that succeeded, per caller, id, method and address (the path as sent, with the query string), for two minutes (`IdempotentWrites`, in `framework-rest`): the same call again — an HTTP client sends one again on its own when its connection drops before the response — gets that answer instead of writing twice (a copy arriving while the first runs waits for it, up to 30 seconds). An id used again on another method or address is another call, and is carried out. The JVM and Android transport (`OkHttpTransport`) sends each call once.

Two limits to keep in mind:

- **Reads participate** in the remote transaction: inside the block, `fetch`, `count`, `fetch-page` and `fetch-by-id` carry the `X-Tx-Id` and see what the transaction already wrote. Another client keeps seeing only what is committed.
- `notSupported` inside a remote transaction is for reading, not writing — the server can't tell "suspended transaction" from "lost header". To write outside it, use `requiresNew`.

The client's current transaction goes with the **coroutine** that opened it, in its context (and in the coroutines that one starts): HTTP suspends, and an action that runs while the block waits on the network does not carry its `X-Tx-Id`. The transaction is told apart by the client's `clientId`, so a transport that wraps another (to log, to measure) is the same client. Two consequences: **the calls of one remote transaction must still be sequential** (two at once would both carry the `txId`, and the server refuses concurrent use of it, 409); and a block that starts a context of its own — a nested `runBlocking`, a coroutine of another scope — leaves the transaction. `inRemoteTransaction(txId) { }` runs a block in a transaction opened by hand (tests).

---

## REST API

All entities have the same operations, under `/api/repo/<entity>` (`user`, `product`, `purchase`, `purchase-item`):

| Route | Transactional | Body | Response |
|---|---|---|---|
| `POST …/insert` | yes | `{entity, projection?}`, or the bare entity | `{success, id, entity}`; only `{success: false}` when nothing was inserted |
| `POST …/update` | yes | partial entity — the keys present are the fields to update | `{success}` |
| `POST …/delete` | yes | criteria fields | `{count}` |
| `POST …/count` | no | criteria fields | `{count}` |
| `POST …/fetch` | no | criteria + `projection?` + `offset?` + `limit?` | `{items}` |
| `POST …/fetch-page` | no | criteria + `projection?` + `page` + `pageSize` | `{items, totalItems}` |
| `POST …/fetch-by-id` | no | `{id, projection?}` | entity or 404 |
| `GET …/{id}` | no | — | entity or 404 |
| `GET product/{id}/image` (`?size=N`: scaled down to fit N pixels, 16 to 1024, never enlarged) | no (public) | — | bytes, with an `ETag` the browser revalidates by (304); 204 if no image; 404 if no such product |
| `PUT product/{id}/image` | yes | bytes | `{success}` |

Every write is atomic: it runs in the remote transaction given by `X-Tx-Id` or, without it, in a transaction of the request's own.

Entity routes are a [`framework-rest`](../fontes/br.com.wdc.kt.framework/br.com.wdc.kt.framework.rest/README.md) `RepositoryRpc`, one per entity, and `RepositoryApiRoutes.create()` assembles the whole API. Each controller configures its entity's RPC: the entity's **data policy** (`rpc.policy`, package `security`), which decides every access, and what goes with a write, in the `beforeInsert`/`beforeUpdate`/`beforeDelete` hooks (the password's verifier and the end of a user's sessions; the product image cache). The transaction bridge and the `/api/tx` routes also come from the framework.

Errors come back as `{"error": "…"}`:

| Status | When |
|---|---|
| 400 | Invalid request: unknown `orderBy`, a malformed criterion (values that do not fit the operator, a value that does not read), `limit`/`offset`/`page`/`pageSize` that are not JSON integers or are negative, `limit` or `pageSize` above 1000 or a `fetch` without `limit` that would bring more than 1000 rows, a collection's `limit` above 1000, the items of a purchase asked without a limit, an item's purchase asked with its items, `delete` without a filter, `update` without an id, an `anyOf` key in the criteria, the key of a new row (or of a row of its collections), an item without a product, of an unknown product or with a quantity below 1, a password that does not decrypt with the session key or is blank, a body with content after the JSON document, text with half of a surrogate pair or a number that is not finite, a constraint the data refuses (a required field without a value, a reference to a row that does not exist, a value already taken — a login that is another user's, however it is typed), a value a column cannot hold (text too long, a number out of range, a date outside years 1 to 9999), `X-Tx-Id` missing on `/api/tx` commit, rollback or status, a `begin` without `txId` or with one that is not 1 to 64 letters, digits or `-`, an `X-Request-Id` longer than 64 characters |
| 401 | Missing or invalid token (with security enabled). A path with no route responds 404, with or without a token |
| 403 | Refused by the data policy, with the fields at fault named in the message (`not allowed to read user fields [password]`): a field the caller's roles do not read, filter or sort by; an operation no role allows; a write of a field not granted; a row created for someone else; an update or delete by a role that does not update or delete the entity |
| 404 | Not found: `fetch-by-id` or `GET {id}` of a row that doesn't exist or that the caller doesn't reach, the image of a product that doesn't exist, or an update of a row the caller's update grants do not reach and they cannot read either (told the same way as a missing row; no WDC Store role has such a grant today) |
| 409 | Remote transaction conflict: a write without `X-Tx-Id` while the caller has a transaction open, a transaction in use by another request or doomed by a failed one, the opposite outcome asked for, a `begin` with an id of another owner or already finished, a second transaction beside the same one. Also the copy of a write (same `X-Request-Id`) that is still being carried out after 30 seconds |
| 410 | Unknown or expired remote transaction |
| 429 | Too many open remote transactions (with `Retry-After` when it is the user's turn that did not come; without it for the caps); the session's actions (`/api/auth/*`) from one address above `security.auth.requestsPerMinute` (`AddressRateLimit`), and a login while the user's failed sign-ins are being slowed down (`LoginThrottle`), both `api.TOO_MANY_REQUESTS` with `Retry-After` |
| 500 | Unexpected failure: `{"error": "Internal server error"}`, with the error recorded in the log |

**The presentation's actions** are served beside them, by the same API, each at its own method and route under `/api` (`actions(…)` of `framework-rest`, in `RepositoryApiRoutes.create`):

| Action | Route | What it answers |
|---|---|---|
| `ProductListQuery` | `GET /api/products?limit` | The products by name, without their descriptions |
| `ProductQuery` | `GET /api/products/{productId}` | One product, with its description; `product.NOT_FOUND` |
| `ProductPricesQuery` | `GET /api/products/prices?productId=…` | What the products cost now |
| `ProductImageQuery` | `GET /api/products/{productId}/image` | A product's image, as bytes; public; `product.NOT_FOUND` when it has none |
| `PurchasesPageQuery` | `GET /api/purchases?page&pageSize` | One page of the caller's purchases |
| `ReceiptQuery` | `GET /api/purchases/{purchaseId}/receipt` | The receipt of one of the caller's purchases; `purchase.NOT_FOUND` |
| `PurchaseCreate` | `POST /api/purchases` | The purchase id; `purchase.INVALID_ITEM` (400), `purchase.PRODUCT_NOT_FOUND` (404) |

The parameters go in the path and the query, a body as JSON, each through the contract's codecs. Each runs in `StoreApiImpls.invoker` for the user the token names — an action that is not public without a token is 401 (`api.SESSION_EXPIRED`) — and a write (the checkout) in one `StoreTransactions` transaction, carried out once per `X-Request-Id`. The answer carries `Server-Timing: action;dur=…`. A failure answers its status and `{"code", "message", "params"}`, the code `subject.NAME`: one the action declares, or one of the `api.*` codes every action may answer (`api.INVALID_INPUT`, `api.INTERNAL`, …). The presenters use only these (but the image, which the views still load from `/api/repo/product/{id}/image`); `/api/repo` and `/api/tx` are still served, for the tests and other clients.

**The full description is at `GET /openapi.json`** (OpenAPI 3). The criteria fields, orderings, and operators it lists are read from the domain at runtime, and `OpenApiSpecTest` checks that every documented route exists, and that what the server answers to each is one of the responses the document gives it.

---

## HTTP client

`HttpReadOnlyRepository<E, C, K>` implements the queries once for all entities, and `HttpRepository<E, C, K>` extends it with writing; each `HttpXxxRepository` only provides the codec and the path. A read-only repository on the client extends `HttpReadOnlyRepository` directly. `HttpProductRepository` adds reading and writing the image.

`HttpTransport` is `suspend` on every platform: no thread waits for the network. `BaseHttpTransport` does what is common, and each platform only sends a request and awaits its answer — `OkHttpTransport` (JVM and Android: OkHttp's asynchronous call, so Android needs no `permitNetwork`), `JsHttpTransport` and `WasmHttpTransport` (the browser's `fetch`), `IosHttpTransport` (an `NSURLSession` data task). The common part:

- sends the access token the app's session gives (`accessTokenSupplier`). It can also renew the session on 401 and retry the call once (`refreshHandler`, `onAuthFailure`), but no app sets those hooks: the apps renew in the presentation (`StoreSession`, [security-architecture.md](security-architecture.md#sessions-and-tokens)); only the tests of `/api/repo` use them (`TestSession`);
- always sends `X-Client-Id`, and `X-Tx-Id` when there is a current remote transaction;
- turns the error response into the exception the server threw — 400 `InvalidRequestException`, 401 `UnauthenticatedException`, 403 `AccessDeniedException`, 404 `NotFoundException`, 409 `TransactionConflictException`, 410 `RemoteTransactionNotFoundException`, 429 `TooManyRequestsException` (too many open remote transactions); anything else, `BusinessException`. The message is always `HTTP <status>: <body>` (`HTTP <status>` when the body is empty).

`HttpTransport` is also the framework's `ActionTransport` (`send(ApiCall): ApiAnswer`): an action goes with its own method and route, with the session's token unless it is public; an answer of bytes is asked for with `Accept: application/octet-stream`. `RestRepositoryBootstrap.initialize(config, cryptoProvider, accessToken)` registers the four HTTP repositories and the `RestTransactionService`, makes the transport carry the token `accessToken` gives (each platform passes `{ app.session.accessToken }`), and answers an `HttpActionRunner` over the same transport. Every client entry point calls it and gives the runner to its `RootPresenter` (`actions`): the presenters reach the data only through it. The client's persistence keeps no session: the sign-in, its renewal and the sign-out are actions too ([ADR 0046](adr/0046-the-sign-in-is-an-action-and-every-app-holds-an-api-session.md)).

---

## Security

**Repositories check neither permission nor data ownership.** A repository is called from two places:

- **From a client, through `/api/repo`.** The user controls the client and can request anything — any criteria, any projection; that's why every request is checked by the entity's data policy before it runs. The Store's presenters no longer call it; the tests and other clients do.
- **From inside the server, by the actions' implementations** (`StoreApiImpls`), for every presentation: a remote view's presenters run them in process, a client's over their routes under `/api`. There the user has no way to call a repository: only what an action does is executed, and each implementation reads and writes only what is the caller's — the user the session or the token names, never one the request names. The data policies do not apply there: the rule of each use is the implementation's.

The whole model — authentication, sessions, trust boundaries, limitations — is in [Security architecture](security-architecture.md). This section covers what the persistence layer does.

With `security.jwt.secret` configured, the backend requires `Authorization: Bearer` across the whole API, except reading a product image, `/openapi.json`, and the actions' routes, where the action itself refuses a call without a caller unless it is public (the product image and the session's actions, `/api/auth/*`, are). A secret shorter than 32 bytes, or the example configuration's text, is refused at start (`JwtSecretRule`). Without the secret, the backend refuses to start unless `security.insecure = true` says it is a local run: then it makes a random key at startup (`JwtSecretRule.generate`), so the API is secured as with a secret, but a restart signs everyone out and `cluster.peers` is refused. The backend always runs with security; an API without it is built only by tests that do not deal with security (`RestTestEnvironment` without a `jwtSecret`).

### Data policies

**What each role may do with each entity is declared by the entity's data policy** — the only authorization of the repository API. The four policies are in `:persistence-rest`, package `security` (`UserDataPolicy`, `ProductDataPolicy`, `PurchaseDataPolicy`, `PurchaseItemDataPolicy`), on [`framework-rest`'s data policy](../fontes/br.com.wdc.kt.framework/br.com.wdc.kt.framework.rest/README.md#data-policy); each controller sets its own on the RPC (`rpc.policy = UserDataPolicy.POLICY`). A policy gives each role one or more grants: the rows it reaches (all, or a `RowScope` such as `OWN`), the fields it reads as they are or masked, the fields it may create and update, and whether it deletes. The security context carries the user's **role names**; a role (`Role.ADMIN`, `CUSTOMER`, `MANAGER`) carries no permissions of its own.

| Entity | ADMIN | CUSTOMER | MANAGER |
|---|---|---|---|
| `user` | reads every user (login, name, roles — never the password), creates, updates, deletes | reads their own user | reads their own user in full, the others by name with the login masked (`fulano` → `f*****`) |
| `product` | reads, creates, updates, deletes (image included) | reads the catalog | as ADMIN |
| `purchase` | reads every purchase, creates, updates (date, buyer), deletes | reads and creates their own purchases — for themselves only, without a date | reads their own purchases |
| `purchase-item` | reads, creates, updates, deletes | reads the items of their own purchases; creates items only with a new purchase, without a price | reads the items of their own purchases |

```kotlin
val POLICY: DataPolicy<Purchase, PurchaseCriteria> = DataPolicy(PURCHASE) {
    grant(Role.ADMIN.name) {
        read(Purchase::buyDate, Purchase::user, Purchase::items)
        create(Purchase::buyDate, Purchase::user, Purchase::items)
        update(Purchase::buyDate, Purchase::user)
        delete()
    }
    grant(Role.CUSTOMER.name) {
        rows(OWN)                                       // group.userId.eq(me) as criteria; row.user.id == me in memory
        read(Purchase::buyDate, Purchase::user, Purchase::items)
        create(Purchase::user, Purchase::items)         // the date is the server's
    }
    grant(Role.MANAGER.name) {
        rows(OWN)
        read(Purchase::buyDate, Purchase::user, Purchase::items)
    }
}
```

How the policies decide:

- **Allow-wins, per row.** A user gets the grants of all their roles, but each returned row shows only what the grants **that reach that row** allow — as it is, masked, or nothing. A MANAGER sees their own login in full and the others' masked.
- **Reading** (`fetch`, `fetch-page`, `fetch-by-id`, `GET {id}`, `count`): the rows of scoped grants are added to the criteria as alternative groups (`anyOf`), so another user's purchase is not found and not counted. A projected field no grant reads is **refused with 403, naming it** — never quietly trimmed. **Filtering or sorting by a field counts as reading it**, and takes a grant that reads it as it is (not masked).
- **Relations follow their own entity's policy.** What a projection asks inside `purchase.user` goes through `UserDataPolicy`, inside `purchase.items` through `PurchaseItemDataPolicy`, inside `item.product` through `ProductDataPolicy`. A relation is written by its key only; the items sent with a new purchase are checked as new items of that purchase. The rows of a collection asked by key only (`"items": []`) are restricted by their policy too.
- **Default shapes.** A read without a projection, with security on, gets the entity's default shape cut to the role — never refused: a purchase is its receipt (date, buyer's name, items with quantity, price, and the product's name and price); an item is its quantity, price, and product (name and price); a user or a product, every field the role reads. Without security, the repository's own default (`ownFieldsProjection()`).
- **Creating**: the new row and the rows of its collections come without their key — the server assigns it; one sent is 400, with or without security. One grant must allow every field sent and reach the new row. The server **does not force the owner**: a purchase for someone else, or without a user, is 403 for a CUSTOMER. A CUSTOMER creates items only inside the purchase they come with (`IN_A_NEW_PURCHASE`): a stored purchase, their own included, takes no new line. A relation sent with neither key nor fields names no row and is refused (403) — on an update too —, and so is a row of a collection that names an owner other than the row it comes in.
- **Updating**: one grant must reach the stored row, allow every changed field, and still reach the row after the change (an owner cannot hand a row to someone else). A caller with no update grant on the entity gets 403. One whose update grants do not reach the row gets **404 when they cannot read it either** — the same answer as a missing row — and **403 when they can**. Purchases and items are updated only by ADMIN, over every row, so a CUSTOMER or MANAGER update of them is always 403, their own purchase included: a purchase is a receipt, only an ADMIN changes it or its items. For a requester who does not update every row, a row that does not exist is the same 404.
- **Deleting**: only the rows of the grants that delete; without a delete grant, 403.
- **Masks** (`Mask.keepFirst`, `Mask.keepLast`) apply to text fields; a masked field cannot be filtered, sorted by, or written by the grant that masks it.
- **`anyOf` is server side only**: the policies use it to restrict rows; in a request, the key is refused (400).

**The password is write-only.** It is declared `writeOnly` in the user's description: no grant reads it, so projecting it — directly or through `purchase.user` — is 403 (`[password]`), and it never comes back in a response. It is accepted when writing a user and **stored as a SCRAM-SHA-256 verifier** with a fresh salt (`PasswordVerifiers.fromPassword`), the form the login checks, so a user created through the API can log in: the `beforeInsert`/`beforeUpdate` hooks of `UserApiController` turn it, after the policy's check. It must come encrypted with the session's RSA public key (made at each sign-in; no action answers it, and only the tests write passwords this way, `TestSession.encryptPassword`): one that does not decrypt is refused with 400, never stored as it came.

**The date of a purchase is the server's.** The purchase repository dates a purchase that comes without one when it records it (UTC, like every `TIMESTAMP` here); the checkout (the `/purchases/checkout` action) sends none, and a CUSTOMER that sends one is refused (403, `[buyDate]`). A caller in process, or an ADMIN, may still state when a purchase was made.

**A product's description keeps only the basic markup.** The product repository cleans it on insert and update with jsoup (`ProductDescriptions`, `Safelist.basic()`): scripts, event handlers, images and `javascript:` links are dropped. Text with half of a surrogate pair goes on as it came, for the data guard to refuse.

**A user's sessions follow the user.** Deleting a user deletes, first, its sessions and intent signing secret (`UserRepositoryImpl.delete`; both refer to the user's row). Through the API, a change of a user's roles, login or password, or the user's deletion, also ends the user's sessions on every instance (`UserApiController`, through `AuthenticationService.endSessionsOf`, in the `beforeUpdate` and `beforeDelete` hooks), and, once it commits, signs out the remote views signed in as that user ([security-architecture.md](security-architecture.md)).

**The price of a purchase item is the server's.** On insert, alone or inside a purchase, the item repository (`PurchaseItemRepositoryImpl`) reads the product's current price itself, right before each `INSERT`, inside the caller's transaction — on every path: through `/api/repo`, and in process (the checkout action's handler, whichever view runs it). A CUSTOMER that sends a price is refused (403, `[price]`: the field is not in their create grant). An item without a product, or of one that does not exist, is refused with 400, and so is a quantity below 1. An update that writes the price or the product also gets the product's current price, in the same `UPDATE` (a subquery on the product the row ends up with) — in the repository, so in process as through the API. A price that is no finite number is refused (400) even though its value is never used.

**The product image** travels in the entity, in Base64, when a projection asks for it or a write carries it (the default shape leaves it out); every role reads it, as its own route is public. It is also read through that route and written through `PUT …/image`, checked as an update of the `image` field by `ProductDataPolicy`. An empty image is no image (the column goes back to `NULL`; the route answers 204). An update that writes the image clears the server's image cache after the commit. The `PUT` is a write like the others: in the request's transaction (`X-Tx-Id` joins a remote one) and carried out once per `X-Request-Id`.

Without security (no authentication service: only in tests, never in the backend), there is no caller: the policies reach every row and field and do not check writes — but the password is still refused and never returned.

### In the presentation

There the care is with what arrives through navigation: a route parameter is chosen by the user. When it identifies a piece of data — the receipt's `purchaseId`, for example —, the action fetches it restricted to the caller (`ReceiptQuery`: its implementation looks the purchase up by id **and** by the caller's user id, and answers `purchase.NOT_FOUND` for another user's), and never by key alone; no action takes the user from the request.

---

## Configuration and supported databases

The backend runs on **H2** (default: a file in the data directory) or on **PostgreSQL**; the database is chosen by the URL. Connections come from an Agroal pool.

The keys live in the `[database]` section of `config/application.toml`, in the backend's working directory: `url`, `username`, `password`, `schema` (PostgreSQL only), `reset`, `logSql`, `pool.*`, and `remoteTransaction.*`. All of them, with their defaults, are in [`application.example.toml`](../fontes/work/config/application.example.toml).

The startup order (`JavalinApplication`, then `BusinessContext`):

1. Working directory (required: `--workdir=<folder>` or `STORE_WORKDIR`), logging, and configuration (`config/application.toml`); then cryptography and the scheduled executor.
2. `SqlDataSourceSupport` builds the pool.
3. `DBCreate` creates what is missing and runs the migrations.
4. `StoreRepositoryBootstrap.initialize(…)` registers the `DSLContext`, the `TransactionService`, and the repositories; then the metrics and health checks start (`Observability`).
5. The remote transaction coordinator is registered, and its periodic sweep started (`startReaper`); then the periodic cleanup of the remote view sessions whose client went away (`RemoteRootPresenter.REGISTRY.startCleanup`).
6. The mesh to the other instances, if `cluster.peers` names them (`ClusterMesh`; the backend does not start with peers and no JWT secret). It connects once the server is up.
7. With the JWT secret — the configured one, or the one a local run makes at startup —: the key that signs the remote view's session ids is derived from it (`RemoteSigningKey`, given to `RemoteAppSecurity.useKey`), and `StoreRepositoryBootstrap.initializeSecurity(…)` registers the authentication service — with the session-end notices going through the mesh or, without it, on PostgreSQL, through `LISTEN`/`NOTIFY` (`PostgresSessionEvents`) — and starts its periodic cleanup of expired sessions and persistent sign-ins, nonces and old failed sign-ins (`AuthenticationServiceImpl.startCleanup`); the remote views start following the authentication service (`RemoteUserSessions.follow`): a user whose sessions are ended is signed out of them.

---

## Tests

Repository tests are written once, in `AbstractXxxRepositoryTest` classes, and run in two modes: **local** (jOOQ repository directly) and **REST** (HTTP client → embedded Javalin → repository). That way the REST path proves it returns the same as the local one.

```bash
cd fontes
./gradlew test                              # suite on H2
./gradlew :store-tests:testPostgres      # the same suite on embedded PostgreSQL
./gradlew check                             # both
```

- `testPostgres` starts an embedded PostgreSQL by itself. With `STORE_TEST_PG_URL` (and `STORE_TEST_PG_USER`, `STORE_TEST_PG_PASSWORD`) it uses that server — **and deletes its data**; point it at a dedicated schema with `?currentSchema=…`.
- `RestTestEnvironment(name, jwtSecret = "…")` starts the server with security enabled; `env.loginAs("admin")` authenticates the client.
- `LiveBackendSmokeTest` exercises a running backend the way a REST client would (login, catalog, checkout, statement). It only runs with `STORE_LIVE_BACKEND_URL` set, and writes a purchase to that backend.

Beside the written cases, three groups of **generated properties** (kotest-property) run with the suite, on both databases:

- **Contract** (`contract/`): generated sequences of operations, with hostile values, run against the server's repository and then, on a new database, against the HTTP client — every answer and the final tables must match, and no operation may fail with an error the contract does not name.
- **Hostile input** (`hostile/`): the REST API, the sign-in and the remote view channel sent what no client of this project writes — never a 5xx, every table still reads, the session still answers.
- **Fault injection** (`fault/`): writes made while the network, the database or the socket fails — what the caller was told must be what the database holds.

Each runs 100 cases by default; `-PpropertyTries=2000` digs deeper. Mutation testing (PIT, `mutation.sh`) is run by hand. All of it is described in the [store-tests README](../fontes/br.com.wdc.kt.store/br.com.wdc.kt.store.tests/README.md).

---

## How to add an entity

1. **Domain** (`:store-domain`, package `domain.<entity>`): the entity (`KeyedEntity`, nullable fields), the `XxxCriteria` with the filter fields and the `OrderBy`, the `XxxCodec`, and the `XxxRepository` interface with `ownFieldsProjection()`, `fetchById`, and the `BEAN` holder.
2. **Schema** (`:store-scripts`): the table, the sequence, and the ordering indexes in `DBCreate`; the migration for existing databases; the seed data in `DBReset`, if applicable. Regenerate the jOOQ classes.
3. **Server** (`:store-persistence`): the `XxxRepositoryImpl` with the `QUERY` mapping, the conditions, and the ordering; registration in `StoreRepositoryBootstrap`.
4. **REST** (`:persistence-rest`): the entity's **data policy** in the `security` package — an `EntityDescriptor` (fields by property reference, criteria fields, orderings, default shape) and a `DataPolicy` with a grant per role, plus a `RowScope` if a role reaches only some rows; the `XxxApiController`, which configures a `RepositoryRpc` with `rpc.policy` (and `beforeInsert`/`beforeUpdate` only for transformations, such as the password's verifier), and its call in `RepositoryApiRoutes.create()`; the entity in `RepositoryApiDocs`. Its criteria gets `anyOf`/`withAnyOf`, the codec refuses the key, and the repository translates the groups (`CriterionTranslator.anyOf`).
5. **Client** (`:store-persistence-client`): the `HttpXxxRepository` and its registration in `RestRepositoryBootstrap`.
6. **Presentation**: if a screen needs it, an action in `:store-api` (a class with its contract, in the package of its subject, answering structures of its own, never the entity; added to `StoreApi.ALL`), its implementation in `:store-api-impl` (for the caller: never a user id from the request), and a helper in `StoreActionCalls.kt`. The presentation never reaches the repository.
7. **Tests**: an `AbstractXxxRepositoryTest` with the local and REST subclasses, and a REST test with security enabled that covers what the policy refuses.

For read-only data (a dashboard, for example), the interface extends `ReadOnlyRepository`, the client extends `HttpReadOnlyRepository`, and the controller registers the RPC with `writes = false` (only `count`, `fetch`, `fetch-page`, `fetch-by-id`, and `GET {id}`).

The four existing repositories serve as models; `Product` is the simplest, and `Purchase`/`PurchaseItem` show associations, a collection, and a mutual relation.
