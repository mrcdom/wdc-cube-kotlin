package br.com.wdc.store.scripts.sgbd

import br.com.wdc.framework.migration.Migration
import java.sql.Connection
import java.sql.SQLException

/**
 * The security tables, for the databases created before they existed. Today `DBCreate` already creates them, and
 * these steps find nothing to do.
 */
class Migration_0003_CreateSecurityTables(private val connection: Connection) : Migration {

    override fun steps() = listOf(
        Migration.step("step01_createUserIntentSecretTable") { step01_createUserIntentSecretTable() },
        Migration.step("step02_createUserSessionTable") { step02_createUserSessionTable() },
    )

    @Throws(SQLException::class)
    private fun step01_createUserIntentSecretTable() {
        connection.createStatement().use { stmt ->
            stmt.execute(
                """
                CREATE TABLE IF NOT EXISTS EN_USER_INTENT_SECRET (
                    USERID BIGINT NOT NULL,
                    SECRET VARCHAR(64) NOT NULL,
                    CONSTRAINT PK_USER_INTENT_SECRET PRIMARY KEY (USERID),
                    CONSTRAINT FK_UIS_USER FOREIGN KEY (USERID) REFERENCES EN_USER(ID)
                )""",
            )
        }
    }

    @Throws(SQLException::class)
    private fun step02_createUserSessionTable() {
        connection.createStatement().use { stmt ->
            stmt.execute(
                """
                CREATE TABLE IF NOT EXISTS EN_USER_SESSION (
                    SESSION_ID VARCHAR(36) NOT NULL,
                    USERID BIGINT NOT NULL,
                    USERNAME VARCHAR(100) NOT NULL,
                    REFRESH_TOKEN VARCHAR(36) NOT NULL,
                    EXPIRES_AT TIMESTAMP NOT NULL,
                    PERMISSIONS VARCHAR(4000),
                    RSA_PUBLIC_KEY VARCHAR(2000) NOT NULL,
                    RSA_PRIVATE_KEY VARCHAR(4000) NOT NULL,
                    CONSTRAINT PK_USER_SESSION PRIMARY KEY (SESSION_ID),
                    CONSTRAINT FK_US_USER FOREIGN KEY (USERID) REFERENCES EN_USER(ID),
                    CONSTRAINT UQ_US_REFRESH UNIQUE (REFRESH_TOKEN)
                )""",
            )
        }
    }
}
