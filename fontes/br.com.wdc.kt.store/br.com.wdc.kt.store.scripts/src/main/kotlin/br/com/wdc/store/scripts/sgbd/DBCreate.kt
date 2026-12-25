package br.com.wdc.store.scripts.sgbd

import br.com.wdc.framework.jooq.JsonDialect
import br.com.wdc.store.domain.user.LoginKey
import java.sql.Connection
import java.sql.SQLException
import org.jooq.SQLDialect

/**
 * Creates the database schema and runs the pending migrations.
 *
 * **The DDL here is the source of truth of the schema.** The jOOQ classes of `:store-persistence`
 * (`…persistence.scheme`) are generated from it, by `GenerateJooqSchema`. When changing a table: change it
 * here, write the migration that brings existing databases to the same result and regenerate the classes.
 */
class DBCreate {
    private var connection: Connection? = null
    private var mustResetDb = false
    private var skipReset = false

    fun withConnection(connection: Connection): DBCreate {
        this.connection = connection
        return this
    }

    /** Deletes the data and reloads the demo seed. */
    fun withReset(): DBCreate {
        this.mustResetDb = true
        return this
    }

    /** Loads no data, even into a freshly created database (used by the jOOQ class generator). */
    fun withSkipReset(): DBCreate {
        this.skipReset = true
        return this
    }

