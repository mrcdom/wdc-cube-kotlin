package br.com.wdc.store.scripts.sgbd

import br.com.wdc.framework.migration.Migration
import java.sql.Connection
import java.sql.SQLException

/**
 * `EN_USER_SESSION` without `RSA_PUBLIC_KEY` and `RSA_PRIVATE_KEY`: each session had a key pair of its own, which only
 * the password writes of the repository API used (the client sent the password ciphered with the public key). The
 * repositories are no longer served (ADR 0047), and a session is its user, roles, refresh token and expiry.
 */
class Migration_0017_SessionWithoutKeyPair(private val connection: Connection) : Migration {

    override fun steps() = listOf(
        Migration.step("step01_dropTheSessionKeyPair") { step01_dropTheSessionKeyPair() },
    )

    @Throws(SQLException::class)
    private fun step01_dropTheSessionKeyPair() {
        connection.createStatement().use { stmt ->
            stmt.execute("ALTER TABLE EN_USER_SESSION DROP COLUMN IF EXISTS RSA_PUBLIC_KEY")
            stmt.execute("ALTER TABLE EN_USER_SESSION DROP COLUMN IF EXISTS RSA_PRIVATE_KEY")
        }
    }
}
