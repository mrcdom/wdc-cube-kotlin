package br.com.wdc.store.test.schema

import br.com.wdc.store.scripts.sgbd.DBCreate
import br.com.wdc.store.scripts.sgbd.DBReset
import br.com.wdc.store.scripts.sgbd.Migration_0006_PurchaseBuyDateToUtc
import br.com.wdc.store.test.util.StoredPasswords
import java.sql.Connection
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.sql.DriverManager
import java.sql.SQLException
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The migrations must bring a database created before jOOQ was adopted to the same schema that [DBCreate] creates
 * in a new database — that is what allows generating the jOOQ classes from one and using them on the other.
 */
class SchemaMigrationTest {

    private fun newDatabase(): Connection =
        DriverManager.getConnection("jdbc:h2:mem:schema-${counter.incrementAndGet()};DB_CLOSE_DELAY=-1", "sa", "sa")

    private fun Connection.createLegacySchema() {
        val script = SchemaMigrationTest::class.java.getResource("/legacy-schema-pre-jooq.sql")!!.readText()
        createStatement().use { stmt ->
            script.split(";").map { it.lines().filterNot { l -> l.trim().startsWith("--") }.joinToString("\n").trim() }
                .filter { it.isNotEmpty() }
                .forEach { stmt.execute(it) }
        }
        // the three migrations the source database had already applied
        prepareStatement(
            "INSERT INTO EN_MIGRATION_LOG (ID, SCRIPT_NAME, STEP_NAME, EXECUTED_AT) VALUES (NEXT VALUE FOR SQ_MIGRATION_LOG, ?, ?, CURRENT_TIMESTAMP)"
        ).use { ps ->
            listOf(
                "Migration_0001_AddUserRoles" to "step01_addRolesColumn",
                "Migration_0001_AddUserRoles" to "step02_setAdminRole",
                "Migration_0002_PurchaseBuyDateToTimestamp" to "step01_alterBuyDateToTimestamp",
                "Migration_0003_CreateSecurityTables" to "step01_createUserIntentSecretTable",
                "Migration_0003_CreateSecurityTables" to "step02_createUserSessionTable",
            ).forEach { (script, step) ->
                ps.setString(1, script); ps.setString(2, step); ps.executeUpdate()
            }
        }
    }

    private fun Connection.rows(sql: String): List<String> = createStatement().use { stmt ->
        stmt.executeQuery(sql).use { rs ->
            val columns = rs.metaData.columnCount
            buildList { while (rs.next()) add((1..columns).joinToString(" | ") { rs.getString(it) ?: "null" }) }
        }
    }

    private fun Connection.columns() = rows(
        """SELECT TABLE_NAME, COLUMN_NAME, DATA_TYPE, CHARACTER_MAXIMUM_LENGTH, NUMERIC_PRECISION, NUMERIC_SCALE, IS_NULLABLE,
                  COLUMN_DEFAULT
           FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = 'PUBLIC' ORDER BY TABLE_NAME, COLUMN_NAME"""
    )

    private fun Connection.constraints() = rows(
        """SELECT TABLE_NAME, CONSTRAINT_NAME, CONSTRAINT_TYPE FROM INFORMATION_SCHEMA.TABLE_CONSTRAINTS
           WHERE TABLE_SCHEMA = 'PUBLIC' ORDER BY TABLE_NAME, CONSTRAINT_NAME"""
    )

    private fun Connection.orderingIndexes() = rows(
        """SELECT I.TABLE_NAME, I.INDEX_NAME, C.COLUMN_NAME FROM INFORMATION_SCHEMA.INDEXES I
           JOIN INFORMATION_SCHEMA.INDEX_COLUMNS C ON C.INDEX_SCHEMA = I.INDEX_SCHEMA AND C.INDEX_NAME = I.INDEX_NAME
           WHERE I.TABLE_SCHEMA = 'PUBLIC' AND I.INDEX_NAME LIKE 'IX\_%' ESCAPE '\' ORDER BY I.INDEX_NAME"""
    )

    private fun Connection.sequences() =
        rows("SELECT SEQUENCE_NAME FROM INFORMATION_SCHEMA.SEQUENCES WHERE SEQUENCE_SCHEMA = 'PUBLIC' ORDER BY 1")

