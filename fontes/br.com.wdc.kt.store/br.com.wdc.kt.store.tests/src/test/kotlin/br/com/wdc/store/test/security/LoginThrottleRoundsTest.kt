package br.com.wdc.store.test.security

import br.com.wdc.framework.domain.exception.TooManyRequestsException
import br.com.wdc.store.persistence.StoreDSLContext
import br.com.wdc.store.persistence.scheme.tables.references.EN_LOGIN_FAILURE
import br.com.wdc.framework.auth.LoginThrottle
import br.com.wdc.store.test.util.TestEnvironment
import br.com.wdc.store.test.util.TestEnvironmentExtension
import java.time.LocalDateTime
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import org.jooq.ExecuteContext
import org.jooq.ExecuteListener
import org.jooq.Select
import org.jooq.impl.DefaultExecuteListenerProvider
import org.junit.jupiter.api.extension.RegisterExtension
import br.com.wdc.store.persistence.StoreRepositoryBootstrap.STORE_DSL

/** An attempt whose row others keep changing reads it again a few times, and is then told to wait, not left spinning. */
class LoginThrottleRoundsTest {

    companion object {
        private val env = TestEnvironment("wedocode-store-login-throttle-rounds")

        @JvmField
        @RegisterExtension
        val envExtension = TestEnvironmentExtension(env)
    }

    private fun dsl() = StoreDSLContext.BEAN.get()

    @Test
    fun anAttemptWhoseRowKeepsChanging_isToldToWait_afterAFewRounds() {
        val name = "rounds-${System.nanoTime()}"
        LoginThrottle(STORE_DSL).attempt(name)
        var reads = 0
        // one instant for all the changes: each read moves the row a second further back from it, so no two changes
        // write the same value (one taken from the clock could, when a second ticks between two reads)
        val base = LocalDateTime.now(ZoneOffset.UTC).withNano(0)
        // after each read of the row, another attempt changes it: the count the attempt read is never the row's
        val changer = object : ExecuteListener {
            override fun executeEnd(ctx: ExecuteContext) {
                // only this test's reads: the configuration is shared with the tests running beside it
                val query = ctx.query()
                if (query !is Select<*> || !ctx.sql().orEmpty().contains("EN_LOGIN_FAILURE", ignoreCase = true)) return
                if (name !in query.bindValues) return
                reads++
                ctx.configuration().dsl().update(EN_LOGIN_FAILURE)
                    .set(EN_LOGIN_FAILURE.LAST_FAILURE, base.minusSeconds(reads.toLong()))
                    .where(EN_LOGIN_FAILURE.USERNAME.eq(name))
                    .execute()
            }
        }
        val configuration = dsl().configuration()
        val before = configuration.executeListenerProviders()
        configuration.set(*before, DefaultExecuteListenerProvider(changer))
        val refused = try {
            assertFailsWith<TooManyRequestsException> { LoginThrottle(STORE_DSL).attempt(name) }
        } finally {
            configuration.set(*before)
        }
        assertEquals(8, reads)
        assertEquals(1L, refused.retryAfterSeconds)
        assertTrue("at once" in refused.message.orEmpty(), refused.message)
    }
}
