package br.com.wdc.store.test.security

import br.com.wdc.framework.domain.exception.TooManyRequestsException
import br.com.wdc.store.persistence.StoreDSLContext
import br.com.wdc.store.persistence.scheme.tables.references.EN_LOGIN_FAILURE
import br.com.wdc.framework.auth.LoginThrottle
import br.com.wdc.store.test.util.TestEnvironment
import br.com.wdc.store.test.util.TestEnvironmentExtension
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import org.junit.jupiter.api.extension.RegisterExtension
import br.com.wdc.store.persistence.StoreRepositoryBootstrap.STORE_DSL

/** A name longer than the column that counts its failures is counted by its hash: each name still has its own count. */
class LoginThrottleNamesTest {

    companion object {
        private val env = TestEnvironment("wedocode-store-login-throttle-names")

        @JvmField
        @RegisterExtension
        val envExtension = TestEnvironmentExtension(env)
    }

    private val throttle = LoginThrottle(STORE_DSL)

    private fun storedNames(): List<String?> =
        StoreDSLContext.BEAN.get().select(EN_LOGIN_FAILURE.USERNAME).from(EN_LOGIN_FAILURE).fetch(EN_LOGIN_FAILURE.USERNAME)

    @Test
    fun twoVeryLongNames_areCountedApart() {
        val one = "a".repeat(300)
        val other = "b".repeat(300)

        repeat(6) { throttle.attempt(one) }

        assertFailsWith<TooManyRequestsException> { throttle.attempt(one) }
        throttle.attempt(other)

        repeat(5) { throttle.attempt(other) }
        assertFailsWith<TooManyRequestsException> { throttle.attempt(other) }
        assertEquals(2, storedNames().size)
    }

    @Test
    fun aVeryLongName_isKeptByItsSha256_whichFitsTheColumn() {
        throttle.attempt("x".repeat(300))

        val stored = storedNames().single()!!
        assertTrue(Regex("#[0-9a-f]{64}").matches(stored), stored)
    }

    @Test
    fun aNameThatFitsTheColumn_isKeptAsItIs_lowerCaseAndTrimmed() {
        throttle.attempt("  Jdoe ")
        throttle.attempt("y".repeat(100))

        assertEquals(setOf("jdoe", "y".repeat(100)), storedNames().toSet())
    }
}