    @Test
    fun migratedLegacyDatabase_hasTheSameSchemaAsANewOne() {
        newDatabase().use { fresh ->
            newDatabase().use { legacy ->
                DBCreate().withConnection(fresh).withSkipReset().run()

                legacy.createLegacySchema()
                DBCreate().withConnection(legacy).run()

                assertEquals(fresh.columns().joinToString("\n"), legacy.columns().joinToString("\n"))
                assertEquals(fresh.constraints(), legacy.constraints())
                assertEquals(fresh.orderingIndexes(), legacy.orderingIndexes())
                assertEquals(fresh.sequences(), legacy.sequences())
            }
        }
    }

    /** The unique and foreign keys are named as in the Java Store: `UK_`/`FK_` and the tables' whole names. */
    @Test
    fun theKeys_areNamedAsInTheJavaStore() {
        newDatabase().use { fresh ->
            DBCreate().withConnection(fresh).withSkipReset().run()
            val keys = fresh.rows(
                """SELECT CONSTRAINT_NAME FROM INFORMATION_SCHEMA.TABLE_CONSTRAINTS
                   WHERE TABLE_SCHEMA = 'PUBLIC' AND CONSTRAINT_TYPE IN ('UNIQUE', 'FOREIGN KEY') ORDER BY 1"""
            )
            assertEquals(
                listOf(
                    "FK_PERSISTENT_LOGIN_USER", "FK_PURCHASEITEM_PRODUCT", "FK_PURCHASEITEM_PURCHASE", "FK_PURCHASE_USER",
                    "FK_USER_INTENT_SECRET_USER", "FK_USER_SESSION_USER", "UK_MIGRATION_LOG_STEP", "UK_PURCHASE_CHECKOUT",
                    "UK_USER_LOGIN", "UK_USER_SESSION_REFRESH",
                ),
                keys,
            )
        }
    }

    @Test
    fun newDatabase_hasTheOrderingForeignKeyAndExpiryIndexes_andAVariableLengthImage() {
        newDatabase().use { fresh ->
            DBCreate().withConnection(fresh).withSkipReset().run()
            assertEquals(
                listOf(
                    "EN_AUTH_NONCE | IX_AUTH_NONCE_EXPIRES | EXPIRES_AT",
                    "EN_LOGIN_FAILURE | IX_LOGIN_FAILURE_LAST | LAST_FAILURE",
                    "EN_PERSISTENT_LOGIN | IX_PERSISTENT_LOGIN_EXPIRES | EXPIRES_AT",
                    "EN_PERSISTENT_LOGIN | IX_PERSISTENT_LOGIN_USER | USERID",
                    "EN_PRODUCT | IX_PRODUCT_NAME | NAME",
                    "EN_PRODUCT | IX_PRODUCT_PRICE | PRICE",
                    "EN_PURCHASEITEM | IX_PURCHASEITEM_AMOUNT | AMOUNT",
                    "EN_PURCHASEITEM | IX_PURCHASEITEM_PRICE | PRICE",
                    "EN_PURCHASEITEM | IX_PURCHASEITEM_PRODUCT | PRODUCTID",
                    "EN_PURCHASEITEM | IX_PURCHASEITEM_PURCHASE | PURCHASEID",
                    "EN_PURCHASE | IX_PURCHASE_BUYDATE | BUYDATE",
                    "EN_PURCHASE | IX_PURCHASE_USER | USERID",
                    "EN_USER | IX_USER_NAME | NAME",
                    "EN_USER_SESSION | IX_USER_SESSION_EXPIRES | EXPIRES_AT",
                    "EN_USER_SESSION | IX_USER_SESSION_USER | USERID",
                    "EN_USER | IX_USER_USERNAME | USERNAME",
                ),
                fresh.orderingIndexes(),
            )
            assertTrue(fresh.columns().any { it.startsWith("EN_PRODUCT | IMAGE | BINARY VARYING | 1000000") }, fresh.columns().toString())
        }
    }

