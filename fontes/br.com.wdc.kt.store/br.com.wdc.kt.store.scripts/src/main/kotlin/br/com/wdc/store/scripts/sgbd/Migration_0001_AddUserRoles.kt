package br.com.wdc.store.scripts.sgbd

import br.com.wdc.framework.migration.Migration
import java.sql.Connection
import java.sql.SQLException

class Migration_0001_AddUserRoles(private val connection: Connection) : Migration {

    override fun steps() = listOf(
        Migration.step("step01_addRolesColumn") { step01_addRolesColumn() },
        Migration.step("step02_setAdminRole") { step02_setAdminRole() },
    )

    @Throws(SQLException::class)
    private fun step01_addRolesColumn() {
        connection.createStatement().use { stmt ->
            stmt.execute("ALTER TABLE EN_USER ADD COLUMN IF NOT EXISTS ROLES VARCHAR(255) DEFAULT 'CUSTOMER'")
        }
    }

    @Throws(SQLException::class)
    private fun step02_setAdminRole() {
        connection.createStatement().use { stmt ->
            stmt.execute("UPDATE EN_USER SET ROLES = 'ADMIN' WHERE USERNAME = 'admin'")
        }
    }
}