    @Throws(SQLException::class)
    fun run(): DBCreate {
        val conn = connection ?: throw IllegalStateException("Connection not set")
        val dialect = detectDialect(conn)
        val postgres = dialect == SQLDialect.POSTGRES

        JsonDialect.of(dialect).initialize(conn)

        val existing = loadExistingTables(conn)

        // two instances that start together on an empty database may both come here
        if ("EN_MIGRATION_LOG" !in existing) {
            conn.execute(
                """
                CREATE TABLE IF NOT EXISTS EN_MIGRATION_LOG (
                    ID BIGINT NOT NULL,
                    SCRIPT_NAME VARCHAR(255) NOT NULL,
                    STEP_NAME VARCHAR(255) NOT NULL,
                    EXECUTED_AT TIMESTAMP NOT NULL,
                    CONSTRAINT PK_MIGRATION_LOG PRIMARY KEY (ID),
                    CONSTRAINT UK_MIGRATION_LOG_STEP UNIQUE (SCRIPT_NAME, STEP_NAME)
                )""",
                "CREATE SEQUENCE IF NOT EXISTS SQ_MIGRATION_LOG START WITH 1 INCREMENT BY 1",
            )
        }

        if ("EN_USER" !in existing) {
            // USERNAME_KEY is the login as a sign-in compares it (LoginKey), written by whoever writes USERNAME: the
            // database only has to keep it unique, so both databases agree on which two logins are the same one
            conn.execute(
                """
                CREATE TABLE EN_USER (
                    ID BIGINT NOT NULL,
                    USERNAME VARCHAR(255) NOT NULL,
                    USERNAME_KEY VARCHAR(${LoginKey.COLUMN_WIDTH}) NOT NULL,
                    PASSWORD VARCHAR(255) NOT NULL,
                    NAME VARCHAR(255) NOT NULL,
                    ROLES VARCHAR(255) DEFAULT 'CUSTOMER',
                    CONSTRAINT PK_USER PRIMARY KEY (ID),
                    CONSTRAINT UK_USER_LOGIN UNIQUE (USERNAME_KEY)
                )""",
                "CREATE SEQUENCE IF NOT EXISTS SQ_USER START WITH 1 INCREMENT BY 1",
                // back the NAME_A_TO_Z and LOGIN_A_TO_Z orderings of UserCriteria
                "CREATE INDEX IX_USER_NAME ON EN_USER (NAME)",
                "CREATE INDEX IX_USER_USERNAME ON EN_USER (USERNAME)",
            )
            mustResetDb = true
        }

        if ("EN_PRODUCT" !in existing) {
            // a plain, case-sensitive text on both databases: the same filter by name finds the same rows on either
            val nameType = if (postgres) "TEXT" else "VARCHAR(1000000)"
            val descriptionType = if (postgres) "TEXT" else "VARCHAR(1000000)"
            // VARBINARY, not BINARY: in H2 2.x BINARY has a fixed size and pads the value with zeros
            val imageType = if (postgres) "BYTEA" else "VARBINARY(1000000)"
            conn.execute(
                """
                CREATE TABLE EN_PRODUCT (
                    ID BIGINT NOT NULL,
                    NAME $nameType NOT NULL,
                    PRICE NUMERIC(20,2) NOT NULL,
                    DESCRIPTION $descriptionType NOT NULL,
                    IMAGE $imageType,
                    CONSTRAINT PK_PRODUCT PRIMARY KEY (ID)
                )""",
                "CREATE SEQUENCE IF NOT EXISTS SQ_PRODUCT START WITH 1 INCREMENT BY 1",
                // back NAME_A_TO_Z, CHEAPEST_FIRST and MOST_EXPENSIVE_FIRST of ProductCriteria
                "CREATE INDEX IX_PRODUCT_NAME ON EN_PRODUCT (NAME)",
                "CREATE INDEX IX_PRODUCT_PRICE ON EN_PRODUCT (PRICE)",
            )
            mustResetDb = true
        }

        if ("EN_PURCHASE" !in existing) {
            // CHECKOUT_ID: the client's id of a checkout, unique per user — a checkout sent again is the purchase it made
            conn.execute(
                """
                CREATE TABLE EN_PURCHASE (
                    ID BIGINT NOT NULL,
                    USERID BIGINT NOT NULL,
                    BUYDATE TIMESTAMP NOT NULL,
                    CHECKOUT_ID VARCHAR(64),
                    CONSTRAINT PK_PURCHASE PRIMARY KEY (ID),
                    CONSTRAINT FK_PURCHASE_USER FOREIGN KEY (USERID) REFERENCES EN_USER(ID),
                    CONSTRAINT UK_PURCHASE_CHECKOUT UNIQUE (USERID, CHECKOUT_ID)
                )""",
                "CREATE SEQUENCE IF NOT EXISTS SQ_PURCHASE START WITH 1 INCREMENT BY 1",
                // backs MOST_RECENT_PURCHASE_FIRST and EARLIEST_PURCHASE_FIRST of PurchaseCriteria
                "CREATE INDEX IX_PURCHASE_BUYDATE ON EN_PURCHASE (BUYDATE)",
                // each foreign key has its index: PostgreSQL does not make one (H2 does)
                "CREATE INDEX IX_PURCHASE_USER ON EN_PURCHASE (USERID)",
            )
            mustResetDb = true
        }

        if ("EN_PURCHASEITEM" !in existing) {
            conn.execute(
                """
                CREATE TABLE EN_PURCHASEITEM (
                    ID BIGINT NOT NULL,
                    PURCHASEID BIGINT NOT NULL,
                    PRODUCTID BIGINT NOT NULL,
                    AMOUNT INT NOT NULL,
                    PRICE NUMERIC(20,2) NOT NULL,
                    CONSTRAINT PK_PURCHASEITEM PRIMARY KEY (ID),
                    CONSTRAINT FK_PURCHASEITEM_PRODUCT FOREIGN KEY (PRODUCTID) REFERENCES EN_PRODUCT(ID),
                    CONSTRAINT FK_PURCHASEITEM_PURCHASE FOREIGN KEY (PURCHASEID) REFERENCES EN_PURCHASE(ID)
                )""",
                "CREATE SEQUENCE IF NOT EXISTS SQ_PURCHASEITEM START WITH 1 INCREMENT BY 1",
                // back MOST_EXPENSIVE_FIRST and LARGEST_QUANTITY_FIRST of PurchaseItemCriteria
                "CREATE INDEX IX_PURCHASEITEM_PRICE ON EN_PURCHASEITEM (PRICE)",
                "CREATE INDEX IX_PURCHASEITEM_AMOUNT ON EN_PURCHASEITEM (AMOUNT)",
                // the items of a purchase are read by it; a product's items, when the product is deleted
                "CREATE INDEX IX_PURCHASEITEM_PURCHASE ON EN_PURCHASEITEM (PURCHASEID)",
                "CREATE INDEX IX_PURCHASEITEM_PRODUCT ON EN_PURCHASEITEM (PRODUCTID)",
            )
            mustResetDb = true
        }

        if ("EN_USER_INTENT_SECRET" !in existing) {
            conn.execute(
                """
                CREATE TABLE EN_USER_INTENT_SECRET (
                    USERID BIGINT NOT NULL,
                    SECRET VARCHAR(64) NOT NULL,
                    CONSTRAINT PK_USER_INTENT_SECRET PRIMARY KEY (USERID),
                    CONSTRAINT FK_USER_INTENT_SECRET_USER FOREIGN KEY (USERID) REFERENCES EN_USER(ID)
                )""",
            )
        }

        if ("EN_USER_SESSION" !in existing) {
            conn.execute(
                """
                CREATE TABLE EN_USER_SESSION (
                    SESSION_ID VARCHAR(36) NOT NULL,
                    USERID BIGINT NOT NULL,
                    USERNAME VARCHAR(255) NOT NULL,
                    REFRESH_TOKEN VARCHAR(36) NOT NULL,
                    EXPIRES_AT TIMESTAMP NOT NULL,
                    ROLES VARCHAR(255),
                    CONSTRAINT PK_USER_SESSION PRIMARY KEY (SESSION_ID),
                    CONSTRAINT UK_USER_SESSION_REFRESH UNIQUE (REFRESH_TOKEN),
                    CONSTRAINT FK_USER_SESSION_USER FOREIGN KEY (USERID) REFERENCES EN_USER(ID)
                )""",
                // a user's sessions are ended by it
                "CREATE INDEX IX_USER_SESSION_USER ON EN_USER_SESSION (USERID)",
                // the expired ones are purged by it
                "CREATE INDEX IX_USER_SESSION_EXPIRES ON EN_USER_SESSION (EXPIRES_AT)",
            )
        }

        if ("EN_PERSISTENT_LOGIN" !in existing) {
            conn.execute(PERSISTENT_LOGIN_TABLE, PERSISTENT_LOGIN_INDEX, "CREATE INDEX IX_PERSISTENT_LOGIN_EXPIRES ON EN_PERSISTENT_LOGIN (EXPIRES_AT)")
        }

        if ("EN_AUTH_NONCE" !in existing) {
            conn.execute(
                """
                CREATE TABLE EN_AUTH_NONCE (
                    NONCE VARCHAR(64) NOT NULL,
                    USERNAME VARCHAR(${LoginKey.MAX_LENGTH}) NOT NULL,
                    EXPIRES_AT TIMESTAMP NOT NULL,
                    CONSTRAINT PK_AUTH_NONCE PRIMARY KEY (NONCE)
                )""",
                "CREATE INDEX IX_AUTH_NONCE_EXPIRES ON EN_AUTH_NONCE (EXPIRES_AT)",
            )
        }

        if ("EN_LOGIN_FAILURE" !in existing) {
            conn.execute(
                """
                CREATE TABLE EN_LOGIN_FAILURE (
                    USERNAME VARCHAR(${LoginKey.MAX_LENGTH}) NOT NULL,
                    FAILURES INTEGER NOT NULL,
                    LAST_FAILURE TIMESTAMP NOT NULL,
                    CONSTRAINT PK_LOGIN_FAILURE PRIMARY KEY (USERNAME)
                )""",
                "CREATE INDEX IX_LOGIN_FAILURE_LAST ON EN_LOGIN_FAILURE (LAST_FAILURE)",
            )
        }

        // The migrations bring databases created by earlier versions to the schema above; on a new database they change nothing.
        MigrationRunner(conn)
            .run(Migration_0001_AddUserRoles(conn))
            .run(Migration_0002_PurchaseBuyDateToTimestamp(conn))
            .run(Migration_0003_CreateSecurityTables(conn))
            .run(Migration_0004_ImageVarbinaryAndOrderingIndexes(conn))
            .run(Migration_0005_UnsignedPasswordDigest(conn))
            .run(Migration_0006_PurchaseBuyDateToUtc(conn))
            .run(Migration_0007_SessionExpiryToUtc(conn))
            .run(Migration_0008_UserRolesDefaultCustomer(conn))
            .run(Migration_0009_PasswordScramVerifier(conn))
            .run(Migration_0010_AuthNonceTable(conn))
            .run(Migration_0011_LoginFailureTable(conn))
            .run(Migration_0012_UniqueLoginKey(conn))
            .run(Migration_0013_ProductNameCaseSensitive(conn))
            .run(Migration_0014_ForeignKeyIndexes(conn))
            .run(Migration_0015_PurchaseCheckoutId(conn))
            .run(Migration_0016_PersistentLoginTable(conn))
            .run(Migration_0017_SessionWithoutKeyPair(conn))
            .run(Migration_0018_SessionRolesAndExpiryIndexes(conn))
            .run(Migration_0019_ConstraintNames(conn))
            .run(Migration_0020_SessionLoginAsTheUsers(conn))

        // The seed comes after the migrations: it already writes in the current format, and must not be migrated.
        if (mustResetDb && !skipReset) {
            DBReset.run(conn)
        }

        return this
    }

    private fun loadExistingTables(conn: Connection): Set<String> {
        val tables = HashSet<String>()
        // In PostgreSQL only the tables of the current schema count: the same database may have another schema with the same tables.
        val schema = if (detectDialect(conn) == SQLDialect.POSTGRES) conn.schema else null
        conn.metaData.getTables(null, schema, "%", arrayOf("TABLE")).use { rs ->
            while (rs.next()) {
                tables.add(rs.getString("TABLE_NAME").uppercase())
            }
        }
        return tables
    }

    private fun Connection.execute(vararg statements: String) {
        createStatement().use { stmt -> statements.forEach { stmt.execute(it.trimIndent()) } }
    }

    companion object {
        /** The database, from the connection URL: PostgreSQL or, by default, H2. */
        fun detectDialect(connection: Connection): SQLDialect {
            val url = try {
                connection.metaData.url
            } catch (_: SQLException) {
                null
            }
            return if (url != null && (url.startsWith("jdbc:postgresql:") || url.startsWith("jdbc:pgsql:"))) {
                SQLDialect.POSTGRES
            } else {
                SQLDialect.H2
            }
        }
    }
}
