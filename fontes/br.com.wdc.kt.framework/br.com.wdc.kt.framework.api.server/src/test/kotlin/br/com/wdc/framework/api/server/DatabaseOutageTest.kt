package br.com.wdc.framework.api.server

import java.sql.SQLException
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * What counts as the database out of reach, read off the failure itself: the edges `ApiInvokerTest` does not reach
 * through an action (each state of a server shutting down, a query canceled, a failure with no state, a cycle of causes).
 */
class DatabaseOutageTest {

    @Test
    fun aServerShuttingDownOrStarting_isAnOutage_butAQueryCanceledIsNot() {
        for (state in listOf("57P01", "57P02", "57P03")) {
            assertTrue(DatabaseOutage.isOutage(SQLException("shutting down", state)), state)
        }
        assertFalse(DatabaseOutage.isOutage(SQLException("canceling statement due to user request", "57014")))
    }

    @Test
    fun aConnectionState_isAnOutage_onItsOwn() {
        assertTrue(DatabaseOutage.isOutage(SQLException("connection lost", "08006")))
        assertTrue(DatabaseOutage.isOutage(SQLException("cannot connect", "08001")))
        assertFalse(DatabaseOutage.isOutage(SQLException("protocol violation", "08P01")))
    }

    @Test
    fun aFailureWithNoState_isNoOutage() {
        assertFalse(DatabaseOutage.isOutage(SQLException("no state")))
        assertFalse(DatabaseOutage.isOutage(IllegalStateException("boom")))
    }

    @Test
    fun aCycleOfCauses_ends() {
        val first = RuntimeException("first")
        val second = RuntimeException("second", first)
        first.initCause(second)
        assertFalse(DatabaseOutage.isOutage(first))
    }

    @Test
    fun aCycleThroughTheChainOfAnSqlException_ends() {
        val batch = SQLException("batch failed", "42000")
        val next = SQLException("constraint", "23505")
        batch.nextException = next
        next.nextException = batch
        assertFalse(DatabaseOutage.isOutage(batch))
    }
}