    @Test
    fun migration_removesTheZeroPaddingOfLegacyImages() {
        newDatabase().use { legacy ->
            legacy.createLegacySchema()
            val image = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0, 0, 7, 0x82.toByte())
            legacy.prepareStatement("INSERT INTO EN_PRODUCT (ID, NAME, PRICE, DESCRIPTION, IMAGE) VALUES (?, ?, 1, 'd', ?)").use { ps ->
                ps.setLong(1, 1); ps.setString(2, "with image"); ps.setBytes(3, image); ps.executeUpdate()
                ps.setLong(1, 2); ps.setString(2, "without image"); ps.setNull(3, java.sql.Types.BINARY); ps.executeUpdate()
            }
            // the fixed-size BINARY column padded the image with zeros
            assertEquals(listOf("1000000"), legacy.rows("SELECT OCTET_LENGTH(IMAGE) FROM EN_PRODUCT WHERE ID = 1"))

            DBCreate().withConnection(legacy).run()

            legacy.createStatement().use { stmt ->
                stmt.executeQuery("SELECT ID, IMAGE FROM EN_PRODUCT ORDER BY ID").use { rs ->
                    rs.next(); assertContentEquals(image, rs.getBytes(2))
                    rs.next(); assertNull(rs.getBytes(2))
                }
            }
        }
    }

    @Test
    fun migration_turnsTheLegacyDigests_intoVerifiersOfTheSamePasswords() {
        newDatabase().use { legacy ->
            legacy.createLegacySchema()
            legacy.prepareStatement("INSERT INTO EN_USER (ID, USERNAME, PASSWORD, NAME, ROLES) VALUES (?, ?, ?, ?, 'CUSTOMER')").use { ps ->
                // as the old seed stored it: MD5 read as signed, in base 36
                listOf(
                    Triple(0L, "admin", "1ymiigxvce4vzea4zp5bsfbgj"),      // sign bit 0: already the application's digest
                    Triple(2L, "jroe", "-6frful2vyy2h8kd2sbktamubo"),       // sign bit 1: rewritten unsigned by migration 0005
                ).forEach { (id, user, digest) ->
                    ps.setLong(1, id); ps.setString(2, user); ps.setString(3, digest); ps.setString(4, user); ps.executeUpdate()
                }
            }

            DBCreate().withConnection(legacy).run()

            // migration 0009: each digest became a salted verifier, and the user signs in with the same password
            val stored = legacy.rows("SELECT USERNAME, PASSWORD FROM EN_USER ORDER BY ID").map { it.split(" | ") }
            assertEquals(listOf("admin", "jroe"), stored.map { it[0] })
            for ((user, password) in stored) {
                assertTrue(password.startsWith("SCRAM-SHA-256\$"), password)
                assertTrue(StoredPasswords.matches(password, user), user)
            }
            assertTrue(stored[0][1] != stored[1][1])
        }
    }

    @Test
    fun migration_movesLegacyPurchaseDates_fromLocalWallTimeToUtc() {
        newDatabase().use { legacy ->
            legacy.createLegacySchema()
            legacy.createStatement().use { stmt ->
                stmt.execute("INSERT INTO EN_USER (ID, USERNAME, PASSWORD, NAME, ROLES) VALUES (0, 'admin', 'x', 'Admin', 'ADMIN')")
                // as the old persistence stored it: the machine's local time
                stmt.execute("INSERT INTO EN_PURCHASE (ID, USERID, BUYDATE) VALUES (0, 0, TIMESTAMP '2024-01-15 10:30:00')")
                stmt.execute("INSERT INTO EN_PURCHASE (ID, USERID, BUYDATE) VALUES (1, 0, TIMESTAMP '2024-07-15 10:30:00')")
            }
            DBCreate().withConnection(legacy).run()

            val zone = ZoneId.systemDefault()
            fun utcOf(local: String) =
                LocalDateTime.parse(local).atZone(zone).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime().toString()
            assertEquals(
                listOf(utcOf("2024-01-15T10:30:00"), utcOf("2024-07-15T10:30:00")),
                legacy.rows("SELECT FORMATDATETIME(BUYDATE, 'yyyy-MM-dd''T''HH:mm') FROM EN_PURCHASE ORDER BY ID").map { LocalDateTime.parse(it).toString() },
            )
        }
    }

    @Test
    fun migration_convertsWithTheZoneTheDataWasWrittenIn() {
        newDatabase().use { legacy ->
            legacy.createLegacySchema()
            legacy.createStatement().use { stmt ->
                stmt.execute("INSERT INTO EN_USER (ID, USERNAME, PASSWORD, NAME, ROLES) VALUES (0, 'admin', 'x', 'Admin', 'ADMIN')")
                stmt.execute("INSERT INTO EN_PURCHASE (ID, USERID, BUYDATE) VALUES (0, 0, TIMESTAMP '2024-01-15 10:30:00')")
                stmt.execute("INSERT INTO EN_PURCHASE (ID, USERID, BUYDATE) VALUES (1, 0, TIMESTAMP '2024-07-15 10:30:00')")
            }
            Migration_0006_PurchaseBuyDateToUtc(legacy, ZoneId.of("Europe/Paris")).step01_localWallTimeToUtc()

            // winter: UTC+1; summer: UTC+2
            assertEquals(
                listOf("2024-01-15 09:30", "2024-07-15 08:30"),
                legacy.rows("SELECT FORMATDATETIME(BUYDATE, 'yyyy-MM-dd HH:mm') FROM EN_PURCHASE ORDER BY ID"),
            )
        }
    }

    @Test
    fun newDatabase_seedsPurchaseDatesInUtc_andMigrationsDoNotShiftThem() {
        newDatabase().use { db ->
            DBCreate().withConnection(db).run()
            DBCreate().withConnection(db).run()
            assertEquals(
                listOf("2010-01-01 14:30", "2011-04-03 09:15"),
                db.rows("SELECT FORMATDATETIME(BUYDATE, 'yyyy-MM-dd HH:mm') FROM EN_PURCHASE ORDER BY ID"),
            )
        }
    }

    @Test
    fun runningTwice_changesNothing() {
        newDatabase().use { db ->
            DBCreate().withConnection(db).run()
            val columns = db.columns()
            val users = db.rows("SELECT COUNT(*) FROM EN_USER")
            val migrations = db.rows("SELECT COUNT(*) FROM EN_MIGRATION_LOG")

            DBCreate().withConnection(db).run()

            assertEquals(columns, db.columns())
            assertEquals(users, db.rows("SELECT COUNT(*) FROM EN_USER"))
            assertEquals(migrations, db.rows("SELECT COUNT(*) FROM EN_MIGRATION_LOG"))
        }
    }

    @Test
    fun aUserWrittenWithoutRoles_isACustomer_inANewAndInAMigratedDatabase() {
        newDatabase().use { fresh ->
            newDatabase().use { legacy ->
                DBCreate().withConnection(fresh).withSkipReset().run()
                legacy.createLegacySchema()
                DBCreate().withConnection(legacy).run()

                for (db in listOf(fresh, legacy)) {
                    db.createStatement().use { it.execute("INSERT INTO EN_USER (ID, USERNAME, USERNAME_KEY, PASSWORD, NAME) VALUES (90, 'nobody', 'nobody', 'x', 'Nobody')") }
                    assertEquals(listOf("CUSTOMER"), db.rows("SELECT ROLES FROM EN_USER WHERE ID = 90"))
                }
            }
        }
    }

    private fun Connection.addLegacyUser(id: Long, login: String) {
        prepareStatement("INSERT INTO EN_USER (ID, USERNAME, PASSWORD, NAME, ROLES) VALUES (?, ?, 'x', ?, 'CUSTOMER')").use { ps ->
            ps.setLong(1, id); ps.setString(2, login); ps.setString(3, login); ps.executeUpdate()
        }
    }

    /** Every cause's message, down the chain: the runner wraps what a step throws. */
    private fun Throwable.wholeMessage(): String = generateSequence(this) { it.cause }.mapNotNull { it.message }.joinToString(" <- ")

    @Test
    fun migration_givesEachLegacyUser_theKeyOfItsLogin_andTheDatabaseKeepsItUnique() {
        newDatabase().use { legacy ->
            legacy.createLegacySchema()
            legacy.addLegacyUser(id = 0, login = "admin")
            legacy.addLegacyUser(id = 1, login = "  Maria.Silva ")
            legacy.addLegacyUser(id = 2, login = "ÉRICO")

            DBCreate().withConnection(legacy).run()

            // the logins stay as written; beside each, what a sign-in compares
            assertEquals(
                listOf("admin | admin", "  Maria.Silva  | maria.silva", "ÉRICO | érico"),
                legacy.rows("SELECT USERNAME, USERNAME_KEY FROM EN_USER ORDER BY ID"),
            )
            val refused = assertFailsWith<SQLException> {
                legacy.createStatement().use {
                    it.execute("INSERT INTO EN_USER (ID, USERNAME, USERNAME_KEY, PASSWORD, NAME) VALUES (9, 'ADMIN', 'admin', 'x', 'Another')")
                }
            }
            assertEquals("23505", refused.sqlState, "a value that is already taken")
            // and no user is written without one
            assertFailsWith<SQLException> {
                legacy.createStatement().use { it.execute("INSERT INTO EN_USER (ID, USERNAME, PASSWORD, NAME) VALUES (9, 'new', 'x', 'New')") }
            }
        }
    }

    @Test
    fun migration_stopsOnTwoLoginsThatAreTheSameToASignIn_namingThem_andChangesNothing() {
        newDatabase().use { legacy ->
            legacy.createLegacySchema()
            legacy.addLegacyUser(id = 0, login = "admin")
            legacy.addLegacyUser(id = 1, login = "jdoe")
            legacy.addLegacyUser(id = 2, login = "Admin ")
            val users = legacy.rows("SELECT ID, USERNAME FROM EN_USER ORDER BY ID")

            val stopped = assertFailsWith<SQLException> { DBCreate().withConnection(legacy).run() }

            val message = stopped.wholeMessage()
            assertTrue("'admin' (id 0) and 'Admin ' (id 2)" in message, message)
            assertTrue("jdoe" !in message, message)
            // which of the two keeps the login is not for the migration to choose: both are as they were
            assertEquals(users, legacy.rows("SELECT ID, USERNAME FROM EN_USER ORDER BY ID"))
            assertTrue(legacy.columns().none { it.startsWith("EN_USER | USERNAME_KEY") }, legacy.columns().toString())
            assertEquals(
                listOf("0"),
                legacy.rows("SELECT COUNT(*) FROM EN_MIGRATION_LOG WHERE SCRIPT_NAME = 'Migration_0012_UniqueLoginKey'"),
            )

            // one of them changed, the next start goes through
            legacy.createStatement().use { it.execute("UPDATE EN_USER SET USERNAME = 'admin2' WHERE ID = 2") }
            DBCreate().withConnection(legacy).run()
            assertEquals(
                listOf("admin", "jdoe", "admin2"),
                legacy.rows("SELECT USERNAME_KEY FROM EN_USER ORDER BY ID"),
            )
        }
    }

    @Test
    fun migration_makesALegacyProductName_comparedAsWritten() {
        newDatabase().use { legacy ->
            legacy.createLegacySchema()
            legacy.createStatement().use {
                it.execute("INSERT INTO EN_PRODUCT (ID, NAME, PRICE, DESCRIPTION) VALUES (1, 'Wilson Ball', 1, 'd')")
            }
            // the column ignored case: the same filter had another answer on PostgreSQL
            assertEquals(listOf("1"), legacy.rows("SELECT COUNT(*) FROM EN_PRODUCT WHERE NAME = 'wilson ball'"))

            DBCreate().withConnection(legacy).run()

            assertEquals(listOf("0"), legacy.rows("SELECT COUNT(*) FROM EN_PRODUCT WHERE NAME = 'wilson ball'"))
            assertEquals(listOf("Wilson Ball"), legacy.rows("SELECT NAME FROM EN_PRODUCT WHERE NAME = 'Wilson Ball'"))
            assertTrue(
                legacy.columns().any { it.startsWith("EN_PRODUCT | NAME | CHARACTER VARYING | 1000000") && it.contains("| NO |") },
                legacy.columns().toString(),
            )
        }
    }

    @Test
    fun aNewDatabase_comparesAProductNameAsWritten_andSeedsEachUsersLoginKey() {
        newDatabase().use { fresh ->
            DBCreate().withConnection(fresh).run()
            assertEquals(listOf("0"), fresh.rows("SELECT COUNT(*) FROM EN_PRODUCT WHERE NAME = 'wilson ball'"))
            assertEquals(listOf("1"), fresh.rows("SELECT COUNT(*) FROM EN_PRODUCT WHERE NAME = 'Wilson Ball'"))
            assertEquals(
                listOf("admin | admin", "jdoe | jdoe", "jroe | jroe"),
                fresh.rows("SELECT USERNAME, USERNAME_KEY FROM EN_USER ORDER BY ID"),
            )
        }
    }

    @Test
    fun seededImages_areStoredWithTheirRealSize() {
        newDatabase().use { db ->
            DBCreate().withConnection(db).run()
            val sizes = db.rows("SELECT OCTET_LENGTH(IMAGE) FROM EN_PRODUCT WHERE IMAGE IS NOT NULL").map { it.toInt() }
            assertTrue(sizes.isNotEmpty())
            assertTrue(sizes.all { it in 1 until 1_000_000 }, sizes.toString())
        }
    }

    private companion object {
        val counter = AtomicInteger()
    }
}
