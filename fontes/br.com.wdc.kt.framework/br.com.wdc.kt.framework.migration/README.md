# framework-migration — the schema migrations

`io.github.mrcdom.wdc.kt:framework-migration` brings a database made before a change of the schema to the schema of now, each step once ([ADR 0134](../../../docs/adr/0134-the-generators-and-the-migrations-are-modules-of-the-framework-and-a-text-has-plural-and-select.md)). It runs over plain JDBC, on PostgreSQL and on H2.

## A migration

A migration is a name (the class's, unless it says otherwise) and its steps, in order. Each step is a name and what it does:

```kotlin
class Migration_0002_PetBirthDate(private val connection: Connection) : Migration {
    override fun steps() = listOf(Migration.step("step01_addTheBirthDate", ::addTheBirthDate))

    private fun addTheBirthDate() {
        connection.createStatement().use { it.execute("ALTER TABLE EN_PET ADD COLUMN IF NOT EXISTS BIRTH_DATE DATE") }
    }
}
```

A step finds out whether there is anything for it to do. The migrations also run on a database the application has just made with its schema of now, where each step changes nothing and is recorded.

## Running them

```kotlin
MigrationLog.DEFAULT.create(connection)          // EN_MIGRATION_LOG and SQ_MIGRATION_LOG, when missing
MigrationRunner(connection).run(listOf(
    Migration_0001_Baseline(connection),
    Migration_0002_PetBirthDate(connection),
))
```

- `MigrationRunner` runs each step its log does not hold, and records it in the same transaction: a step that fails leaves nothing recorded, and runs again on the next start. On H2, a statement that changes the schema commits by itself.
- One runner takes a step at a time: a lock in the JVM, and on PostgreSQL a lock on the log table until the step's transaction ends. The second instance to start finds the step recorded.
- With a connection already inside a transaction (not in autocommit), the steps run in it, and the commit is the caller's.
- `executedSteps(migrationName)` gives the steps of a migration that its log holds.

## The log

`MigrationLog.DEFAULT` is the table `EN_MIGRATION_LOG` with the sequence `SQ_MIGRATION_LOG`:
- the columns are `ID`, `SCRIPT_NAME`, `STEP_NAME` and `EXECUTED_AT` (in UTC);
- the primary key is `PK_MIGRATION_LOG`;
- `UK_MIGRATION_LOG_STEP` keeps each step recorded only once.

An application that names its own log passes it to the runner:

```kotlin
val log = MigrationLog.named("APP_MIGRATION_LOG", "APP_MIGRATION_SEQ")  // PK_APP_MIGRATION_LOG, UK_APP_MIGRATION_LOG_STEP
log.create(connection)
MigrationRunner(connection, log).run(migrations)
```

A name that is not a plain SQL identifier is refused.
