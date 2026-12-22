package br.com.wdc.framework.api.server

import br.com.wdc.framework.domain.exception.OfflineException
import java.sql.SQLException
import java.sql.SQLNonTransientConnectionException
import java.sql.SQLTransientConnectionException

/**
 * Whether a failure is the data out of reach, rather than a mistake: an [OfflineException], or, anywhere in its
 * causes (and in the chain of an [SQLException]), a connection the database refused, lost or could not give — a JDBC
 * connection failure, SQL state class `08` but for PostgreSQL's `08P01` (a protocol violation, which a client's
 * mistake can cause), a pool that ran out of time waiting for one, or a server that shut down or restarts under the
 * query (`57P01` to `57P03`). A caller is told [br.com.wdc.framework.api.Api.Error.UNAVAILABLE], and may try again;
 * anything else stays the server's mistake.
 *
 * A socket refused outside a driver (a call to another service) is not the database: it stays the server's mistake.
 */
object DatabaseOutage {

    private val SHUTDOWN_STATES = setOf("57P01", "57P02", "57P03")

    fun isOutage(e: Throwable): Boolean {
        val seen = HashSet<Throwable>()
        val pending = ArrayDeque<Throwable>().apply { add(e) }
        while (pending.isNotEmpty()) {
            val current = pending.removeFirst()
            if (!seen.add(current)) continue
            when (current) {
                is OfflineException, is SQLTransientConnectionException, is SQLNonTransientConnectionException -> return true
                is SQLException -> {
                    if (isOutageState(current.sqlState)) return true
                    current.nextException?.let(pending::add)
                }
            }
            current.cause?.let(pending::add)
        }
        return false
    }

    private fun isOutageState(state: String?): Boolean =
        state != null && ((state.startsWith("08") && state != "08P01") || state in SHUTDOWN_STATES)
}
