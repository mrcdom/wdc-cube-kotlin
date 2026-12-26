# store-scripts

Scripts for creating, seeding and migrating the database (H2 and PostgreSQL), and the configuration of the generators of the jOOQ classes, the design tokens, the UI texts and the remote views' contract. The generators and the migration runner are the framework's (`framework-codegen` and `framework-migration`, [ADR 0134](../../../docs/adr/0134-the-generators-and-the-migrations-are-modules-of-the-framework-and-a-text-has-plural-and-select.md)); this module gives them the WDC Store's folders and names.

## Overview

This module is responsible for the whole lifecycle of the database schema:

1. **Table creation** — checks which tables exist and creates the missing ones
2. **Initial data seed** — populates the database with sample users, products and purchases
3. **Incremental migrations** — applies schema changes in an ordered and idempotent way

## Components

| Class | Responsibility |
|-------|----------------|
| `DBCreate` | Orchestrates table creation and migration execution |
| `DBReset` | Empties the tables and inserts sample data (seed) |
| `Migration_NNNN_*` | Individual migration scripts with numbered steps, run by `framework-migration`'s `MigrationRunner` |
| `StoreCodegen` | Configures and runs `framework-codegen`'s generators for the WDC Store, one Gradle task each (from `fontes/`): `./gradlew :store-scripts:generateJooqSchema` (the jOOQ classes of `:store-persistence`, from the `DBCreate` DDL), `generateDesignTokens` (`:store-design`'s `tokens.json` → `StoreTokens.kt`, the TypeScript client's `tokens.ts` and the landing page's `tokens.css`), `generateMessages` (`:store-i18n`'s `catalog/<language>/` → the Kotlin runtime `Messages.kt`, `StoreMessages.kt`, the presentation's `StoreMessageFactories.kt` and the TypeScript client's `messages.ts`) and `generateViewContract` (the presentation's scopes → the remote views' contract for both React clients, [ADR 0086](../../../docs/adr/0086-the-remote-views-contract-is-generated-from-the-scopes.md)). `StoreCodegen.openApi(api)` is the API document's configuration, which `OpenApiSpecTest` uses |

## How It Works

### DBCreate

Entry point, and **source of truth of the schema**: the DDL is written here, with the type variants of each database. It queries the JDBC metadata to find out which tables exist and creates the missing ones, with their sequences and indexes.

Then it runs the pending migrations (`MigrationRunner`, from `framework-migration`, with its log `MigrationLog.DEFAULT`) and, last, if any table was created or if `withReset()` was called, loads the demo data (`DBReset`) — unless `withSkipReset()` was called, as the jOOQ class generator does. The seed comes after the migrations because it already writes in the current format.

```kotlin
// At backend startup (BusinessContext)
DBCreate()
    .withConnection(connection)
    .run()

// In tests (TestEnvironment) — forces a reset to guarantee a clean state
DBCreate()
    .withConnection(connection)
    .withReset()
    .run()
```

### DBReset (Seed)

Empties the tables in the right order (respecting foreign keys) and writes sample data through the repositories, over the connection `DBCreate` was given (`StoreRepositoryBootstrap.overConnection`): the rows go through the application's rules — the repository's checks of the password's verifier and of the login, and the sanitized description ([ADR 0095](../../../docs/adr/0095-the-store-takes-the-better-form.md)). What signing in leaves behind goes with the data — sessions, intent signing secrets, failed sign-ins and login challenges (`DBReset.CLEARED_TABLES`) —, so nobody waits after wrong passwords for a user that was just made anew; the migration log stays (`DBReset.KEPT_TABLES`): it says what was done to the schema, not to the data.

- **Users**: `admin` (John Smith, role ADMIN), `jdoe` (John Doe) and `jroe` (Jane Roe), both CUSTOMER; each one's password is its login
- **Products**: Italian Design Coffee Maker, Wilson Ball, Thread Seal Tape, 2GB Flash Drive — with HTML descriptions and images read from the classpath (`META-INF/images/`, in the resources of `:store-persistence`)
- **Purchases**: 2 purchases by admin with 3 items in total, at the prices paid back then (the repository prices a new item at the product's price; the seed writes the old price after)

Every table's ids start at 1 (the Home refuses a non-positive product id); existing databases keep their ids until a reset. The generated IDs are available as static fields (`DBReset.ADMIN_ID`, `DBReset.COFFEE_MAKER_ID`, etc.) for use in tests.

Passwords are stored as SCRAM-SHA-256 verifiers with a random salt per user (`PasswordVerifiers`), the form the login checks; see [security-architecture.md](../../../docs/security-architecture.md#login-by-challenge-and-response-scram-sha-256). Dates are stored in UTC.

### MigrationRunner

`framework-migration`'s runner (its [README](../../br.com.wdc.kt.framework/br.com.wdc.kt.framework.migration/README.md)). Each migration lists its steps (`Migration.steps()`):

1. Receives a migration (e.g. `Migration_0001_AddUserRoles`), which lists its steps, each with the name the log records
2. For each step, in the order listed, checks in the control table `EN_MIGRATION_LOG` whether it was already executed
3. If not, runs it and records the step with its time (UTC), in one transaction

This guarantees **idempotency** — running `DBCreate` multiple times is safe. Steps already executed are skipped.

### Creating a New Migration

1. Create a `Migration_NNNN_DescriptiveName` class in the `sgbd` package:

```kotlin
class Migration_0021_AddProductCategory(private val connection: Connection) : Migration {

    override fun steps() = listOf(
        Migration.step("step01_addCategoryColumn") { step01_addCategoryColumn() },
        Migration.step("step02_setCategoryForExisting") { step02_setCategoryForExisting() },
    )

    private fun step01_addCategoryColumn() {
        connection.createStatement().use { stmt ->
            stmt.execute("ALTER TABLE EN_PRODUCT ADD COLUMN IF NOT EXISTS CATEGORY VARCHAR(100) DEFAULT 'GENERAL'")
        }
    }

    private fun step02_setCategoryForExisting() {
        connection.createStatement().use { stmt ->
            stmt.execute("UPDATE EN_PRODUCT SET CATEGORY = 'ELECTRONICS' WHERE NAME LIKE '%Flash Drive%'")
        }
    }
}
```

2. Register it at the end of the list in `DBCreate.run()`:

```kotlin
MigrationRunner(conn)
    // …the previous ones
    .run(Migration_0017_SessionWithoutKeyPair(conn))
    .run(Migration_0018_SessionRolesAndExpiryIndexes(conn))
    .run(Migration_0019_ConstraintNames(conn))
    .run(Migration_0020_SessionLoginAsTheUsers(conn))
    .run(Migration_0021_AddProductCategory(conn))  // new
```

3. Make the same change in the `DBCreate` DDL — a new database is born in the final format — and regenerate the jOOQ classes:

```bash
cd fontes && ./gradlew :store-scripts:generateJooqSchema
```

Rules for steps:
- Each step is listed in `steps()`, in the order it runs; its name (`step01_…`, by convention the method's) is what the log keeps, so a released step's name never changes
- Each step must be **self-contained** — if it fails, the previous ones are already recorded
- The SQL must work on H2 and on PostgreSQL; when the change only makes sense on one of them, check the database with `DBCreate.detectDialect(connection)`
- A step that cannot go on with the data it finds (two logins that would become the same one, for example) checks **before** it changes anything and throws with a message that says what to fix: on H2 a statement that changes the schema commits by itself, and cannot be taken back

## Existing Migrations

| Migration | Steps | Description |
|-----------|-------|-------------|
| `Migration_0001_AddUserRoles` | 2 | Adds the `ROLES` column to the `EN_USER` table and sets the ADMIN role for the admin user |
| `Migration_0002_PurchaseBuyDateToTimestamp` | 1 | Changes the `BUYDATE` column from DATE to TIMESTAMP |
| `Migration_0003_CreateSecurityTables` | 2 | Creates the tables `EN_USER_INTENT_SECRET` (per-user HMAC secrets) and `EN_USER_SESSION` (persistent sessions, then with an RSA key pair each, dropped by `Migration_0017`) |
| `Migration_0004_ImageVarbinaryAndOrderingIndexes` | 3 | Variable-size product image (removes the zero padding) and the ordering indexes |
| `Migration_0005_UnsignedPasswordDigest` | 1 | Rewrites the password digests that the old seed stored as signed |
| `Migration_0006_PurchaseBuyDateToUtc` | 1 | Moves the purchase date from local time to UTC |
| `Migration_0007_SessionExpiryToUtc` | 1 | Discards the sessions stored with the expiry in local time |
| `Migration_0008_UserRolesDefaultCustomer` | 1 | Sets `DEFAULT 'CUSTOMER'` on `ROLES` where `DBCreate` had created the column without it: a user written without roles is a customer in every database |
| `Migration_0009_PasswordScramVerifier` | 2 | Widens `PASSWORD` and turns every stored MD5 digest into a SCRAM-SHA-256 verifier derived from it: no password needed, and every user keeps theirs |
| `Migration_0010_AuthNonceTable` | 1 | Creates `EN_AUTH_NONCE`: the login nonces in the database, shared by every instance |
| `Migration_0011_LoginFailureTable` | 1 | Creates `EN_LOGIN_FAILURE`: failed sign-ins per user, shared by every instance |
| `Migration_0012_UniqueLoginKey` | 3 | Adds `EN_USER.USERNAME_KEY` — the login as a sign-in compares it (`LoginKey`: trimmed, lower case), worked out by the application, not by the database — fills it for every user and makes it required and unique. **Stops before changing anything when two existing logins have the same key; checks again before adding the constraint (a user written meanwhile), and then stops with the column already added and filled.** (the message names them): change one and start again |
| `Migration_0013_ProductNameCaseSensitive` | 1 | H2 only: `EN_PRODUCT.NAME` goes from `VARCHAR_IGNORECASE` to a plain `VARCHAR` of the same size, so a name is compared as written on both databases. Nothing to do on PostgreSQL (`TEXT`) |
| `Migration_0014_ForeignKeyIndexes` | 1 | An index on each foreign key, in databases created before `DBCreate` made them: PostgreSQL does not index a foreign key on its own |
| `Migration_0015_PurchaseCheckoutId` | 1 | Adds `EN_PURCHASE.CHECKOUT_ID`, the client's id of the checkout that made the purchase, unique per user (`UQ_PURCHASE_CHECKOUT`, renamed `UK_PURCHASE_CHECKOUT` by 0019): a checkout sent again answers the purchase it made. Null in the purchases made before it |
| `Migration_0016_PersistentLoginTable` | 1 | Creates `EN_PERSISTENT_LOGIN`: the persistent sign-ins, each kept only as the SHA-256 of its token (`TOKEN_HASH`), with whose it is, the user's stamp (`STAMP`, never sent to anyone) and its expiry (`EXPIRES_AT`, UTC); indexed by user |
| `Migration_0017_SessionWithoutKeyPair` | 1 | Drops `RSA_PUBLIC_KEY` and `RSA_PRIVATE_KEY` from `EN_USER_SESSION`: a session is its user, roles, refresh token and expiry ([ADR 0047](../../../docs/adr/0047-the-repositories-are-not-served-over-http.md)) |
| `Migration_0018_SessionRolesAndExpiryIndexes` | 2 | Renames `EN_USER_SESSION.PERMISSIONS` to `ROLES`, the name of what it holds, and indexes the columns by which expired rows are purged: `EN_USER_SESSION.EXPIRES_AT`, `EN_PERSISTENT_LOGIN.EXPIRES_AT`, `EN_AUTH_NONCE.EXPIRES_AT` and `EN_LOGIN_FAILURE.LAST_FAILURE` ([ADR 0068](../../../docs/adr/0068-the-store-takes-clearer-names.md)) |
| `Migration_0019_ConstraintNames` | 3 | Renames the unique and foreign keys to one pattern (`UK_`/`FK_` and the tables' whole names: `UK_USER_LOGIN`, `UK_PURCHASE_CHECKOUT`, `UK_USER_SESSION_REFRESH`, `FK_USER_SESSION_USER`, `FK_USER_INTENT_SECRET_USER`, `FK_PERSISTENT_LOGIN_USER`), sets `EN_USER_SESSION.ROLES` to `VARCHAR(255)`, and makes each script and step appear once in `EN_MIGRATION_LOG` (`UK_MIGRATION_LOG_STEP`) ([ADR 0081](../../../docs/adr/0081-the-stores-screens-and-schema-take-clearer-names.md)) |
| `Migration_0020_SessionLoginAsTheUsers` | 1 | Sets `EN_USER_SESSION.USERNAME` to `VARCHAR(255)`, the width of `EN_USER.USERNAME` ([ADR 0095](../../../docs/adr/0095-the-store-takes-the-better-form.md)) |

## Use in the Modules

- **backend** — `BusinessContext` calls `DBCreate().withConnection(conn).run()` at Javalin server startup
- **store-tests** — `TestEnvironment` and `RestTestEnvironment` call `DBCreate().withConnection(conn).withReset().run()` to guarantee a clean database before each test

## Tests

`StoreCodegenTest` (in this module) fails while the design tokens or the texts' generated files are stale, or while a message catalog lacks a key or disagrees on a placeholder: run the generator and commit what it writes. `ViewContractTest`, `OpenApiSpecTest` and `PlaceKeysTest` (in `:store-tests`) do the same for the contract, the API document and the places' keys. The schema is covered in `:store-tests` (`schema/`): `JooqSchemaTest` fails when the generated jOOQ classes differ from the `DBCreate` DDL, `SchemaMigrationTest` compares a migrated old database with a new one, and `MigrationRunnerTest` covers the runner.

## Dependencies

- `store-persistence` — target of the generated jOOQ classes (and, through it, jOOQ and `framework-jooq`)
- `framework-migration` — the migrations' runner and log
- `framework-codegen` — the generators (it brings `jooq-codegen`)
- `store-presentation` — the scopes the contract is generated from
- `h2` — database used by the class generator
